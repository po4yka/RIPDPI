//! Mieru connection multiplexing (mux levels `low` / `middle` / `high`).
//!
//! Many logical sub-sessions — each its own `session_id` plus its own in-tunnel
//! SOCKS5 connect — share **one** carrier connection. Mieru's AEAD nonce is per
//! carrier *direction* (seeded once on the first segment, then advanced in
//! lockstep, per `PROTOCOL.md` §3), so multiplexing must not open a second AEAD
//! context per stream. Instead:
//!
//! - **One [`Encryptor`]** owned by a dedicated writer task: every sub-session's segments are sealed through its bounded command queue, so the per-direction nonce is used exactly once and an abandoned caller future cannot cancel a partially written frame.
//! - **One [`Decryptor`]** in a single reader task that demultiplexes inbound
//!   segments to per-sub-session mailboxes keyed by `session_id`. A sub-session
//!   only ever reads its own mailbox, so streams cannot cross-contaminate.
//!
//! The concurrent-stream ceiling per carrier comes from
//! [`MieruMux::max_concurrent_streams`] (the relay pool's lease cap for every
//! multiplexed level); [`MieruMuxConnection::open_stream`] applies backpressure
//! (an async semaphore) beyond it. See `PROTOCOL.md` §7.

use std::collections::{HashMap, HashSet};
use std::sync::atomic::{AtomicBool, Ordering};
use std::sync::{Arc, Mutex as StdMutex, PoisonError};
use std::time::Duration;

use ring::rand::{SecureRandom, SystemRandom};
use ripdpi_network_time::{NetworkTimeProvider, NetworkTimeSample};
use tokio::io::{AsyncRead, AsyncReadExt, AsyncWrite, AsyncWriteExt};
use tokio::sync::{Notify, Semaphore, mpsc, oneshot};
use tokio::time::timeout;

use crate::MieruStream;
use crate::config::{MieruConfig, MieruProtocol};
use crate::error::{MieruError, Result};
use crate::metadata::{
    DataAckMeta, MinuteTimestamp, ProtocolType, SessionMeta, is_server_to_client, session_id_of,
    timestamp_estimate_unix, timestamp_in_window,
};
use crate::owned_tasks::OwnedTasks;
#[cfg(test)]
use crate::segment::MAX_PDU;
use crate::segment::{Decryptor, Encryptor};
use crate::session::{encode_socks5_address, split_host_port};
use crate::stream::{SessionLease, end_inbound};

mod reply;

/// In-process duplex bridging the caller to a sub-session's pumps.
const BRIDGE_BUF: usize = 64 * 1024;
/// Pump copy buffer (one application chunk; `<= MAX_PDU`).
const PUMP_BUF: usize = 32 * 1024;
/// Per-sub-session inbound mailbox depth (decrypted fragments).
const MAILBOX_DEPTH: usize = 64;
/// Bounded commands waiting for the single cancel-safe carrier writer.
const WRITER_QUEUE_DEPTH: usize = 256;
/// Upper bound on the open-session + in-tunnel SOCKS5 handshake. A wedged or
/// half-broken (write-ok, no-response) carrier must not hang `open_stream`
/// forever — especially since a multiplexed carrier is reused for every stream.
const HANDSHAKE_TIMEOUT: Duration = Duration::from_secs(10);
/// How long the carrier reader waits for one stream's consumer to free mailbox
/// space before it closes that stream alone. Upstream blocks the whole underlay
/// without a limit (`underlay_base.go`); a bound keeps a consumer that never
/// reads (a dead socket, a suspended app) from freezing every other stream.
/// 30 s outlasts a normal UI pause and a TCP retransmission stall.
const STREAM_STALL_TIMEOUT: Duration = Duration::from_secs(30);

type DemuxTable = Arc<StdMutex<HashMap<u32, Mailbox>>>;

/// Last-progress clock of one sub-session's consumer.
struct Progress(StdMutex<tokio::time::Instant>);

impl Default for Progress {
    fn default() -> Self {
        Self(StdMutex::new(tokio::time::Instant::now()))
    }
}

impl Progress {
    fn touch(&self) {
        *self.0.lock().unwrap_or_else(PoisonError::into_inner) = tokio::time::Instant::now();
    }

    fn last(&self) -> tokio::time::Instant {
        *self.0.lock().unwrap_or_else(PoisonError::into_inner)
    }
}

/// One sub-session's route in the demux table.
struct Mailbox {
    tx: mpsc::Sender<InboundChunk>,
    /// When the consumer last took a chunk, or the mailbox last went from empty
    /// to holding data. The carrier reader closes a stream only when this is
    /// older than the stall limit.
    progress: Arc<Progress>,
    /// Set when the server closed the session, before the route is removed,
    /// so the reader can tell a clean close from a dropped route.
    closed_by_server: Arc<AtomicBool>,
}

#[derive(Default)]
struct InboundChunk {
    bytes: Vec<u8>,
    observation: Option<(i64, NetworkTimeSample)>,
}

/// The single serialized outbound half of the carrier: one AEAD encryptor and
/// the carrier write half. Every sub-session funnels its segments through here
/// under a [`tokio::sync::Mutex`], guaranteeing the per-direction nonce is never
/// reused. `time` stamps each segment's metadata timestamp with the *current*
/// network time (not a value frozen at carrier open), so a long-lived carrier's
/// segments stay fresh against a server that enforces per-segment timestamps.
struct MuxWriter {
    enc: Encryptor,
    writer: Box<dyn AsyncWrite + Unpin + Send>,
    time: Arc<NetworkTimeProvider>,
}

impl MuxWriter {
    async fn send_open(&mut self, session_id: u32, seq: &mut u32) -> Result<()> {
        let timestamp = MinuteTimestamp::from_unix(self.time.now_unix())?;
        let suffix = self.enc.next_session_padding()?;
        let this_seq = next(seq);
        self.enc
            .write_segment(
                &mut self.writer,
                0,
                suffix,
                |_p, suffix_len| {
                    SessionMeta {
                        protocol: ProtocolType::OpenSessionRequest,
                        session_id,
                        seq: this_seq,
                        status_code: 0,
                        payload_len: 0,
                        suffix_len,
                    }
                    .marshal(timestamp)
                },
                None,
            )
            .await
    }

    async fn send_close(&mut self, protocol: ProtocolType, session_id: u32, seq: &mut u32) -> Result<()> {
        let timestamp = MinuteTimestamp::from_unix(self.time.now_unix())?;
        let suffix = self.enc.next_session_padding()?;
        let this_seq = next(seq);
        self.enc
            .write_segment(
                &mut self.writer,
                0,
                suffix,
                |_p, suffix_len| {
                    SessionMeta { protocol, session_id, seq: this_seq, status_code: 0, payload_len: 0, suffix_len }
                        .marshal(timestamp)
                },
                None,
            )
            .await
    }

    /// # Cancel safety:
    /// NOT cancel-safe: partial writes advance AEAD and sequence state. The
    /// owning writer may be aborted only while discarding the whole carrier.
    async fn send_data(&mut self, session_id: u32, seq: &mut u32, bytes: &[u8]) -> Result<()> {
        for chunk in bytes.chunks(self.enc.maximum_payload()) {
            let timestamp = MinuteTimestamp::from_unix(self.time.now_unix())?;
            let (prefix, suffix) = self.enc.next_padding()?;
            let this_seq = next(seq);
            let payload_len =
                u16::try_from(chunk.len()).map_err(|_| MieruError::Protocol("fragment too large".to_owned()))?;
            self.enc
                .write_segment(
                    &mut self.writer,
                    prefix,
                    suffix,
                    |prefix_len, suffix_len| {
                        DataAckMeta {
                            protocol: ProtocolType::DataClientToServer,
                            session_id,
                            seq: this_seq,
                            unack_seq: 0,
                            window_size: 0,
                            fragment: 0,
                            prefix_len,
                            payload_len,
                            suffix_len,
                        }
                        .marshal(timestamp)
                    },
                    Some(chunk),
                )
                .await?;
        }
        Ok(())
    }
}

#[derive(Clone)]
struct MuxWriteQueue {
    tx: mpsc::Sender<WriterCommand>,
    carrier: Arc<OwnedTasks>,
    table: DemuxTable,
    limit: Arc<Semaphore>,
}

enum WriterCommandKind {
    Open,
    Data(Vec<u8>),
    Close,
    /// Answer to a server-initiated close; the session needs no later Close.
    CloseResponse,
}

struct WriterCommand {
    session_id: u32,
    kind: WriterCommandKind,
    done: oneshot::Sender<Result<()>>,
}

impl MuxWriteQueue {
    async fn send_open(&self, session_id: u32) -> Result<()> {
        self.send(session_id, WriterCommandKind::Open).await
    }

    async fn send_data(&self, session_id: u32, bytes: &[u8]) -> Result<()> {
        self.send(session_id, WriterCommandKind::Data(bytes.to_vec())).await
    }

    async fn send(&self, session_id: u32, kind: WriterCommandKind) -> Result<()> {
        let (done, completed) = oneshot::channel();
        self.tx
            .send(WriterCommand { session_id, kind, done })
            .await
            .map_err(|_| MieruError::Protocol("mux carrier writer closed".to_owned()))?;
        completed.await.map_err(|_| MieruError::Protocol("mux carrier writer closed".to_owned()))?
    }

