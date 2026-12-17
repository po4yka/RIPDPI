use crate::sync::{Arc, AtomicBool, AtomicUsize, Ordering};
use crate::{SameSniProfileCaps, SameSniProfileGuard, SameSniProfileLimiter};
use ripdpi_proxy_runtime_adapter::model::session::TargetAddr;
use ripdpi_session_limit::{ExitIpSessionCaps, ExitIpSessionGuard, ExitIpSessionLimiter};
use ripdpi_ws_transport_port::ClientStream;
use std::collections::BTreeMap;
use std::io::{self, Read};
use std::net::{IpAddr, SocketAddr, TcpStream, UdpSocket};
use std::time::Duration;
use std::time::{SystemTime, UNIX_EPOCH};

use crate::runtime::state::model::config::{
    DelayedConnectSettings, FirstResponseSettings, ListenerSettings, NetworkReprobeSettings, ProxyHandshakeSettings,
    ProxyProtocolMode, RelayGroupSettingsTable, ResponseFailureEvidenceSettings, RoutePayloadMatcher, RuntimeConfig,
    RuntimeConfigProjection, TcpRouteConnectSettingsTable, TcpRouteSynDataSettings, UdpGroupSettingsTable,
    WarmupProbeSettings, WsTunnelSettings, connection_route_requests_direct_syn_data_tfo_with,
    delayed_route_matches_payload_with, ensure_default_ttl, first_response_timeout, first_response_timeout_count_limit,
    listener_settings, primary_tcp_strategy_family_with, relay_group_settings_with,
    route_group_uses_direct_syn_data_with, route_requires_delay_payload_with, runtime_config_projection_with_geo,
    should_rebind_udp_source_port_with, tcp_rotation_seed_with, tcp_route_connect_settings_with,
    udp_group_settings_with,
};
use crate::runtime::state::model::destination_routing::{DestinationEgress, DestinationRoutingEvaluator};
use crate::runtime::state::model::desync::{
    DesyncSendRequest, EvolutionAttempt, OutboundSendError, OutboundSendOutcome, RuntimeDesyncProjection,
    TcpDesyncExecutionContext, TcpDesyncExecutor, TcpExecutionDisposition, TcpExecutionReceipt, TcpFallbackReason,
    TcpOffsetMarkerBase, TcpStrategyFamily, TcpTerminalReason, UdpActionExecContext, UdpDesyncAction, UdpDesyncPlan,
    UdpDesyncPlanContext, UdpDesyncPlanRequest, UdpDesyncPlanner, UdpExecutionError, UdpExecutionOutcome,
    execute_udp_actions, execute_udp_payload_plan, plan_udp_actions_for_runtime, runtime_desync_projection,
    send_tcp_desync_payload,
};
use crate::runtime::state::model::failure::{
    RuntimeBlockSignal, RuntimeClassifiedFailure, RuntimeDnsTamperingEvidence, RuntimeFailureAction,
    RuntimeFailureClass, RuntimeFailureStage, RuntimeFreezeStallPoint, RuntimeProbeResult,
    runtime_block_signal_from_failure, runtime_classify_probe_connect_error, runtime_classify_probe_read_error,
    runtime_classify_probe_tls_response, runtime_classify_probe_write_error, runtime_classify_quic_probe,
    runtime_classify_relay_connection_freeze, runtime_classify_response_failure,
    runtime_classify_strategy_execution_failure, runtime_classify_transport_error,
    runtime_response_requires_dns_tampering_evidence,
};
use crate::runtime::state::model::payload::{
    RuntimeFirstResponseBoundaryTracker, runtime_first_response_boundary_tracker,
};
use crate::runtime::state::model::ports::{
    AdaptiveContextPort, AdaptiveFeedbackPort, DirectPathLearningObserver, DirectPathLearningPort, PolicyLearningPort,
    PolicySelectionPort, PreferredTargetSuppressionReason, RetryPacingPort,
};
use crate::runtime::state::model::response::{
    RuntimeFirstResponseExchangePolicy, RuntimeResponseProjection, runtime_failure_trigger_mask,
    runtime_first_response_exchange_required, runtime_response_projection,
};
#[cfg(test)]
use crate::runtime::state::model::response::{
    RuntimeTriggerEvent, runtime_response_trigger_flag, runtime_response_trigger_supported,
};
use crate::runtime::state::model::session::{
    ClientRequest, FirstOutboundPayloadPolicy, HttpConnectFailure, HttpConnectHead, OutboundPayloadInfo,
    ParsedSocks5UdpPacket, PayloadHostExtractor, ProxyReply, RuntimeSessionProjection, S_ATP_I4, S_ATP_I6, S_AUTH_BAD,
    S_AUTH_NONE, S_AUTH_USERPASS, S_ER_CONN, S_ER_GEN, S_ER_HOST, S_ER_NET, S_VER5, SocketType, UdpPacketParser,
    UdpPayloadClassifier, UdpPayloadInfo, extract_payload_host_with, has_inbound_payload, new_session_state,
    observe_datagram_outbound_payload, observe_first_response_payload, observe_inbound_payload,
    observe_outbound_payload, observe_retry_response_payload, outbound_payload_count_this_round,
    parse_shadowsocks_target, runtime_classify_udp_payload, runtime_parse_socks5_udp_packet_with_host,
    runtime_session_projection,
};
#[cfg(test)]
use crate::runtime::state::model::session::{encode_socks5_udp_packet, runtime_parse_socks5_udp_packet};
use crate::runtime::state::model::types::{
    RuntimeClientRequest, RuntimeConnectionRoute, RuntimeOutboundProgress, RuntimeProxyProtocolMode,
    RuntimeRelayGroupSettings, RuntimeRelayRotationSeed, RuntimeRelayTimeouts, RuntimeRetrySelectionPenalty,
    RuntimeRouteAdvance, RuntimeSessionError, RuntimeSessionState, RuntimeTransportProtocol,
    runtime_classify_first_outbound_payload, runtime_client_request, runtime_outbound_progress, runtime_session_error,
};
use crate::runtime::state::model::udp::{
    RuntimeUdpPacketSettings, RuntimeUdpSocketSettings, RuntimeUdpSourceRebindPolicy, UdpFlowGroupPolicy,
    runtime_udp_packet_settings,
};
use crate::runtime::state::model::ws::{
    RuntimeEncryptedDnsIpAnswers, RuntimeTelegramDc, RuntimeWsTunnelConfig, WsSeedClassification,
    runtime_classify_mtproto_seed, runtime_relay_ws_tunnel, runtime_should_ws_tunnel_fallback,
    runtime_should_ws_tunnel_first, runtime_ws_tunnel_config,
};
use ripdpi_proxy_runtime_adapter::model::proxy_config::{NetworkReprobeTracker, NetworkSnapshot, ProxyRuntimeContext};
use ripdpi_proxy_runtime_adapter::model::runtime_api::{
    EmbeddedProxyControl, ListenerAddress, RuntimeTelemetrySink, current_runtime_telemetry,
};
use ripdpi_proxy_runtime_adapter::model::services::GeoMatcher;
use ripdpi_proxy_runtime_adapter::model::services::{
    ReprobeResetHandle, RuntimeDecisionInputs, ServicesStateHandle, new_decision_engine, new_services_handle,
    reprobe_reset_handle,
};
use ripdpi_proxy_runtime_adapter::model::tcp_rotation::CircularTcpRotationController;
use ripdpi_proxy_runtime_adapter::raw_packet_requirements::{
    raw_packet_requirements, validate_ip_fragmentation_support,
};
use ripdpi_proxy_runtime_adapter::ws_bootstrap::ProxyDnsResolvers;
use ripdpi_ws_transport_port::WsTransport;
pub(super) const HANDSHAKE_TIMEOUT: Duration = Duration::from_secs(5);
pub(super) const UDP_FLOW_IDLE_TIMEOUT: Duration = Duration::from_secs(60);
#[derive(Clone)]
pub(super) struct RuntimeState {
    control: control::ControlContext,
    listener: listener::ListenerContext,
    handshake: handshake::HandshakeContext,
    routes: route_selection::RouteContext,
    desync: desync::DesyncContext,
    udp: udp::UdpContext,
    relay: relay::RelayContext,
    limits: limits::LimitsContext,
    silent_retries: silent_retries::SilentRetryContext,
}

