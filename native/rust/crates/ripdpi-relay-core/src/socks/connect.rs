use std::io;
use std::net::{Ipv4Addr, SocketAddr};
use std::pin::Pin;
use std::sync::Arc;
use std::sync::atomic::{AtomicBool, AtomicU64, AtomicUsize, Ordering};
use std::task::{Context, Poll};
use std::time::{Duration, Instant};

use ripdpi_failure_classifier::{FailureStage, TlsRecordCursor, classify_transport_error};
use tokio::io::{AsyncRead, AsyncWrite, AsyncWriteExt, ReadBuf, copy_bidirectional};
use tokio::net::TcpStream;
use tokio_util::sync::CancellationToken;

use crate::backend::RelayBackend;
use crate::socks::reply::write_reply;
use crate::socks::target::RelayTargetAddr;
use crate::socks::telemetry::{RelaySessionTimeouts, SocksTelemetry};
use crate::telemetry::TcpConnectObservation;

const RELAY_IDLE_TIMEOUT_MESSAGE: &str = "relay session exceeded the idle timeout with no traffic";
const RELAY_STALL_MESSAGE: &str = "relay session stalled with data pending and no progress";

/// Which end of the relay a [`CountingIo`] wraps. The role tells the liveness
/// watchdog whether a read is a request (client) or a reply (upstream).
#[derive(Clone, Copy, PartialEq, Eq)]
enum RelayEnd {
    Client,
    Upstream,
}

#[derive(Default)]
struct RelayProgress {
    bytes: AtomicU64,
    blocked_upstream_writes: AtomicUsize,
    blocked_client_writes: AtomicUsize,
    download_in_flight: AtomicBool,
}

impl RelayProgress {
    fn data_pending(&self) -> bool {
        self.blocked_upstream_writes.load(Ordering::Relaxed) > 0
            || (self.download_in_flight.load(Ordering::Relaxed)
                && self.blocked_client_writes.load(Ordering::Relaxed) == 0)
    }

    fn blocked_writes(&self, end: RelayEnd) -> &AtomicUsize {
        match end {
            RelayEnd::Client => &self.blocked_client_writes,
            RelayEnd::Upstream => &self.blocked_upstream_writes,
        }
    }
}

struct CountingIo<S> {
    inner: S,
    read_bytes: u64,
    written_bytes: u64,
    progress: Option<(Arc<RelayProgress>, RelayEnd)>,
    write_blocked: bool,
    download: TlsRecordCursor,
}

struct RelayStageGuard {
    enabled: bool,
    stage: &'static str,
    started: Instant,
    finished: bool,
}

impl RelayStageGuard {
    fn start(enabled: bool, stage: &'static str) -> Self {
        let started = Instant::now();
        emit_relay_stage(enabled, stage, "started", started, None, None);
        Self { enabled, stage, started, finished: false }
    }

    fn finish(&mut self, outcome: &'static str, error: Option<&io::Error>, peer_close_phase: Option<&'static str>) {
        if self.finished {
            return;
        }
        emit_relay_stage(self.enabled, self.stage, outcome, self.started, error, peer_close_phase);
        self.finished = true;
    }
}

impl Drop for RelayStageGuard {
    fn drop(&mut self) {
        if !self.finished {
            emit_relay_stage(self.enabled, self.stage, "cancelled", self.started, None, None);
            self.finished = true;
        }
    }
}

impl<S> CountingIo<S> {
    fn tracked(inner: S, progress: Arc<RelayProgress>, end: RelayEnd) -> Self {
        Self {
            inner,
            read_bytes: 0,
            written_bytes: 0,
            progress: Some((progress, end)),
            write_blocked: false,
            download: TlsRecordCursor::default(),
        }
    }

    fn note_read(&mut self, bytes: &[u8]) {
        let Some((progress, end)) = &self.progress else { return };
        if bytes.is_empty() {
            return;
        }
        progress.bytes.fetch_add(bytes.len() as u64, Ordering::Relaxed);
        if *end == RelayEnd::Upstream {
            self.download.observe(bytes);
            progress.download_in_flight.store(self.download.expects_more(), Ordering::Relaxed);
        }
    }

    fn note_written(&self, bytes: u64) {
        if let Some((progress, _)) = &self.progress {
            progress.bytes.fetch_add(bytes, Ordering::Relaxed);
        }
    }

    fn set_write_blocked(&mut self, blocked: bool) {
        if self.write_blocked == blocked {
            return;
        }
        self.write_blocked = blocked;
        if let Some((progress, end)) = &self.progress {
            let writes = progress.blocked_writes(*end);
            if blocked {
                writes.fetch_add(1, Ordering::Relaxed);
            } else {
                writes.fetch_sub(1, Ordering::Relaxed);
            }
        }
    }
}

