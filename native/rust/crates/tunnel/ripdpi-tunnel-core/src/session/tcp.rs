use ripdpi_packets::TlsRecordCursor;
use std::future::Future;
use std::io;
use std::net::SocketAddr;
use std::sync::Arc;
use std::sync::atomic::{AtomicBool, AtomicUsize, Ordering};
use std::time::{Duration, Instant};
use tokio::io::{AsyncRead, AsyncReadExt, AsyncWrite, AsyncWriteExt};
use tokio::net::{TcpSocket, UnixStream};
use tokio_util::sync::CancellationToken;
use tracing::debug;

use super::ProxyUpstream;
use super::protect::protect_socket_if_available;
use super::socks5::{Auth, TargetAddr};
use crate::stats::{Stats, TcpConnectObservation};

#[cfg(test)]
const DEFAULT_CONNECT_TIMEOUT: Duration = Duration::from_secs(10);
#[cfg(test)]
const DEFAULT_READ_WRITE_TIMEOUT: Duration = Duration::from_secs(300);
const RELAY_DRAIN_GRACE: Duration = Duration::from_secs(1);
const RELAY_STALL_TIMEOUT: Duration = Duration::from_secs(30);

/// High-level TCP session: connect to SOCKS5 proxy, perform handshake,
/// issue CONNECT to the target, then bidirectionally relay bytes until
/// one side closes or `cancel` is signalled.
pub struct TcpSession {
    proxy_addr: ProxyUpstream,
    auth: Auth,
    target: TargetAddr,
    /// CLI UDS fallback path for `VpnService.protect()` when no JNI protect
    /// callback is registered. `None` on the Android callback path and in tests
    /// (where the proxy is loopback and protect is a no-op). See
    /// [`Self::run`] and `.claude/rules/vpnservice-protect-invariant.md`.
    protect_path: Option<String>,
    /// Stats handle for emitting `TcpConnectObservation`s. Optional so unit
    /// tests that exercise the splice / handshake paths can construct a
    /// session without standing up a full `Stats` plumb-through.
    stats: Option<Arc<Stats>>,
    connect_timeout: Duration,
    read_write_timeout: Duration,
    stall_timeout: Duration,
}

impl TcpSession {
    #[cfg(test)]
    pub fn new(proxy_addr: ProxyUpstream, auth: Auth, target: TargetAddr) -> Self {
        Self {
            proxy_addr,
            auth,
            target,
            protect_path: None,
            stats: None,
            connect_timeout: DEFAULT_CONNECT_TIMEOUT,
            read_write_timeout: DEFAULT_READ_WRITE_TIMEOUT,
            stall_timeout: RELAY_STALL_TIMEOUT,
        }
    }

    #[cfg(test)]
    fn with_timeouts(mut self, connect_timeout: Duration, read_write_timeout: Duration) -> Self {
        self.connect_timeout = connect_timeout;
        self.read_write_timeout = read_write_timeout;
        self
    }

    /// Construct a session that will emit `TcpConnectObservation`s into
    /// `stats` on every SOCKS5-connect attempt (success and failure).
    ///
    /// `protect_path` is threaded to the outbound proxy socket so the
    /// production data-plane path protects it before `connect` — see
    /// [`Self::run`].
    pub fn with_stats(
        proxy_addr: ProxyUpstream,
        auth: Auth,
        target: TargetAddr,
        protect_path: Option<String>,
        connect_timeout: Duration,
        read_write_timeout: Duration,
        stats: Arc<Stats>,
    ) -> Self {
        Self {
            proxy_addr,
            auth,
            target,
            protect_path,
            stats: Some(stats),
            connect_timeout,
            read_write_timeout,
            stall_timeout: RELAY_STALL_TIMEOUT,
        }
    }

    /// Run the session to completion.
    ///
    /// - Connects to the SOCKS5 proxy at `proxy_addr`.
    /// - Performs SOCKS5 handshake (method negotiation + optional auth).
    /// - Issues a SOCKS5 CONNECT request to `target`.
    /// - Bidirectionally splices `local` ↔ proxy until EOF on both sides or
    ///   until `cancel` is signalled (in which case the function returns `Ok(())`).
    ///
    /// # Socket protection
    ///
    /// The outbound proxy socket is created, protected via
    /// [`protect_socket_if_available`], and only *then* connected — honoring the
    /// `VpnService.protect()` invariant. The tunnel→proxy hop is loopback by
    /// default (a no-op for protect), but a non-loopback proxy address is a
    /// supported configuration whose socket would otherwise be routed back into
    /// the TUN the VPN owns, producing a packet loop. This mirrors
    /// [`super::udp::UdpSession::connect_with_memory_budget`]. See
    /// `.claude/rules/vpnservice-protect-invariant.md`.
    ///
    /// # Cancel safety:
    /// cancel-safe: at the `cancel`-token boundary it exposes (see
    /// [`Self::run_with_proxy`]); it forwards to `run_with_connector`. Dropping
    /// the returned future outright can still interrupt a non-cancellable
    /// buffer drain, so production callers signal `cancel` and join the task.
    pub async fn run<L>(&self, local: &mut L, cancel: CancellationToken) -> io::Result<()>
    where
        L: AsyncRead + AsyncWrite + Unpin,
    {
        let protect_path = self.protect_path.clone();
        match &self.proxy_addr {
            ProxyUpstream::Tcp(addr) => {
                let addr = *addr;
                self.run_with_connector(local, cancel, move || async move {
                    let socket = match addr {
                        SocketAddr::V4(_) => TcpSocket::new_v4()?,
                        SocketAddr::V6(_) => TcpSocket::new_v6()?,
                    };
                    protect_socket_if_available(&socket, addr.ip(), protect_path.as_deref())?;
                    socket.connect(addr).await
                })
                .await
            }
            ProxyUpstream::Unix(path) => self.run_with_connector(local, cancel, || UnixStream::connect(path)).await,
        }
    }

    /// # Cancel safety:
    /// cancel-safe: at the `cancel`-token boundary. Connecting to the proxy and
    /// the SOCKS5 handshake/CONNECT run *before* the `cancel`-aware splice in
    /// [`Self::run_with_proxy`]; abandoning the future by drop during connect or
    /// handshake leaves only a half-open proxy socket that the drop closes — no
    /// local-visible state. Signalling `cancel` after CONNECT is the intended
    /// teardown path.
    async fn run_with_connector<L, C, F, P>(
        &self,
        local: &mut L,
        cancel: CancellationToken,
        connect: C,
    ) -> io::Result<()>
    where
        L: AsyncRead + AsyncWrite + Unpin,
        C: FnOnce() -> F,
        F: Future<Output = io::Result<P>>,
        P: AsyncRead + AsyncWrite + Unpin,
    {
        debug!("tcp session connecting to proxy");
        let connect_result = tokio::select! {
            result = tokio::time::timeout(self.connect_timeout, connect()) => result,
            _ = cancel.cancelled() => return Ok(()),
        };
        let mut proxy = connect_result.map_err(|_| timed_out("TCP proxy connect"))??;
        debug!("tcp session connected to proxy");
        self.run_with_proxy(local, cancel, &mut proxy).await
    }