    fn try_close(&self, session_id: u32) {
        let (done, _completed) = oneshot::channel();
        match self.tx.try_send(WriterCommand { session_id, kind: WriterCommandKind::Close, done }) {
            Ok(()) | Err(mpsc::error::TrySendError::Closed(_)) => {}
            Err(mpsc::error::TrySendError::Full(_)) => {
                // A lost Close would orphan the session remotely. Discard the
                // carrier without spawning unbounded teardown work; retain joins.
                self.limit.close();
                self.carrier.abort();
                self.table.lock().unwrap_or_else(PoisonError::into_inner).clear();
            }
        }
    }
}

async fn run_writer(mut writer: MuxWriter, mut commands: mpsc::Receiver<WriterCommand>, table: DemuxTable) {
    let mut seqs = HashMap::<u32, u32>::new();
    // Sessions the server closed first: upstream expects no closeSessionRequest
    // from the client for them after our closeSessionResponse.
    let mut closed_by_peer = HashSet::<u32>::new();
    while let Some(command) = commands.recv().await {
        let seq = seqs.entry(command.session_id).or_insert(0);
        let closes = matches!(&command.kind, WriterCommandKind::Close);
        let result = match command.kind {
            WriterCommandKind::Open => writer.send_open(command.session_id, seq).await,
            WriterCommandKind::Data(bytes) => writer.send_data(command.session_id, seq, &bytes).await,
            WriterCommandKind::Close if closed_by_peer.remove(&command.session_id) => Ok(()),
            WriterCommandKind::Close => {
                writer.send_close(ProtocolType::CloseSessionRequest, command.session_id, seq).await
            }
            WriterCommandKind::CloseResponse => {
                closed_by_peer.insert(command.session_id);
                writer.send_close(ProtocolType::CloseSessionResponse, command.session_id, seq).await
            }
        };
        if closes {
            seqs.remove(&command.session_id);
        }
        let failed = result.is_err();
        let _ = command.done.send(result);
        if failed {
            break;
        }
    }
    table.lock().unwrap_or_else(PoisonError::into_inner).clear();
}

fn next(seq: &mut u32) -> u32 {
    let value = *seq;
    *seq = seq.wrapping_add(1);
    value
}

/// Inbound side of one sub-session: an mpsc mailbox of decrypted fragments
/// fed by the carrier reader task, with a leftover buffer for partial reads.
struct MuxReader {
    rx: mpsc::Receiver<InboundChunk>,
    progress: Arc<Progress>,
    closed_by_server: Arc<AtomicBool>,
    leftover: InboundChunk,
    pos: usize,
}

struct SessionRegistration {
    table: DemuxTable,
    writer: MuxWriteQueue,
    session_id: u32,
    _permit: tokio::sync::OwnedSemaphorePermit,
}

impl SessionRegistration {
    fn new(
        table: DemuxTable,
        writer: MuxWriteQueue,
        session_id: u32,
        permit: tokio::sync::OwnedSemaphorePermit,
    ) -> Self {
        Self { table, writer, session_id, _permit: permit }
    }
}

impl SessionLease for SessionRegistration {}

impl Drop for SessionRegistration {
    fn drop(&mut self) {
        deregister(&self.table, self.session_id);
        self.writer.try_close(self.session_id);
    }
}

impl MuxReader {
    fn new(rx: mpsc::Receiver<InboundChunk>, progress: Arc<Progress>, closed_by_server: Arc<AtomicBool>) -> Self {
        Self { rx, progress, closed_by_server, leftover: InboundChunk::default(), pos: 0 }
    }

    /// Whether a closed mailbox was closed by the server's close segment.
    fn closed_by_server(&self) -> bool {
        // Ordering: Acquire pairs with the Release store in `run_reader`.
        self.closed_by_server.load(Ordering::Acquire)
    }

    fn is_routed_by(&self, mailbox: &Mailbox) -> bool {
        Arc::ptr_eq(&mailbox.progress, &self.progress)
    }

    fn reply_observation(&self) -> Option<(i64, NetworkTimeSample)> {
        self.leftover.observation
    }

    /// Read up to `out.len()` bytes; returns bytes read (0 = the carrier closed
    /// this sub-session's mailbox).
    /// # Cancel safety:
    /// cancel-safe: receiving from the mailbox is the only suspension point.
    async fn read(&mut self, out: &mut [u8]) -> usize {
        while self.pos >= self.leftover.bytes.len() {
            match self.rx.recv().await {
                Some(chunk) => {
                    self.progress.touch();
                    self.leftover = chunk;
                    self.pos = 0;
                }
                None => return 0,
            }
        }
        let available = &self.leftover.bytes[self.pos..];
        let n = available.len().min(out.len());
        out[..n].copy_from_slice(&available[..n]);
        self.pos += n;
        n
    }

    /// # Cancel safety:
    /// NOT cancel-safe: earlier reads may already have consumed bytes from the mailbox.
    async fn read_exact(&mut self, out: &mut [u8]) -> Result<()> {
        let mut filled = 0;
        while filled < out.len() {
            let n = self.read(&mut out[filled..]).await;
            if n == 0 {
                return Err(MieruError::Protocol("unexpected EOF during SOCKS5 negotiation".to_owned()));
            }
            filled += n;
        }
        Ok(())
    }
}

/// A multiplexed Mieru carrier: reusable across many [`open_stream`] calls.
///
/// [`open_stream`]: MieruMuxConnection::open_stream
pub struct MieruMuxConnection {
    writer: MuxWriteQueue,
    table: DemuxTable,
    limit: Arc<Semaphore>,
    reply_clock: Arc<ReplyClock>,
    rng: SystemRandom,
    carrier: Arc<OwnedTasks>,
    streams: StdMutex<StreamTasks>,
    handshake_no_wait: bool,
}

struct ReplyClock {
    time: Arc<NetworkTimeProvider>,
    authenticated: AtomicBool,
    calibrated: AtomicBool,
}

#[derive(Default)]
struct StreamTasks {
    closed: bool,
    groups: Vec<Arc<OwnedTasks>>,
}

impl Drop for MieruMuxConnection {
    fn drop(&mut self) {
        self.cancel();
    }
}

impl MieruMuxConnection {
    /// Establish a multiplexed Mieru carrier over an already-connected, protected
    /// transport. One AEAD direction is shared by all sub-sessions; a background
    /// task reads and demultiplexes inbound segments. The clock can be calibrated
    /// once per carrier after a successful SOCKS reply on a live request.
    /// # Cancel safety:
    /// cancel-safe: there is no await; both spawned tasks belong to the returned
    /// carrier before this future can yield.
    pub async fn connect_over<T>(transport: T, config: &MieruConfig, time: Arc<NetworkTimeProvider>) -> Result<Self>
    where
        T: AsyncRead + AsyncWrite + Unpin + Send + 'static,
    {
        Self::connect_with_stall(transport, config, time, STREAM_STALL_TIMEOUT)
    }

    /// # Cancel safety:
    /// cancel-safe: see [`Self::connect_over`].
    fn connect_with_stall<T>(
        transport: T,
        config: &MieruConfig,
        time: Arc<NetworkTimeProvider>,
        stall: Duration,
    ) -> Result<Self>
    where
        T: AsyncRead + AsyncWrite + Unpin + Send + 'static,
    {
        config.validate()?;
        if config.protocol == MieruProtocol::Udp {
            return Err(MieruError::UdpUnsupported);
        }
        let key = crate::cipher::derive_key(config.password.as_bytes(), config.username.as_bytes(), time.now_unix())?;
        let (read_half, write_half) = tokio::io::split(transport);
        let enc = Encryptor::with_pattern(key, config.username.as_bytes().to_vec(), config.traffic_pattern.clone());
        let dec = Decryptor::new(key);
        let table: DemuxTable = Arc::new(StdMutex::new(HashMap::new()));
        let (writer_tx, writer_rx) = mpsc::channel(WRITER_QUEUE_DEPTH);
        let writer_task = run_writer(
            MuxWriter { enc, writer: Box::new(write_half), time: Arc::clone(&time) },
            writer_rx,
            Arc::clone(&table),
        );
        let limit = Arc::new(Semaphore::new(config.multiplexing.max_concurrent_streams()));
        let reply_clock = Arc::new(ReplyClock {
            time: Arc::clone(&time),
            authenticated: AtomicBool::new(false),
            calibrated: AtomicBool::new(false),
        });
        let reader_task = run_reader(
            dec,
            Box::new(read_half),
            Arc::clone(&table),
            time,
            Arc::clone(&limit),
            ReaderLink { timeout: stall, closer: writer_tx.clone() },
        );
        // Carrier tasks do not retain the queue, so this shared owner has no cycle.
        let carrier = Arc::new(OwnedTasks::spawn(reader_task, writer_task));
        let writer = MuxWriteQueue {
            tx: writer_tx,
            carrier: Arc::clone(&carrier),
            table: Arc::clone(&table),
            limit: Arc::clone(&limit),
        };
        Ok(Self {
            writer,
            table,
            limit,
            reply_clock,
            rng: SystemRandom::new(),
            carrier,
            streams: StdMutex::new(StreamTasks::default()),
            handshake_no_wait: config.handshake_no_wait,
        })
    }

