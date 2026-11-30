use std::net::IpAddr;
use std::sync::atomic::AtomicBool;

use ripdpi_packets::{
    QUIC_V1_VERSION, QuicInitialPacketLayout, QuicProbeResponseKind, build_probe_quic_initial,
    canonical_quic_probe_host, packetize_quic_initial, parse_quic_initial_seed, validate_quic_probe_response,
};

use crate::connectivity::adapters::transport::{
    TargetAddress, TransportConfig, TransportError, relay_quic_probe_observed,
};

use super::endpoint_stop_reason;
use super::target_parse::connect_target_from_parts;
use super::types::EndpointProbeObservation;

pub(in crate::connectivity) fn run_quic_endpoint_probe(
    host: Option<&str>,
    connect_ip: Option<&str>,
    port: u16,
    transport: &TransportConfig,
    cancel: &AtomicBool,
) -> EndpointProbeObservation {
    if host.is_none() && connect_ip.is_none() {
        return EndpointProbeObservation::without_connection("not_run", "not_run");
    }
    if let Some(reason) = endpoint_stop_reason(cancel) {
        return EndpointProbeObservation::without_connection("interrupted", reason);
    }
    let Some(host) = host.filter(|host| canonical_quic_probe_host(host).is_some()) else {
        return EndpointProbeObservation::without_connection("invalid_target", "invalid QUIC host");
    };
    if port == 0 || connect_ip.is_some_and(|ip| ip.parse::<IpAddr>().is_err()) {
        return EndpointProbeObservation::without_connection("invalid_target", "invalid QUIC endpoint");
    }
    let target = connect_target_from_parts(Some(host), connect_ip).unwrap_or_else(|| TargetAddress::Host(host.into()));
    match relay_quic_probe_observed(
        &[target],
        port,
        transport,
        cancel,
        &mut || build_probe_flight(host),
        &|request, response| validate_quic_probe_response(request, response).is_some(),
    ) {
        Ok((result, request)) => {
            let Some(kind) = validate_quic_probe_response(&request, &result.payload) else {
                return EndpointProbeObservation::without_connection("quic_invalid_response", "invalid QUIC response");
            };
            EndpointProbeObservation {
                status: quic_reply_status(kind).into(),
                error: "none".into(),
                local_addr: result.local_addr,
                route_report: result.route_report,
            }
        }
        Err(error) => match endpoint_stop_reason(cancel) {
            Some(reason) => EndpointProbeObservation::without_connection("interrupted", reason),
            None => EndpointProbeObservation::without_connection(transport_outcome(&error), &error.to_string()),
        },
    }
}

pub(in crate::connectivity) fn build_probe_flight(host: &str) -> Option<(Vec<u8>, Vec<u8>)> {
    let initial = build_probe_quic_initial(QUIC_V1_VERSION, Some(host))?;
    let seed = parse_quic_initial_seed(&initial)?;
    let mut layout = QuicInitialPacketLayout::contiguous(initial.len());
    layout.packet_number = 1;
    let repeat = packetize_quic_initial(&seed, &layout)?;
    Some((initial, repeat))
}

pub(in crate::connectivity) fn quic_reply_status(kind: QuicProbeResponseKind) -> &'static str {
    match kind {
        QuicProbeResponseKind::InitialCrypto => "quic_initial_response",
        QuicProbeResponseKind::InitialAck => "quic_initial_ack",
        QuicProbeResponseKind::InitialOther => "quic_initial_other",
        QuicProbeResponseKind::InitialClose => "quic_initial_close",
        QuicProbeResponseKind::Retry => "quic_retry",
        QuicProbeResponseKind::VersionNegotiation => "quic_version_negotiation",
    }
}

pub(in crate::connectivity) fn transport_outcome(error: &TransportError) -> &'static str {
    match error {
        TransportError::ProbeAborted("cancelled") => "quic_cancelled",
        TransportError::ProbeAborted("deadline_exceeded") | TransportError::ScanDeadlineExceeded => {
            "quic_deadline_exceeded"
        }
        TransportError::UdpRecvTimeout | TransportError::UdpRecvWouldBlock => "quic_timeout",
        TransportError::UdpRecvUnmatched => "quic_invalid_response",
        TransportError::UdpRecvFailed { .. } => "quic_error",
        _ => "quic_setup_error",
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn repeated_flight_uses_the_same_initial_context() {
        let (initial, repeat) = build_probe_flight("localhost").unwrap();
        assert_eq!((initial.len(), repeat.len()), (1200, 1200));
        assert_ne!(initial, repeat);
        assert_eq!(parse_quic_initial_seed(&initial), parse_quic_initial_seed(&repeat));
    }
}