impl<S> AsyncRead for CountingIo<S>
where
    S: AsyncRead + Unpin,
{
    fn poll_read(mut self: Pin<&mut Self>, cx: &mut Context<'_>, buf: &mut ReadBuf<'_>) -> Poll<io::Result<()>> {
        let before = buf.filled().len();
        match Pin::new(&mut self.inner).poll_read(cx, buf) {
            Poll::Ready(Ok(())) => {
                let advanced = (buf.filled().len() - before) as u64;
                self.read_bytes = self.read_bytes.saturating_add(advanced);
                self.note_read(&buf.filled()[before..]);
                Poll::Ready(Ok(()))
            }
            other => other,
        }
    }
}

impl<S> AsyncWrite for CountingIo<S>
where
    S: AsyncWrite + Unpin,
{
    fn poll_write(mut self: Pin<&mut Self>, cx: &mut Context<'_>, buf: &[u8]) -> Poll<io::Result<usize>> {
        match Pin::new(&mut self.inner).poll_write(cx, buf) {
            Poll::Ready(Ok(written)) => {
                self.set_write_blocked(false);
                self.written_bytes = self.written_bytes.saturating_add(written as u64);
                self.note_written(written as u64);
                Poll::Ready(Ok(written))
            }
            Poll::Pending => {
                self.set_write_blocked(true);
                Poll::Pending
            }
            error @ Poll::Ready(Err(_)) => error,
        }
    }

    fn poll_flush(mut self: Pin<&mut Self>, cx: &mut Context<'_>) -> Poll<io::Result<()>> {
        Pin::new(&mut self.inner).poll_flush(cx)
    }

    fn poll_shutdown(mut self: Pin<&mut Self>, cx: &mut Context<'_>) -> Poll<io::Result<()>> {
        Pin::new(&mut self.inner).poll_shutdown(cx)
    }
}

