use crate::runtime::state::*;
use ripdpi_proxy_runtime_adapter::model::runtime_api::RuntimeTelemetryEvent;

impl RuntimeState {
    pub(in crate::runtime) fn note_retry_success(
        &self,
        target: SocketAddr,
        group_index: usize,
        host: Option<&str>,
        payload: Option<&[u8]>,
        transport: RuntimeTransportProtocol,
    ) -> io::Result<()> {
        RetryPacingPort::note_retry_success(self.control.services(), target, group_index, host, payload, transport)
    }
    pub(in crate::runtime) fn note_retry_failure(
        &self,
        target: SocketAddr,
        group_index: usize,
        host: Option<&str>,
        payload: Option<&[u8]>,
        transport: RuntimeTransportProtocol,
    ) -> io::Result<()> {
        RetryPacingPort::note_retry_failure(
            self.control.services(),
            target,
            group_index,
            host,
            payload,
            transport,
            now_epoch_ms(),
        )
    }
    pub(in crate::runtime) fn build_retry_selection_penalties(
        &self,
        target: SocketAddr,
        host: Option<&str>,
        payload: Option<&[u8]>,
        transport: RuntimeTransportProtocol,
    ) -> io::Result<BTreeMap<usize, RuntimeRetrySelectionPenalty>> {
        RetryPacingPort::build_retry_penalties(
            self.control.services(),
            target,
            host,
            payload,
            transport,
            now_epoch_ms(),
        )
    }
    pub(in crate::runtime) fn maybe_emit_candidate_diversification(
        &self,
        target: SocketAddr,
        route: &RuntimeConnectionRoute,
        penalties: &BTreeMap<usize, RuntimeRetrySelectionPenalty>,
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
        self.emit(RuntimeTelemetryEvent::RetryPaced {
            target,
            group_index: route.group_index,
            reason: "candidate_order_diversified",
            backoff_ms: 0,
        });
    }
    pub(in crate::runtime) fn apply_retry_pacing_before_connect(
        &self,
        target: SocketAddr,
        route: &RuntimeConnectionRoute,
        host: Option<&str>,
        payload: Option<&[u8]>,
    ) -> io::Result<()> {
        let now_ms = now_epoch_ms();
        let telemetry = self.control.telemetry().cloned();
        RetryPacingPort::apply_retry_pacing(
            self.control.services(),
            target,
            route.group_index,
            host,
            payload,
            now_ms,
            &|target, group_index, reason, backoff_ms| {
                if let Some(tel) = &telemetry {
                    tel.on_event(RuntimeTelemetryEvent::RetryPaced { target, group_index, reason, backoff_ms });
                }
            },
        )
    }
    /// One retry without TCP Fast Open is allowed only when the failed socket used it.
    /// RFC 7413 section 4.1.3.1: no SYN-ACK is the main negative response, so a silent
    /// drop after a TFO attempt retries too.
    pub(in crate::runtime) fn first_write_failure_retries_syn_data_without_tfo(
        socket_used_tfo: bool,
        failure: &RuntimeClassifiedFailure,
        already_retried: bool,
    ) -> bool {
        !already_retried
            && socket_used_tfo
            && failure.action != RuntimeFailureAction::SurfaceOnly
            && tfo_retry_class(failure)
    }
    pub(in crate::runtime) fn connect_failure_retries_without_tfo(
        tcp_fast_open_enabled: bool,
        failure: &RuntimeClassifiedFailure,
    ) -> bool {
        tcp_fast_open_enabled && tfo_retry_class(failure)
    }
}

fn tfo_retry_class(failure: &RuntimeClassifiedFailure) -> bool {
    matches!(
        failure.class,
        RuntimeFailureClass::ConnectFailure | RuntimeFailureClass::TcpReset | RuntimeFailureClass::SilentDrop
    )
}