#[derive(Clone, PartialEq, Eq)]
pub(super) struct RouteConnectPolicy {
    pub(super) tfo_enabled: bool,
    pub(super) upstream_socks_addr: Option<SocketAddr>,
    pub(super) pre_connect_rcvbuf: Option<u32>,
    pub(super) connect_timeout: Option<Duration>,
    pub(super) protect_path: Option<String>,
    pub(super) drop_sack: bool,
    pub(super) window_clamp: Option<u32>,
    pub(super) strip_timestamps: bool,
}

#[cfg(all(test, not(feature = "loom")))]
mod lua_tests;

mod control;
mod desync;
mod failure;
mod handshake;
pub(in crate::runtime) mod learning;
mod limits;
mod listener;
pub(in crate::runtime) mod model;
mod relay;
mod route_selection;
mod silent_retries;
mod udp;

pub(super) use limits::ClientSlotGuard;
pub(super) use listener::{close_rejected_client, is_device_local_target_for};

pub(in crate::runtime) fn now_epoch_ms() -> u64 {
    SystemTime::now().duration_since(UNIX_EPOCH).map_or_default(|duration| duration.as_millis() as u64)
}
impl RuntimeState {
    pub(super) fn validate_runtime_requirements(config: &RuntimeConfig) -> io::Result<()> {
        Self::validate_window_settings(config)?;
        Self::validate_upstream_socks_auth(config)?;
        validate_ip_fragmentation_support(&raw_packet_requirements(config))?;
        let listen = &config.network.listen;
        Self::validate_listener_auth(config, listen.unix_path.is_none().then_some(listen.listen_ip))
    }
    fn validate_window_settings(config: &RuntimeConfig) -> io::Result<()> {
        for group in &config.groups {
            if group.actions.wsize.is_some_and(|window| window.receive_buffer_size().is_none())
                || group.actions.window_clamp.is_some_and(|clamp| clamp == 0 || clamp > i32::MAX as u32)
            {
                return Err(io::Error::new(io::ErrorKind::InvalidInput, "TCP window request exceeds the socket range"));
            }
        }
        Ok(())
    }
    pub(super) fn validate_listener_auth(config: &RuntimeConfig, bound_ip: Option<IpAddr>) -> io::Result<()> {
        let token = config.network.listen.auth_token.as_deref();
        if token.is_none_or(|value| value.trim().is_empty()) {
            match bound_ip {
                None => {
                    return Err(io::Error::new(
                        io::ErrorKind::PermissionDenied,
                        "unix proxy listener requires auth token",
                    ));
                }
                Some(ip) if !ip.is_loopback() => {
                    return Err(io::Error::new(
                        io::ErrorKind::PermissionDenied,
                        "non-loopback proxy listener requires auth token",
                    ));
                }
                Some(_) => {}
            }
        }
        if token.is_some()
            && matches!(
                ripdpi_proxy_runtime_adapter::model::config::proxy_protocol_mode(config),
                ProxyProtocolMode::Transparent
                    | ProxyProtocolMode::Mixed { shadowsocks_enabled: true }
                    | ProxyProtocolMode::BytePrefixed { shadowsocks_enabled: true }
            )
        {
            return Err(io::Error::new(
                io::ErrorKind::InvalidInput,
                "proxy auth token is incompatible with listener mode",
            ));
        }
        if token.is_some_and(|value| value.is_empty() || value.len() > u8::MAX as usize)
            && matches!(
                ripdpi_proxy_runtime_adapter::model::config::proxy_protocol_mode(config),
                ProxyProtocolMode::Mixed { shadowsocks_enabled: false }
                    | ProxyProtocolMode::BytePrefixed { shadowsocks_enabled: false }
            )
        {
            return Err(io::Error::new(io::ErrorKind::InvalidInput, "socks5 auth token must contain 1..=255 bytes"));
        }
        Ok(())
    }
    pub(super) fn listener_bind_addr(config: &RuntimeConfig) -> SocketAddr {
        listener_settings(config).bind_addr
    }
    pub(super) fn ensure_config_default_ttl(
        config: &mut RuntimeConfig,
        detect_default_ttl: impl FnOnce() -> io::Result<u8>,
    ) -> io::Result<()> {
        ensure_default_ttl(config, detect_default_ttl)
    }
    pub(super) fn new(
        config: RuntimeConfig,
        control: Option<std::sync::Arc<EmbeddedProxyControl>>,
        ws_transport: std::sync::Arc<dyn WsTransport>,
    ) -> io::Result<Self> {
        Self::validate_window_settings(&config)?;
        Self::validate_upstream_socks_auth(&config)?;
        let telemetry = control.as_ref().and_then(|c| c.telemetry_sink()).or_else(current_runtime_telemetry);
        let runtime_context = control.as_ref().and_then(|c| c.runtime_context());
        let lua_strategies =
            ripdpi_proxy_runtime_adapter::desync_platform::SocketLuaStrategies::load(runtime_context.as_ref())?;

        let handle = new_services_handle(config.clone(), telemetry.clone(), runtime_context.clone());
        let decision_engine = new_decision_engine(&handle);
        // Compute the per-runtime decision snapshot once at startup. The
        // snapshot derivation today is byte-identical to the previous
        // direct call (the engine is a delegating facade) — see the engine
        // crate's parity test. Telemetry sinks observe it via
        // `on_runtime_decision_snapshot`; pre-versioned sinks fall through
        // to the trait's default no-op.
        let runtime_decision = decision_engine.decide_runtime(&RuntimeDecisionInputs {
            config: None,
            context: runtime_context.as_ref(),
            network_scope_key: None,
        });
        if let Some(ref sink) = telemetry {
            sink.on_runtime_decision_snapshot(&runtime_decision.snapshot);
        }
        Ok(Self::compose(&config, handle, telemetry, runtime_context, control, lua_strategies, ws_transport))
    }