    /// Open a tunnelled byte stream to `target` (`host:port`) over a fresh
    /// sub-session multiplexed onto the shared carrier. Applies backpressure once
    /// the per-carrier concurrent-stream ceiling is reached.
    /// # Cancel safety:
    /// cancel-safe: the registration guard removes the route and queues Close,
    /// or aborts an overloaded carrier. Committed commands remain writer-owned;
    /// pump registration and stream publication have no intervening await.
    /// This operation is cancel-safe except for fairness: cancellation loses its semaphore queue position.
    pub async fn open_stream(&self, target: &str) -> Result<MieruStream> {
        // A bad target is the caller's error whatever the server does.
        let request = socks5_connect_request(target)?;
        match self.open_stream_inner(&request).await {
            // Report a validated refusal even when the peer immediately
            // closed its logical session.
            Err(error @ (MieruError::Socks5(_) | MieruError::InvalidClock)) => Err(error),
            Err(_) if !self.reply_clock.authenticated.load(Ordering::Acquire) => {
                Err(MieruError::NoAuthenticatedResponse)
            }
            result => result,
        }
    }

    /// # Cancel safety:
    /// cancel-safe: registration removes the session, and committed commands remain owned by the carrier writer.
    /// This operation is cancel-safe except for fairness: cancellation loses its semaphore queue position.
    async fn open_stream_inner(&self, request: &[u8]) -> Result<MieruStream> {
        let permit = Arc::clone(&self.limit)
            .acquire_owned()
            .await
            .map_err(|_| MieruError::Protocol("mux carrier closed".to_owned()))?;

        let (tx, rx) = mpsc::channel(MAILBOX_DEPTH);
        let closed_by_server = Arc::new(AtomicBool::new(false));
        let progress = Arc::new(Progress::default());
        let session_id = self.register_session(Mailbox {
            tx,
            progress: Arc::clone(&progress),
            closed_by_server: Arc::clone(&closed_by_server),
        })?;
        let registration = SessionRegistration::new(Arc::clone(&self.table), self.writer.clone(), session_id, permit);
        let mut reader = MuxReader::new(rx, progress, closed_by_server);

        // Open-session handshake + in-tunnel SOCKS5 connect, time-bounded so a
        // wedged or half-broken carrier cannot hang the caller indefinitely.
        let handshake = match timeout(HANDSHAKE_TIMEOUT, async {
            self.writer.send_open(session_id).await?;
            self.writer.send_data(session_id, request).await?;
            if self.handshake_no_wait {
                Ok(())
            } else {
                self.reply_clock.receive_reply(&mut reader, &self.table, session_id).await
            }
        })
        .await
        {
            Ok(result) => result,
            Err(_elapsed) => Err(MieruError::Protocol("Mieru sub-session handshake timed out".to_owned())),
        };
        if let Err(error) = handshake {
            // Dropping the guard queues Close or aborts an overloaded carrier,
            // without extending the handshake deadline on a stalled writer.
            drop(registration);
            return Err(error);
        }

        let (caller, engine) = tokio::io::duplex(BRIDGE_BUF);
        let (mut engine_read, mut engine_write) = tokio::io::split(engine);

        // The logical stream owns its registration and permit. A write
        // half-close must not tear down the read direction or release its slot.
        let writer_out = self.writer.clone();
        let inbound_failed = Arc::new(AtomicBool::new(false));
        let outbound_failed = Arc::clone(&inbound_failed);
        let outbound_stop = Arc::new(Notify::new());
        let signal_outbound_stop = Arc::clone(&outbound_stop);
        let outbound = async move {
            let copy = async {
                let mut buf = vec![0u8; PUMP_BUF];
                loop {
                    match engine_read.read(&mut buf).await {
                        Ok(0) | Err(_) => break,
                        Ok(n) => {
                            if outbound_failed.load(Ordering::Acquire) {
                                break;
                            }
                            if writer_out.send_data(session_id, &buf[..n]).await.is_err() {
                                break;
                            }
                        }
                    }
                }
            };
            // A failed handshake must also wake a caller blocked on a full bridge.
            // Cancelling this queue waiter leaves any committed frame writer-owned.
            tokio::select! {
                biased;
                () = outbound_stop.notified() => {},
                () = copy => {},
            }
        };

        // Inbound: this sub-session's mailbox -> caller reads. Ends when the
        // carrier closes the mailbox (server close, carrier death, an overflow,
        // or `Drop` clearing the table) or a caller-side write error;
        // deregisters on exit, then ends the caller's read direction.
        let table_in = Arc::clone(&self.table);
        let pump_failed = Arc::clone(&inbound_failed);
        let pending_reply = self.handshake_no_wait;
        let reply_clock = Arc::clone(&self.reply_clock);
        let writer_in = self.writer.clone();
        let inbound = async move {
            if pending_reply
                && !matches!(
                    timeout(HANDSHAKE_TIMEOUT, reply_clock.receive_reply(&mut reader, &table_in, session_id)).await,
                    Ok(Ok(()))
                )
            {
                // Ordering: release publishes refusal/timeout before caller I/O observes shutdown.
                pump_failed.store(true, Ordering::Release);
                signal_outbound_stop.notify_one();
                writer_in.try_close(session_id);
                deregister(&table_in, session_id);
                end_inbound(&mut engine_write, false, &pump_failed).await;
                return;
            }
            let mut buf = vec![0u8; PUMP_BUF];
            loop {
                let n = reader.read(&mut buf).await;
                if n == 0 || engine_write.write_all(&buf[..n]).await.is_err() {
                    break;
                }
            }
            deregister(&table_in, session_id);
            end_inbound(&mut engine_write, reader.closed_by_server(), &pump_failed).await;
        };

        let mut streams = self.streams.lock().unwrap_or_else(PoisonError::into_inner);
        if streams.closed || self.limit.is_closed() {
            return Err(MieruError::Protocol("mux carrier closed".into()));
        }
        // Finished groups are joined before being removed; the parent never
        // loses ownership merely because a child stream was dropped.
        let mut index = 0;
        while index < streams.groups.len() {
            if streams.groups[index].reap_finished()? {
                streams.groups.swap_remove(index);
            } else {
                index += 1;
            }
        }
        let tasks = Arc::new(OwnedTasks::spawn(inbound, outbound));
        streams.groups.push(Arc::clone(&tasks));
        Ok(MieruStream::new(caller, tasks, Box::new(registration), inbound_failed))
    }

    /// Stop admission and abort every owned task before any shutdown await.
    /// Signal every owned task to stop. Call `close` to join before reporting stopped.
    pub fn cancel(&self) {
        self.limit.close();
        let mut streams = self.streams.lock().unwrap_or_else(PoisonError::into_inner);
        streams.closed = true;
        for group in &streams.groups {
            group.abort();
        }
        self.carrier.abort();
        self.table.lock().unwrap_or_else(PoisonError::into_inner).clear();
    }

    /// # Cancel safety:
    /// cancel-safe: groups stay registered until all joins finish. Cancellation
    /// leaves the connection closed, with handles available for another close.
    pub async fn close(&self) -> Result<()> {
        self.cancel();
        let groups = self.streams.lock().unwrap_or_else(PoisonError::into_inner).groups.clone();
        let mut failure = None;
        for group in &groups {
            if let Err(error) = group.close().await {
                failure.get_or_insert(error);
            }
        }
        if let Err(error) = self.carrier.close().await {
            failure.get_or_insert(error);
        }
        if let Some(error) = failure {
            return Err(error);
        }
        self.streams.lock().unwrap_or_else(PoisonError::into_inner).groups.clear();
        Ok(())
    }

    /// Allocate a unique non-zero `session_id` and register its mailbox in one
    /// locked step (so two concurrent opens cannot collide on an id).
    fn register_session(&self, mailbox: Mailbox) -> Result<u32> {
        let mut table = self.table.lock().unwrap_or_else(PoisonError::into_inner);
        let session_id = loop {
            let mut bytes = [0u8; 4];
            self.rng.fill(&mut bytes).map_err(|_| MieruError::Crypto("session id rng"))?;
            let id = u32::from_be_bytes(bytes);
            let id = if id == 0 { 1 } else { id };
            if !table.contains_key(&id) {
                break id;
            }
        };
        table.insert(session_id, mailbox);
        Ok(session_id)
    }
}

fn deregister(table: &DemuxTable, session_id: u32) {
    table.lock().unwrap_or_else(PoisonError::into_inner).remove(&session_id);
}

/// The stream stall policy and the queue for peer close notifications.
struct ReaderLink {
    timeout: Duration,
    closer: mpsc::Sender<WriterCommand>,
}

impl ReaderLink {
    /// Best-effort Close: a full queue is skipped, because the reader must not
    /// await the writer. The stream's registration queues Close when dropped.
    fn close_session(&self, session_id: u32) {
        self.queue(session_id, WriterCommandKind::Close);
    }

    fn queue(&self, session_id: u32, kind: WriterCommandKind) {
        let (done, _completed) = oneshot::channel();
        let _ = self.closer.try_send(WriterCommand { session_id, kind, done });
    }
}