    /// # Cancel safety:
    /// cancel-safe: at the `cancel` boundary. The SOCKS5 handshake + CONNECT run
    /// to completion before the relay loop, so a torn handshake cannot leak into
    /// the splice. During relay, [`splice_with_idle_timeout`] owns cancellation:
    /// it stops each direction only at a cancel-safe `read` boundary, drains any
    /// bytes already read before observing cancellation, and then half-closes the
    /// corresponding writer. The caller must signal `cancel` and await this
    /// future; dropping it outright can still interrupt that protected drain.
    async fn run_with_proxy<L, P>(&self, local: &mut L, cancel: CancellationToken, proxy: &mut P) -> io::Result<()>
    where
        L: AsyncRead + AsyncWrite + Unpin,
        P: AsyncRead + AsyncWrite + Unpin,
    {
        let setup = async {
            super::socks5::handshake(proxy, &self.auth).await?;
            debug!("tcp session SOCKS5 handshake complete");
            let started = Instant::now();
            match super::socks5::connect(proxy, &self.target).await {
                Ok(()) => {
                    if let Some(stats) = self.stats.as_deref() {
                        stats.callbacks.emit_tcp_connect(TcpConnectObservation {
                            rtt_ms: started.elapsed().as_millis() as u64,
                            succeeded: true,
                        });
                    }
                }
                Err(err) => {
                    if let Some(stats) = self.stats.as_deref() {
                        stats.callbacks.emit_tcp_connect(TcpConnectObservation {
                            rtt_ms: started.elapsed().as_millis() as u64,
                            succeeded: false,
                        });
                    }
                    return Err(err);
                }
            }
            Ok::<(), io::Error>(())
        };
        tokio::select! {
            result = tokio::time::timeout(self.connect_timeout, setup) => {
                result.map_err(|_| timed_out("SOCKS5 connect"))??;
            }
            _ = cancel.cancelled() => return Ok(()),
        }
        debug!("tcp session SOCKS5 CONNECT complete");
        let result = splice_with_idle_timeout(
            local,
            proxy,
            self.read_write_timeout,
            self.stall_timeout,
            cancel,
            self.stats.as_deref(),
        )
        .await;
        match &result {
            Ok((forward, backward)) => {
                debug!(forward_bytes = *forward, backward_bytes = *backward, "tcp session relay completed");
            }
            Err(err) => {
                debug!(io_error_kind = ?err.kind(), os_error_code = err.raw_os_error(), "tcp session relay failed");
            }
        }
        result.map(|_| ())
    }
}

#[derive(Clone, Copy)]
enum RelayStop {
    Cancelled,
    Idle,
    Stalled,
}

#[derive(Clone, Copy, PartialEq, Eq)]
enum CopyDirection {
    Uplink,
    Downlink,
}

#[derive(Default)]
struct RelayLiveness {
    uplink_writes_in_flight: AtomicUsize,
    downlink_writes_in_flight: AtomicUsize,
    download_in_flight: AtomicBool,
}

impl RelayLiveness {
    fn data_pending(&self) -> bool {
        self.uplink_writes_in_flight.load(Ordering::Relaxed) > 0
            || (self.download_in_flight.load(Ordering::Relaxed)
                && self.downlink_writes_in_flight.load(Ordering::Relaxed) == 0)
    }

    fn note_download(&self, expects_more: bool) {
        self.download_in_flight.store(expects_more, Ordering::Relaxed);
    }

    fn writes_in_flight(&self, direction: CopyDirection) -> &AtomicUsize {
        match direction {
            CopyDirection::Uplink => &self.uplink_writes_in_flight,
            CopyDirection::Downlink => &self.downlink_writes_in_flight,
        }
    }
}

/// # Cancel safety
///
/// Conditionally cancel-safe: the function owns the pinned transfer while it
/// races the cancel/idle supervisor. A supervisor win does not drop the losing
/// transfer; it cancels both directions at their next safe read boundary and
/// awaits their buffered writes and half-closes. A writer that remains blocked
/// past [`RELAY_DRAIN_GRACE`] is dropped together with the transport; callers do
/// not reuse either stream. The returned future itself must not be dropped while
/// that drain is in progress.
async fn splice_with_idle_timeout<L, P>(
    local: &mut L,
    proxy: &mut P,
    idle_timeout: Duration,
    stall_timeout: Duration,
    cancel: CancellationToken,
    stats: Option<&Stats>,
) -> io::Result<(u64, u64)>
where
    L: AsyncRead + AsyncWrite + Unpin,
    P: AsyncRead + AsyncWrite + Unpin,
{
    let liveness = Arc::new(RelayLiveness::default());
    let (mut local_read, mut local_write) = tokio::io::split(local);
    let (mut proxy_read, mut proxy_write) = tokio::io::split(proxy);
    let (activity, activity_rx) = tokio::sync::watch::channel(0u64);
    let transfer_cancel = cancel.child_token();
    let error_cancel = transfer_cancel.clone();
    let forward_cancel = transfer_cancel.clone();
    let backward_cancel = transfer_cancel.clone();
    let forward_activity = activity.clone();
    let forward_liveness = Arc::clone(&liveness);
    let backward_liveness = Arc::clone(&liveness);
    let transfer = async move {
        let forward = copy_with_activity(
            &mut local_read,
            &mut proxy_write,
            (forward_activity, forward_liveness, CopyDirection::Uplink),
            forward_cancel,
            None,
        );
        let backward = copy_with_activity(
            &mut proxy_read,
            &mut local_write,
            (activity, backward_liveness, CopyDirection::Downlink),
            backward_cancel,
            stats,
        );
        tokio::pin!(forward);
        tokio::pin!(backward);

        tokio::select! {
            biased;
            result = &mut forward => match result {
                Ok(forward_bytes) => backward.await.map(|backward_bytes| (forward_bytes, backward_bytes)),
                Err(err) => {
                    error_cancel.cancel();
                    let _ = tokio::time::timeout(RELAY_DRAIN_GRACE, &mut backward).await;
                    Err(err)
                }
            },
            result = &mut backward => match result {
                Ok(backward_bytes) => forward.await.map(|forward_bytes| (forward_bytes, backward_bytes)),
                Err(err) => {
                    error_cancel.cancel();
                    let _ = tokio::time::timeout(RELAY_DRAIN_GRACE, &mut forward).await;
                    Err(err)
                }
            },
        }
    };
    tokio::pin!(transfer);
    let stop = tokio::select! {
        biased;
        result = &mut transfer => return result,
        stop = wait_for_relay_stop(cancel, activity_rx, &liveness, idle_timeout, stall_timeout) => stop,
    };

    transfer_cancel.cancel();
    let drained = tokio::time::timeout(RELAY_DRAIN_GRACE, &mut transfer).await;
    match stop {
        RelayStop::Cancelled => match drained {
            Ok(Ok(counts)) => Ok(counts),
            Ok(Err(_)) | Err(_) => Ok((0, 0)),
        },
        RelayStop::Idle => match drained {
            Ok(Err(err)) => Err(err),
            Ok(Ok(_)) | Err(_) => Err(timed_out("TCP relay idle")),
        },
        RelayStop::Stalled => match drained {
            Ok(Err(err)) => Err(err),
            Ok(Ok(_)) | Err(_) => Err(timed_out("TCP relay stalled with data pending")),
        },
    }
}

