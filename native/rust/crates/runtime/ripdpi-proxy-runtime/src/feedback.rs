use crate::ports::{
    AdaptiveContextPort, AdaptiveFeedbackPort, DirectPathLearningObserver, DirectPathLearningPort,
    PreferredTargetSuppressionReason, RetryPacingPort,
};
use crate::runtime_api::RuntimeTelemetrySink;
use ripdpi_proxy_runtime_adapter::desync_platform::{EvolutionAttempt, FakeTtlAttempt};
use ripdpi_proxy_runtime_adapter::failure::FailureClass;
use ripdpi_proxy_runtime_adapter::model::{
    decision::{ConnectionRoute, RetrySelectionPenalty, TransportProtocol},
    proxy_config::ProxyRuntimeContext,
    services::ServicesStateHandle,
};
use std::time::{SystemTime, UNIX_EPOCH};
use std::{collections::BTreeMap, io, net::SocketAddr};

pub(crate) fn now_millis() -> i64 {
    now_epoch_ms() as i64
}
pub(crate) fn now_epoch_ms() -> u64 {
    SystemTime::now().duration_since(UNIX_EPOCH).map_or_default(|duration| duration.as_millis() as u64)
}

pub(crate) struct AdaptiveFeedback<'a> {
    pub(crate) services: &'a ServicesStateHandle,
}
pub(crate) struct DirectPath<'a> {
    pub(crate) services: &'a ServicesStateHandle,
    pub(crate) telemetry: Option<&'a dyn RuntimeTelemetrySink>,
    pub(crate) runtime_context: Option<&'a ProxyRuntimeContext>,
    pub(crate) app_scope: Option<&'a str>,
}
pub(crate) struct RetryPacing<'a> {
    pub(crate) services: &'a ServicesStateHandle,
    pub(crate) telemetry: Option<&'a dyn RuntimeTelemetrySink>,
}

impl AdaptiveFeedback<'_> {
    pub(crate) fn note_tcp_success(
        &self,
        target: SocketAddr,
        group_index: usize,
        host: Option<&str>,
        payload: &[u8],
    ) -> io::Result<()> {
        AdaptiveFeedbackPort::note_tcp_success(self.services, group_index, target, host, payload)
    }
    pub(crate) fn note_tcp_failure(
        &self,
        target: SocketAddr,
        group_index: usize,
        host: Option<&str>,
        payload: &[u8],
    ) -> io::Result<()> {
        AdaptiveFeedbackPort::note_tcp_failure(self.services, group_index, target, host, payload)
    }
    pub(crate) fn note_udp_success(
        &self,
        target: SocketAddr,
        group_index: usize,
        host: Option<&str>,
        payload: &[u8],
    ) -> io::Result<()> {
        AdaptiveFeedbackPort::note_udp_success(self.services, group_index, target, host, payload)
    }
    pub(crate) fn note_udp_failure(
        &self,
        target: SocketAddr,
        group_index: usize,
        host: Option<&str>,
        payload: &[u8],
    ) -> io::Result<()> {
        AdaptiveFeedbackPort::note_udp_failure(self.services, group_index, target, host, payload)
    }
    pub(crate) fn note_fake_ttl_success(
        &self,
        target: SocketAddr,
        group_index: usize,
        host: Option<&str>,
        attempt: Option<FakeTtlAttempt>,
    ) -> io::Result<()> {
        let Some(attempt) = attempt else {
            return Ok(());
        };
        AdaptiveFeedbackPort::note_fake_ttl_success(self.services, group_index, target, host, attempt)
    }
    pub(crate) fn note_fake_ttl_failure(
        &self,
        target: SocketAddr,
        group_index: usize,
        host: Option<&str>,
        attempt: Option<FakeTtlAttempt>,
    ) -> io::Result<()> {
        let Some(attempt) = attempt else {
            return Ok(());
        };
        AdaptiveFeedbackPort::note_fake_ttl_failure(self.services, group_index, target, host, attempt)
    }
    pub(crate) fn note_server_ttl(
        &self,
        target: SocketAddr,
        group_index: usize,
        host: Option<&str>,
        observed_ttl: u8,
        attempt: Option<FakeTtlAttempt>,
    ) -> io::Result<()> {
        let Some(attempt) = attempt else {
            return Ok(());
        };
        AdaptiveFeedbackPort::note_server_ttl(self.services, group_index, target, host, observed_ttl, attempt)
    }
    pub(crate) fn discard_evolver_attempt(&self, attempt: Option<EvolutionAttempt>) {
        if let Some(attempt) = attempt {
            AdaptiveFeedbackPort::discard_evolver_attempt(self.services, attempt);
        }
    }
    pub(crate) fn note_evolver_answered(&self, attempt: Option<EvolutionAttempt>) {
        if let Some(attempt) = attempt {
            AdaptiveFeedbackPort::note_evolver_answered(self.services, attempt);
        }
    }
    pub(crate) fn note_evolver_success(&self, attempt: Option<EvolutionAttempt>) {
        if let Some(attempt) = attempt {
            AdaptiveFeedbackPort::note_evolver_success(self.services, attempt);
        }
    }
    pub(crate) fn note_evolver_failure(&self, attempt: Option<EvolutionAttempt>, class: FailureClass) {
        if let Some(attempt) = attempt {
            AdaptiveFeedbackPort::note_evolver_failure(self.services, attempt, class);
        }
    }
}

