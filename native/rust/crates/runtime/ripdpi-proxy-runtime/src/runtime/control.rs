use crate::feedback::{AdaptiveFeedback, DirectPath, RetryPacing, now_epoch_ms};
use std::net::{Ipv4Addr, Ipv6Addr};
use std::sync::mpsc::{self, RecvTimeoutError};
use std::time::Instant;

use crate::limits::ClientSlotGuard;
use crate::ports::{PolicyLearningPort, PolicySelectionPort};
use crate::runtime_api::{EmbeddedProxyControl, ListenerAddress, RuntimeTelemetrySink};
use crate::sync::{Arc, AtomicUsize};
use ripdpi_proxy_runtime_adapter::desync_platform::{OutboundSendError, OutboundSendOutcome};
use ripdpi_proxy_runtime_adapter::failure::ClassifiedFailure;
use ripdpi_proxy_runtime_adapter::model::config::{
    NetworkReprobeSettings, ResponseFailureEvidenceSettings, WarmupProbeSettings,
};
use ripdpi_proxy_runtime_adapter::model::proxy_config::{NetworkReprobeTracker, NetworkSnapshot, ProxyRuntimeContext};
use ripdpi_proxy_runtime_adapter::model::services::{
    LearnedHostProbe, ReprobeResetHandle, ServicesStateHandle, reprobe_reset_handle,
};
use ripdpi_proxy_runtime_adapter::ws_bootstrap::{EncryptedDnsIpAnswers, ProxyDnsResolvers};
use std::io;
use std::net::{IpAddr, SocketAddr};
use std::time::Duration;

pub(super) const HANDSHAKE_TIMEOUT: Duration = Duration::from_secs(5);

#[derive(Clone)]
pub(super) struct ControlContext {
    services: ServicesStateHandle,
    telemetry: Option<std::sync::Arc<dyn RuntimeTelemetrySink>>,
    reports_failures: bool,
    app_scope: Option<String>,
    runtime_context: Option<ProxyRuntimeContext>,
    embedded: Option<std::sync::Arc<EmbeddedProxyControl>>,
    reprobe_tracker: std::sync::Arc<NetworkReprobeTracker>,
    network_reprobe_settings: NetworkReprobeSettings,
    warmup_probe_settings: WarmupProbeSettings,
    response_failure_evidence_settings: ResponseFailureEvidenceSettings,
    dns_resolvers: Arc<ProxyDnsResolvers>,
    evidence_dns_resolvers: Arc<ProxyDnsResolvers>,
    local_lookups: Arc<AtomicUsize>,
}

pub(super) struct PolicyInputs<'a> {
    pub(super) services: &'a ServicesStateHandle,
    pub(super) telemetry: Option<&'a std::sync::Arc<dyn RuntimeTelemetrySink>>,
    pub(super) runtime_context: Option<&'a ProxyRuntimeContext>,
    pub(super) embedded: Option<&'a EmbeddedProxyControl>,
}

