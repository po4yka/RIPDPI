use std::net::SocketAddr;

#[cfg(test)]
pub(in crate::runtime) use ripdpi_proxy_runtime_adapter::model::session::encode_socks5_udp_packet;
pub(in crate::runtime) use ripdpi_proxy_runtime_adapter::model::session::{
    FirstOutboundPayloadPolicy, OutboundPayloadInfo, ParsedSocks5UdpPacket, PayloadHostExtractor, SocketType,
    UdpPacketParser, UdpPayloadClassifier, UdpPayloadInfo, extract_payload_host_with,
};

use ripdpi_proxy_runtime_adapter::model::config::RuntimeConfig;
#[cfg(test)]
use ripdpi_proxy_runtime_adapter::model::session::parse_socks5_udp_packet_with;
use ripdpi_proxy_runtime_adapter::model::session::{
    classify_udp_payload_with, first_outbound_payload_policy, parse_socks5_udp_packet_with_host_from_parser,
    payload_host_extractor, udp_packet_parser, udp_payload_classifier,
};

pub(in crate::runtime) struct RuntimeSessionProjection {
    pub(in crate::runtime) udp_packet_parser: UdpPacketParser,
    pub(in crate::runtime) udp_payload_classifier: UdpPayloadClassifier,
    pub(in crate::runtime) relay_host_extractor: PayloadHostExtractor,
    pub(in crate::runtime) first_outbound_payload_policy: FirstOutboundPayloadPolicy,
}

pub(in crate::runtime::state) fn runtime_session_projection(config: &RuntimeConfig) -> RuntimeSessionProjection {
    RuntimeSessionProjection {
        udp_packet_parser: udp_packet_parser(config),
        udp_payload_classifier: udp_payload_classifier(config),
        relay_host_extractor: payload_host_extractor(config),
        first_outbound_payload_policy: first_outbound_payload_policy(config),
    }
}

#[cfg(test)]
pub(in crate::runtime::state) fn runtime_parse_socks5_udp_packet<'a>(
    parser: &UdpPacketParser,
    packet: &'a [u8],
    resolve_name: impl FnMut(&str, SocketType) -> Option<SocketAddr>,
) -> Option<(SocketAddr, &'a [u8])> {
    parse_socks5_udp_packet_with(parser, packet, resolve_name)
}

pub(in crate::runtime::state) fn runtime_parse_socks5_udp_packet_with_host<'a>(
    parser: &UdpPacketParser,
    packet: &'a [u8],
    resolve_name: impl FnMut(&str, SocketType) -> Option<SocketAddr>,
) -> Option<ParsedSocks5UdpPacket<'a>> {
    parse_socks5_udp_packet_with_host_from_parser(parser, packet, resolve_name)
}

pub(in crate::runtime::state) fn runtime_classify_udp_payload(
    classifier: &UdpPayloadClassifier,
    payload: &[u8],
) -> UdpPayloadInfo {
    classify_udp_payload_with(classifier, payload)
}