    fn compose(
        config: &RuntimeConfig,
        services: ServicesStateHandle,
        telemetry: Option<std::sync::Arc<dyn RuntimeTelemetrySink>>,
        runtime_context: Option<ProxyRuntimeContext>,
        control: Option<std::sync::Arc<EmbeddedProxyControl>>,
        lua_strategies: Option<std::sync::Arc<ripdpi_proxy_runtime_adapter::desync_platform::SocketLuaStrategies>>,
        ws_transport: std::sync::Arc<dyn WsTransport>,
    ) -> Self {
        let geo_matcher = crate::runtime::state::model::geo::load_runtime_geo_matcher(config);
        let RuntimeConfigProjection {
            listener_settings,
            handshake_settings,
            delayed_connect_settings,
            network_reprobe_settings,
            mut ws_tunnel_settings,
            warmup_probe_settings,
            route_syn_data_settings,
            route_connect_settings,
            udp_group_settings,
            route_payload_matcher,
            udp_flow_limit,
            relay_group_settings,
            relay_first_response,
            response_failure_evidence_settings,
        } = runtime_config_projection_with_geo(config, geo_matcher.clone());
        fill_ws_protect_path_from_context(&mut ws_tunnel_settings, runtime_context.as_ref());
        let RuntimeSessionProjection {
            udp_packet_parser,
            udp_payload_classifier,
            relay_host_extractor,
            first_outbound_payload_policy,
        } = runtime_session_projection(config);
        Self {
            listener: listener::ListenerContext::new(listener_settings),
            handshake: handshake::HandshakeContext::new(handshake_settings, delayed_connect_settings),
            routes: route_selection::RouteContext::new(
                config,
                route_syn_data_settings,
                route_connect_settings,
                route_payload_matcher,
                geo_matcher,
            ),
            desync: desync::DesyncContext::new(config, lua_strategies),
            udp: udp::UdpContext::new(udp_group_settings, udp_flow_limit, udp_packet_parser, udp_payload_classifier),
            relay: relay::RelayContext::new(
                config,
                relay_group_settings,
                relay_host_extractor,
                relay_first_response,
                first_outbound_payload_policy,
                ws_tunnel_settings,
                ws_transport,
            ),
            limits: limits::LimitsContext::new(runtime_context.as_ref()),
            silent_retries: silent_retries::SilentRetryContext::default(),
            control: control::ControlContext::new(
                services,
                telemetry,
                runtime_context,
                control,
                network_reprobe_settings,
                warmup_probe_settings,
                response_failure_evidence_settings,
            ),
        }
    }