impl ControlContext {
    pub(super) fn adaptive(&self) -> AdaptiveFeedback<'_> {
        AdaptiveFeedback { services: &self.services }
    }
    pub(super) fn direct_path(&self) -> DirectPath<'_> {
        DirectPath {
            services: &self.services,
            telemetry: self.telemetry.as_deref(),
            runtime_context: self.runtime_context.as_ref(),
            app_scope: self.app_scope.as_deref(),
        }
    }
    pub(super) fn retry(&self) -> RetryPacing<'_> {
        RetryPacing { services: &self.services, telemetry: self.telemetry.as_deref() }
    }

    pub(super) fn policy_inputs(&self) -> PolicyInputs<'_> {
        PolicyInputs {
            services: &self.services,
            telemetry: self.telemetry.as_ref(),
            runtime_context: self.runtime_context.as_ref(),
            embedded: self.embedded.as_deref(),
        }
    }

    pub(super) fn for_app(self, app_scope: Option<String>) -> Self {
        Self { app_scope, ..self }
    }

    pub(super) fn for_background_probe(self) -> Self {
        Self { reports_failures: false, ..self }
    }

    pub(super) fn new(
        services: ServicesStateHandle,
        telemetry: Option<std::sync::Arc<dyn RuntimeTelemetrySink>>,
        runtime_context: Option<ProxyRuntimeContext>,
        embedded: Option<std::sync::Arc<EmbeddedProxyControl>>,
        network_reprobe_settings: NetworkReprobeSettings,
        warmup_probe_settings: WarmupProbeSettings,
        response_failure_evidence_settings: ResponseFailureEvidenceSettings,
    ) -> Self {
        Self {
            services,
            telemetry,
            reports_failures: true,
            app_scope: None,
            runtime_context,
            embedded,
            reprobe_tracker: std::sync::Arc::new(NetworkReprobeTracker::new()),
            network_reprobe_settings,
            warmup_probe_settings,
            response_failure_evidence_settings,
            dns_resolvers: Arc::default(),
            evidence_dns_resolvers: Arc::default(),
            local_lookups: Arc::new(AtomicUsize::new(0)),
        }
    }

    pub(in crate::runtime) fn reports_failures(&self) -> bool {
        self.reports_failures
    }

    pub(in crate::runtime) fn network_reprobe_enabled(&self) -> bool {
        self.network_reprobe_settings.enabled
    }
    pub(in crate::runtime) fn network_reprobe_protect_path(&self) -> Option<String> {
        self.network_reprobe_settings.protect_path.clone()
    }
    pub(super) fn encrypted_dns_ip_answers_for_host(&self, host: &str) -> io::Result<EncryptedDnsIpAnswers> {
        self.require_public_name(host)?;
        self.evidence_dns_resolvers
            .for_host(
                host,
                self.runtime_context.as_ref(),
                self.response_failure_evidence_settings.protect_path.as_deref(),
                self.current_network_snapshot(),
            )?
            .ipv4_answers(&|| self.shutdown_requested())
    }
    pub(in crate::runtime) fn shutdown_requested(&self) -> bool {
        self.embedded
            .as_deref()
            .map_or_else(crate::process::shutdown_requested, EmbeddedProxyControl::shutdown_requested)
    }
    pub(in crate::runtime) fn has_embedded_control(&self) -> bool {
        self.embedded.is_some()
    }
    pub(in crate::runtime) fn current_network_snapshot(&self) -> Option<NetworkSnapshot> {
        self.embedded.as_deref().and_then(EmbeddedProxyControl::current_network_snapshot)
    }
    pub(in crate::runtime) fn should_reprobe_network(&self, snapshot: &NetworkSnapshot) -> bool {
        self.reprobe_tracker.check_snapshot(snapshot)
    }
    pub(super) fn block_signal_confirmation_allowed(&self) -> bool {
        self.current_network_snapshot().is_none_or(|snapshot| snapshot.validated && !snapshot.captive_portal)
    }
    pub(super) fn dns_lookup<'a>(
        &self,
        host: &'a str,
        protect_path: Option<&str>,
    ) -> io::Result<ripdpi_proxy_runtime_adapter::ws_bootstrap::ProxyHostLookup<'a>> {
        self.require_public_name(host)?;
        self.dns_resolvers.for_host(host, self.runtime_context.as_ref(), protect_path, self.current_network_snapshot())
    }

    pub(in crate::runtime) fn warmup_probe_scheduler_enabled(&self) -> bool {
        self.warmup_probe_settings.scheduler_enabled
    }
    pub(in crate::runtime) fn warmup_probe_response_buffer_size(&self) -> usize {
        self.warmup_probe_settings.response_buffer_size
    }
    pub(in crate::runtime) fn resolve_warmup_probe_host(&self, host: &str) -> io::Result<SocketAddr> {
        let settings = &self.warmup_probe_settings;
        self.dns_lookup(host, settings.protect_path.as_deref())?.first_address(settings.ipv6_enabled, &|| false)
    }
    pub(in crate::runtime) fn warmup_runs_under_vpn(&self) -> bool {
        self.warmup_probe_settings.protect_path.is_some()
    }

    pub(in crate::runtime) fn set_learned_host_probe(&self, probe: Option<&std::sync::Arc<dyn LearnedHostProbe>>) {
        self.services.set_learned_host_probe(probe);
    }

    pub(in crate::runtime) fn clear_connection_cache(&self) -> usize {
        PolicySelectionPort::clear_connection_cache(&self.services)
    }
    pub(in crate::runtime) fn drain_autolearn_events(&self) {
        let _ = PolicyLearningPort::drain_autolearn_events(&self.services);
    }
    pub(in crate::runtime) fn flush_autolearn_telemetry(&self) {
        if let Some(telemetry) = &self.telemetry {
            let autolearn = PolicyLearningPort::autolearn_state(&self.services);
            telemetry.on_host_autolearn_state(
                autolearn.enabled,
                autolearn.learned_host_count,
                autolearn.penalized_host_count,
                autolearn.blocked_host_count,
                autolearn.last_block_signal.as_deref(),
                autolearn.last_block_provider.as_deref(),
            );
            for event in PolicyLearningPort::drain_autolearn_events(&self.services) {
                telemetry.on_host_autolearn_event(event.action, event.host.as_deref(), event.group_index);
            }
        } else {
            self.drain_autolearn_events();
        }
    }
    pub(in crate::runtime) fn flush_host_store(&self) {
        PolicyLearningPort::flush_host_store(&self.services);
    }
    pub(in crate::runtime) fn reprobe_reset_handle(&self) -> ReprobeResetHandle {
        reprobe_reset_handle(&self.services)
    }

    pub(in crate::runtime) fn note_listener_started(
        &self,
        bind_addr: ListenerAddress,
        max_clients: usize,
        group_count: usize,
    ) {
        if let Some(telemetry) = self.telemetry.as_ref() {
            telemetry.on_listener_started(bind_addr, max_clients, group_count);
        }
    }
    pub(in crate::runtime) fn note_listener_stopped(&self) {
        if let Some(telemetry) = self.telemetry.as_ref() {
            telemetry.on_listener_stopped();
        }
    }
    pub(in crate::runtime) fn note_client_slot_exhausted(&self) {
        if let Some(telemetry) = self.telemetry.as_ref() {
            telemetry.on_client_slot_exhausted();
        }
    }
    pub(in crate::runtime) fn note_client_accepted(&self) {
        if let Some(telemetry) = self.telemetry.as_ref() {
            telemetry.on_client_accepted();
        }
    }
    pub(in crate::runtime) fn note_client_finished(&self) {
        if let Some(telemetry) = self.telemetry.as_ref() {
            telemetry.on_client_finished();
        }
    }
    pub(in crate::runtime) fn note_client_error(&self, error: &io::Error) {
        if let Some(telemetry) = self.telemetry.as_ref() {
            telemetry.on_client_error(error);
        }
    }
    pub(in crate::runtime) fn note_ws_tunnel_escalation(&self, target: SocketAddr, dc: u8, success: bool) {
        if let Some(telemetry) = self.telemetry.as_ref() {
            telemetry.on_ws_tunnel_escalation(target, dc, success);
        }
    }
    pub(in crate::runtime) fn note_ws_tunnel_fake_sni_active(&self, target: SocketAddr, dc: u8) {
        if let Some(telemetry) = self.telemetry.as_ref() {
            telemetry.on_ws_tunnel_fake_sni_active(target, dc);
        }
    }
    pub(in crate::runtime) fn note_route_selected(
        &self,
        target: SocketAddr,
        group_index: usize,
        host: Option<&str>,
        reason: &'static str,
    ) {
        if let Some(telemetry) = &self.telemetry {
            telemetry.on_route_selected(target, group_index, host, reason);
        }
    }
    pub(in crate::runtime) fn note_failure_classified(
        &self,
        target: SocketAddr,
        failure: &ClassifiedFailure,
        host: Option<&str>,
    ) {
        if let Some(telemetry) = &self.telemetry {
            telemetry.on_failure_classified(target, failure, host);
        }
    }
    pub(in crate::runtime) fn note_route_advanced(
        &self,
        target: SocketAddr,
        previous_group_index: usize,
        next_group_index: usize,
        trigger: u32,
        host: Option<&str>,
    ) {
        if let Some(telemetry) = &self.telemetry {
            telemetry.on_route_advanced(target, previous_group_index, next_group_index, trigger, host);
        }
    }
    pub(in crate::runtime) fn note_adaptive_override(
        &self,
        target: SocketAddr,
        group_index: usize,
        trigger: u32,
        failure_class: &'static str,
        host: Option<&str>,
        reason: &'static str,
    ) {
        if let Some(telemetry) = &self.telemetry {
            telemetry.on_adaptive_override(target, group_index, trigger, failure_class, host, reason);
        }
    }
    pub(in crate::runtime) fn note_upstream_connected(&self, upstream_addr: SocketAddr, upstream_rtt_ms: Option<u64>) {
        if let Some(telemetry) = &self.telemetry {
            telemetry.on_upstream_connected(upstream_addr, upstream_rtt_ms);
        }
    }
    pub(in crate::runtime) fn note_upstream_connect_failed(&self, addr: SocketAddr, rtt_ms: u64, kind: io::ErrorKind) {
        if let Some(telemetry) = &self.telemetry {
            telemetry.on_upstream_connect_failed(addr, rtt_ms, kind);
        }
    }
    pub(in crate::runtime) fn note_upstream_socket_created(&self) {
        if let Some(telemetry) = &self.telemetry {
            telemetry.on_upstream_socket_created();
        }
    }
    pub(in crate::runtime) fn note_upstream_protect_attempted(&self) {
        if let Some(telemetry) = &self.telemetry {
            telemetry.on_upstream_protect_attempted();
        }
    }
    pub(in crate::runtime) fn note_upstream_protect_succeeded(&self) {
        if let Some(telemetry) = &self.telemetry {
            telemetry.on_upstream_protect_succeeded();
        }
    }
    pub(in crate::runtime) fn note_upstream_protect_rejected(&self) {
        if let Some(telemetry) = &self.telemetry {
            telemetry.on_upstream_protect_rejected();
        }
    }
    pub(in crate::runtime) fn note_upstream_protect_error(&self) {
        if let Some(telemetry) = &self.telemetry {
            telemetry.on_upstream_protect_error();
        }
    }
    pub(in crate::runtime) fn note_upstream_application_bytes_forwarded(&self, bytes: u64, epoch_ms: u64) {
        if let Some(telemetry) = &self.telemetry {
            telemetry.on_upstream_application_bytes_forwarded(bytes, epoch_ms);
        }
    }
    pub(in crate::runtime) fn note_application_traffic(&self, sent: u64, received: u64) {
        if let Some(telemetry) = &self.telemetry {
            telemetry.on_application_traffic(sent, received);
        }
    }
    pub(in crate::runtime) fn note_upstream_application_send_result(
        &self,
        result: &Result<OutboundSendOutcome, OutboundSendError>,
    ) {
        let bytes_committed = match result {
            Ok(outcome) => outcome.bytes_committed,
            Err(error) => error.bytes_committed(),
        };
        if bytes_committed > 0 {
            self.note_upstream_application_bytes_forwarded(bytes_committed as u64, now_epoch_ms());
        }
    }
    pub(in crate::runtime) fn note_quic_migration_status(
        &self,
        target: SocketAddr,
        status: &'static str,
        reason: &'static str,
    ) {
        if let Some(telemetry) = &self.telemetry {
            telemetry.on_quic_migration_status(target, status, reason);
        }
    }
    pub(in crate::runtime) fn note_tls_handshake_completed(&self, target: SocketAddr, elapsed_ms: u64) {
        if let Some(telemetry) = &self.telemetry {
            telemetry.on_tls_handshake_completed(target, elapsed_ms);
        }
    }
}