/// # Cancel safety
///
/// Cancel-safe: `CancellationToken::cancelled`, `watch::Receiver::changed`, and
/// the timer are individually cancel-safe. The only mutable state is the local
/// watch cursor and quiet-time total, which may be discarded together with this
/// supervisor.
async fn wait_for_relay_stop(
    cancel: CancellationToken,
    mut activity_rx: tokio::sync::watch::Receiver<u64>,
    liveness: &RelayLiveness,
    idle_timeout: Duration,
    stall_timeout: Duration,
) -> RelayStop {
    let tick = stall_timeout.min(idle_timeout);
    let mut quiet = Duration::ZERO;
    loop {
        tokio::select! {
            biased;
            () = cancel.cancelled() => return RelayStop::Cancelled,
            changed = tokio::time::timeout(tick, activity_rx.changed()) => match changed {
                Ok(Ok(())) => quiet = Duration::ZERO,
                Ok(Err(_)) => return RelayStop::Idle,
                Err(_) => {
                    quiet = quiet.saturating_add(tick);
                    if quiet >= idle_timeout {
                        return RelayStop::Idle;
                    }
                    if quiet >= stall_timeout && liveness.data_pending() {
                        return RelayStop::Stalled;
                    }
                }
            },
        }
    }
}

/// # Cancel safety
///
/// Conditionally cancel-safe: cancellation is observed only while awaiting the
/// individually cancel-safe `read`. Once bytes have been read, every partial
/// `write` is driven to completion before cancellation is checked again, then
/// the writer is half-closed. The owning transfer must not be dropped during
/// that non-cancellable drain. Its caller enforces a hard deadline and then
/// discards both transports rather than reusing torn protocol state.
async fn copy_with_activity<R, W>(
    reader: &mut R,
    writer: &mut W,
    (activity, liveness, direction): (tokio::sync::watch::Sender<u64>, Arc<RelayLiveness>, CopyDirection),
    cancel: CancellationToken,
    return_stats: Option<&Stats>,
) -> io::Result<u64>
where
    R: AsyncRead + Unpin,
    W: AsyncWrite + Unpin,
{
    let mut copied = 0u64;
    let mut buffer = [0u8; 16 * 1024];
    let mut download = TlsRecordCursor::default();
    loop {
        let read = tokio::select! {
            biased;
            () = cancel.cancelled() => {
                writer.shutdown().await?;
                return Ok(copied);
            }
            result = reader.read(&mut buffer) => result?,
        };
        if read == 0 {
            writer.shutdown().await?;
            return Ok(copied);
        }
        activity.send_modify(|sequence| *sequence = sequence.wrapping_add(1));
        if direction == CopyDirection::Downlink {
            download.observe(&buffer[..read]);
            liveness.note_download(download.expects_more());
        }
        let mut written = 0;
        let writes = liveness.writes_in_flight(direction);
        while written < read {
            writes.fetch_add(1, Ordering::Relaxed);
            let result = writer.write(&buffer[written..read]).await;
            writes.fetch_sub(1, Ordering::Relaxed);
            let count = result?;
            if count == 0 {
                return Err(io::Error::new(io::ErrorKind::WriteZero, "TCP relay write returned zero"));
            }
            written += count;
            activity.send_modify(|sequence| *sequence = sequence.wrapping_add(1));
        }
        if let Some(stats) = return_stats {
            stats.tun.record_socks_payload_return();
        }
        copied = copied.saturating_add(read as u64);
    }
}

fn timed_out(operation: &'static str) -> io::Error {
    io::Error::new(io::ErrorKind::TimedOut, format!("{operation} timed out"))
}

#[cfg(test)]
/// Bidirectionally splice bytes between `local` and `proxy` until both sides close.
///
/// Returns `(forward_bytes, backward_bytes)`:
/// - `forward_bytes`:  bytes copied local → proxy
/// - `backward_bytes`: bytes copied proxy → local
///
/// When one read side returns EOF, the opposite write side is shut down (half-close),
/// matching RFC 1928 §6 session semantics.  The function returns only when both
/// directions have finished.
///
/// # Cancel safety
///
/// NOT cancel-safe. Each direction is a `tokio::io::copy` that buffers up to one
/// read chunk internally; if this future is dropped mid-copy (e.g. the
/// `select!` in [`TcpSession::run_with_proxy`] takes its `cancel` arm), bytes
/// already read into that buffer but not yet written are lost, and the EOF
/// half-close `shutdown` is skipped. Callers that must not lose in-flight bytes
/// MUST drive `splice` to completion rather than dropping it; the only in-tree
/// caller only drops it at session GC/teardown, where the loss is acceptable
/// (see [`TcpSession::run_with_proxy`]).
pub async fn splice<L, P>(local: &mut L, proxy: &mut P) -> io::Result<(u64, u64)>
where
    L: AsyncRead + AsyncWrite + Unpin,
    P: AsyncRead + AsyncWrite + Unpin,
{
    let (mut local_read, mut local_write) = tokio::io::split(local);
    let (mut proxy_read, mut proxy_write) = tokio::io::split(proxy);

    let forward = async {
        let copied = tokio::io::copy(&mut local_read, &mut proxy_write).await?;
        proxy_write.shutdown().await?;
        Ok::<u64, io::Error>(copied)
    };

    let backward = async {
        let copied = tokio::io::copy(&mut proxy_read, &mut local_write).await?;
        local_write.shutdown().await?;
        Ok::<u64, io::Error>(copied)
    };

    tokio::try_join!(forward, backward)
}