    #[cfg(test)]
    pub(in crate::runtime) fn test_services(&self) -> &ServicesStateHandle {
        self.control.services()
    }
    #[cfg(test)]
    pub(in crate::runtime) fn test(config: RuntimeConfig) -> Self {
        Self::test_with_context(config, None)
    }
    #[cfg(test)]
    pub(in crate::runtime) fn test_with_context(
        config: RuntimeConfig,
        runtime_context: Option<ProxyRuntimeContext>,
    ) -> Self {
        Self::test_with_telemetry_and_context(config, None, runtime_context)
    }
    #[cfg(test)]
    pub(in crate::runtime) fn test_with_telemetry(
        config: RuntimeConfig,
        telemetry: Option<std::sync::Arc<dyn RuntimeTelemetrySink>>,
    ) -> Self {
        Self::test_with_telemetry_and_context(config, telemetry, None)
    }
    #[cfg(test)]
    pub(in crate::runtime) fn test_with_control(
        config: RuntimeConfig,
        control: std::sync::Arc<EmbeddedProxyControl>,
    ) -> Self {
        Self::new(config, Some(control), std::sync::Arc::new(ripdpi_ws_tunnel::TelegramWsTransport))
            .expect("test runtime config")
    }
    #[cfg(test)]
    pub(in crate::runtime) fn test_with_telemetry_and_context(
        config: RuntimeConfig,
        telemetry: Option<std::sync::Arc<dyn RuntimeTelemetrySink>>,
        runtime_context: Option<ProxyRuntimeContext>,
    ) -> Self {
        let handle = new_services_handle(config.clone(), telemetry.clone(), runtime_context.clone());
        let lua_strategies =
            ripdpi_proxy_runtime_adapter::desync_platform::SocketLuaStrategies::load(runtime_context.as_ref())
                .expect("test Lua config");
        let ws_transport = std::sync::Arc::new(ripdpi_ws_tunnel::TelegramWsTransport);
        Self::compose(&config, handle, telemetry, runtime_context, None, lua_strategies, ws_transport)
    }
}

/// Android VPN mode hands the proxy its protect endpoint only through the runtime context;
/// without it the WS tunnel would dial Telegram through the TUN.
fn fill_ws_protect_path_from_context(settings: &mut WsTunnelSettings, runtime_context: Option<&ProxyRuntimeContext>) {
    if settings.protect_path.is_none() {
        settings.protect_path = runtime_context.and_then(|context| context.protect_path.clone());
    }
}

#[cfg(test)]
mod state_coverage_tests {
    use super::*;
    use ripdpi_proxy_runtime_adapter::desync_platform::{TcpExecutionReceipt, TcpTerminalReason};
    use ripdpi_proxy_runtime_adapter::failure::{ClassifiedFailure, FailureAction, FailureClass, FailureStage};
    use ripdpi_proxy_runtime_adapter::model::config::DesyncGroup;
    use std::io::Cursor;
    use std::net::{IpAddr, Ipv4Addr, Ipv6Addr};
    use std::sync::atomic::{AtomicU64, Ordering as AtomicOrdering};

    fn state() -> RuntimeState {
        RuntimeState::test(RuntimeConfig::default())
    }

    #[derive(Default)]
    struct CountingTelemetry {
        bytes: AtomicU64,
    }

    impl RuntimeTelemetrySink for CountingTelemetry {
        fn on_listener_started(&self, _bind_addr: ListenerAddress, _max_clients: usize, _group_count: usize) {}

        fn on_listener_stopped(&self) {}

        fn on_client_accepted(&self) {}

        fn on_client_finished(&self) {}

        fn on_client_error(&self, _error: &io::Error) {}

        fn on_route_selected(
            &self,
            _target: SocketAddr,
            _group_index: usize,
            _host: Option<&str>,
            _phase: &'static str,
        ) {
        }

        fn on_failure_classified(&self, _target: SocketAddr, _failure: &ClassifiedFailure, _host: Option<&str>) {}

        fn on_route_advanced(
            &self,
            _target: SocketAddr,
            _from_group: usize,
            _to_group: usize,
            _trigger: u32,
            _host: Option<&str>,
        ) {
        }

        fn on_host_autolearn_state(
            &self,
            _enabled: bool,
            _learned_host_count: usize,
            _penalized_host_count: usize,
            _blocked_host_count: usize,
            _last_block_signal: Option<&str>,
            _last_block_provider: Option<&str>,
        ) {
        }

        fn on_host_autolearn_event(&self, _action: &'static str, _host: Option<&str>, _group_index: Option<usize>) {}

        fn on_upstream_application_bytes_forwarded(&self, bytes: u64, _epoch_ms: u64) {
            self.bytes.fetch_add(bytes, AtomicOrdering::Relaxed);
        }
    }

    #[test]
    fn upstream_application_send_result_records_partial_strategy_execution_bytes() {
        let telemetry = std::sync::Arc::new(CountingTelemetry::default());
        let state = RuntimeState::test_with_telemetry(RuntimeConfig::default(), Some(telemetry.clone()));
        let result = Err(OutboundSendError::StrategyExecution {
            action: "split",
            strategy_family: "tls_record_split",
            fallback: None,
            bytes_committed: 37,
            payload_commit_uncertain: false,
            source_errno: None,
            execution_receipt: test_strategy_execution_receipt("tls_record_split", 37),
            source: io::Error::new(io::ErrorKind::BrokenPipe, "partial write"),
        });

        state.note_upstream_application_send_result(&result);

        assert_eq!(telemetry.bytes.load(AtomicOrdering::Relaxed), 37);
    }