/// Single carrier reader: decrypt each inbound segment and route its payload to
/// the owning sub-session's mailbox by `session_id`. On carrier EOF or error,
/// drop every mailbox, which the sub-sessions report as an error (only a close
/// segment ends a sub-session cleanly), and close admission so `open_stream`
/// fails at once on the dead carrier.
/// # Cancel safety:
/// NOT cancel-safe: a partial frame cannot be resumed after cancellation. The owner
/// must discard the carrier and clear the demux table, as cancel/close do.
async fn run_reader(
    mut dec: Decryptor,
    mut reader: Box<dyn AsyncRead + Unpin + Send>,
    table: DemuxTable,
    time: Arc<NetworkTimeProvider>,
    limit: Arc<Semaphore>,
    stall: ReaderLink,
) {
    loop {
        let Ok((meta, payload)) = dec.read_segment(&mut reader).await else { break };
        // Upstream rejects metadata whose minute is off by more than one; this
        // check also runs before a SOCKS reply can contribute its timestamp.
        let received = time.sample();
        if !timestamp_in_window(&meta, received.unix_secs()) {
            break;
        }
        let session_id = session_id_of(&meta);
        let Ok(protocol) = ProtocolType::from_u8(meta[0]) else { continue };
        // A server never sends client-to-server types; upstream's client drops
        // the connection on them.
        if !is_server_to_client(protocol) {
            break;
        }
        match protocol {
            ProtocolType::DataServerToClient | ProtocolType::DataServerToClientLowEntropy => {
                let Some(data) = payload else { continue };
                if data.is_empty() {
                    continue;
                }
                let route = {
                    table
                        .lock()
                        .unwrap_or_else(PoisonError::into_inner)
                        .get(&session_id)
                        .map(|mailbox| (mailbox.tx.clone(), Arc::clone(&mailbox.progress)))
                };
                if let Some((sender, progress)) = route {
                    // An empty mailbox means the consumer owes nothing yet, so the
                    // stall clock starts when data arrives.
                    if sender.capacity() == sender.max_capacity() {
                        progress.touch();
                    }
                    // A full mailbox delays the carrier (TCP back-pressure on the
                    // server), as upstream does, so no byte is lost. A stream is
                    // closed only when its consumer took nothing for
                    // `stall.timeout`; a consumer that keeps reading, however
                    // slowly, keeps its stream.
                    let delivered = loop {
                        let deadline = progress.last() + stall.timeout;
                        match tokio::time::timeout_at(deadline, sender.reserve()).await {
                            Ok(Ok(permit)) => {
                                permit.send(InboundChunk {
                                    bytes: data,
                                    observation: Some((timestamp_estimate_unix(&meta), received)),
                                });
                                break true;
                            }
                            // The consumer is gone; its registration cleans up.
                            Ok(Err(_closed)) => break true,
                            Err(_elapsed) if progress.last() + stall.timeout > tokio::time::Instant::now() => {}
                            Err(_elapsed) => break false,
                        }
                    };
                    if !delivered {
                        deregister(&table, session_id);
                        stall.close_session(session_id);
                    }
                }
            }
            ProtocolType::CloseSessionRequest | ProtocolType::CloseSessionResponse => {
                let removed = table.lock().unwrap_or_else(PoisonError::into_inner).remove(&session_id);
                if let Some(mailbox) = removed {
                    // Ordering: see `MuxReader::closed_by_server`.
                    mailbox.closed_by_server.store(true, Ordering::Release);
                    if protocol == ProtocolType::CloseSessionRequest {
                        stall.queue(session_id, WriterCommandKind::CloseResponse);
                    }
                }
            }
            // closeConnRequest has no session field upstream (metadata.go
            // defines the type but no layout), and an upstream underlay that
            // stops reading closes every session, whose reads then return
            // io.EOF. So it closes the whole carrier, cleanly for every
            // sub-session.
            ProtocolType::CloseConnRequest => {
                for mailbox in table.lock().unwrap_or_else(PoisonError::into_inner).values() {
                    // Ordering: see `MuxReader::closed_by_server`.
                    mailbox.closed_by_server.store(true, Ordering::Release);
                }
                break;
            }
            // open/close responses and acks: transparently skip.
            _ => {}
        }
    }
    limit.close();
    table.lock().unwrap_or_else(PoisonError::into_inner).clear();
}

/// The in-tunnel SOCKS5 CONNECT request for `target`. Authentication belongs to
/// the Mieru carrier, and upstream expects CONNECT directly, without another
/// SOCKS method-negotiation exchange.
fn socks5_connect_request(target: &str) -> Result<Vec<u8>> {
    let (host, port) = split_host_port(target)?;
    let mut request = vec![0x05, 0x01, 0x00];
    encode_socks5_address(&mut request, host, port)?;
    Ok(request)
}

#[cfg(test)]
mod tests {
    use super::*;
    use std::pin::Pin;
    use std::task::{Context, Poll, Waker};
    use tokio::io::DuplexStream;

    use crate::cipher::{self, KEY_LEN};
    use crate::config::{MieruConfig, MieruMux, MieruProtocol};
    use tokio::io::ReadBuf;
    use tokio::sync::Notify;

    const NOW: i64 = 1_700_000_000;
    const USERNAME: &str = "alice";
    const PASSWORD: &str = "correct-horse-battery";

    /// # Cancel safety:
    /// NOT cancel-safe: the test joins the carrier after observing peer EOF.
    #[tokio::test]
    async fn cancelled_opens_close_carrier_when_teardown_queue_is_full() {
        let (client, mut peer) = tokio::io::duplex(8);
        let conn =
            MieruMuxConnection::connect_over(client, &config(MieruMux::Low), Arc::new(NetworkTimeProvider::fixed(NOW)))
                .await
                .expect("carrier");
        for _ in 0..=WRITER_QUEUE_DEPTH {
            let mut open = Box::pin(conn.open_stream("backpressure.example:443"));
            std::future::poll_fn(|cx| {
                assert!(!matches!(open.as_mut().poll(cx), Poll::Ready(Ok(_))));
                Poll::Ready(())
            })
            .await;
            drop(open);
            tokio::task::yield_now().await;
            if conn.limit.is_closed() {
                break;
            }
        }
        let admission_closed = conn.limit.is_closed();
        let mut bytes = Vec::new();
        let stopped = timeout(Duration::from_millis(200), peer.read_to_end(&mut bytes)).await;
        conn.close().await.expect("join retained carrier tasks");
        assert!(admission_closed, "lost teardown must close carrier admission");
        stopped.expect("peer EOF without dropping or explicitly closing connection").expect("peer read");
    }

    #[derive(Default)]
    struct BlockingWriteState {
        bytes: Vec<u8>,
        released: bool,
        waker: Option<Waker>,
        flushes: usize,
    }

    struct BlockingTransport {
        state: Arc<StdMutex<BlockingWriteState>>,
        blocked: Arc<Notify>,
    }

    impl AsyncRead for BlockingTransport {
        fn poll_read(self: Pin<&mut Self>, _cx: &mut Context<'_>, _buf: &mut ReadBuf<'_>) -> Poll<std::io::Result<()>> {
            Poll::Pending
        }
    }

    impl AsyncWrite for BlockingTransport {
        fn poll_write(self: Pin<&mut Self>, cx: &mut Context<'_>, buf: &[u8]) -> Poll<std::io::Result<usize>> {
            let mut state = self.state.lock().expect("blocking writer state");
            if state.bytes.len() >= 8 && !state.released {
                state.waker = Some(cx.waker().clone());
                self.blocked.notify_one();
                return Poll::Pending;
            }
            let count = buf.len().min(4);
            state.bytes.extend_from_slice(&buf[..count]);
            Poll::Ready(Ok(count))
        }

        fn poll_flush(self: Pin<&mut Self>, _cx: &mut Context<'_>) -> Poll<std::io::Result<()>> {
            self.state.lock().expect("blocking writer state").flushes += 1;
            Poll::Ready(Ok(()))
        }

        fn poll_shutdown(self: Pin<&mut Self>, _cx: &mut Context<'_>) -> Poll<std::io::Result<()>> {
            Poll::Ready(Ok(()))
        }
    }

    fn config(mux: MieruMux) -> MieruConfig {
        MieruConfig {
            server: "loopback".to_owned(),
            port: 443,
            username: USERNAME.to_owned(),
            password: PASSWORD.to_owned(),
            protocol: MieruProtocol::Tcp,
            multiplexing: mux,
            mtu: 1400,
            handshake_no_wait: false,
            traffic_pattern: None,
        }
    }

    #[derive(PartialEq)]
    enum SessionState {
        New,
        Connected,
    }