#[cfg(test)]
mod tests {
    use super::*;
    use crate::session::socks5;
    use std::net::{IpAddr, Ipv4Addr};
    use std::sync::OnceLock;
    use std::time::Duration;
    use tokio::io::{AsyncReadExt, AsyncWriteExt, duplex};
    use tokio::net::TcpStream;
    use tokio::time::{sleep, timeout};
    use tracing_subscriber::EnvFilter;

    use local_network_fixture::{FixtureConfig, FixtureStack};

    static TRACING_INIT: OnceLock<()> = OnceLock::new();

    fn init_test_tracing() {
        TRACING_INIT.get_or_init(|| {
            let _ = tracing_subscriber::fmt()
                .with_env_filter(EnvFilter::new("ripdpi_tunnel_core=debug"))
                .with_test_writer()
                .with_ansi(false)
                .try_init();
        });
    }

    async fn read_socks5_addr<S>(stream: &mut S, atyp: u8) -> io::Result<()>
    where
        S: AsyncRead + Unpin,
    {
        match atyp {
            0x01 => {
                let mut addr = [0u8; 6];
                stream.read_exact(&mut addr).await?;
            }
            0x03 => {
                let mut len = [0u8; 1];
                stream.read_exact(&mut len).await?;
                let mut addr = vec![0u8; usize::from(len[0]) + 2];
                stream.read_exact(&mut addr).await?;
            }
            0x04 => {
                let mut addr = [0u8; 18];
                stream.read_exact(&mut addr).await?;
            }
            value => panic!("unexpected SOCKS5 atyp {value:#x}"),
        }
        Ok(())
    }

    async fn serve_socks5_echo<S>(stream: &mut S) -> io::Result<()>
    where
        S: AsyncRead + AsyncWrite + Unpin,
    {
        let mut greeting = [0u8; 3];
        stream.read_exact(&mut greeting).await?;
        assert_eq!(greeting, [0x05, 0x01, 0x00], "unexpected SOCKS5 greeting");
        stream.write_all(&[0x05, 0x00]).await?;

        let mut header = [0u8; 4];
        stream.read_exact(&mut header).await?;
        assert_eq!(&header[..3], &[0x05, 0x01, 0x00], "unexpected CONNECT header");
        read_socks5_addr(stream, header[3]).await?;
        stream.write_all(&[0x05, 0x00, 0x00, 0x01, 127, 0, 0, 1, 0, 0]).await?;

        let mut buf = [0u8; 1024];
        loop {
            let n = stream.read(&mut buf).await?;
            if n == 0 {
                break;
            }
            stream.write_all(&buf[..n]).await?;
        }
        stream.shutdown().await?;
        Ok(())
    }

    // ─────────────────────────────────────────────────────────────
    // Helpers
    // ─────────────────────────────────────────────────────────────

    /// Write `data` into a DuplexStream and shut down its write half.
    /// The peer's read half will see `data` followed by EOF.
    async fn feed_and_close(stream: &mut tokio::io::DuplexStream, data: &[u8]) {
        stream.write_all(data).await.unwrap();
        stream.shutdown().await.unwrap();
    }

    // ─────────────────────────────────────────────────────────────
    // Forward splice: local → proxy
    // ─────────────────────────────────────────────────────────────

    /// 1 MiB of data written into the local side must arrive at the proxy side
    /// intact, and `splice` must report the correct forward byte count.
    #[tokio::test]
    async fn splice_forward_1mb() {
        const SIZE: usize = 1_048_576;
        let payload: Vec<u8> = (0..SIZE as u32).map(|i| i as u8).collect();

        // Buffers large enough that a 1 MiB write never blocks in a single-
        // threaded test runtime.
        let (mut local, mut test_local) = duplex(SIZE + 1);
        let (mut proxy, mut test_proxy) = duplex(SIZE + 1);

        // Forward source: 1 MiB into local's read buffer, then EOF.
        feed_and_close(&mut test_local, &payload).await;
        // Backward source: no data, just EOF on proxy's read side.
        test_proxy.shutdown().await.unwrap();

        let (fwd, bwd) = splice(&mut local, &mut proxy).await.unwrap();

        // Ensure write sides are closed so read_to_end() below terminates.
        local.shutdown().await.ok();
        proxy.shutdown().await.ok();

        let mut received = vec![];
        test_proxy.read_to_end(&mut received).await.unwrap();

        assert_eq!(fwd, SIZE as u64, "forward byte count must equal 1 MiB");
        assert_eq!(bwd, 0, "no backward bytes expected");
        assert_eq!(received, payload, "forward data must arrive at proxy intact");
    }

    // ─────────────────────────────────────────────────────────────
    // Backward splice: proxy → local
    // ─────────────────────────────────────────────────────────────

    /// 1 MiB of data written into the proxy side must arrive at the local side
    /// intact, and `splice` must report the correct backward byte count.
    #[tokio::test]
    async fn splice_backward_1mb() {
        const SIZE: usize = 1_048_576;
        let payload: Vec<u8> = (0..SIZE as u32).map(|i| i.wrapping_mul(3) as u8).collect();

        let (mut local, mut test_local) = duplex(SIZE + 1);
        let (mut proxy, mut test_proxy) = duplex(SIZE + 1);

        // Forward source: no data.
        test_local.shutdown().await.unwrap();
        // Backward source: 1 MiB into proxy's read buffer, then EOF.
        feed_and_close(&mut test_proxy, &payload).await;

        let (fwd, bwd) = splice(&mut local, &mut proxy).await.unwrap();

        local.shutdown().await.ok();
        proxy.shutdown().await.ok();

        let mut received = vec![];
        test_local.read_to_end(&mut received).await.unwrap();

        assert_eq!(fwd, 0, "no forward bytes expected");
        assert_eq!(bwd, SIZE as u64, "backward byte count must equal 1 MiB");
        assert_eq!(received, payload, "backward data must arrive at local intact");
    }

    // ─────────────────────────────────────────────────────────────
    // EOF propagation
    // ─────────────────────────────────────────────────────────────

    /// When the proxy closes its write side (EOF), all in-flight data must be
    /// delivered to the local side before `splice` returns.
    #[tokio::test]
    async fn eof_from_proxy_propagates() {
        let data = b"proxy-initiated-close-payload";

        let (mut local, mut test_local) = duplex(1024);
        let (mut proxy, mut test_proxy) = duplex(1024);

        // Backward source: small payload then EOF from proxy.
        feed_and_close(&mut test_proxy, data).await;
        // Forward source: no data.
        test_local.shutdown().await.unwrap();

        let (_fwd, bwd) = splice(&mut local, &mut proxy).await.unwrap();

        local.shutdown().await.ok();
        proxy.shutdown().await.ok();

        let mut received = vec![];
        test_local.read_to_end(&mut received).await.unwrap();

        assert_eq!(bwd, data.len() as u64, "all backward bytes must be counted on proxy EOF");
        assert_eq!(received, data, "proxy EOF must not drop in-flight data before delivering to local");
    }