    #[test]
    fn upstream_application_send_result_records_partial_transport_bytes() {
        let telemetry = std::sync::Arc::new(CountingTelemetry::default());
        let state = RuntimeState::test_with_telemetry(RuntimeConfig::default(), Some(telemetry.clone()));
        let result = Err(OutboundSendError::transport(io::Error::new(io::ErrorKind::BrokenPipe, "partial write"))
            .with_execution_receipt(*test_strategy_execution_receipt("split", 37)));
        state.note_upstream_application_send_result(&result);
        assert_eq!(telemetry.bytes.load(AtomicOrdering::Relaxed), 37);
    }

    fn test_strategy_execution_receipt(
        strategy_family: &'static str,
        bytes_committed: usize,
    ) -> Box<TcpExecutionReceipt> {
        Box::new(TcpExecutionReceipt::failed_strategy_execution(
            Some(strategy_family),
            0,
            0,
            0,
            0,
            bytes_committed,
            TcpTerminalReason::StrategyExecution,
        ))
    }

    #[test]
    fn runtime_context_configures_selected_profile_cap_without_changing_exit_ip_cap() {
        let mut caps = BTreeMap::new();
        caps.insert("firefox_stable".to_string(), 2);
        let context = ProxyRuntimeContext {
            connection_concurrency: Some(
                ripdpi_proxy_runtime_adapter::model::proxy_config::ProxyConnectionConcurrencyPolicy {
                    selected_profile_id: "firefox_stable".to_string(),
                    per_profile_caps: caps,
                },
            ),
            ..ProxyRuntimeContext::default()
        };
        let state = RuntimeState::test_with_context(RuntimeConfig::default(), Some(context));

        let first = state.try_acquire_owned_sni_session("Example.COM.").expect("first profile slot");
        let second = state.try_acquire_owned_sni_session("example.com").expect("second profile slot");
        assert!(state.try_acquire_owned_sni_session("example.com").is_none());
        let pass_through = (0..8)
            .map(|_| state.try_acquire_pass_through_sni_session("example.com").expect("pass-through slot"))
            .collect::<Vec<_>>();
        assert!(state.try_acquire_pass_through_sni_session("example.com").is_none());
        let exit_ip = IpAddr::V4(Ipv4Addr::new(198, 51, 100, 7));
        let exit_guard = state.try_acquire_exit_session(exit_ip).expect("exit-IP admission remains independent");
        drop((first, second, pass_through, exit_guard));
    }

    #[test]
    fn ws_tunnel_uses_the_runtime_context_protect_path_in_vpn_mode() {
        let context =
            ProxyRuntimeContext { protect_path: Some("/data/vp-test".to_string()), ..ProxyRuntimeContext::default() };
        let control = std::sync::Arc::new(EmbeddedProxyControl::new_with_context(None, Some(context)));
        let vpn = RuntimeState::test_with_control(RuntimeConfig::default(), control);
        let proxy_mode = RuntimeState::test_with_control(
            RuntimeConfig::default(),
            std::sync::Arc::new(EmbeddedProxyControl::new_with_context(None, None)),
        );

        assert_eq!(vpn.ws_tunnel_config(None).as_adapter().protect_path.as_deref(), Some("/data/vp-test"));
        assert_eq!(proxy_mode.ws_tunnel_config(None).as_adapter().protect_path, None);
    }