    /// Spec-faithful multiplexing server: one AEAD direction each way, demuxes by
    /// session_id, runs the in-tunnel SOCKS5 per session, then echoes data back
    /// tagged with the same session_id. A single read/write loop keeps the
    /// server's own nonce in lockstep — so if the client ever reused a nonce the
    /// server's decrypt would fail and the test would error.
    async fn run_mux_server(transport: DuplexStream, key: [u8; KEY_LEN], username: Vec<u8>) -> Result<()> {
        let (mut read_half, mut write_half) = tokio::io::split(transport);
        let mut dec = Decryptor::new(key);
        let mut enc = Encryptor::new(key, username);
        let mut state: HashMap<u32, SessionState> = HashMap::new();
        let mut seqs: HashMap<u32, u32> = HashMap::new();

        loop {
            let (meta, payload) = match dec.read_segment(&mut read_half).await {
                Ok(segment) => segment,
                Err(MieruError::Io(e)) if e.kind() == std::io::ErrorKind::UnexpectedEof => return Ok(()),
                Err(e) => return Err(e),
            };
            let session_id = session_id_of(&meta);
            let protocol = ProtocolType::from_u8(meta[0])?;
            match protocol {
                ProtocolType::OpenSessionRequest => {
                    state.entry(session_id).or_insert(SessionState::New);
                }
                ProtocolType::CloseSessionRequest => {
                    state.remove(&session_id);
                }
                ProtocolType::DataClientToServer => {
                    let Some(data) = payload else { continue };
                    let entry = state.entry(session_id).or_insert(SessionState::New);
                    match *entry {
                        SessionState::New => {
                            assert_eq!(data[0], 0x05);
                            assert_eq!(data[1], 0x01, "CONNECT command for session {session_id}");
                            *entry = SessionState::Connected;
                            let reply = [0x05, 0x00, 0x00, 0x01, 0, 0, 0, 0, 0, 0];
                            server_send(&mut enc, &mut write_half, &mut seqs, session_id, &reply).await?;
                        }
                        SessionState::Connected => {
                            server_send(&mut enc, &mut write_half, &mut seqs, session_id, &data).await?;
                        }
                    }
                }
                _ => {}
            }
        }
    }

    async fn server_send<W>(
        enc: &mut Encryptor,
        writer: &mut W,
        seqs: &mut HashMap<u32, u32>,
        session_id: u32,
        bytes: &[u8],
    ) -> Result<()>
    where
        W: AsyncWrite + Unpin,
    {
        for chunk in bytes.chunks(MAX_PDU) {
            let (prefix, suffix) = enc.next_padding()?;
            let seq = seqs.entry(session_id).or_insert(0);
            let this_seq = next(seq);
            let payload_len = u16::try_from(chunk.len()).expect("fragment fits u16");
            enc.write_segment(
                writer,
                prefix,
                suffix,
                |prefix_len, suffix_len| {
                    DataAckMeta {
                        protocol: ProtocolType::DataServerToClient,
                        session_id,
                        seq: this_seq,
                        unack_seq: 0,
                        window_size: 0,
                        fragment: 0,
                        prefix_len,
                        payload_len,
                        suffix_len,
                    }
                    .marshal(MinuteTimestamp::from_unix(NOW).expect("fixture clock"))
                },
                Some(chunk),
            )
            .await?;
        }
        Ok(())
    }

    #[tokio::test]
    async fn concurrent_streams_round_trip_without_cross_contamination() {
        let key = cipher::derive_key(PASSWORD.as_bytes(), USERNAME.as_bytes(), NOW).expect("fixture clock");
        let (client_side, server_side) = tokio::io::duplex(1 << 16);
        let server = tokio::spawn(run_mux_server(server_side, key, USERNAME.as_bytes().to_vec()));

        let time = Arc::new(NetworkTimeProvider::fixed(NOW));
        let conn = Arc::new(
            MieruMuxConnection::connect_over(client_side, &config(MieruMux::Middle), time).await.expect("carrier open"),
        );

        // Three concurrent sub-sessions, each with a distinct repeated byte.
        let mut handles = Vec::new();
        for (index, marker) in [0xAAu8, 0xBB, 0xCC].into_iter().enumerate() {
            let conn = Arc::clone(&conn);
            handles.push(tokio::spawn(async move {
                let target = format!("host{index}.example:443");
                let stream = conn.open_stream(&target).await.expect("open sub-stream");
                let (mut read_half, mut write_half) = tokio::io::split(stream);
                let payload = vec![marker; 48 * 1024];
                let expected = payload.clone();
                let write = async move {
                    write_half.write_all(&payload).await.expect("write");
                    write_half.shutdown().await.expect("shutdown");
                };
                let read = async move {
                    let mut got = vec![0u8; expected.len()];
                    read_half.read_exact(&mut got).await.expect("read echo");
                    // Isolation: every byte echoed back must be THIS stream's marker.
                    assert!(got.iter().all(|&b| b == marker), "stream {index} received foreign bytes");
                    assert_eq!(got, expected, "stream {index} round-trip mismatch");
                };
                tokio::join!(write, read);
            }));
        }
        for handle in handles {
            handle.await.expect("sub-stream task");
        }

        drop(conn);
        let _ = server.await;
    }

    #[tokio::test]
    async fn stalled_stream_is_closed_alone_after_the_stall_timeout() {
        let key = cipher::derive_key(PASSWORD.as_bytes(), USERNAME.as_bytes(), NOW).expect("fixture clock");
        let (reader_side, mut writer_side) = tokio::io::duplex(8 << 20);
        let table: DemuxTable = Arc::new(StdMutex::new(HashMap::new()));
        let (slow_tx, _slow_rx) = mpsc::channel(MAILBOX_DEPTH);
        let (fast_tx, mut fast_rx) = mpsc::channel(MAILBOX_DEPTH);
        let (closer, mut closed) = mpsc::channel(8);
        let slow_id = 11;
        let fast_id = 22;
        {
            let mut guard = table.lock().expect("demux table");
            guard.insert(slow_id, Mailbox { tx: slow_tx, progress: Arc::default(), closed_by_server: Arc::default() });
            guard.insert(fast_id, Mailbox { tx: fast_tx, progress: Arc::default(), closed_by_server: Arc::default() });
        }
        let reader = tokio::spawn(run_reader(
            Decryptor::new(key),
            Box::new(reader_side),
            Arc::clone(&table),
            Arc::new(NetworkTimeProvider::fixed(NOW)),
            Arc::new(Semaphore::new(1)),
            ReaderLink { timeout: Duration::from_millis(50), closer },
        ));
        let mut enc = Encryptor::new(key, USERNAME.as_bytes().to_vec());
        let mut seqs = HashMap::new();

        for _ in 0..=MAILBOX_DEPTH {
            server_send(&mut enc, &mut writer_side, &mut seqs, slow_id, b"slow").await.expect("slow segment");
        }
        server_send(&mut enc, &mut writer_side, &mut seqs, fast_id, b"fast").await.expect("fast segment");

        let fast = timeout(Duration::from_secs(2), fast_rx.recv())
            .await
            .expect("a stalled stream must not block carrier demux for good")
            .expect("fast mailbox remains open");
        let close = closed.try_recv().expect("the server is told the stalled session is closed");
        assert_eq!(close.session_id, slow_id);
        assert!(matches!(close.kind, WriterCommandKind::Close));
        assert_eq!(fast.bytes, b"fast");
        assert!(!table.lock().expect("demux table").contains_key(&slow_id), "saturated stream must be isolated");

        drop(writer_side);
        reader.await.expect("reader task");
    }

    #[tokio::test]
    async fn sequential_reuse_keeps_nonce_monotonic_across_many_streams() {
        // Many sequential streams over one carrier: the server decrypts every
        // segment with a single lockstep Decryptor, so a reused/desynced nonce
        // would surface as a decrypt error (Err from the server) and fail here.
        //
        // 12 rounds exceeds the Low ceiling of 8 concurrent streams: each stream's
        // permit must be released when its outbound side closes, otherwise the 9th
        // open would block on the semaphore forever (this is the regression test
        // for the half-idle permit leak — the test server never sends a close
        // response, so the permit cannot depend on the inbound pump ending).
        let key = cipher::derive_key(PASSWORD.as_bytes(), USERNAME.as_bytes(), NOW).expect("fixture clock");
        let (client_side, server_side) = tokio::io::duplex(1 << 16);
        let server = tokio::spawn(run_mux_server(server_side, key, USERNAME.as_bytes().to_vec()));

        let time = Arc::new(NetworkTimeProvider::fixed(NOW));
        let conn = MieruMuxConnection::connect_over(client_side, &config(MieruMux::Low), time).await.expect("carrier");

        for round in 0u8..12 {
            let stream = conn.open_stream("reuse.example:80").await.expect("open");
            let (mut read_half, mut write_half) = tokio::io::split(stream);
            let payload = vec![round; 4096];
            let expected = payload.clone();
            write_half.write_all(&payload).await.expect("write");
            write_half.shutdown().await.expect("shutdown");
            let mut got = vec![0u8; expected.len()];
            read_half.read_exact(&mut got).await.expect("echo");
            assert_eq!(got, expected, "round {round} echo mismatch");
        }

        // Dropping the connection aborts the reader task, releasing the carrier
        // read half so the server observes EOF and shuts down cleanly.
        drop(conn);
        let _ = server.await;
    }

