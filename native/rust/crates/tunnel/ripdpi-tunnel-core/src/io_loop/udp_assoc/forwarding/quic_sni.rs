use std::time::Instant;

use ripdpi_flow_app_attribution::FlowRegistrationId;
use ripdpi_packets::QuicClientHelloTracker;

use crate::Stats;

pub(in crate::io_loop) fn record_quic_sni_if_present(
    tracker: &mut QuicClientHelloTracker<FlowRegistrationId>,
    registration: FlowRegistrationId,
    stats: &Stats,
    payload: &[u8],
) {
    if let Some(hello) = tracker.observe(registration, payload, Instant::now())
        && let Ok(host) = std::str::from_utf8(hello.host())
        && !host.is_empty()
    {
        stats.dns.record_last_host(Some(host));
    }
}