/// Drive a SOCKS5 `CONNECT`: dial the upstream, send the reply, then relay.
///
/// # Cancel safety
///
/// NOT cancel-safe: an external drop during either `write_reply(...).await`
/// can leave a partial SOCKS reply on the client socket, and a drop of the
/// relay `select!` can discard buffered `copy_bidirectional` bytes. Production
/// callers must await this future directly and request cooperative shutdown
/// through `cancel`; forced task abort is a last-resort socket abandonment.
///
/// `cancel` is the session's shutdown token (a child of the
/// runtime shutdown token); this function — not the caller's `select!` — owns
/// every cancellation point, which is what keeps the success reply atomic with
/// the start of relaying:
///
/// - **Before the success reply** (upstream dial): the dial is raced against
///   `cancel` and abandoned by drop on shutdown. No SOCKS5 reply has been
///   written yet, so an abandoned dial closes the client connection with no
///   reply — never a confirmed `CONNECT` on a socket that never relayed.
/// - **Success reply → relay** is atomic: `write_reply(0x00)` and the entry
///   into the cancel-aware copy are separated by no externally-cancellable
///   drop point (the historic outer `select!` that dropped the whole future
///   here was removed — see `runtime/session.rs`). Once `REP=0x00` is on the
///   wire the only cancellation observed is *inside* the copy `select!`.
/// - **During relay**: a `cancel` win gracefully shuts the client write half
///   (FIN) and returns `Ok(())`. A confirmed `CONNECT` followed by an ordinary
///   connection close is a legitimate end-of-session from the client's view.
///
/// RTT measurement uses wall-clock `Instant`, so a mid-cancel drop of the dial
/// loses at most one in-flight quality sample; the observation is emitted
/// synchronously, with no `.await` between the `Instant` read and emission.
pub(crate) async fn handle_connect<T>(
    mut client: TcpStream,
    backend: Arc<RelayBackend>,
    target: RelayTargetAddr,
    confirm_good_eligible: bool,
    trace_stages: bool,
    timeouts: RelaySessionTimeouts,
    telemetry: &T,
    cancel: CancellationToken,
) -> io::Result<()>
where
    T: SocksTelemetry + ?Sized,
{
    let connect_start = Instant::now();
    // Pre-reply: abandoning the dial by drop is safe — no reply is on the wire.
    // The dial is bounded by `connect_deadline` so a backend that never
    // completes its handshake cannot pin an admission permit indefinitely.
    let upstream_result = tokio::select! {
        biased;
        () = cancel.cancelled() => return Ok(()),
        result = with_deadline(
            backend.connect_tcp(&target),
            backend.dial_deadline(timeouts.connect_deadline),
            "relay upstream connect timed out",
        ) => result,
    };
    let rtt_ms = u64::try_from(connect_start.elapsed().as_millis()).unwrap_or(u64::MAX);

    let upstream = match upstream_result {
        Ok(stream) => {
            telemetry.emit_connect_observation(TcpConnectObservation { rtt_ms, succeeded: true });
            stream
        }
        Err(error) => {
            telemetry.emit_connect_observation(TcpConnectObservation { rtt_ms, succeeded: false });
            if let Some(suppressed) = telemetry.admit_dial_failure_log() {
                log_upstream_dial_failure(&error, rtt_ms, suppressed);
            }
            telemetry.record_handshake_error(error.to_string());
            let mut reply_stage = RelayStageGuard::start(trace_stages, "socks_reply");
            let reply_code = dial_failure_reply_code(error.kind());
            if let Err(reply_error) =
                write_reply(&mut client, reply_code, SocketAddr::from((Ipv4Addr::UNSPECIFIED, 0))).await
            {
                reply_stage.finish("failed", Some(&reply_error), Some("before_socks_failure_reply"));
                return Err(reply_error);
            }
            reply_stage.finish("succeeded", None, None);
            return Err(error);
        }
    };

    // Atomic from the client's view: the success reply and the entry into the
    // cancel-aware relay are not separated by any drop point a canceller can
    // observe. A confirmed `CONNECT` therefore always implies the relay started.
    let mut reply_stage = RelayStageGuard::start(trace_stages, "socks_reply");
    if let Err(error) = write_reply(&mut client, 0x00, SocketAddr::from((Ipv4Addr::UNSPECIFIED, 0))).await {
        reply_stage.finish("failed", Some(&error), None);
        return Err(error);
    }
    reply_stage.finish("succeeded", None, None);
    let mut relay_stage = RelayStageGuard::start(trace_stages, "relay_stream");
    let target_label = target.to_string();
    let is_trojan = matches!(*backend, RelayBackend::Trojan(_));
    let transfer = relay_bidirectional(client, upstream, timeouts.tcp_idle, timeouts.tcp_stall, cancel).await;
    if is_trojan_silent_close(is_trojan, &transfer) {
        tracing::warn!(
            ring = "relay",
            subsystem = "relay",
            source = "relay",
            kind = "trojan_silent_close",
            upstream_written_bytes = transfer.upstream_written_bytes,
            upstream_read_bytes = transfer.upstream_read_bytes,
            "Trojan server closed the stream without sending data; a wrong password is the usual cause"
        );
    }
    match transfer.result {
        Ok(()) => {
            if transfer.cancelled {
                relay_stage.finish("cancelled", None, None);
            } else {
                relay_stage.finish("closed", None, None);
            }
            Ok(())
        }
        Err(error) => {
            if transfer.stalled {
                let carrier_retired = backend.retire_carrier();
                tracing::warn!(
                    ring = "relay",
                    subsystem = "relay",
                    source = "relay",
                    kind = "relay_carrier_stalled",
                    carrier_retired,
                    upstream_written_bytes = transfer.upstream_written_bytes,
                    upstream_read_bytes = transfer.upstream_read_bytes,
                    "relay carrier went silent with data pending"
                );
            }
            // An idle timeout after a response is a quiet session, not a cut:
            // only a zero-response timeout or a liveness stall is evidence.
            let silent = transfer.stalled || transfer.upstream_read_bytes == 0;
            if confirm_good_eligible
                && silent
                && matches!(error.kind(), io::ErrorKind::TimedOut | io::ErrorKind::WouldBlock)
            {
                telemetry.record_confirm_good_passive_stall(
                    &target_label,
                    transfer.upstream_written_bytes,
                    transfer.upstream_read_bytes,
                    true,
                );
            }
            relay_stage.finish("failed", Some(&error), None);
            Err(error)
        }
    }
}

/// Log one classified warning per failed upstream dial (TCP connect, protocol
/// handshake, or dial deadline). Stage events stay out of logcat, so without
/// this line a failed profile check left no trace there. The error text can
/// carry server addresses, so only its kind and class are logged.
fn log_upstream_dial_failure(error: &io::Error, elapsed_ms: u64, suppressed: u64) {
    let failure = classify_transport_error(FailureStage::Connect, error);
    tracing::warn!(
        ring = "relay",
        subsystem = "relay",
        source = "relay",
        kind = "relay_upstream_dial_failed",
        failure_class = failure.class.as_str(),
        io_error_kind = io_error_kind_code(error.kind()),
        os_error_code = error.raw_os_error(),
        elapsed_ms,
        suppressed,
        "relay upstream dial failed"
    );
}