    /// # Cancel safety:
    /// NOT cancel-safe: the complete test joins its owned peer after the observation.
    #[tokio::test]
    async fn dropping_idle_stream_releases_mailbox_and_permit() {
        let key = cipher::derive_key(PASSWORD.as_bytes(), USERNAME.as_bytes(), NOW).expect("fixture clock");
        let (client_side, server_side) = tokio::io::duplex(1 << 16);
        let mut server = tokio::spawn(run_mux_server(server_side, key, USERNAME.as_bytes().to_vec()));
        let conn = MieruMuxConnection::connect_over(
            client_side,
            &config(MieruMux::Low),
            Arc::new(NetworkTimeProvider::fixed(NOW)),
        )
        .await
        .expect("carrier");
        let stream = conn.open_stream("idle.example:443").await.expect("open");
        drop(stream);
        let released = timeout(Duration::from_millis(200), async {
            loop {
                if conn.table.lock().expect("table").is_empty()
                    && conn.limit.available_permits() == MieruMux::Low.max_concurrent_streams()
                {
                    break;
                }
                tokio::task::yield_now().await;
            }
        })
        .await;
        drop(conn);
        let stopped = timeout(Duration::from_secs(1), &mut server).await;
        if stopped.is_err() {
            server.abort();
            let _ = server.await;
        }
        stopped.expect("peer EOF after connection drop").expect("peer task").expect("peer result");
        released.expect("idle stream drop must release mailbox and concurrency permit");
    }

    /// # Cancel safety:
    /// NOT cancel-safe: the test explicitly joins the active writer and peer.
    #[tokio::test]
    async fn close_joins_active_pumps_and_carrier_before_return() {
        let key = cipher::derive_key(PASSWORD.as_bytes(), USERNAME.as_bytes(), NOW).expect("fixture clock");
        let (client_side, server_side) = tokio::io::duplex(1 << 16);
        let mut server = tokio::spawn(run_mux_server(server_side, key, USERNAME.as_bytes().to_vec()));
        let conn = MieruMuxConnection::connect_over(
            client_side,
            &config(MieruMux::Low),
            Arc::new(NetworkTimeProvider::fixed(NOW)),
        )
        .await
        .expect("carrier");
        let mut stream = conn.open_stream("active.example:443").await.expect("open");
        let (started, ready) = oneshot::channel();
        let mut writing = tokio::spawn(async move {
            stream.write_all(&[0x5a; 65536]).await.expect("initial buffered payload");
            let _ = started.send(());
            loop {
                if stream.write_all(&[0xa5; 32768]).await.is_err() {
                    break;
                }
            }
        });
        ready.await.expect("writer active");
        timeout(Duration::from_secs(1), conn.close()).await.expect("close deadline").expect("close");
        assert!(conn.carrier.reap_finished().expect("carrier joined"));
        assert!(conn.streams.lock().expect("groups").groups.is_empty());
        assert!(conn.table.lock().expect("table").is_empty());
        let written = timeout(Duration::from_secs(1), &mut writing).await;
        if written.is_err() {
            writing.abort();
            let _ = writing.await;
        }
        let stopped = timeout(Duration::from_secs(1), &mut server).await;
        if stopped.is_err() {
            server.abort();
            let _ = server.await;
        }
        written.expect("application writer observes close").expect("writer task");
        stopped.expect("peer observes EOF").expect("peer task").expect("peer result");
        conn.close().await.expect("repeat close");
    }

    #[tokio::test(start_paused = true)]
    async fn open_stream_times_out_on_a_silent_carrier() {
        // A carrier whose peer reads but never replies: the in-tunnel SOCKS5
        // handshake can never complete, so open_stream must time out instead of
        // hanging forever. Paused time auto-advances to fire the timeout instantly.
        let (client_side, server_side) = tokio::io::duplex(1 << 16);
        let server = tokio::spawn(async move {
            let (mut read_half, _write_half) = tokio::io::split(server_side);
            let mut buf = [0u8; 4096];
            while read_half.read(&mut buf).await.is_ok_and(|n| n > 0) {}
        });

        let time = Arc::new(NetworkTimeProvider::fixed(NOW));
        let conn =
            MieruMuxConnection::connect_over(client_side, &config(MieruMux::Low), time).await.expect("carrier open");
        let result = conn.open_stream("nowhere.example:443").await;
        assert!(
            matches!(result, Err(MieruError::NoAuthenticatedResponse)),
            "a silent carrier must make open_stream time out as no-auth, got {result:?}"
        );

        drop(conn);
        let _ = server.await;
    }

    #[tokio::test]
    async fn cancelling_open_stream_rolls_back_demux_registration() {
        let (client_side, server_side) = tokio::io::duplex(1 << 16);
        let server = tokio::spawn(async move {
            let (mut read_half, _write_half) = tokio::io::split(server_side);
            let mut buf = [0u8; 4096];
            while read_half.read(&mut buf).await.is_ok_and(|n| n > 0) {}
        });
        let conn = Arc::new(
            MieruMuxConnection::connect_over(
                client_side,
                &config(MieruMux::Low),
                Arc::new(NetworkTimeProvider::fixed(NOW)),
            )
            .await
            .expect("carrier open"),
        );
        let opening = {
            let conn = Arc::clone(&conn);
            tokio::spawn(async move { conn.open_stream("cancelled.example:443").await })
        };
        timeout(Duration::from_secs(1), async {
            while conn.table.lock().expect("demux table").is_empty() {
                tokio::task::yield_now().await;
            }
        })
        .await
        .expect("open registration");

        opening.abort();
        let _ = opening.await;
        assert!(conn.table.lock().expect("demux table").is_empty(), "cancelled open must deregister its mailbox");

        drop(conn);
        let _ = server.await;
    }

    /// # Cancel safety:
    /// NOT cancel-safe: the test joins the carrier after exercising a cancelled frame waiter.
    #[tokio::test]
    async fn cancelling_frame_waiter_does_not_cancel_partial_carrier_write() {
        let key = cipher::derive_key(PASSWORD.as_bytes(), USERNAME.as_bytes(), NOW).expect("fixture clock");
        let state = Arc::new(StdMutex::new(BlockingWriteState::default()));
        let blocked = Arc::new(Notify::new());
        let transport = BlockingTransport { state: Arc::clone(&state), blocked: Arc::clone(&blocked) };
        let table: DemuxTable = Arc::new(StdMutex::new(HashMap::new()));
        let (tx, rx) = mpsc::channel(WRITER_QUEUE_DEPTH);
        let mut pattern = crate::traffic_pattern::tests::pattern();
        pattern.fragment = true;
        pattern.fragment_max_sleep_ms = 1;
        let writer = run_writer(
            MuxWriter {
                enc: Encryptor::with_pattern(key, USERNAME.as_bytes().to_vec(), Some(pattern)),
                writer: Box::new(transport),
                time: Arc::new(NetworkTimeProvider::fixed(NOW)),
            },
            rx,
            Arc::clone(&table),
        );
        let carrier = Arc::new(OwnedTasks::spawn(std::future::pending(), writer));
        let handle = MuxWriteQueue { tx, carrier: Arc::clone(&carrier), table, limit: Arc::new(Semaphore::new(1)) };
        let first = {
            let handle = handle.clone();
            tokio::spawn(async move { handle.send_open(1).await })
        };
        blocked.notified().await;
        first.abort();
        let _ = first.await;
        if let Some(waker) = {
            let mut state = state.lock().expect("blocking writer state");
            state.released = true;
            state.waker.take()
        } {
            waker.wake();
        }

        timeout(Duration::from_secs(1), handle.send_open(2))
            .await
            .expect("writer must finish the abandoned frame and accept the next one")
            .expect("second frame write");
        assert_eq!(state.lock().expect("blocking writer state").flushes, 2);
        let written = state.lock().expect("blocking writer state").bytes.clone();
        let mut remaining = written.as_slice();
        let mut decoder = Decryptor::new(key);
        for expected in [1, 2] {
            let (meta, payload) = decoder.read_segment(&mut remaining).await.expect("complete authenticated frame");
            assert_eq!(session_id_of(&meta), expected);
            assert!(payload.is_none());
        }
        assert!(remaining.is_empty());

        drop(handle);
        carrier.close().await.expect("writer task");
    }

    /// The server half of a scripted carrier: tests send each segment by hand.
    struct ScriptedServer {
        dec: Decryptor,
        enc: Encryptor,
        read_half: tokio::io::ReadHalf<DuplexStream>,
        write_half: tokio::io::WriteHalf<DuplexStream>,
        seqs: HashMap<u32, u32>,
    }

    impl ScriptedServer {
        /// Answers one open-session and in-tunnel CONNECT; returns the session id.
        async fn accept_connect(&mut self) -> u32 {
            loop {
                let (meta, payload) = self.dec.read_segment(&mut self.read_half).await.expect("client segment");
                if ProtocolType::from_u8(meta[0]).expect("protocol") == ProtocolType::DataClientToServer
                    && payload.is_some()
                {
                    let session_id = session_id_of(&meta);
                    self.data(session_id, &[0x05, 0x00, 0x00, 0x01, 0, 0, 0, 0, 0, 0]).await;
                    return session_id;
                }
            }
        }

        async fn data(&mut self, session_id: u32, bytes: &[u8]) {
            server_send(&mut self.enc, &mut self.write_half, &mut self.seqs, session_id, bytes)
                .await
                .expect("server data");
        }

