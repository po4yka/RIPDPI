use super::*;

#[derive(Clone)]
pub(super) struct RelayContext {
    group_settings: RelayGroupSettingsTable,
    host_extractor: PayloadHostExtractor,
    first_response: FirstResponseSettings,
    first_outbound_payload_policy: FirstOutboundPayloadPolicy,
    first_response_exchange_policy: RuntimeFirstResponseExchangePolicy,
    ws_tunnel_settings: WsTunnelSettings,
    ws_transport: std::sync::Arc<dyn WsTransport>,
}

impl RelayContext {
    pub(super) fn new(
        config: &RuntimeConfig,
        group_settings: RelayGroupSettingsTable,
        host_extractor: PayloadHostExtractor,
        first_response: FirstResponseSettings,
        first_outbound_payload_policy: FirstOutboundPayloadPolicy,
        ws_tunnel_settings: WsTunnelSettings,
        ws_transport: std::sync::Arc<dyn WsTransport>,
    ) -> Self {
        let RuntimeResponseProjection { first_response_exchange_policy } = runtime_response_projection(config);
        Self {
            group_settings,
            host_extractor,
            first_response,
            first_outbound_payload_policy,
            first_response_exchange_policy,
            ws_tunnel_settings,
            ws_transport,
        }
    }
}