/// A dead server fails every client connection; one line per interval keeps
/// logcat readable and leaves room in the bounded relay event ring.
const DIAL_FAILURE_LOG_INTERVAL: Duration = Duration::from_secs(30);

pub(crate) struct DialFailureLogLimiter {
    last_logged: Option<Instant>,
    suppressed: u64,
}

impl DialFailureLogLimiter {
    pub(crate) const fn new() -> Self {
        Self { last_logged: None, suppressed: 0 }
    }

    /// Returns the number of failures suppressed since the last line when this one may be logged.
    pub(crate) fn admit(&mut self, now: Instant) -> Option<u64> {
        if self.last_logged.is_some_and(|last| now.saturating_duration_since(last) < DIAL_FAILURE_LOG_INTERVAL) {
            self.suppressed = self.suppressed.saturating_add(1);
            return None;
        }
        self.last_logged = Some(now);
        Some(std::mem::take(&mut self.suppressed))
    }
}

/// Stable wire values: `Debug` output of `io::ErrorKind` is not a contract.
fn io_error_kind_code(kind: io::ErrorKind) -> &'static str {
    match kind {
        io::ErrorKind::ConnectionRefused => "connection_refused",
        io::ErrorKind::ConnectionReset => "connection_reset",
        io::ErrorKind::ConnectionAborted => "connection_aborted",
        io::ErrorKind::TimedOut => "timed_out",
        io::ErrorKind::NetworkUnreachable => "network_unreachable",
        io::ErrorKind::HostUnreachable => "host_unreachable",
        io::ErrorKind::AddrNotAvailable => "address_not_available",
        io::ErrorKind::PermissionDenied => "permission_denied",
        io::ErrorKind::Unsupported => "unsupported",
        io::ErrorKind::InvalidInput => "invalid_input",
        io::ErrorKind::InvalidData => "invalid_data",
        io::ErrorKind::UnexpectedEof => "unexpected_eof",
        io::ErrorKind::NotConnected => "not_connected",
        _ => "other",
    }
}

/// Map an upstream dial failure to its RFC 1928 REP code.
///
/// `0x01` stays the fallback so unmapped kinds keep their historical
/// general-failure reply; the mapped kinds give SOCKS clients an actionable
/// distinction (blocked network vs dead host vs refused service).
fn dial_failure_reply_code(kind: io::ErrorKind) -> u8 {
    match kind {
        io::ErrorKind::Unsupported => 0x07,
        io::ErrorKind::NetworkUnreachable => 0x03,
        io::ErrorKind::HostUnreachable => 0x04,
        io::ErrorKind::ConnectionRefused => 0x05,
        _ => 0x01,
    }
}

#[cfg(test)]
mod reply_code_tests {
    use super::dial_failure_reply_code;

    #[test]
    fn dial_failures_map_to_rfc_1928_reply_codes() {
        assert_eq!(0x07, dial_failure_reply_code(std::io::ErrorKind::Unsupported));
        assert_eq!(0x03, dial_failure_reply_code(std::io::ErrorKind::NetworkUnreachable));
        assert_eq!(0x04, dial_failure_reply_code(std::io::ErrorKind::HostUnreachable));
        assert_eq!(0x05, dial_failure_reply_code(std::io::ErrorKind::ConnectionRefused));
        // Unmapped kinds keep the historical general-failure reply.
        assert_eq!(0x01, dial_failure_reply_code(std::io::ErrorKind::ConnectionReset));
        assert_eq!(0x01, dial_failure_reply_code(std::io::ErrorKind::Other));
    }
}

/// Bound `future` by `deadline`, mapping expiry to a `TimedOut` error.
///
/// Cancel-safe: dropping the returned future drops both the inner future and
/// the deadline sleep with no side effects.
pub(crate) async fn with_deadline<T>(
    future: impl Future<Output = io::Result<T>>,
    deadline: Duration,
    message: &'static str,
) -> io::Result<T> {
    tokio::select! {
        biased;
        result = future => result,
        () = tokio::time::sleep(deadline) => Err(io::Error::new(io::ErrorKind::TimedOut, message)),
    }
}

/// A Trojan server rejects a wrong password by closing the stream with no
/// reply, which looks like a clean EOF. A close with request bytes sent and
/// none received is the hint; the stream result is not changed.
fn is_trojan_silent_close(is_trojan: bool, transfer: &RelayTransfer) -> bool {
    is_trojan
        && transfer.result.is_ok()
        && !transfer.cancelled
        && transfer.upstream_written_bytes > 0
        && transfer.upstream_read_bytes == 0
}