    /// When the local side closes its write side (EOF), all in-flight data must
    /// be delivered to the proxy before `splice` returns.
    #[tokio::test]
    async fn eof_from_local_propagates() {
        let data = b"local-initiated-close-payload";

        let (mut local, mut test_local) = duplex(1024);
        let (mut proxy, mut test_proxy) = duplex(1024);

        // Forward source: small payload then EOF from local.
        feed_and_close(&mut test_local, data).await;
        // Backward source: no data.
        test_proxy.shutdown().await.unwrap();

        let (fwd, _bwd) = splice(&mut local, &mut proxy).await.unwrap();

        local.shutdown().await.ok();
        proxy.shutdown().await.ok();

        let mut received = vec![];
        test_proxy.read_to_end(&mut received).await.unwrap();

        assert_eq!(fwd, data.len() as u64, "all forward bytes must be counted on local EOF");
        assert_eq!(received, data, "local EOF must not drop in-flight data before delivering to proxy");
    }

    #[test]
    fn turmoil_tcp_session_reconnects_after_partition_repair() -> turmoil::Result {
        let mut sim = turmoil::Builder::new().build();

        sim.host("proxy", || async move {
            let listener = turmoil::net::TcpListener::bind((IpAddr::V4(Ipv4Addr::UNSPECIFIED), 1080)).await?;
            for _ in 0..2 {
                let (mut stream, _) = listener.accept().await?;
                serve_socks5_echo(&mut stream).await?;
            }
            Ok(())
        });

        sim.client("client", async move {
            let proxy_addr = SocketAddr::new(turmoil::lookup("proxy"), 1080);
            let session = TcpSession::new(
                ProxyUpstream::Tcp(proxy_addr),
                Auth::NoAuth,
                TargetAddr::Domain("fixture.test".to_string(), 443),
            );

            turmoil::partition("client", "proxy");
            let (mut failed_local, _failed_peer) = tokio::io::duplex(128);
            let err = session
                .run_with_connector(&mut failed_local, CancellationToken::new(), || {
                    turmoil::net::TcpStream::connect(proxy_addr)
                })
                .await
                .expect_err("partitioned connect must fail");
            assert_eq!(err.kind(), io::ErrorKind::ConnectionRefused);

            turmoil::repair("client", "proxy");

            let (mut local, mut peer) = tokio::io::duplex(1024);
            let payload = b"repaired-path";
            peer.write_all(payload).await.unwrap();
            peer.shutdown().await.unwrap();

            session
                .run_with_connector(&mut local, CancellationToken::new(), || {
                    turmoil::net::TcpStream::connect(proxy_addr)
                })
                .await
                .expect("session should reconnect after partition repair");

            let mut echoed = Vec::new();
            peer.read_to_end(&mut echoed).await.unwrap();
            assert_eq!(echoed, payload);
            Ok(())
        });

        sim.run()
    }

    #[tokio::test]
    async fn fixture_backed_tcp_session_keeps_local_side_open_while_idle() {
        init_test_tracing();
        let fixture = FixtureStack::start(FixtureConfig {
            tcp_echo_port: 0,
            udp_echo_port: 0,
            tls_echo_port: 0,
            dns_udp_port: 0,
            dns_http_port: 0,
            dns_dot_port: 0,
            dns_dnscrypt_port: 0,
            dns_doq_port: 0,
            dns_odoh_proxy_port: 0,
            dns_odoh_target_port: 0,
            socks5_port: 0,
            control_port: 0,
            ..FixtureConfig::default()
        })
        .expect("start fixture");
        let manifest = fixture.manifest();
        let proxy_addr = SocketAddr::new(IpAddr::V4(Ipv4Addr::LOCALHOST), manifest.socks5_port);
        let target =
            SocketAddr::new(manifest.fixture_ipv4.parse::<IpAddr>().expect("fixture ipv4"), manifest.tcp_echo_port);
        let session = TcpSession::new(ProxyUpstream::Tcp(proxy_addr), Auth::NoAuth, TargetAddr::Ip(target));
        let cancel = CancellationToken::new();

        let (mut local, mut peer) = tokio::io::duplex(1024);
        let cancel_clone = cancel.clone();
        let join = tokio::spawn(async move { session.run(&mut local, cancel_clone).await });

        sleep(Duration::from_millis(200)).await;

        let mut byte = [0u8; 1];
        let pending_read = timeout(Duration::from_millis(200), peer.read(&mut byte)).await;
        assert!(
            pending_read.is_err(),
            "fixture-backed session should stay open while upstream is idle, got {pending_read:?}"
        );

        cancel.cancel();
        join.await.expect("join tcp session").expect("cancel fixture-backed tcp session");
    }

    #[tokio::test]
    async fn fixture_backed_tcp_session_round_trips_payload() {
        init_test_tracing();
        let fixture = FixtureStack::start(FixtureConfig {
            tcp_echo_port: 0,
            udp_echo_port: 0,
            tls_echo_port: 0,
            dns_udp_port: 0,
            dns_http_port: 0,
            dns_dot_port: 0,
            dns_dnscrypt_port: 0,
            dns_doq_port: 0,
            dns_odoh_proxy_port: 0,
            dns_odoh_target_port: 0,
            socks5_port: 0,
            control_port: 0,
            ..FixtureConfig::default()
        })
        .expect("start fixture");
        let manifest = fixture.manifest();
        let proxy_addr = SocketAddr::new(IpAddr::V4(Ipv4Addr::LOCALHOST), manifest.socks5_port);
        let target =
            SocketAddr::new(manifest.fixture_ipv4.parse::<IpAddr>().expect("fixture ipv4"), manifest.tcp_echo_port);
        let session = TcpSession::new(ProxyUpstream::Tcp(proxy_addr), Auth::NoAuth, TargetAddr::Ip(target));
        let cancel = CancellationToken::new();

        let (mut local, mut peer) = tokio::io::duplex(1024);
        let cancel_clone = cancel.clone();
        let join = tokio::spawn(async move { session.run(&mut local, cancel_clone).await });

        let payload = b"fixture-round-trip";
        peer.write_all(payload).await.expect("write fixture payload");
        let mut echoed = vec![0u8; payload.len()];
        let echo_result = timeout(Duration::from_secs(1), peer.read_exact(&mut echoed)).await;
        let fixture_events = fixture.events().snapshot();
        echo_result
            .unwrap_or_else(|_| panic!("wait for fixture echo; fixture_events={fixture_events:?}"))
            .unwrap_or_else(|err| panic!("read fixture echo: {err}; fixture_events={fixture_events:?}"));
        assert_eq!(echoed, payload);

        cancel.cancel();
        join.await.expect("join tcp session").expect("cancel fixture-backed tcp session");
    }