fn in_zone(host: &str, zone: &str) -> bool {
    host.len() >= zone.len()
        && host.as_bytes()[host.len() - zone.len()..].eq_ignore_ascii_case(zone.as_bytes())
        && (host.len() == zone.len() || host.as_bytes()[host.len() - zone.len() - 1] == b'.')
}

fn is_private_name(host: &str) -> bool {
    let host = host.trim_end_matches('.');
    !host.contains('.')
        || ["localhost", "local", "localdomain", "lan", "home", "home.arpa", "corp", "internal", "intranet", "private"]
            .iter()
            .any(|zone| in_zone(host, zone))
}

impl ControlContext {
    fn uses_selected_network_dns(&self) -> bool {
        cfg!(target_os = "android")
            || self.embedded.as_deref().is_some_and(|control| control.local_name_resolver().is_some())
    }

    pub(super) fn require_public_name(&self, host: &str) -> io::Result<()> {
        if self.uses_selected_network_dns() && is_private_name(host) {
            return Err(io::Error::new(
                io::ErrorKind::PermissionDenied,
                "private hostname requires selected-network DNS",
            ));
        }
        Ok(())
    }

    pub(super) fn client_local_addresses(
        &self,
        host: &str,
        ipv6: bool,
        resolve: bool,
        lookup_allowed: bool,
        cancelled: &dyn Fn() -> bool,
    ) -> Option<Vec<IpAddr>> {
        if let Ok(ip) = host.parse() {
            return Some(vec![ip]);
        }
        let name = host.strip_suffix('.').unwrap_or(host);
        if in_zone(name, "localhost") {
            return Some(vec![if ipv6 { Ipv6Addr::LOCALHOST.into() } else { Ipv4Addr::LOCALHOST.into() }]);
        }
        if !resolve {
            return Some(Vec::new());
        }
        if !self.uses_selected_network_dns() || !is_private_name(host) {
            return None;
        }
        let valid = !name.is_empty()
            && name.len() <= 253
            && name.split('.').all(|label| {
                !label.is_empty()
                    && label.len() <= 63
                    && label.bytes().all(|b| b.is_ascii_alphanumeric() || matches!(b, b'-' | b'_'))
            });
        if !valid || !lookup_allowed {
            return Some(Vec::new());
        }
        Some(self.lookup_on_selected_network(host, ipv6, cancelled).unwrap_or_default())
    }