/// Outcome of a completed relay copy between the SOCKS client and upstream.
pub(crate) struct RelayTransfer {
    pub result: io::Result<()>,
    /// True when the shutdown token ended the transfer gracefully (FIN).
    pub cancelled: bool,
    /// True when the liveness watchdog ended the transfer: silence with data
    /// pending, as opposed to an idle session with nothing pending.
    pub stalled: bool,
    pub upstream_read_bytes: u64,
    pub upstream_written_bytes: u64,
}

/// Why the liveness watchdog ended the relay.
enum RelayLiveness {
    /// Nothing moved for a full idle window and nothing was pending.
    Idle,
    /// Nothing moved for the stall window while data was pending.
    Stalled,
}

/// Resolve once no relayed byte has moved for the stall window with data
/// pending, or for the idle window regardless.
///
/// The watchdog compares the shared byte total across ticks, so any read or
/// write in either direction restarts both windows. Ticks are `stall_deadline`
/// long (or `idle_timeout` when shorter), so detection latency stays below
/// twice each window; dropping the watchdog loses nothing (it owns only
/// counters).
async fn liveness_watchdog(
    progress: Arc<RelayProgress>,
    idle_timeout: Duration,
    stall_deadline: Duration,
) -> RelayLiveness {
    let tick = stall_deadline.min(idle_timeout);
    let mut last_seen = progress.bytes.load(Ordering::Relaxed);
    let mut quiet = Duration::ZERO;
    loop {
        tokio::time::sleep(tick).await;
        let current = progress.bytes.load(Ordering::Relaxed);
        if current != last_seen {
            last_seen = current;
            quiet = Duration::ZERO;
            continue;
        }
        quiet = quiet.saturating_add(tick);
        if quiet >= idle_timeout {
            return RelayLiveness::Idle;
        }
        if quiet >= stall_deadline && progress.data_pending() {
            return RelayLiveness::Stalled;
        }
    }
}

/// Copy bytes bidirectionally between the confirmed SOCKS client and the
/// upstream stream until either side closes, the shutdown token fires, or no
/// byte flows for `idle_timeout`, or for `stall_deadline` while data is pending
/// (a stuck write, or a reply owed on a carrier that was already flowing).
///
/// # Cancel safety
///
/// NOT cancel-safe externally by contract: an external drop can discard
/// buffered `copy_bidirectional` bytes mid-copy. Production callers await this
/// future directly (`runtime/session.rs`) and observe shutdown through
/// `cancel`, which ends the transfer gracefully with a client FIN. Dropping is
/// valid only as last-resort socket abandonment.
pub(crate) async fn relay_bidirectional<A, B>(
    client: A,
    upstream: B,
    idle_timeout: Duration,
    stall_deadline: Duration,
    cancel: CancellationToken,
) -> RelayTransfer
where
    A: AsyncRead + AsyncWrite + Unpin + Send,
    B: AsyncRead + AsyncWrite + Unpin + Send,
{
    let progress = Arc::new(RelayProgress::default());
    let mut client = CountingIo::tracked(client, Arc::clone(&progress), RelayEnd::Client);
    let mut upstream = CountingIo::tracked(upstream, Arc::clone(&progress), RelayEnd::Upstream);
    let mut cancelled = false;
    let mut stalled = false;
    let result = tokio::select! {
        biased;
        () = cancel.cancelled() => {
            cancelled = true;
            // Graceful close: signal FIN on the client write half so the peer
            // sees an ordinary end-of-session rather than a reset. Sending FIN
            // does not wait on the peer reading, so this cannot stall the drain
            // grace window; any error is ignored since the socket is closing.
            let _ = client.shutdown().await;
            Ok(())
        }
        result = copy_bidirectional(&mut client, &mut upstream) => result.map(|_| ()),
        liveness = liveness_watchdog(progress, idle_timeout, stall_deadline) => match liveness {
            RelayLiveness::Idle => Err(io::Error::new(io::ErrorKind::TimedOut, RELAY_IDLE_TIMEOUT_MESSAGE)),
            RelayLiveness::Stalled => {
                stalled = true;
                Err(io::Error::new(io::ErrorKind::TimedOut, RELAY_STALL_MESSAGE))
            }
        },
    };
    RelayTransfer {
        result,
        cancelled,
        stalled,
        upstream_read_bytes: upstream.read_bytes,
        upstream_written_bytes: upstream.written_bytes,
    }
}