    #[tokio::test]
    async fn cancellation_drains_the_already_read_tcp_chunk_before_shutdown() {
        const CHUNK: usize = 16 * 1024;
        let proxy_addr = SocketAddr::new(IpAddr::V4(Ipv4Addr::LOCALHOST), 1080);
        let session = TcpSession::new(ProxyUpstream::Tcp(proxy_addr), Auth::NoAuth, TargetAddr::Ip(proxy_addr));
        let cancel = CancellationToken::new();
        let cancel_for_session = cancel.clone();
        let (mut local, mut local_peer) = tokio::io::duplex(CHUNK * 2);
        let (mut proxy, mut proxy_peer) = tokio::io::duplex(64);

        let session_task =
            tokio::spawn(async move { session.run_with_proxy(&mut local, cancel_for_session, &mut proxy).await });

        let mut greeting = [0u8; 3];
        proxy_peer.read_exact(&mut greeting).await.expect("read SOCKS5 greeting");
        proxy_peer.write_all(&[0x05, 0x00]).await.expect("write SOCKS5 method reply");
        let mut header = [0u8; 4];
        proxy_peer.read_exact(&mut header).await.expect("read SOCKS5 CONNECT header");
        read_socks5_addr(&mut proxy_peer, header[3]).await.expect("read SOCKS5 target");
        proxy_peer.write_all(&[0x05, 0x00, 0x00, 0x01, 127, 0, 0, 1, 0, 0]).await.expect("write SOCKS5 success");

        let payload = vec![0x5a; CHUNK * 2];
        local_peer.write_all(&payload).await.expect("queue two relay chunks");
        let mut received = vec![0u8; 1];
        proxy_peer.read_exact(&mut received).await.expect("observe first relayed byte");

        cancel.cancel();
        proxy_peer.read_to_end(&mut received).await.expect("drain relayed bytes after cancellation");
        session_task.await.expect("join cancelled TCP session").expect("cancel TCP session cleanly");

        assert_eq!(received.len(), CHUNK, "the complete already-read chunk must be drained");
        assert_eq!(received, payload[..CHUNK]);
    }

    #[tokio::test(start_paused = true)]
    async fn stalled_post_cancel_writer_is_bounded_by_hard_drain_deadline() {
        const CHUNK: usize = 16 * 1024;
        let (mut local, mut local_peer) = tokio::io::duplex(CHUNK);
        let (mut proxy, mut proxy_peer) = tokio::io::duplex(1);
        proxy_peer.shutdown().await.expect("close reverse direction");
        local_peer.write_all(&vec![0x6b; CHUNK]).await.expect("queue relay chunk");

        let result = splice_with_idle_timeout(
            &mut local,
            &mut proxy,
            Duration::from_millis(25),
            Duration::from_secs(60),
            CancellationToken::new(),
            None,
        )
        .await
        .expect_err("stalled drain must preserve the idle timeout failure");

        assert_eq!(result.kind(), io::ErrorKind::TimedOut);
    }

    #[tokio::test]
    async fn async_socks5_client_round_trips_against_fixture() {
        init_test_tracing();
        let fixture = FixtureStack::start(FixtureConfig {
            tcp_echo_port: 0,
            udp_echo_port: 0,
            tls_echo_port: 0,
            dns_udp_port: 0,
            dns_http_port: 0,
            dns_dot_port: 0,
            dns_dnscrypt_port: 0,
            dns_doq_port: 0,
            dns_odoh_proxy_port: 0,
            dns_odoh_target_port: 0,
            socks5_port: 0,
            control_port: 0,
            ..FixtureConfig::default()
        })
        .expect("start fixture");
        let manifest = fixture.manifest();
        let proxy_addr = SocketAddr::new(IpAddr::V4(Ipv4Addr::LOCALHOST), manifest.socks5_port);
        let target =
            SocketAddr::new(manifest.fixture_ipv4.parse::<IpAddr>().expect("fixture ipv4"), manifest.tcp_echo_port);

        let mut stream = TcpStream::connect(proxy_addr).await.expect("connect fixture socks");
        socks5::handshake(&mut stream, &Auth::NoAuth).await.expect("async socks handshake");
        socks5::connect(&mut stream, &TargetAddr::Ip(target)).await.expect("async socks connect");

        let payload = b"fixture-async-client";
        stream.write_all(payload).await.expect("write fixture async payload");
        let mut echoed = vec![0u8; payload.len()];
        let echo_result = timeout(Duration::from_secs(1), stream.read_exact(&mut echoed)).await;
        let fixture_events = fixture.events().snapshot();
        echo_result
            .unwrap_or_else(|_| panic!("wait for async fixture echo; fixture_events={fixture_events:?}"))
            .unwrap_or_else(|err| panic!("read async fixture echo: {err}; fixture_events={fixture_events:?}"));
        assert_eq!(echoed, payload);
    }