    fn lookup_on_selected_network(&self, host: &str, ipv6: bool, cancelled: &dyn Fn() -> bool) -> Option<Vec<IpAddr>> {
        let resolver = self.embedded.as_deref()?.local_name_resolver()?;
        let slot = ClientSlotGuard::acquire(self.local_lookups.clone(), 4)?;
        let (tx, rx) = mpsc::sync_channel(1);
        let host = host.to_owned();
        let deadline = Instant::now() + HANDSHAKE_TIMEOUT;
        std::thread::Builder::new()
            .name("ripdpi-local-dns".into())
            .spawn(move || {
                let _slot = slot;
                let _ = tx.send(resolver(&host));
            })
            .ok()?;
        while !cancelled() && Instant::now() < deadline {
            match rx.recv_timeout(Duration::from_millis(20)) {
                Ok(addresses) if !cancelled() && Instant::now() < deadline => {
                    let mut usable = Vec::new();
                    for ip in addresses {
                        if (ipv6 || ip.is_ipv4()) && !usable.contains(&ip) {
                            usable.push(ip);
                        }
                    }
                    return Some(usable);
                }
                Err(RecvTimeoutError::Timeout) => {}
                _ => break,
            }
        }
        None
    }
}

#[cfg(all(test, not(feature = "loom")))]
mod tests {
    use super::*;
    use crate::runtime::state::RuntimeState;
    use ripdpi_proxy_runtime_adapter::model::config::RuntimeConfig;
    use std::sync::Arc;