fn emit_relay_stage(
    enabled: bool,
    stage: &'static str,
    outcome: &'static str,
    started: Instant,
    error: Option<&io::Error>,
    peer_close_phase: Option<&'static str>,
) {
    if !enabled {
        return;
    }
    let duration_ms = u64::try_from(started.elapsed().as_millis()).unwrap_or(u64::MAX);
    let io_error_kind = error.map(|value| format!("{:?}", value.kind()).to_ascii_lowercase());
    let os_error_code = error.and_then(io::Error::raw_os_error);
    tracing::info!(
        kind = "relay_attempt_stage",
        stage,
        outcome,
        duration_ms,
        failure_stage = error.map(|_| stage),
        failure_class = error.map(|_| "io_error"),
        io_error_kind,
        os_error_code,
        peer_close_phase,
        "relay attempt stage transition"
    );
}

#[cfg(test)]
mod tests {
    use android_support::{EventRingBuffers, EventRingLayer};
    use tokio::io::{AsyncReadExt, AsyncWriteExt};
    use tracing_subscriber::prelude::*;

    use super::*;

    #[test]
    fn trojan_silent_close_needs_written_bytes_and_no_reply() {
        let transfer = |result: io::Result<()>, cancelled, read, written| RelayTransfer {
            result,
            cancelled,
            stalled: false,
            upstream_read_bytes: read,
            upstream_written_bytes: written,
        };
        assert!(is_trojan_silent_close(true, &transfer(Ok(()), false, 0, 10)));
        assert!(!is_trojan_silent_close(true, &transfer(Ok(()), false, 5, 10)));
        assert!(!is_trojan_silent_close(true, &transfer(Ok(()), false, 0, 0)));
        assert!(!is_trojan_silent_close(true, &transfer(Ok(()), true, 0, 10)));
        assert!(!is_trojan_silent_close(false, &transfer(Ok(()), false, 0, 10)));
        assert!(!is_trojan_silent_close(true, &transfer(Err(io::ErrorKind::TimedOut.into()), false, 0, 10)));
    }

    #[tokio::test]
    async fn counting_io_tracks_read_and_written_bytes_independently() {
        let (stream, mut peer) = tokio::io::duplex(64);
        let mut counted = CountingIo::tracked(stream, Arc::new(RelayProgress::default()), RelayEnd::Upstream);

        peer.write_all(b"response").await.expect("write response fixture");
        let mut response = [0_u8; 8];
        counted.read_exact(&mut response).await.expect("read response fixture");
        counted.write_all(b"request").await.expect("write request fixture");
        let mut request = [0_u8; 7];
        peer.read_exact(&mut request).await.expect("read request fixture");

        assert_eq!(counted.read_bytes, 8);
        assert_eq!(counted.written_bytes, 7);
    }

    #[tokio::test]
    async fn with_deadline_returns_timed_out_error_when_the_inner_future_stalls() {
        let started = Instant::now();
        let result = tokio::time::timeout(
            Duration::from_secs(2),
            with_deadline(std::future::pending::<io::Result<()>>(), Duration::from_millis(50), "dial deadline"),
        )
        .await
        .expect("with_deadline must resolve instead of hanging");

        let error = result.expect_err("a stalled future must surface the deadline");
        assert_eq!(io::ErrorKind::TimedOut, error.kind());
        assert!(started.elapsed() < Duration::from_secs(1), "deadline must fire near 50ms");
    }

    #[tokio::test]
    async fn with_deadline_returns_inner_value_before_the_deadline() {
        let result = with_deadline(std::future::ready(Ok(7_u8)), Duration::from_secs(5), "unused").await;
        assert_eq!(7, result.expect("inner value must pass through"));
    }

    #[tokio::test]
    async fn relay_bidirectional_times_out_when_neither_side_sends_bytes() {
        let (client, _client_peer) = tokio::io::duplex(64);
        let (upstream, _upstream_peer) = tokio::io::duplex(64);
        let cancel = CancellationToken::new();

        let outcome = tokio::time::timeout(
            Duration::from_secs(2),
            relay_bidirectional(client, upstream, Duration::from_millis(50), Duration::from_secs(60), cancel),
        )
        .await
        .expect("relay idle watchdog did not fire; transfer hung past the outer guard");

        let error = outcome.result.expect_err("a fully silent relay must surface the idle timeout");
        assert_eq!(io::ErrorKind::TimedOut, error.kind());
        assert!(!outcome.cancelled);
    }