    #[test]
    fn state_facade_covers_listener_handshake_session_and_udp_helpers() {
        let state = state();
        assert!(RuntimeState::listener_bind_addr(&RuntimeConfig::default()).port() > 0);
        assert!(RuntimeState::validate_runtime_requirements(&RuntimeConfig::default()).is_ok());
        let mut ttl_config = RuntimeConfig::default();
        ttl_config.network.default_ttl = 0;
        RuntimeState::ensure_config_default_ttl(&mut ttl_config, || Ok(77)).expect("default ttl detected");
        assert_eq!(ttl_config.network.default_ttl, 77);

        assert!(state.listener_client_capacity() > 0);
        assert!(state.listener_route_group_count() > 0);
        let slot = state.acquire_client_slot(1).expect("slot available");
        assert!(state.acquire_client_slot(1).is_none());
        drop(slot);
        assert!(state.acquire_client_slot(1).is_some());

        assert!(matches!(state.proxy_protocol_mode(), RuntimeProxyProtocolMode::BytePrefixed { .. }));
        assert_eq!(state.proxy_auth_token(), None);
        let _ = state.udp_associate_enabled();
        assert_eq!(state.handshake_protect_path(), None);
        assert!(!state.delayed_connect_enabled());
        assert!(state.delayed_connect_buffer_size() > 0);
        assert!(RuntimeState::upstream_socks_connect_succeeded(&[S_VER5, 0, 0, S_ATP_I4, 127, 0, 0, 1, 0, 80]));
        // Reply VER must be SOCKS5 even when REP signals success.
        assert!(!RuntimeState::upstream_socks_connect_succeeded(&[0x04, 0, 0, S_ATP_I4, 127, 0, 0, 1, 0, 80]));
        assert!(RuntimeState::upstream_socks_connect_succeeded(&[S_VER5, 0, 0, 1, 127, 0, 0, 1, 0, 1]));
        assert_eq!(RuntimeState::socks5_auth_selection(None, &[S_AUTH_NONE]), ([S_VER5, S_AUTH_NONE], true));
        assert!(RuntimeState::socks5_auth_selection(Some("token"), &[S_AUTH_USERPASS]).1);
        assert!(RuntimeState::is_socks5_version(S_VER5));
        assert_eq!(RuntimeState::socks5_fixed_address_tail_len(S_ATP_I4), Some(6));
        assert_eq!(RuntimeState::socks5_fixed_address_tail_len(S_ATP_I6), Some(18));
        assert!(RuntimeState::is_socks5_domain_address_type(0x03));
        assert!(ripdpi_proxy_runtime_adapter::model::session::ProxyReply::socks4(true).as_bytes().len() >= 8);
        assert!(
            ripdpi_proxy_runtime_adapter::model::session::ProxyReply::socks5(
                0,
                SocketAddr::new(IpAddr::V4(Ipv4Addr::LOCALHOST), 80)
            )
            .as_bytes()
            .starts_with(&[S_VER5, 0])
        );
        assert!(
            ripdpi_proxy_runtime_adapter::model::session::ProxyReply::http_connect(true)
                .as_bytes()
                .starts_with(b"HTTP/1.1 200")
        );
        assert!(
            ripdpi_proxy_runtime_adapter::model::session::encode_upstream_socks_connect(SocketAddr::new(
                IpAddr::V6(Ipv6Addr::LOCALHOST),
                443
            ))
            .starts_with(&[S_VER5, 1, 0])
        );
        let mut socks_reply = Cursor::new([S_VER5, 0, 0, S_ATP_I4, 127, 0, 0, 1, 0, 80]);
        assert!(
            ripdpi_proxy_runtime_adapter::model::session::read_upstream_socks_reply(&mut socks_reply)
                .expect("read reply")
                .starts_with(&[S_VER5, 0])
        );
        assert!(state.resolve_proxy_name("localhost", SocketType::Stream).is_some());
        assert!(state.resolve_handshake_name("localhost", std::time::Instant::now() + HANDSHAKE_TIMEOUT).is_some());
        assert!(
            RuntimeState::parse_http_connect_client_request(
                super::HttpConnectHead::parse(b"CONNECT 127.0.0.1:443 HTTP/1.1\r\nHost: 127.0.0.1:443\r\n\r\n")
                    .expect("HTTP head"),
                |host| host.parse::<IpAddr>().ok().map(|ip| SocketAddr::new(ip, 0))
            )
            .is_ok()
        );
        assert!(
            state
                .parse_shadowsocks_target(&[S_ATP_I4, 127, 0, 0, 1, 0, 80], |_| None)
                .expect("valid address")
                .is_some()
        );

        let mut session = RuntimeState::new_session_state();
        assert!(!RuntimeState::session_has_inbound_payload(&session));
        RuntimeState::observe_session_inbound_payload(&mut session, b"hello");
        assert!(RuntimeState::session_has_inbound_payload(&session));
        let progress = RuntimeState::observe_session_outbound_payload(&mut session, b"GET / HTTP/1.1\r\n\r\n");
        assert_eq!(progress.payload_size, 18);
        assert_eq!(RuntimeState::single_payload_progress(7).payload_size, 7);
        RuntimeState::observe_session_datagram_outbound_payload(&mut session, b"payload");
        RuntimeState::observe_session_first_response_payload(&mut session, b"HTTP/1.1 200 OK\r\n\r\n");
        RuntimeState::observe_session_retry_response_payload(&mut session, b"HTTP/1.1 403 Forbidden\r\n\r\n");
        let _ = RuntimeState::outbound_payload_count_this_round(&session);
        assert!(RuntimeState::session_round_count(&session) > 0);

        let udp_payload = b"\0\0\0\x01\x7f\0\0\x01\0\x35abc";
        let parsed = state
            .parse_socks5_udp_packet(udp_payload, |host, _socket_type| {
                host.parse::<IpAddr>().ok().map(|ip| SocketAddr::new(ip, 0))
            })
            .expect("parse udp packet");
        assert_eq!(parsed.1, b"abc");
        assert!(RuntimeState::encode_socks5_udp_packet(parsed.0, parsed.1).ends_with(b"abc"));
        assert_eq!(state.classify_udp_payload(b"").host, None);
        assert!(state.udp_flow_limit() > 0);
        assert!(ripdpi_proxy_runtime_adapter::model::config::udp_flow_at_capacity(
            false,
            state.udp_flow_limit(),
            state.udp_flow_limit()
        ));
        let udp_policy = state.udp_flow_group_policy(0, DestinationEgress::Tunneled).expect("udp policy");
        assert!(!RuntimeState::should_rebind_udp_flow_source_port(udp_policy.source_rebind, false, 0, b""));
    }

    #[test]
    fn socks5_reply_code_for_kind_maps_each_connect_failure() {
        use std::io::ErrorKind;

        assert_eq!(RuntimeState::socks5_reply_code_for_kind(ErrorKind::ConnectionRefused), S_ER_CONN);
        assert_eq!(RuntimeState::socks5_reply_code_for_kind(ErrorKind::HostUnreachable), S_ER_HOST);
        assert_eq!(RuntimeState::socks5_reply_code_for_kind(ErrorKind::NetworkUnreachable), S_ER_NET);
        assert_eq!(RuntimeState::socks5_reply_code_for_kind(ErrorKind::TimedOut), S_ER_GEN);
        assert_eq!(RuntimeState::socks5_reply_code_for_kind(ErrorKind::WouldBlock), S_ER_GEN);
        // Unclassified kinds fall back to general failure.
        assert_eq!(RuntimeState::socks5_reply_code_for_kind(ErrorKind::PermissionDenied), S_ER_GEN);
        assert_eq!(RuntimeState::socks5_reply_code_for_kind(ErrorKind::Other), S_ER_GEN);
    }