        /// One data segment with a chosen type and metadata timestamp.
        async fn data_as(&mut self, protocol: ProtocolType, stamp: i64, session_id: u32, bytes: &[u8]) {
            let (prefix, suffix) = self.enc.next_padding().expect("padding");
            let payload_len = u16::try_from(bytes.len()).expect("fragment fits u16");
            self.enc
                .write_segment(
                    &mut self.write_half,
                    prefix,
                    suffix,
                    |prefix_len, suffix_len| {
                        DataAckMeta {
                            protocol,
                            session_id,
                            seq: 0,
                            unack_seq: 0,
                            window_size: 0,
                            fragment: 0,
                            prefix_len,
                            payload_len,
                            suffix_len,
                        }
                        .marshal(MinuteTimestamp::from_unix(stamp).expect("fixture clock"))
                    },
                    Some(bytes),
                )
                .await
                .expect("raw data segment");
        }

        /// Next client segment's protocol type and session id.
        async fn next_client_segment(&mut self) -> (ProtocolType, u32) {
            let (meta, _payload) = self.dec.read_segment(&mut self.read_half).await.expect("client segment");
            (ProtocolType::from_u8(meta[0]).expect("protocol"), session_id_of(&meta))
        }

        async fn close_session(&mut self, session_id: u32) {
            self.close_segment(ProtocolType::CloseSessionRequest, session_id).await;
        }

        async fn close_segment(&mut self, protocol: ProtocolType, session_id: u32) {
            let (_, suffix) = self.enc.next_padding().expect("padding");
            self.enc
                .write_segment(
                    &mut self.write_half,
                    0,
                    suffix,
                    |_prefix, suffix_len| {
                        SessionMeta { protocol, session_id, seq: 0, status_code: 0, payload_len: 0, suffix_len }
                            .marshal(MinuteTimestamp::from_unix(NOW).expect("fixture clock"))
                    },
                    None,
                )
                .await
                .expect("close segment");
        }
    }

    async fn scripted_carrier() -> (MieruMuxConnection, ScriptedServer) {
        scripted_carrier_at(MieruMux::Low).await
    }

    async fn scripted_carrier_at(level: MieruMux) -> (MieruMuxConnection, ScriptedServer) {
        let key = cipher::derive_key(PASSWORD.as_bytes(), USERNAME.as_bytes(), NOW).expect("fixture clock");
        let (client_side, server_side) = tokio::io::duplex(8 << 20);
        let (read_half, write_half) = tokio::io::split(server_side);
        let server = ScriptedServer {
            dec: Decryptor::new(key),
            enc: Encryptor::new(key, USERNAME.as_bytes().to_vec()),
            read_half,
            write_half,
            seqs: HashMap::new(),
        };
        let conn =
            MieruMuxConnection::connect_over(client_side, &config(level), Arc::new(NetworkTimeProvider::fixed(NOW)))
                .await
                .expect("carrier");
        (conn, server)
    }

    /// A close segment for the session ends its stream with a clean EOF.
    #[tokio::test]
    async fn server_close_session_ends_the_stream_cleanly() {
        let (conn, mut server) = scripted_carrier().await;
        let (stream, session_id) = tokio::join!(conn.open_stream("close.example:443"), server.accept_connect());
        let mut stream = stream.expect("open");
        server.data(session_id, b"body").await;
        server.close_session(session_id).await;

        let mut got = Vec::new();
        let read = timeout(Duration::from_secs(1), stream.read_to_end(&mut got)).await;
        assert_eq!(read.expect("a closed session must reach EOF").expect("clean EOF"), 4);
        assert_eq!(got, b"body");
    }

    /// A closeConnRequest closes the whole carrier: every sub-session, not
    /// only the one named in the segment, ends with a clean EOF after its
    /// data, and the carrier stops admitting streams.
    #[tokio::test]
    async fn close_conn_request_ends_every_sub_session_cleanly() {
        let (conn, mut server) = scripted_carrier().await;
        let (first, first_id) = tokio::join!(conn.open_stream("one.example:443"), server.accept_connect());
        let (second, second_id) = tokio::join!(conn.open_stream("two.example:443"), server.accept_connect());
        let (mut first, mut second) = (first.expect("open first"), second.expect("open second"));
        server.data(first_id, b"first").await;
        server.data(second_id, b"second").await;
        server.close_segment(ProtocolType::CloseConnRequest, first_id).await;
        drop(server);

        for (stream, expected) in [(&mut first, b"first".as_slice()), (&mut second, b"second".as_slice())] {
            let mut got = Vec::new();
            let read = timeout(Duration::from_secs(1), stream.read_to_end(&mut got)).await;
            read.expect("a closed carrier must end every stream").expect("clean EOF");
            assert_eq!(got, expected);
        }
        assert!(conn.limit.is_closed(), "a closed carrier must stop admitting streams");
    }

    /// A cut carrier must not look like a complete transfer. This is stricter
    /// than upstream, whose sessions read `io.EOF` when the underlay stops.
    #[tokio::test]
    async fn carrier_loss_without_close_is_a_read_error() {
        let (conn, mut server) = scripted_carrier().await;
        let (stream, session_id) = tokio::join!(conn.open_stream("cut.example:443"), server.accept_connect());
        let mut stream = stream.expect("open");
        server.data(session_id, b"part").await;
        drop(server);

        let mut got = [0u8; 4];
        stream.read_exact(&mut got).await.expect("delivered data");
        assert_eq!(&got, b"part");
        let mut rest = Vec::new();
        let read = timeout(Duration::from_secs(1), stream.read_to_end(&mut rest)).await;
        let error = read.expect("a dead carrier must end the stream").expect_err("not a clean EOF");
        assert_eq!(error.kind(), std::io::ErrorKind::ConnectionReset);
        assert!(conn.limit.is_closed(), "a dead carrier must stop admitting streams");
    }

    /// A reader that pauses while the server keeps sending must still get every
    /// byte: a full mailbox delays delivery, it never drops the stream.
    #[tokio::test]
    async fn slow_reader_receives_every_byte() {
        let (conn, mut server) = scripted_carrier().await;
        let (stream, session_id) = tokio::join!(conn.open_stream("slow.example:443"), server.accept_connect());
        let mut stream = stream.expect("open");
        let chunk = vec![0x42; 1024];
        let sent = 3 * MAILBOX_DEPTH + BRIDGE_BUF / chunk.len();
        for _ in 0..sent {
            server.data(session_id, &chunk).await;
        }
        tokio::time::sleep(Duration::from_millis(300)).await;
        assert!(conn.table.lock().expect("table").contains_key(&session_id), "a paused reader keeps its stream");

        let mut got = vec![0u8; sent * chunk.len()];
        timeout(Duration::from_secs(5), stream.read_exact(&mut got))
            .await
            .expect("delivery resumes when the reader does")
            .expect("no byte may be lost");
        assert!(got.iter().all(|byte| *byte == 0x42));
    }

    /// The relay pool puts up to `CARRIER_STREAM_LIMIT` leases on one cached
    /// carrier, so that many concurrent CONNECTs must open without waiting.
    #[tokio::test]
    async fn pool_sized_burst_of_streams_opens_on_every_level() {
        for level in [MieruMux::Low, MieruMux::Middle, MieruMux::High] {
            let (conn, mut server) = scripted_carrier_at(level).await;
            let conn = Arc::new(conn);
            let opens = async {
                let tasks: Vec<_> = (0..crate::config::CARRIER_STREAM_LIMIT)
                    .map(|_| {
                        let conn = Arc::clone(&conn);
                        tokio::spawn(async move { conn.open_stream("burst.example:443").await })
                    })
                    .collect();
                let mut streams = Vec::new();
                for task in tasks {
                    streams.push(task.await.expect("open task"));
                }
                streams
            };
            let accepts = async {
                for _ in 0..crate::config::CARRIER_STREAM_LIMIT {
                    server.accept_connect().await;
                }
            };
            let (streams, ()) = timeout(Duration::from_secs(2), async { tokio::join!(opens, accepts) })
                .await
                .unwrap_or_else(|_| panic!("{level:?}: a pool-sized burst must open within 2 s"));
            assert!(streams.iter().all(Result::is_ok), "{level:?}: every stream must open");
        }
    }

    /// A server that drops the carrier without any authenticated segment is how
    /// upstream rejects bad credentials or a skewed clock.
    #[tokio::test]
    async fn carrier_closed_before_any_reply_reports_no_authenticated_response() {
        let (conn, server) = scripted_carrier().await;
        drop(server);
        let result = timeout(Duration::from_secs(2), conn.open_stream("rejected.example:443")).await;
        assert!(matches!(result, Ok(Err(MieruError::NoAuthenticatedResponse))), "got {result:?}");
    }

    /// # Cancel safety:
    /// NOT cancel-safe: the test owns both sides of the carrier and closes them on completion.
    #[tokio::test]
    async fn passive_refusal_keeps_socks_error_and_leaves_clock_uncalibrated() {
        let (conn, mut server) = scripted_carrier().await;
        let peer = async {
            let (protocol, session_id) = server.next_client_segment().await;
            assert_eq!(protocol, ProtocolType::OpenSessionRequest);
            assert_eq!(server.next_client_segment().await, (ProtocolType::DataClientToServer, session_id));
            server.data(session_id, &[5, 5, 0, 1, 0, 0, 0, 0, 0, 0]).await;
        };
        let (result, ()) = tokio::join!(conn.open_stream("refused.example:443"), peer);
        assert!(matches!(result, Err(MieruError::Socks5(_))));
        assert!(!conn.reply_clock.time.is_calibrated());
        conn.close().await.expect("carrier close");
    }