impl RuntimeState {
    pub(in crate::runtime) fn relay_group(&self, group_index: usize) -> io::Result<RuntimeRelayGroupSettings> {
        relay_group_settings_with(&self.relay.group_settings, group_index)
            .map(RuntimeRelayGroupSettings::from_adapter)
            .ok_or_else(|| io::Error::new(io::ErrorKind::NotFound, "missing desync group"))
    }
    pub(in crate::runtime) fn relay_rotation_seed(
        &self,
        group_index: usize,
    ) -> io::Result<Option<RuntimeRelayRotationSeed>> {
        tcp_rotation_seed_with(&self.relay.group_settings, group_index)
    }
    pub(in crate::runtime) fn relay_first_response_buffer_size(&self) -> usize {
        self.relay.first_response.buffer_size
    }
    pub(in crate::runtime) fn relay_first_response_boundary_tracker(
        &self,
        request: &[u8],
    ) -> RuntimeFirstResponseBoundaryTracker {
        runtime_first_response_boundary_tracker(request, self.relay.first_response)
    }
    pub(in crate::runtime) fn relay_first_response_timeout(
        &self,
        tls_partial: &RuntimeFirstResponseBoundaryTracker,
    ) -> Option<Duration> {
        first_response_timeout(self.relay.first_response, tls_partial.active())
    }
    pub(in crate::runtime) fn relay_first_response_timeout_count_limit(&self) -> i32 {
        first_response_timeout_count_limit(self.relay.first_response)
    }
    pub(in crate::runtime) fn relay_first_response_reports_timeout_failure(&self) -> bool {
        self.relay.first_response.timeout_ms != 0
    }
    pub(in crate::runtime) fn start_relay_rotation_round(
        &self,
        rotation: &mut CircularTcpRotationController,
        progress: RuntimeOutboundProgress,
        payload: &[u8],
        retrans_baseline: Option<u32>,
        host: Option<&str>,
        target: Option<SocketAddr>,
    ) {
        rotation.start_round(
            self.relay.first_response,
            progress.round,
            progress.stream_start,
            payload,
            retrans_baseline,
            host,
            target,
        );
    }
    pub(in crate::runtime) fn append_relay_rotation_request_chunk(
        &self,
        rotation: &mut CircularTcpRotationController,
        round: u32,
        payload: &[u8],
    ) {
        rotation.append_request_chunk(self.relay.first_response, round, payload);
    }
    pub(in crate::runtime) fn first_outbound_payload_buffer_size(&self) -> usize {
        self.relay.first_outbound_payload_policy.buffer_size
    }
    pub(in crate::runtime) fn first_response_exchange_required(&self) -> io::Result<bool> {
        runtime_first_response_exchange_required(self.relay.first_response_exchange_policy, |trigger| {
            Ok(PolicySelectionPort::supports_trigger(self.control.services(), trigger))
        })
    }
    pub(in crate::runtime) fn primary_tcp_strategy_family(&self, group_index: usize) -> Option<&'static str> {
        primary_tcp_strategy_family_with(&self.relay.group_settings, group_index)
    }
    pub(in crate::runtime) fn extract_relay_payload_host(&self, payload: &[u8]) -> Option<String> {
        extract_payload_host_with(&self.relay.host_extractor, payload)
    }
    pub(in crate::runtime) fn classify_relay_connection_freeze(
        stall: RuntimeFreezeStallPoint,
        timeouts: RuntimeRelayTimeouts,
    ) -> RuntimeClassifiedFailure {
        runtime_classify_relay_connection_freeze(stall, timeouts.into_adapter())
    }
    pub(in crate::runtime) fn relay_timeouts(&self, group_index: usize) -> io::Result<RuntimeRelayTimeouts> {
        self.relay_group(group_index).map(|group| group.timeouts())
    }
    pub(in crate::runtime) fn should_ws_tunnel_first(&self, target: SocketAddr) -> Option<RuntimeTelegramDc> {
        runtime_should_ws_tunnel_first(target, &self.relay.ws_tunnel_settings)
    }
    pub(in crate::runtime) fn should_ws_tunnel_fallback(&self, target: SocketAddr) -> Option<RuntimeTelegramDc> {
        runtime_should_ws_tunnel_fallback(target, &self.relay.ws_tunnel_settings)
    }
    pub(in crate::runtime) fn ws_tunnel_config(&self, resolved_addr: Option<SocketAddr>) -> RuntimeWsTunnelConfig {
        runtime_ws_tunnel_config(&self.relay.ws_tunnel_settings, resolved_addr)
    }
    pub(in crate::runtime) fn classify_mtproto_seed(&self, seed: &[u8]) -> WsSeedClassification {
        runtime_classify_mtproto_seed(self.relay.ws_transport.as_ref(), seed)
    }
    pub(in crate::runtime) fn open_ws_tunnel(
        &self,
        dc: RuntimeTelegramDc,
        config: &RuntimeWsTunnelConfig,
        should_cancel: &dyn Fn() -> bool,
    ) -> io::Result<Box<dyn ripdpi_ws_transport_port::PreparedWsTunnel>> {
        self.relay.ws_transport.open(dc.into_adapter(), config.as_adapter(), should_cancel)
    }
    pub(in crate::runtime) fn relay_ws_tunnel(
        &self,
        client: ClientStream,
        dc: RuntimeTelegramDc,
        seed_request: Vec<u8>,
        config: &RuntimeWsTunnelConfig,
        should_cancel: &dyn Fn() -> bool,
    ) -> io::Result<()> {
        runtime_relay_ws_tunnel(self.relay.ws_transport.as_ref(), client, dc, seed_request, config, should_cancel)
    }
    pub(in crate::runtime) fn note_telegram_dc_detected(&self, target: SocketAddr, dc: u8) {
        if let Some(telemetry) = self.control.telemetry() {
            telemetry.on_telegram_dc_detected(target, dc);
        }
    }
    pub(in crate::runtime) fn detect_telegram_dc(target: SocketAddr) -> Option<u8> {
        runtime_detect_telegram_dc(target)
    }
    pub(in crate::runtime) fn telegram_dc_host(dc: u8) -> String {
        runtime_telegram_dc_host(dc)
    }
    pub(in crate::runtime) fn telegram_dc_host_hint(&self, target: SocketAddr) -> Option<String> {
        let dc = Self::detect_telegram_dc(target)?;
        self.note_telegram_dc_detected(target, dc);
        Some(Self::telegram_dc_host(dc))
    }
    pub(in crate::runtime) fn note_ws_tunnel_escalation(&self, target: SocketAddr, dc: u8, success: bool) {
        if let Some(telemetry) = self.control.telemetry() {
            telemetry.on_ws_tunnel_escalation(target, dc, success);
        }
    }
    pub(in crate::runtime) fn ws_tunnel_fake_sni_active(&self) -> bool {
        self.relay.ws_tunnel_settings.allow_insecure_sni && self.relay.ws_tunnel_settings.fake_sni.is_some()
    }
    pub(in crate::runtime) fn note_ws_tunnel_fake_sni_active(&self, target: SocketAddr, dc: u8) {
        if let Some(telemetry) = self.control.telemetry() {
            telemetry.on_ws_tunnel_fake_sni_active(target, dc);
        }
    }
    pub(in crate::runtime) fn resolve_ws_tunnel_addr(
        &self,
        dc: RuntimeTelegramDc,
        should_cancel: &dyn Fn() -> bool,
    ) -> io::Result<SocketAddr> {
        let (host, port) = if let Some(route) = &self.relay.ws_tunnel_settings.worker_route {
            (route.host().to_owned(), route.port())
        } else {
            let host = dc
                .into_adapter()
                .ws_host()
                .ok_or_else(|| io::Error::new(io::ErrorKind::InvalidInput, "WS carrier requires a tunnelable DC"))?;
            (host, 443)
        };
        let resolved = self
            .dns_lookup(&host, self.relay.ws_tunnel_settings.protect_path.as_deref())?
            .first_address(false, should_cancel)?;
        Ok(SocketAddr::new(resolved.ip(), port))
    }
    pub(in crate::runtime) fn classify_first_outbound_payload(&self, payload: &[u8]) -> OutboundPayloadInfo {
        runtime_classify_first_outbound_payload(&self.relay.first_outbound_payload_policy, payload)
    }
    pub(in crate::runtime) fn first_outbound_request_assembler(
        hostname_policy: bool,
    ) -> ripdpi_proxy_runtime_adapter::protocol_payload::OutboundRequestAssembler {
        runtime_outbound_request_assembler(hostname_policy)
    }
    pub(in crate::runtime) fn build_probe_client_hello(domain: &str) -> Vec<u8> {
        runtime_build_probe_client_hello(domain)
    }
    pub(in crate::runtime) fn new_session_state() -> RuntimeSessionState {
        RuntimeSessionState(new_session_state())
    }
    pub(in crate::runtime) fn observe_session_inbound_payload(state: &mut RuntimeSessionState, payload: &[u8]) {
        observe_inbound_payload(&mut state.0, payload);
    }
    pub(in crate::runtime) fn session_has_inbound_payload(state: &RuntimeSessionState) -> bool {
        has_inbound_payload(&state.0)
    }
    pub(in crate::runtime) fn observe_session_outbound_payload(
        state: &mut RuntimeSessionState,
        payload: &[u8],
    ) -> RuntimeOutboundProgress {
        runtime_outbound_progress(observe_outbound_payload(&mut state.0, payload))
    }
    pub(in crate::runtime) fn observe_session_datagram_outbound_payload(
        state: &mut RuntimeSessionState,
        payload: &[u8],
    ) -> RuntimeOutboundProgress {
        runtime_outbound_progress(observe_datagram_outbound_payload(&mut state.0, payload))
    }
    pub(in crate::runtime) fn single_payload_progress(payload_size: usize) -> RuntimeOutboundProgress {
        RuntimeOutboundProgress { round: 1, payload_size, stream_start: 0, stream_end: payload_size.saturating_sub(1) }
    }
    pub(in crate::runtime) fn observe_session_first_response_payload(
        state: &mut RuntimeSessionState,
        payload: &[u8],
    ) -> bool {
        observe_first_response_payload(&mut state.0, payload)
    }
    pub(in crate::runtime) fn observe_session_retry_response_payload(state: &mut RuntimeSessionState, payload: &[u8]) {
        observe_retry_response_payload(&mut state.0, payload);
    }
    pub(in crate::runtime) fn outbound_payload_count_this_round(state: &RuntimeSessionState) -> usize {
        outbound_payload_count_this_round(&state.0)
    }
    pub(in crate::runtime) fn session_round_count(state: &RuntimeSessionState) -> u32 {
        state.0.round_count
    }
}