    #[test]
    fn state_facade_covers_routing_relay_warmup_and_failure_helpers() {
        let state = state();
        let target = SocketAddr::new(IpAddr::V4(Ipv4Addr::LOCALHOST), 443);
        let route = RuntimeConnectionRoute { group_index: 0, attempted_mask: 1, route_advances: 0 };
        let failure = ClassifiedFailure::new(
            FailureClass::TcpReset,
            FailureStage::FirstResponse,
            FailureAction::RetryWithMatchingGroup,
            "reset",
        );

        assert!(state.route_requires_delay_payload(0).is_ok());
        assert!(state.delayed_route_matches_payload(
            0,
            target,
            b"GET / HTTP/1.1\r\nHost: example.com\r\n\r\n",
            Some("example.com")
        ));
        assert!(!state.route_uses_direct_syn_data_tfo(&route, Some(b"GET / HTTP/1.1\r\n\r\n")));
        let policy = state
            .route_connect_policy(0, Some(b"GET / HTTP/1.1\r\n\r\n"), true, DestinationEgress::Tunneled)
            .expect("route policy");
        assert!(policy.connect_timeout.is_some());
        assert!(
            state
                .select_initial_route(
                    target,
                    Some(b"GET / HTTP/1.1\r\n\r\n"),
                    None,
                    true,
                    RuntimeTransportProtocol::Tcp
                )
                .is_some()
        );
        assert!(
            state
                .select_next_route(
                    &route,
                    target,
                    Some(b"GET / HTTP/1.1\r\n\r\n"),
                    None,
                    RuntimeTransportProtocol::Tcp,
                    ripdpi_proxy_runtime_adapter::model::config::DETECT_CONNECT,
                    false,
                    None,
                )
                .is_none()
        );
        let connect_trigger = ripdpi_proxy_runtime_adapter::model::config::DETECT_CONNECT;
        let _ = state.runtime_supports_trigger(connect_trigger);
        let _ = state.retry_trigger_for_failure(&failure);
        assert!(ripdpi_proxy_runtime_adapter::failure::should_track_strategy_target(target));
        state.note_block_signal_for_failure(Some("example.com"), &failure, None);
        state.note_block_signal("example.com", RuntimeBlockSignal::TcpReset, None, true);
        assert!(
            state
                .advance_route(
                    &route,
                    RuntimeRouteAdvance {
                        dest: target,
                        payload: Some(b"GET / HTTP/1.1\r\n\r\n"),
                        transport: RuntimeTransportProtocol::Tcp,
                        trigger: connect_trigger,
                        can_reconnect: false,
                        host: Some("example.com".to_string()),
                        penalize_strategy_failure: true,
                        retry_penalties: None,
                    },
                )
                .is_ok()
        );
        state.store_udp_route_hint(target, route.group_index, route.attempted_mask, Some("example.com".to_string()));

        assert!(state.relay_group(0).is_ok());
        assert!(state.relay_rotation_seed(0).is_ok());
        assert!(state.relay_first_response_buffer_size() > 0);
        let tracker = state.relay_first_response_boundary_tracker(b"GET / HTTP/1.1\r\n\r\n");
        let _ = state.relay_first_response_timeout(&tracker);
        assert!(state.relay_first_response_timeout_count_limit() >= 0);
        let _ = state.relay_first_response_reports_timeout_failure();
        assert!(state.first_outbound_payload_buffer_size() > 0);
        assert!(state.first_response_exchange_required().is_ok());
        assert!(state.primary_tcp_strategy_family(0).is_none_or(|family| !family.is_empty()));
        assert_eq!(
            state.extract_relay_payload_host(b"GET / HTTP/1.1\r\nHost: example.com\r\n\r\n"),
            Some("example.com".to_string())
        );
        assert_eq!(
            RuntimeState::classify_relay_connection_freeze(
                RuntimeFreezeStallPoint {
                    direction: crate::runtime::state::model::failure::RuntimeStallDirection::Upload,
                    bytes: 10,
                    tls_records: None,
                    post_handshake: false,
                },
                RuntimeRelayTimeouts { freeze_window_ms: 100, freeze_min_bytes: 10, freeze_max_stalls: 2 },
            )
            .class,
            FailureClass::ConnectionFreeze
        );
        assert!(state.relay_timeouts(0).is_ok());

        assert!(matches!(
            RuntimeState::classify_probe_connect_error(&io::Error::new(io::ErrorKind::TimedOut, "timeout")),
            RuntimeProbeResult::DpiFailure(_)
        ));
        assert!(matches!(
            RuntimeState::classify_probe_write_error(&io::Error::new(io::ErrorKind::ConnectionReset, "reset")),
            RuntimeProbeResult::DpiFailure(_)
        ));
        assert!(matches!(
            RuntimeState::classify_probe_read_error(&io::Error::new(io::ErrorKind::UnexpectedEof, "eof")),
            RuntimeProbeResult::DpiFailure(_)
        ));
        assert_eq!(
            RuntimeState::classify_probe_tls_response([0x16, 0x03, 0x03, 0, 1], Some(0x02)),
            RuntimeProbeResult::Success
        );
        assert!(state.warmup_probe_response_buffer_size() > 0);
        assert!(!state.warmup_probe_scheduler_enabled());
        assert_eq!(
            ripdpi_proxy_runtime_adapter::failure::classify_warmup_send_error(&io::Error::new(
                io::ErrorKind::BrokenPipe,
                "closed"
            ))
            .class,
            FailureClass::TcpReset
        );
        assert_eq!(
            ripdpi_proxy_runtime_adapter::failure::classify_warmup_first_response_error(&io::Error::new(
                io::ErrorKind::TimedOut,
                "timeout"
            ))
            .class,
            FailureClass::SilentDrop
        );
        assert_eq!(
            ripdpi_proxy_runtime_adapter::failure::classify_warmup_closed_before_response().class,
            FailureClass::SilentDrop
        );
        assert!(ripdpi_proxy_runtime_adapter::response_triggers::failure_penalizes_strategy(&failure));
        assert_ne!(RuntimeState::failure_trigger_mask(&failure), 0);
        assert!(RuntimeState::udp_flow_timeout_failure().is_some());
        assert_eq!(
            ripdpi_proxy_runtime_adapter::failure::classify_transport_error(
                ripdpi_proxy_runtime_adapter::failure::FailureStage::Connect,
                &io::Error::new(io::ErrorKind::TimedOut, "timeout")
            )
            .class,
            FailureClass::SilentDrop
        );
        assert_eq!(
            ripdpi_proxy_runtime_adapter::failure::classify_transport_error(
                ripdpi_proxy_runtime_adapter::failure::FailureStage::FirstResponse,
                &io::Error::new(io::ErrorKind::ConnectionReset, "reset")
            )
            .class,
            FailureClass::TcpReset
        );
        assert_eq!(
            ripdpi_proxy_runtime_adapter::failure::classify_first_response_closed_before_response().class,
            FailureClass::SilentDrop
        );
        assert_eq!(
            ripdpi_proxy_runtime_adapter::failure::classify_first_response_partial_tls_timeout().class,
            FailureClass::SilentDrop
        );
        assert!(
            state
                .classify_response_failure(
                    target,
                    b"GET / HTTP/1.1\r\nHost: example.com\r\n\r\n",
                    b"HTTP/1.1 302 Found\r\nLocation: http://block.example/\r\n\r\n",
                    None,
                )
                .is_some()
        );
    }