    #[test]
    fn private_zones_require_matching_labels() {
        for host in ["printer", "a.HoMe.ArPa.", "HOME.ARPA", "nas.LOCAL", "a.localdomain", "inside.CORP", "LOCALHOST."]
        {
            assert!(is_private_name(host), "{host}");
        }
        for host in ["public.example.", "nothome.arpa", "x.internal.example", "examplelocal.net"] {
            assert!(!is_private_name(host), "{host}");
        }
    }

    #[test]
    fn tcp_and_udp_use_current_answers_and_never_use_public_dns_for_private_names() {
        use std::sync::atomic::{AtomicUsize, Ordering};
        let visits = Arc::new(AtomicUsize::new(0));
        let counter = visits.clone();
        let control = EmbeddedProxyControl::new(None).with_local_name_resolver(Arc::new(move |host| {
            counter.fetch_add(1, Ordering::Relaxed);
            if host == "printer" {
                vec![Ipv6Addr::LOCALHOST.into(), Ipv4Addr::new(192, 0, 2, 47).into()]
            } else {
                Vec::new()
            }
        }));
        let mut config = RuntimeConfig::default();
        config.network.resolve = true;
        config.network.ipv6 = false;
        let state = RuntimeState::test_with_control(config, Arc::new(control));
        let expected: IpAddr = Ipv4Addr::new(192, 0, 2, 47).into();
        assert_eq!(state.resolve_tcp_addresses("printer", Instant::now() + HANDSHAKE_TIMEOUT), [expected]);
        assert_eq!(state.resolve_udp_name_with_cancel("printer", &|| false).unwrap().ip(), expected);
        assert!(state.resolve_udp_name_with_cancel("absent.HOME.ARPA.", &|| false).is_none());
        assert_eq!(visits.load(Ordering::Relaxed), 3);
        assert!(state.control.dns_lookup("printer", None).is_err());
        assert!(state.control.encrypted_dns_ip_answers_for_host("absent.HOME.ARPA.").is_err());
        assert!(state.check_remote_domain_policy("printer", 80).is_err());
        assert_eq!(
            state.resolve_udp_name_with_cancel("printer.localhost.", &|| false).unwrap().ip(),
            Ipv4Addr::LOCALHOST
        );
        assert_eq!(state.resolve_tcp_addresses("192.0.2.47", Instant::now() + HANDSHAKE_TIMEOUT), [expected]);
        assert_eq!(visits.load(Ordering::Relaxed), 3);
    }

    #[test]
    fn cancellation_drops_the_pending_answer_without_waiting_for_the_platform_resolver() {
        use std::sync::{Mutex, mpsc};
        let (started, entered) = mpsc::channel();
        let (resume, wait) = mpsc::channel();
        let wait = Mutex::new(wait);
        let control = EmbeddedProxyControl::new(None).with_local_name_resolver(Arc::new(move |_| {
            started.send(()).unwrap();
            wait.lock().unwrap().recv_timeout(Duration::from_secs(4)).unwrap();
            vec![Ipv4Addr::LOCALHOST.into()]
        }));
        let mut config = RuntimeConfig::default();
        config.network.resolve = true;
        let state = RuntimeState::test_with_control(config, Arc::new(control));
        let result = state.resolve_udp_name_with_cancel("printer", &|| entered.try_recv().is_ok());
        assert!(result.is_none());
        resume.send(()).unwrap();
    }
}
