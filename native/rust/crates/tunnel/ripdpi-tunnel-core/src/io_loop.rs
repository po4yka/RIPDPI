//! Core tunnel event loop — io_loop_task.
//!
//! Implements the 6-phase loop from spec.md v2.  One tokio task drives the
//! entire smoltcp TCP/IP stack and bridges sessions to/from the SOCKS5 proxy.

use std::io;
use std::net::SocketAddr;
use std::ops::ControlFlow;
use std::sync::Arc;
use std::time::Duration;

use smoltcp::iface::{Interface, SocketSet};
use tokio_util::sync::CancellationToken;
use tracing::{debug, info};

use crate::dns::DnsCache;
use ripdpi_packet_io::PacketIo;
use ripdpi_tunnel_config::Config;

use crate::{ActiveSessions, Stats, TunDevice};

mod bridge;
pub(crate) mod dns_intercept;
mod driver;
mod packet;
mod reply;
mod task_shutdown;
mod tcp_accept;
#[cfg(test)]
mod test_isolation;
mod udp_assoc;

use self::bridge::enqueue_tun_packet;
use self::driver::{WaitOutcome, phases, setup_io_loop, wait_for_next_event};
use self::reply::build_udp_response;

// ── Constants ─────────────────────────────────────────────────────────────────

/// Buffer size for each `tokio::io::duplex()` pair (Decision A).
const DUPLEX_BUF: usize = 65536;

/// Expected default capacity used by packet-level tests.
#[cfg(test)]
const TCP_SOCKET_BUF: usize = 65536;

/// Maximum chunk size for duplex bridge pumping (smoltcp <-> session).
const PUMP_CHUNK: usize = 4096;

/// Default poll delay when smoltcp has no pending timers.
const DEFAULT_POLL_DELAY_MS: u64 = 50;
const DNS_QUEUE_CAPACITY: usize = 256;

/// Maximum number of ready items one phase may process before yielding to the
/// remaining phases and the runtime cancellation check.
const IO_PHASE_WORK_BUDGET: usize = 64;

/// Timeout for pending LISTEN sockets that never complete the handshake.
const PENDING_LISTEN_TIMEOUT: Duration = Duration::from_secs(30);

/// How often (in loop iterations) to sweep stale pending LISTEN entries.
const PENDING_LISTEN_GC_INTERVAL: u32 = 100;

/// How often (in loop iterations) to emit the TCP-retransmit-derived loss
/// percentage via `TelemetryCallbacks::emit_loss_pct`. Kept at 100 to match the GC
/// interval — JNI overhead stays off the per-packet path.
const LOSS_EMIT_INTERVAL: u32 = 100;

// ── Helpers ──────────────────────────────────────────────────────────────────

fn send_dns_servfail(
    device: &mut TunDevice,
    stats: &Arc<Stats>,
    src: SocketAddr,
    dst: SocketAddr,
    query: &[u8],
    host: Option<&str>,
    reason: &str,
) {
    stats.dns.record_failure(host, reason, None);
    enqueue_dns_servfail(device, stats, src, dst, query, reason);
}

/// SERVFAIL without a resolver-failure record, for answers that never reached a resolver.
fn enqueue_dns_servfail(
    device: &mut TunDevice,
    stats: &Arc<Stats>,
    src: SocketAddr,
    dst: SocketAddr,
    query: &[u8],
    reason: &str,
) {
    match crate::dns::servfail_response(query) {
        Ok(servfail) => {
            let raw = build_udp_response(dst, src, &servfail);
            enqueue_tun_packet(device, stats, raw);
        }
        Err(err) => debug!("failed to synthesize SERVFAIL ({reason}): {err}"),
    }
}

// ── io_loop_task ──────────────────────────────────────────────────────────────