    /// # Cancel safety:
    /// NOT cancel-safe: the test drives a complete session and its spawned peer to completion.
    #[tokio::test]
    async fn unix_upstream_relays_a_request_with_half_close_under_the_app_scope() {
        let scope = "11111111-1111-4111-8111-111111111111";
        let _guard = crate::session::test_socket::UNIX_SOCKET_TEST_LOCK.lock().await;
        let socket = crate::session::test_socket::TestSocketPath::new();
        let listener = tokio::net::UnixListener::bind(socket.path()).expect("bind unix upstream");
        let server = tokio::spawn(async move {
            let (mut stream, _) = listener.accept().await.expect("accept");
            let mut greeting = [0; 3];
            stream.read_exact(&mut greeting).await.unwrap();
            assert_eq!(greeting, [5, 1, 2]);
            stream.write_all(&[5, 2]).await.unwrap();
            let mut len = [0; 2];
            stream.read_exact(&mut len).await.unwrap();
            let mut username = vec![0; usize::from(len[1])];
            stream.read_exact(&mut username).await.unwrap();
            stream.read_exact(&mut len[..1]).await.unwrap();
            stream.read_exact(&mut vec![0; usize::from(len[0])]).await.unwrap();
            stream.write_all(&[1, 0]).await.unwrap();
            let mut connect = [0; 10];
            stream.read_exact(&mut connect).await.unwrap();
            assert_eq!(connect, [5, 1, 0, 1, 192, 0, 2, 7, 0x01, 0xbb]);
            stream.write_all(&[5, 0, 0, 1, 0, 0, 0, 0, 0, 0]).await.unwrap();
            let mut request = Vec::new();
            stream.read_to_end(&mut request).await.unwrap();
            stream.write_all(b"full response").await.unwrap();
            stream.shutdown().await.unwrap();
            (String::from_utf8(username).unwrap(), request)
        });
        let upstream = ProxyUpstream::Unix(socket.path().to_owned());
        let auth = Auth::UserPass { username: "ripdpi".into(), password: "token".into() }
            .with_app_scope(&upstream, Some(scope));
        let target = TargetAddr::Ip("192.0.2.7:443".parse().unwrap());
        let stats = Arc::new(Stats::new());
        let mut session = TcpSession::new(upstream, auth, target);
        session.stats = Some(Arc::clone(&stats));
        let (mut local, mut app) = duplex(1024);
        let relay = tokio::spawn(async move { session.run(&mut local, CancellationToken::new()).await });

        app.write_all(b"request bytes").await.unwrap();
        app.shutdown().await.unwrap();
        let mut response = Vec::new();
        timeout(Duration::from_secs(2), app.read_to_end(&mut response)).await.expect("response end").unwrap();

        assert_eq!(response, b"full response");
        assert!(stats.tun.forwarding_evidence().socks_payload_returns > 0);
        relay.await.unwrap().expect("session ends cleanly");
        let (username, request) = server.await.unwrap();
        assert_eq!(username, format!("vpn08:{scope}"));
        assert_eq!(request, b"request bytes");
    }

    #[tokio::test]
    async fn splice_with_idle_tcp_peer_keeps_local_side_open() {
        let listener = std::net::TcpListener::bind((Ipv4Addr::LOCALHOST, 0)).expect("bind idle listener");
        let addr = listener.local_addr().expect("idle listener addr");
        let server = std::thread::spawn(move || {
            let (_stream, _) = listener.accept().expect("accept idle peer");
            std::thread::sleep(Duration::from_millis(500));
        });

        let mut proxy = TcpStream::connect(addr).await.expect("connect idle peer");
        let (mut local, mut peer) = tokio::io::duplex(1024);
        let join = tokio::spawn(async move { splice(&mut local, &mut proxy).await });

        let mut byte = [0u8; 1];
        let pending_read = timeout(Duration::from_millis(200), peer.read(&mut byte)).await;
        assert!(pending_read.is_err(), "plain TCP idle peer should not close the local side, got {pending_read:?}");

        drop(peer);
        let _ = join.await.expect("join idle splice");
        server.join().expect("join idle server");
    }

    #[tokio::test]
    async fn splice_with_tcp_echo_peer_round_trips_payload() {
        let listener = std::net::TcpListener::bind((Ipv4Addr::LOCALHOST, 0)).expect("bind echo listener");
        let addr = listener.local_addr().expect("echo listener addr");
        let server = std::thread::spawn(move || {
            let (mut stream, _) = listener.accept().expect("accept echo peer");
            let mut buf = [0u8; 256];
            let read = std::io::Read::read(&mut stream, &mut buf).expect("read echo payload");
            std::io::Write::write_all(&mut stream, &buf[..read]).expect("write echo payload");
        });

        let mut proxy = TcpStream::connect(addr).await.expect("connect echo peer");
        let (mut local, mut peer) = tokio::io::duplex(1024);
        let join = tokio::spawn(async move { splice(&mut local, &mut proxy).await });

        let payload = b"splice-echo";
        peer.write_all(payload).await.expect("write splice payload");
        let mut echoed = vec![0u8; payload.len()];
        timeout(Duration::from_secs(1), peer.read_exact(&mut echoed))
            .await
            .expect("wait for splice echo")
            .expect("read splice echo");
        assert_eq!(echoed, payload);

        drop(peer);
        let _ = join.await.expect("join echo splice");
        server.join().expect("join echo server");
    }

    #[tokio::test]
    async fn tcp_session_connect_path_enforces_configured_deadline() {
        let proxy_addr = SocketAddr::new(IpAddr::V4(Ipv4Addr::LOCALHOST), 1080);
        let session = TcpSession::new(ProxyUpstream::Tcp(proxy_addr), Auth::NoAuth, TargetAddr::Ip(proxy_addr))
            .with_timeouts(Duration::from_millis(25), Duration::from_secs(1));
        let (mut local, _peer) = tokio::io::duplex(128);

        let result = timeout(
            Duration::from_secs(1),
            session.run_with_connector(&mut local, CancellationToken::new(), || {
                std::future::pending::<io::Result<tokio::io::DuplexStream>>()
            }),
        )
        .await
        .expect("session must enforce its own connect deadline")
        .expect_err("stalled connect must time out");

        assert_eq!(result.kind(), io::ErrorKind::TimedOut);
    }

    #[tokio::test]
    async fn tcp_splice_enforces_idle_read_write_deadline() {
        let (mut local, _local_peer) = tokio::io::duplex(128);
        let (mut proxy, _proxy_peer) = tokio::io::duplex(128);

        let result = timeout(
            Duration::from_secs(1),
            splice_with_idle_timeout(
                &mut local,
                &mut proxy,
                Duration::from_millis(25),
                Duration::from_secs(60),
                CancellationToken::new(),
                None,
            ),
        )
        .await
        .expect("splice must enforce its own idle deadline")
        .expect_err("idle splice must time out");

        assert_eq!(result.kind(), io::ErrorKind::TimedOut);
    }

    #[tokio::test]
    async fn tcp_splice_activity_in_either_direction_resets_idle_deadline() {
        let (mut local, mut local_peer) = tokio::io::duplex(128);
        let (mut proxy, mut proxy_peer) = tokio::io::duplex(128);
        let splice = tokio::spawn(async move {
            splice_with_idle_timeout(
                &mut local,
                &mut proxy,
                Duration::from_millis(75),
                Duration::from_secs(60),
                CancellationToken::new(),
                None,
            )
            .await
        });

        for byte in 0..4u8 {
            sleep(Duration::from_millis(25)).await;
            local_peer.write_all(&[byte]).await.expect("write one-way activity");
            let mut received = [0u8; 1];
            proxy_peer.read_exact(&mut received).await.expect("receive one-way activity");
            assert_eq!(received, [byte]);
        }
        drop(local_peer);
        drop(proxy_peer);

        splice.await.expect("join active splice").expect("one-way activity must keep the session alive");
    }

