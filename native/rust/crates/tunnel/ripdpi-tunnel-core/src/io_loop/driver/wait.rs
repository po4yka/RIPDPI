use std::io;
use std::time::Duration;

use ripdpi_packet_io::PacketIo;
use smoltcp::time::Instant;

use crate::io_loop::DEFAULT_POLL_DELAY_MS;
use crate::io_loop::dns_intercept::DnsResponse;
use crate::io_loop::driver::state::LoopState;
use crate::io_loop::udp_assoc::UdpEvent;

mod drain;
mod event;

use drain::{drain_udp_events, recv_dns_response};
pub(in crate::io_loop) use event::handle_wait_event;

pub(in crate::io_loop) enum WaitOutcome {
    Continue,
    Cancelled,
}

pub(in crate::io_loop) enum WaitEvent {
    TunReadable,
    PollTimer,
    BridgeReady,
    Udp(Option<UdpEvent>),
    Dns(Option<DnsResponse>),
    Cancelled,
}

/// # Cancel safety:
///
/// cancel-safe: every `select!` arm uses a cancel-safe primitive (`readable`,
/// timer, channel receive, or `bridge_ready`'s `Notified`), and the DNS receiver remains borrowed in
/// `LoopState` while suspended instead of being removed and restored around the
/// await. Dropping this future therefore cannot disable DNS responses.
pub(in crate::io_loop) async fn wait_for_next_event(
    tun: &impl PacketIo,
    state: &mut LoopState,
    work_pending: bool,
) -> io::Result<WaitOutcome> {
    let mut smol_delay = state
        .iface
        .poll_delay(Instant::now(), &state.socket_set)
        .map_or(Duration::from_millis(DEFAULT_POLL_DELAY_MS), |d| Duration::from_micros(d.total_micros()));
    // UID resolution does not wake this loop; revisit queued packets even when
    // smoltcp's next timer is far in the future.
    if !state.pending_uid_packets.is_empty() {
        smol_delay = smol_delay.min(Duration::from_millis(DEFAULT_POLL_DELAY_MS));
    }

    drain_udp_events(state);
    // Drained UDP replies sit in the TX queue after this iteration's flush and wake nothing.
    let work_pending = work_pending || state.device.has_pending_tx() || state.sessions.bridge_work_pending();

    let dns_enabled = state.dns_resp_rx.is_some();
    // biased; checks the cancellation arm first on every poll so shutdown is prompt
    // under sustained TUN/UDP/DNS readiness (Foreground-Service 5s teardown window).
    let event = tokio::select! {
        biased;
        _ = state.cancel.cancelled() => WaitEvent::Cancelled,
        _ = std::future::ready(()), if work_pending => WaitEvent::PollTimer,
        result = tun.readable() => {
            result?;
            WaitEvent::TunReadable
        },
        _ = state.sessions.bridge_ready() => WaitEvent::BridgeReady,
        _ = tokio::time::sleep(smol_delay) => WaitEvent::PollTimer,
        udp_event = state.udp_rx.recv() => WaitEvent::Udp(udp_event),
        dns_result = recv_dns_response(&mut state.dns_resp_rx), if dns_enabled => WaitEvent::Dns(dns_result),
    };

    Ok(handle_wait_event(state, event))
}