    #[tokio::test]
    async fn relay_bidirectional_survives_while_bytes_keep_flowing() {
        let (client, mut client_peer) = tokio::io::duplex(64);
        let (upstream, mut upstream_peer) = tokio::io::duplex(64);
        let cancel = CancellationToken::new();

        let pump = tokio::spawn(async move {
            for _ in 0..20 {
                client_peer.write_all(b"payload").await.expect("write relay payload");
                tokio::time::sleep(Duration::from_millis(10)).await;
            }
            let mut seen = [0_u8; 140];
            upstream_peer.read_exact(&mut seen).await.expect("client payload must reach the upstream peer");
            // Close both peers so the relay observes EOF in both directions.
            drop(client_peer);
            drop(upstream_peer);
        });

        let outcome = tokio::time::timeout(
            Duration::from_secs(2),
            relay_bidirectional(client, upstream, Duration::from_millis(50), Duration::from_secs(60), cancel),
        )
        .await
        .expect("transfer must end once both peers close");

        pump.await.expect("pump task");
        outcome.result.expect("steady traffic must outlive the idle window");
        assert_eq!(140, outcome.upstream_written_bytes, "every forwarded byte must be counted");
    }

    const IDLE_FAR: Duration = Duration::from_secs(30);

    async fn run_relay(
        client: tokio::io::DuplexStream,
        upstream: tokio::io::DuplexStream,
        idle: Duration,
        stall: Duration,
    ) -> RelayTransfer {
        tokio::time::timeout(
            Duration::from_secs(5),
            relay_bidirectional(client, upstream, idle, stall, CancellationToken::new()),
        )
        .await
        .expect("liveness watchdog did not fire; transfer hung past the outer guard")
    }

    #[tokio::test]
    async fn relay_bidirectional_stalls_when_a_write_is_stuck_with_no_progress() {
        let (client, mut client_peer) = tokio::io::duplex(64);
        let (upstream, _upstream_peer) = tokio::io::duplex(64);
        // The upstream peer never reads, so the relay buffer and both pipes fill
        // and the writer blocks: data is pending while nothing moves.
        let flood = tokio::spawn(async move {
            let _ = client_peer.write_all(&vec![0_u8; 1 << 20]).await;
        });

        let outcome = run_relay(client, upstream, IDLE_FAR, Duration::from_millis(40)).await;

        flood.abort();
        assert!(outcome.stalled, "a stuck write with no progress is a stall");
        assert_eq!(io::ErrorKind::TimedOut, outcome.result.expect_err("stall must surface").kind());
    }

    #[tokio::test]
    async fn relay_bidirectional_stalls_when_the_carrier_stops_inside_a_tls_record() {
        let (client, mut client_peer) = tokio::io::duplex(1024);
        let (upstream, mut upstream_peer) = tokio::io::duplex(1024);
        let peers = tokio::spawn(async move {
            upstream_peer.write_all(&[0x17, 0x03, 0x03, 0x40, 0x00]).await.expect("record header");
            upstream_peer.write_all(&[0_u8; 100]).await.expect("partial record body");
            let mut forwarded = [0_u8; 105];
            client_peer.read_exact(&mut forwarded).await.expect("client receives the partial record");
            (client_peer, upstream_peer)
        });

        let outcome = run_relay(client, upstream, IDLE_FAR, Duration::from_millis(40)).await;

        drop(peers.await.expect("peer task"));
        assert!(outcome.stalled, "a record cut in the middle is a stall");
        assert_eq!(105, outcome.upstream_read_bytes);
    }

    #[tokio::test]
    async fn relay_bidirectional_long_poll_waiting_for_its_reply_is_not_a_stall() {
        let (client, mut client_peer) = tokio::io::duplex(1024);
        let (upstream, mut upstream_peer) = tokio::io::duplex(1024);
        let peers = tokio::spawn(async move {
            upstream_peer.write_all(&[0x17, 0x03, 0x03, 0x00, 0x02, 0xaa, 0xbb]).await.expect("upstream reply");
            let mut reply = [0_u8; 7];
            client_peer.read_exact(&mut reply).await.expect("client receives reply");
            client_peer.write_all(b"next request").await.expect("client request");
            let mut request = [0_u8; 12];
            upstream_peer.read_exact(&mut request).await.expect("upstream receives request");
            (client_peer, upstream_peer)
        });
        let started = Instant::now();

        let outcome = run_relay(client, upstream, Duration::from_millis(200), Duration::from_millis(40)).await;

        drop(peers.await.expect("peer task"));
        assert!(!outcome.stalled, "a request that waits for its reply is a long poll, not a stall");
        assert!(started.elapsed() >= Duration::from_millis(200));
    }