struct RuntimeTelemetryDirectPathObserver<'a>(&'a dyn RuntimeTelemetrySink);

impl DirectPathLearningObserver for RuntimeTelemetryDirectPathObserver<'_> {
    fn on_direct_path_learning_signal(
        &self,
        authority: &str,
        ip_set_digest: &str,
        event: &'static str,
        strategy_family: Option<&str>,
        app_scope: Option<&str>,
    ) {
        self.0.on_direct_path_learning_signal(authority, ip_set_digest, event, strategy_family, app_scope);
    }
}

impl DirectPath<'_> {
    pub(crate) fn note_transport_attempt(
        &self,
        host: Option<&str>,
        targets: &[SocketAddr],
        transport: TransportProtocol,
    ) {
        DirectPathLearningPort::note_direct_path_transport_attempt(
            self.services,
            host,
            targets,
            transport,
            self.app_scope,
        );
    }
    pub(crate) fn owned_stack_required_for_transparent_target(
        &self,
        original_target: SocketAddr,
        host: Option<&str>,
        now_ms: i64,
    ) -> bool {
        let Some(host) = host.map(str::trim).filter(|host| !host.is_empty()) else {
            return false;
        };
        let decision = AdaptiveContextPort::preferred_targets(
            self.services,
            self.runtime_context,
            original_target,
            Some(host),
            TransportProtocol::Tcp,
            now_ms,
        );
        if decision.suppression_reason != Some(PreferredTargetSuppressionReason::OwnedStackRequired) {
            return false;
        }

        let observer = self.direct_path_observer();
        DirectPathLearningPort::note_direct_path_owned_stack_required(
            self.services,
            Some(host),
            &decision.suppressed_targets,
            observer.as_ref().map(|observer| observer as &dyn DirectPathLearningObserver),
            self.app_scope,
        );
        true
    }
    pub(crate) fn note_udp_suppressed(&self, host: Option<&str>, targets: &[SocketAddr], now_ms: u64) {
        DirectPathLearningPort::note_direct_path_udp_suppressed(self.services, host, targets, now_ms, self.app_scope);
    }
    pub(crate) fn note_udp_failure(&self, host: Option<&str>, targets: &[SocketAddr]) {
        DirectPathLearningPort::note_direct_path_udp_failure(self.services, host, targets, self.app_scope);
    }
    pub(crate) fn note_quic_success(&self, host: Option<&str>, targets: &[SocketAddr]) {
        let observer = self.direct_path_observer();
        DirectPathLearningPort::note_direct_path_quic_success(
            self.services,
            host,
            targets,
            observer.as_ref().map(|o| o as &dyn DirectPathLearningObserver),
            self.app_scope,
        );
    }
    pub(crate) fn note_tcp_success(&self, host: Option<&str>, targets: &[SocketAddr], strategy_family: Option<&str>) {
        let observer = self.direct_path_observer();
        DirectPathLearningPort::note_direct_path_tcp_success(
            self.services,
            host,
            targets,
            strategy_family,
            observer.as_ref().map(|o| o as &dyn DirectPathLearningObserver),
            self.app_scope,
        );
    }
    pub(crate) fn note_tls_post_client_hello_failure(&self, host: Option<&str>, targets: &[SocketAddr]) {
        DirectPathLearningPort::note_direct_path_tls_post_client_hello_failure(
            self.services,
            host,
            targets,
            self.app_scope,
        );
    }
    pub(crate) fn note_all_ips_failed(&self, host: Option<&str>, targets: &[SocketAddr]) {
        let observer = self.direct_path_observer();
        DirectPathLearningPort::note_direct_path_all_ips_failed(
            self.services,
            host,
            targets,
            observer.as_ref().map(|o| o as &dyn DirectPathLearningObserver),
            self.app_scope,
        );
    }
    pub(crate) fn emit_due_timeouts(&self) {
        let observer = self.direct_path_observer();
        DirectPathLearningPort::emit_due_direct_path_learning_timeouts(
            self.services,
            now_epoch_ms(),
            observer.as_ref().map(|o| o as &dyn DirectPathLearningObserver),
        );
    }
    fn direct_path_observer(&self) -> Option<RuntimeTelemetryDirectPathObserver<'_>> {
        self.telemetry.map(RuntimeTelemetryDirectPathObserver)
    }
}

