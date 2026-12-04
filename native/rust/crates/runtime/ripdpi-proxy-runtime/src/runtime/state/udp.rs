use super::*;

#[derive(Clone)]
pub(super) struct UdpContext {
    group_settings: UdpGroupSettingsTable,
    flow_limit: usize,
    packet_parser: UdpPacketParser,
    payload_classifier: UdpPayloadClassifier,
}

impl UdpContext {
    pub(super) fn new(
        group_settings: UdpGroupSettingsTable,
        flow_limit: usize,
        packet_parser: UdpPacketParser,
        payload_classifier: UdpPayloadClassifier,
    ) -> Self {
        Self { group_settings, flow_limit, packet_parser, payload_classifier }
    }
}

impl RuntimeState {
    #[cfg(test)]
    pub(in crate::runtime) fn parse_socks5_udp_packet<'a>(
        &self,
        packet: &'a [u8],
        resolve_name: impl FnMut(&str, SocketType) -> Option<SocketAddr>,
    ) -> Option<(SocketAddr, &'a [u8])> {
        runtime_parse_socks5_udp_packet(&self.udp.packet_parser, packet, resolve_name)
    }
    pub(in crate::runtime) fn parse_socks5_udp_packet_with_host<'a>(
        &self,
        packet: &'a [u8],
        resolve_name: impl FnMut(&str, SocketType) -> Option<SocketAddr>,
    ) -> Option<ParsedSocks5UdpPacket<'a>> {
        runtime_parse_socks5_udp_packet_with_host(&self.udp.packet_parser, packet, resolve_name)
    }
    #[cfg(test)]
    pub(in crate::runtime) fn encode_socks5_udp_packet(target: SocketAddr, payload: &[u8]) -> Vec<u8> {
        encode_socks5_udp_packet(target, payload)
    }
    pub(in crate::runtime) fn encode_socks5_udp_packet_into(out: &mut Vec<u8>, target: SocketAddr, payload: &[u8]) {
        ripdpi_proxy_runtime_adapter::model::session::encode_socks5_udp_packet_into(out, target, payload);
    }
    pub(in crate::runtime) fn encode_socks5_udp_packet_with_resolved_host_into(
        out: &mut Vec<u8>,
        target: SocketAddr,
        host: &str,
        payload: &[u8],
    ) {
        ripdpi_proxy_runtime_adapter::model::session::encode_socks5_udp_packet_with_resolved_host_into(
            out, target, host, payload,
        );
    }
    pub(in crate::runtime) fn udp_quic_mode(
        &self,
        version: u32,
    ) -> ripdpi_proxy_runtime_adapter::model::config::QuicInitialMode {
        self.udp.payload_classifier.quic_mode_for_version(version)
    }
    pub(in crate::runtime) fn udp_quic_observation_enabled(&self) -> bool {
        self.has_socket_lua() || self.udp.payload_classifier.observes_quic()
    }
    pub(in crate::runtime) fn classify_udp_payload(&self, payload: &[u8]) -> UdpPayloadInfo {
        runtime_classify_udp_payload(&self.udp.payload_classifier, payload)
    }
    pub(in crate::runtime) fn udp_flow_limit(&self) -> usize {
        self.udp.flow_limit
    }
    pub(in crate::runtime) fn udp_flow_at_capacity(
        flow_exists: bool,
        active_flow_count: usize,
        flow_limit: usize,
    ) -> bool {
        udp_flow_at_capacity(flow_exists, active_flow_count, flow_limit)
    }
    pub(in crate::runtime) fn udp_flow_group_policy(
        &self,
        group_index: usize,
        egress: DestinationEgress,
    ) -> Option<UdpFlowGroupPolicy> {
        if egress == DestinationEgress::Block {
            return None;
        }
        let group = udp_group_settings_with(&self.udp.group_settings, group_index)?;
        Some(UdpFlowGroupPolicy {
            socket: RuntimeUdpSocketSettings { bind_low_port: group.socket.bind_low_port },
            packet: runtime_udp_packet_settings(group.packet),
            source_rebind: RuntimeUdpSourceRebindPolicy { after_handshake: group.source_rebind.after_handshake },
            execution_family: group.execution_family,
            upstream_socks_addr: (egress == DestinationEgress::Tunneled).then_some(group.upstream_socks_addr).flatten(),
            connect_timeout: group.connect_timeout,
        })
    }
    pub(in crate::runtime) fn should_rebind_udp_flow_source_port(
        policy: RuntimeUdpSourceRebindPolicy,
        quic_migrated: bool,
        round_count: u32,
        inbound_payload: &[u8],
    ) -> bool {
        should_rebind_udp_source_port_with(policy.into_adapter(), quic_migrated, round_count, inbound_payload)
    }
}