/// Main tunnel event loop.
///
/// Implements the 6-phase loop from spec.md v2 (lines 504-588):
///
/// 1. Drain TUN fd -- classify raw IP packets; UDP->DNS/session, TCP->smoltcp
/// 2. smoltcp poll -- advance all TCP state machines
/// 3. New sessions -- detect ESTABLISHED sockets -> spawn `TcpSession`
/// 4. Duplex bridge -- pump data between smoltcp sockets and session tasks
/// 5. Flush tx_queue -- write smoltcp-produced packets back to TUN fd
/// 6. Wait -- sleep until TUN readable / poll_delay / cancellation
///
#[allow(clippy::too_many_arguments)]
/// # Cancel safety
///
/// NOT cancel-safe: delegates to [`io_loop_task_with_ready`], so direct future
/// drop can lose a packet already removed from the userspace tx queue before an
/// awaited TUN write readiness completes, and can skip supervised TCP session
/// and UDP association shutdown.
///
/// Graceful stop requires calling [`CancellationToken::cancel`] on `cancel` and
/// continuing to poll this future until it returns.
pub async fn io_loop_task(
    tun: &impl PacketIo,
    device: TunDevice,
    iface: Interface,
    socket_set: SocketSet<'static>,
    sessions: ActiveSessions,
    config: Arc<Config>,
    cancel: CancellationToken,
    stats: Arc<Stats>,
    dns_cache: Option<DnsCache>,
) -> io::Result<()> {
    io_loop_task_with_ready(tun, device, iface, socket_set, sessions, config, cancel, stats, dns_cache, || {}).await
}

#[allow(clippy::too_many_arguments)]
/// # Cancel safety:
///
/// NOT cancel-safe: after `on_ready` runs, dropping this future directly or
/// letting it lose a `select!`/`timeout` race can lose a packet already removed
/// from the userspace tx queue by [`flush_tun`] before an awaited TUN write
/// readiness completes, and can skip supervised TCP session and UDP association
/// shutdown.
///
/// Graceful stop requires calling [`CancellationToken::cancel`] on `cancel` and
/// continuing to poll this future until it returns. All fallible setup
/// completes before `on_ready`; after the callback, the loop observes the token
/// and runs normal shutdown. Terminal I/O errors also cancel and retire the
/// owned sessions before they return to the lifecycle owner.
pub(crate) async fn io_loop_task_with_ready<F>(
    tun: &impl PacketIo,
    device: TunDevice,
    iface: Interface,
    socket_set: SocketSet<'static>,
    sessions: ActiveSessions,
    config: Arc<Config>,
    cancel: CancellationToken,
    stats: Arc<Stats>,
    dns_cache: Option<DnsCache>,
    on_ready: F,
) -> io::Result<()>
where
    F: FnOnce(),
{
    let state = setup_io_loop(device, iface, socket_set, sessions, config, cancel, stats, dns_cache)?;
    let result = ripdpi_packet_io::run(state, tun, on_ready).await;
    if result.is_ok() {
        info!("io_loop exited cleanly");
    }
    result
}

impl ripdpi_packet_io::PacketLoop for driver::state::LoopState {
    fn cancellation(&self) -> &CancellationToken {
        &self.cancel
    }

    /// # Cancel safety:
    /// NOT cancel-safe: cancel the loop token and finish the current packet batch.
    async fn cycle(&mut self, tun: &impl PacketIo) -> io::Result<ControlFlow<()>> {
        let state = self;
        state.release_closed_strategy_flows();
        phases::drain_tun(state, |buffer| tun.try_recv(buffer))?;
        phases::retry_pending_udp_admission(state);
        phases::drain_dns(state);
        phases::poll_smoltcp(state);
        phases::gc_pending_listens(state);
        phases::emit_loss_sample(state);
        phases::admit_tcp_sessions(state);
        phases::pump_bridges(state).await;
        state.release_closed_strategy_flows();
        let tx_pending = match phases::flush_tun(tun, state).await? {
            bridge::TunFlushOutcome::Drained => false,
            bridge::TunFlushOutcome::Pending => true,
            bridge::TunFlushOutcome::Cancelled => return Ok(ControlFlow::Break(())),
        };

        if matches!(wait_for_next_event(tun, state, tx_pending).await?, WaitOutcome::Cancelled) {
            return Ok(ControlFlow::Break(()));
        }
        Ok(ControlFlow::Continue(()))
    }

    /// # Cancel safety:
    /// NOT cancel-safe: supervised tasks must finish before the port is released.
    async fn shutdown(&mut self) {
        driver::state::LoopState::shutdown(self).await;
    }
}