impl RetryPacing<'_> {
    pub(crate) fn note_paced(&self, target: SocketAddr, group_index: usize, reason: &'static str, backoff_ms: u64) {
        if let Some(telemetry) = self.telemetry {
            telemetry.on_retry_paced(target, group_index, reason, backoff_ms);
        }
    }

    pub(crate) fn note_success(
        &self,
        target: SocketAddr,
        group_index: usize,
        host: Option<&str>,
        payload: Option<&[u8]>,
        transport: TransportProtocol,
    ) -> io::Result<()> {
        RetryPacingPort::note_retry_success(self.services, target, group_index, host, payload, transport)
    }
    pub(crate) fn note_failure(
        &self,
        target: SocketAddr,
        group_index: usize,
        host: Option<&str>,
        payload: Option<&[u8]>,
        transport: TransportProtocol,
    ) -> io::Result<()> {
        RetryPacingPort::note_retry_failure(
            self.services,
            target,
            group_index,
            host,
            payload,
            transport,
            now_epoch_ms(),
        )
    }
    pub(crate) fn selection_penalties(
        &self,
        target: SocketAddr,
        host: Option<&str>,
        payload: Option<&[u8]>,
        transport: TransportProtocol,
    ) -> io::Result<BTreeMap<usize, RetrySelectionPenalty>> {
        RetryPacingPort::build_retry_penalties(self.services, target, host, payload, transport, now_epoch_ms())
    }
    pub(crate) fn maybe_emit_candidate_diversification(
        &self,
        target: SocketAddr,
        route: &ConnectionRoute,
        penalties: &BTreeMap<usize, RetrySelectionPenalty>,
    ) {
        let Some(selected_penalty) = penalties.get(&route.group_index).copied() else {
            return;
        };
        let cooled_alternative_exists = penalties.iter().any(|(group_index, penalty)| {
            *group_index != route.group_index
                && (penalty.same_signature_cooldown_ms > 0 || penalty.family_cooldown_ms > 0)
        });
        if !cooled_alternative_exists
            || (selected_penalty.same_signature_cooldown_ms > 0 && selected_penalty.family_cooldown_ms > 0)
        {
            return;
        }
        self.note_paced(target, route.group_index, "candidate_order_diversified", 0);
    }
    pub(crate) fn pace_before_connect(
        &self,
        target: SocketAddr,
        route: &ConnectionRoute,
        host: Option<&str>,
        payload: Option<&[u8]>,
    ) -> io::Result<()> {
        let now_ms = now_epoch_ms();
        let telemetry = self.telemetry;
        RetryPacingPort::apply_retry_pacing(
            self.services,
            target,
            route.group_index,
            host,
            payload,
            now_ms,
            &|target, group_index, reason, backoff_ms| {
                if let Some(tel) = &telemetry {
                    tel.on_retry_paced(target, group_index, reason, backoff_ms);
                }
            },
        )
    }
}