    #[tokio::test]
    async fn relay_bidirectional_client_that_stops_reading_is_not_a_stall() {
        let (client, _client_peer) = tokio::io::duplex(64);
        let (upstream, mut upstream_peer) = tokio::io::duplex(64);
        let flood = tokio::spawn(async move {
            let _ = upstream_peer.write_all(&[0x17, 0x03, 0x03, 0x00, 0x02, 0xaa, 0xbb].repeat(4096)).await;
            upstream_peer
        });

        let outcome = run_relay(client, upstream, Duration::from_millis(200), Duration::from_millis(40)).await;

        flood.abort();
        assert!(!outcome.stalled, "client backpressure is not a cut");
    }

    #[tokio::test]
    async fn relay_bidirectional_idle_with_nothing_pending_is_not_a_stall() {
        let (client, mut client_peer) = tokio::io::duplex(1024);
        let (upstream, mut upstream_peer) = tokio::io::duplex(1024);
        let peers = tokio::spawn(async move {
            upstream_peer.write_all(b"server push").await.expect("upstream push");
            let mut push = [0_u8; 11];
            client_peer.read_exact(&mut push).await.expect("client receives push");
            // Then both sides stay quiet: a keepalive-style idle flow.
            (client_peer, upstream_peer)
        });
        let started = Instant::now();

        let outcome = run_relay(client, upstream, Duration::from_millis(200), Duration::from_millis(40)).await;

        drop(peers.await.expect("peer task"));
        assert!(!outcome.stalled, "nothing pending must stay an idle timeout");
        assert!(started.elapsed() >= Duration::from_millis(200), "idle flow must outlive the stall window");
        assert_eq!(io::ErrorKind::TimedOut, outcome.result.expect_err("idle timeout").kind());
    }

    #[tokio::test]
    async fn relay_bidirectional_reports_cancelled_outcome_on_shutdown_token() {
        let (client, _client_peer) = tokio::io::duplex(64);
        let (upstream, _upstream_peer) = tokio::io::duplex(64);
        let cancel = CancellationToken::new();
        cancel.cancel();

        let outcome = tokio::time::timeout(
            Duration::from_secs(2),
            relay_bidirectional(client, upstream, Duration::from_secs(60), Duration::from_secs(60), cancel),
        )
        .await
        .expect("cancelled transfer must resolve promptly");

        assert!(outcome.cancelled, "shutdown token must mark the transfer cancelled");
        outcome.result.expect("graceful cancellation is not an error");
    }

    #[test]
    fn dropped_reached_stage_emits_exactly_one_cancelled_terminal() {
        let buffers = EventRingBuffers::default();
        let subscriber = tracing_subscriber::registry().with(EventRingLayer::new(buffers.clone()));
        tracing::subscriber::with_default(subscriber, || {
            let attempt = tracing::info_span!(
                "relay_attempt",
                ring = "relay",
                source = "ripdpi-relay-core",
                subsystem = "relay",
                runtime_id = "runtime-forced-abort",
                attempt_id = 1_u64,
            );
            let _entered = attempt.enter();
            drop(RelayStageGuard::start(true, "socks_reply"));
        });

        let outcomes = buffers
            .drain_relay_for_runtime("runtime-forced-abort")
            .events
            .into_iter()
            .map(|event| event.outcome)
            .collect::<Vec<_>>();
        assert_eq!(outcomes, [Some("started".to_string()), Some("cancelled".to_string())]);
    }
}

#[cfg(test)]
mod dial_failure_log_tests {
    use super::{DIAL_FAILURE_LOG_INTERVAL, DialFailureLogLimiter, io_error_kind_code};
    use std::io;
    use std::time::{Duration, Instant};

    #[test]
    fn first_failure_logs_then_one_line_per_interval_with_suppressed_count() {
        let start = Instant::now();
        let mut limiter = DialFailureLogLimiter::new();
        assert_eq!(limiter.admit(start), Some(0));
        for offset in 1..=4 {
            assert_eq!(limiter.admit(start + Duration::from_secs(offset)), None);
        }
        assert_eq!(limiter.admit(start + DIAL_FAILURE_LOG_INTERVAL), Some(4));
        assert_eq!(limiter.admit(start + DIAL_FAILURE_LOG_INTERVAL + Duration::from_secs(1)), None);
    }

    #[test]
    fn io_error_kinds_use_fixed_codes() {
        assert_eq!(io_error_kind_code(io::ErrorKind::ConnectionRefused), "connection_refused");
        assert_eq!(io_error_kind_code(io::ErrorKind::TimedOut), "timed_out");
        assert_eq!(io_error_kind_code(io::ErrorKind::HostUnreachable), "host_unreachable");
        assert_eq!(io_error_kind_code(io::ErrorKind::OutOfMemory), "other");
    }
}