    #[test]
    fn state_facade_covers_control_ws_services_and_telemetry_helpers() {
        let state = state();
        let target = SocketAddr::new(IpAddr::V4(Ipv4Addr::new(149, 154, 175, 50)), 443);
        let ipv6_target =
            SocketAddr::new(IpAddr::V6("2001:b28:f23f::1".parse::<Ipv6Addr>().expect("parse Telegram v6")), 443);
        let _ = state.network_reprobe_enabled();
        assert_eq!(state.network_reprobe_protect_path(), None);
        assert!(!state.shutdown_requested());
        assert!(!state.has_embedded_control());
        assert_eq!(state.current_network_snapshot(), None);
        assert!(state.block_signal_confirmation_allowed());
        let _ = state.should_reprobe_network(&NetworkSnapshot {
            transport: "wifi".to_string(),
            validated: true,
            private_dns_mode: "system".to_string(),
            ..Default::default()
        });
        assert_eq!(state.should_ws_tunnel_first(target), None);
        assert_eq!(state.should_ws_tunnel_fallback(target), None);
        let ws_config = state.ws_tunnel_config(Some(target));
        assert_eq!(ws_config.resolved_addr, Some(target));
        assert!(matches!(state.classify_mtproto_seed(b"GET / HTTP/1.1\r\n"), WsSeedClassification::NotMtproto));
        assert!(ripdpi_proxy_runtime_adapter::ws_bootstrap::detect_telegram_dc(target).is_some());
        assert_eq!(ripdpi_proxy_runtime_adapter::ws_bootstrap::detect_telegram_dc(ipv6_target), Some(3));
        assert!(ripdpi_proxy_runtime_adapter::ws_bootstrap::telegram_dc_host(2).contains("2"));
        assert!(state.telegram_dc_host_hint(target).is_some());
        assert_eq!(state.telegram_dc_host_hint(ipv6_target).as_deref(), Some("telegram-dc3"));
        state.note_telegram_dc_detected(target, 2);
        state.note_ws_tunnel_escalation(target, 2, false);
        let _cleared_entries = state.clear_connection_cache();
        state.drain_autolearn_events();
        state.flush_autolearn_telemetry();
        state.flush_host_store();
        state.reprobe_reset_handle().reset_strategy_state();
        state.note_retry_paced(target, 0, "test", 10);
        state.note_route_selected(target, 0, None, "test");
        state.note_failure_classified(
            target,
            &ClassifiedFailure::new(FailureClass::Unknown, FailureStage::Connect, FailureAction::None, "unknown"),
            None,
        );
        state.note_route_advanced(target, 0, 1, ripdpi_proxy_runtime_adapter::model::config::DETECT_CONNECT, None);
        state.note_adaptive_override(
            target,
            0,
            ripdpi_proxy_runtime_adapter::model::config::DETECT_CONNECT,
            "unknown",
            None,
            "test",
        );
        state.note_upstream_connected(target, Some(1));
        state.note_quic_migration_status(target, "not_attempted", "test");
        state.note_tls_handshake_completed(target, 1);

        let _ = DesyncGroup::new(0);
    }
}