    /// Once the server has answered, a later failure is a real failure.
    #[tokio::test]
    async fn failure_after_an_authenticated_reply_keeps_its_own_error() {
        let (conn, mut server) = scripted_carrier().await;
        let (stream, session_id) = tokio::join!(conn.open_stream("one.example:443"), server.accept_connect());
        let _stream = stream.expect("open");
        server.data(session_id, b"x").await;
        drop(server);
        timeout(Duration::from_secs(1), async {
            while !conn.limit.is_closed() {
                tokio::task::yield_now().await;
            }
        })
        .await
        .expect("carrier loss");
        let result = conn.open_stream("two.example:443").await;
        assert!(
            matches!(result, Err(MieruError::Protocol(_))),
            "an authenticated carrier that later died is not an auth failure, got {result:?}"
        );
    }

    async fn assert_carrier_dropped(conn: &MieruMuxConnection, what: &str) {
        timeout(Duration::from_secs(1), async {
            while !conn.limit.is_closed() {
                tokio::task::yield_now().await;
            }
        })
        .await
        .unwrap_or_else(|_| panic!("{what} must drop the carrier"));
    }

    /// Upstream's client accepts only server-to-client types.
    #[tokio::test]
    async fn client_to_server_segment_type_from_the_server_is_rejected() {
        let (conn, mut server) = scripted_carrier().await;
        let (stream, session_id) = tokio::join!(conn.open_stream("type.example:443"), server.accept_connect());
        let _stream = stream.expect("open");
        server.data_as(ProtocolType::DataClientToServer, NOW, session_id, b"x").await;
        assert_carrier_dropped(&conn, "a client-to-server type").await;
    }

    /// Upstream rejects metadata more than one minute from its own clock.
    #[tokio::test]
    async fn metadata_timestamp_outside_one_minute_is_rejected() {
        let (conn, mut server) = scripted_carrier().await;
        let (stream, session_id) = tokio::join!(conn.open_stream("stale.example:443"), server.accept_connect());
        let _stream = stream.expect("open");
        server.data_as(ProtocolType::DataServerToClient, NOW + 61, session_id, b"fresh enough").await;
        server.data_as(ProtocolType::DataServerToClient, NOW + 180, session_id, b"too new").await;
        assert_carrier_dropped(&conn, "a segment three minutes ahead").await;
    }

    /// A server close is answered with closeSessionResponse, and dropping the
    /// stream later sends no closeSessionRequest for that session.
    #[tokio::test]
    async fn server_close_session_request_is_answered_and_not_repeated() {
        let (conn, mut server) = scripted_carrier().await;
        let (stream, session_id) = tokio::join!(conn.open_stream("close.example:443"), server.accept_connect());
        let stream = stream.expect("open");
        server.close_session(session_id).await;
        let answer = timeout(Duration::from_secs(1), server.next_client_segment()).await.expect("answer");
        assert_eq!(answer, (ProtocolType::CloseSessionResponse, session_id));

        drop(stream);
        let before_second_open = async {
            let mut seen = Vec::new();
            loop {
                let segment = server.next_client_segment().await;
                if segment.0 == ProtocolType::OpenSessionRequest {
                    break;
                }
                seen.push(segment);
            }
            server.accept_connect().await;
            seen
        };
        let (second, seen) = tokio::join!(conn.open_stream("next.example:443"), before_second_open);
        let _second = second.expect("second open");
        assert!(
            !seen.contains(&(ProtocolType::CloseSessionRequest, session_id)),
            "a session the server closed needs no closeSessionRequest, saw {seen:?}"
        );
    }

    /// A consumer whose gaps between reads exceed the stall limit loses its
    /// stream, and other streams resume.
    #[tokio::test]
    async fn consumer_with_gaps_over_the_stall_limit_is_closed() {
        let key = cipher::derive_key(PASSWORD.as_bytes(), USERNAME.as_bytes(), NOW).expect("fixture clock");
        let (reader_side, mut writer_side) = tokio::io::duplex(8 << 20);
        let table: DemuxTable = Arc::new(StdMutex::new(HashMap::new()));
        let (slow_tx, mut slow_rx) = mpsc::channel(MAILBOX_DEPTH);
        let (fast_tx, mut fast_rx) = mpsc::channel(MAILBOX_DEPTH);
        let (closer, _closed) = mpsc::channel(8);
        let (slow_id, fast_id) = (11, 22);
        {
            let mut guard = table.lock().expect("demux table");
            guard.insert(slow_id, Mailbox { tx: slow_tx, progress: Arc::default(), closed_by_server: Arc::default() });
            guard.insert(fast_id, Mailbox { tx: fast_tx, progress: Arc::default(), closed_by_server: Arc::default() });
        }
        let reader = tokio::spawn(run_reader(
            Decryptor::new(key),
            Box::new(reader_side),
            Arc::clone(&table),
            Arc::new(NetworkTimeProvider::fixed(NOW)),
            Arc::new(Semaphore::new(1)),
            ReaderLink { timeout: Duration::from_millis(250), closer },
        ));
        // One segment per 400 ms: every gap is longer than the 250 ms limit.
        let progress = Arc::clone(&table.lock().expect("demux table").get(&slow_id).expect("slow route").progress);
        let trickle = tokio::spawn(async move {
            while slow_rx.recv().await.is_some() {
                progress.touch();
                tokio::time::sleep(Duration::from_millis(400)).await;
            }
        });
        let mut enc = Encryptor::new(key, USERNAME.as_bytes().to_vec());
        let mut seqs = HashMap::new();
        for _ in 0..MAILBOX_DEPTH + 30 {
            server_send(&mut enc, &mut writer_side, &mut seqs, slow_id, b"slow").await.expect("slow segment");
        }
        server_send(&mut enc, &mut writer_side, &mut seqs, fast_id, b"fast").await.expect("fast segment");

        let fast = timeout(Duration::from_secs(1), fast_rx.recv())
            .await
            .expect("other streams resume once the stalled consumer is closed")
            .expect("fast mailbox remains open");
        assert_eq!(fast.bytes, b"fast");
        assert!(!table.lock().expect("demux table").contains_key(&slow_id));

        drop(writer_side);
        reader.await.expect("reader task");
        trickle.abort();
    }

    #[tokio::test]
    async fn invalid_target_is_a_local_error_not_an_auth_failure() {
        let (conn, server) = scripted_carrier().await;
        drop(server);
        let long = format!("{}:443", "a".repeat(300));
        for target in ["no-port.example", "::1:443", long.as_str()] {
            let result = conn.open_stream(target).await;
            assert!(
                matches!(result, Err(MieruError::Socks5(_) | MieruError::Protocol(_)))
                    && !matches!(result, Err(MieruError::NoAuthenticatedResponse)),
                "{target}: got {result:?}"
            );
        }
    }

    /// A consumer that keeps reading slower than the server sends, so its
    /// mailbox stays non-empty for longer than the stall limit, loses nothing.
    #[tokio::test]
    async fn steadily_reading_consumer_keeps_its_stream_under_back_pressure() {
        let key = cipher::derive_key(PASSWORD.as_bytes(), USERNAME.as_bytes(), NOW).expect("fixture clock");
        let (reader_side, mut writer_side) = tokio::io::duplex(8 << 20);
        let table: DemuxTable = Arc::new(StdMutex::new(HashMap::new()));
        let (tx, mut rx) = mpsc::channel(MAILBOX_DEPTH);
        let progress = Arc::new(Progress::default());
        let (closer, _closed) = mpsc::channel(8);
        let id = 7;
        table
            .lock()
            .expect("demux table")
            .insert(id, Mailbox { tx, progress: Arc::clone(&progress), closed_by_server: Arc::default() });
        let reader = tokio::spawn(run_reader(
            Decryptor::new(key),
            Box::new(reader_side),
            Arc::clone(&table),
            Arc::new(NetworkTimeProvider::fixed(NOW)),
            Arc::new(Semaphore::new(1)),
            ReaderLink { timeout: Duration::from_millis(100), closer },
        ));
        let total = MAILBOX_DEPTH + 300;
        let consumer = tokio::spawn(async move {
            let mut got = 0;
            while got < total {
                rx.recv().await.expect("no segment may be dropped");
                progress.touch();
                got += 1;
                tokio::time::sleep(Duration::from_millis(5)).await;
            }
            got
        });
        let mut enc = Encryptor::new(key, USERNAME.as_bytes().to_vec());
        let mut seqs = HashMap::new();
        for _ in 0..total {
            server_send(&mut enc, &mut writer_side, &mut seqs, id, b"data").await.expect("segment");
        }
        let got = timeout(Duration::from_secs(10), consumer).await.expect("consumer finishes").expect("consumer task");
        assert_eq!(got, total, "every segment must arrive although the mailbox stayed full for over 1 s");
        drop(writer_side);
        reader.await.expect("reader task");
    }
}

#[cfg(test)]
mod advanced_tests;