    const TEST_IDLE: Duration = Duration::from_secs(300);
    const TEST_STALL: Duration = Duration::from_secs(30);

    #[tokio::test(start_paused = true)]
    async fn tcp_splice_stalls_when_the_proxy_stops_inside_a_tls_record() {
        let (mut local, mut local_peer) = tokio::io::duplex(64 * 1024);
        let (mut proxy, mut proxy_peer) = tokio::io::duplex(64 * 1024);
        let started = tokio::time::Instant::now();
        let peers = tokio::spawn(async move {
            proxy_peer.write_all(&[0x17, 0x03, 0x03, 0x40, 0x00]).await.expect("record header");
            proxy_peer.write_all(&[0u8; 100]).await.expect("partial record body");
            let mut forwarded = [0u8; 105];
            local_peer.read_exact(&mut forwarded).await.expect("local receives the partial record");
            (local_peer, proxy_peer)
        });

        let error =
            splice_with_idle_timeout(&mut local, &mut proxy, TEST_IDLE, TEST_STALL, CancellationToken::new(), None)
                .await
                .expect_err("a record cut in the middle must stall");

        drop(peers.await.expect("peer task"));
        assert_eq!(error.kind(), io::ErrorKind::TimedOut);
        assert!(error.to_string().contains("stalled"), "stall must be distinguishable from idle: {error}");
        assert!(started.elapsed() >= TEST_STALL && started.elapsed() < TEST_IDLE);
    }

    #[tokio::test(start_paused = true)]
    async fn tcp_splice_keeps_a_long_poll_that_waits_for_its_reply() {
        let (mut local, mut local_peer) = tokio::io::duplex(128);
        let (mut proxy, mut proxy_peer) = tokio::io::duplex(128);
        let started = tokio::time::Instant::now();
        let peers = tokio::spawn(async move {
            proxy_peer.write_all(&[0x17, 0x03, 0x03, 0x00, 0x02, 0xaa, 0xbb]).await.expect("proxy reply");
            let mut reply = [0u8; 7];
            local_peer.read_exact(&mut reply).await.expect("local receives reply");
            local_peer.write_all(b"request").await.expect("local request");
            let mut request = [0u8; 7];
            proxy_peer.read_exact(&mut request).await.expect("proxy receives request");
            (local_peer, proxy_peer)
        });

        let error =
            splice_with_idle_timeout(&mut local, &mut proxy, TEST_IDLE, TEST_STALL, CancellationToken::new(), None)
                .await
                .expect_err("a long poll ends only at the idle timeout");

        drop(peers.await.expect("peer task"));
        assert!(error.to_string().contains("idle"), "{error}");
        assert!(started.elapsed() >= TEST_IDLE, "a request that waits for its reply is not a stall");
    }

    #[tokio::test(start_paused = true)]
    async fn tcp_splice_keeps_a_local_app_that_stops_reading() {
        let (mut local, _local_peer) = tokio::io::duplex(128);
        let (mut proxy, mut proxy_peer) = tokio::io::duplex(128);
        let started = tokio::time::Instant::now();
        let flood = tokio::spawn(async move {
            let _ = proxy_peer.write_all(&[0x17, 0x03, 0x03, 0x00, 0x02, 0xaa, 0xbb].repeat(4096)).await;
            proxy_peer
        });

        let error =
            splice_with_idle_timeout(&mut local, &mut proxy, TEST_IDLE, TEST_STALL, CancellationToken::new(), None)
                .await
                .expect_err("a blocked local write ends only at the idle timeout");

        flood.abort();
        assert!(started.elapsed() >= TEST_IDLE, "local backpressure is not a cut: {error}");
    }

    #[tokio::test(start_paused = true)]
    async fn tcp_splice_stalls_when_a_write_is_stuck() {
        let (mut local, mut local_peer) = tokio::io::duplex(128);
        let (mut proxy, _proxy_peer) = tokio::io::duplex(128);
        let flood = tokio::spawn(async move {
            let _ = local_peer.write_all(&vec![0u8; 1 << 20]).await;
        });

        let error =
            splice_with_idle_timeout(&mut local, &mut proxy, TEST_IDLE, TEST_STALL, CancellationToken::new(), None)
                .await
                .expect_err("a stuck write must stall");

        flood.abort();
        assert!(error.to_string().contains("stalled"), "stall must be distinguishable from idle: {error}");
    }

    #[tokio::test(start_paused = true)]
    async fn tcp_splice_keeps_an_idle_flow_with_nothing_pending_until_the_idle_timeout() {
        let (mut local, mut local_peer) = tokio::io::duplex(128);
        let (mut proxy, mut proxy_peer) = tokio::io::duplex(128);
        let started = tokio::time::Instant::now();
        let peers = tokio::spawn(async move {
            proxy_peer.write_all(b"push").await.expect("proxy push");
            let mut push = [0u8; 4];
            local_peer.read_exact(&mut push).await.expect("local receives push");
            (local_peer, proxy_peer)
        });

        let error =
            splice_with_idle_timeout(&mut local, &mut proxy, TEST_IDLE, TEST_STALL, CancellationToken::new(), None)
                .await
                .expect_err("idle flow must end at the idle timeout");

        drop(peers.await.expect("peer task"));
        assert!(error.to_string().contains("idle"), "{error}");
        assert!(started.elapsed() >= TEST_IDLE, "nothing pending must not be killed at the stall window");
    }

    #[test]
    fn turmoil_tcp_session_times_out_while_connect_path_is_held() -> turmoil::Result {
        let mut sim = turmoil::Builder::new().build();

        sim.host("proxy", || async move {
            let listener = turmoil::net::TcpListener::bind((IpAddr::V4(Ipv4Addr::UNSPECIFIED), 1080)).await?;
            let (mut stream, _) = listener.accept().await?;
            serve_socks5_echo(&mut stream).await?;
            Ok(())
        });

        sim.client("client", async move {
            let proxy_addr = SocketAddr::new(turmoil::lookup("proxy"), 1080);
            let session = TcpSession::new(
                ProxyUpstream::Tcp(proxy_addr),
                Auth::NoAuth,
                TargetAddr::Ip(SocketAddr::new(proxy_addr.ip(), 80)),
            );
            let (mut local, _peer) = tokio::io::duplex(128);

            turmoil::hold("client", "proxy");
            let held = tokio::time::timeout(
                std::time::Duration::from_secs(1),
                session.run_with_connector(&mut local, CancellationToken::new(), || {
                    turmoil::net::TcpStream::connect(proxy_addr)
                }),
            )
            .await;
            assert!(held.is_err(), "held connect path should block deterministically");

            turmoil::release("client", "proxy");
            Ok(())
        });

        sim.run()
    }
}
