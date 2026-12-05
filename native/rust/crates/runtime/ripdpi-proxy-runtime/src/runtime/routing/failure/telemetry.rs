use ripdpi_proxy_runtime_adapter::model::runtime_api::RuntimeTelemetryEvent;
use std::net::SocketAddr;

use std::collections::BTreeMap;

use crate::runtime::state::RuntimeState;
use crate::runtime::state::model::failure::RuntimeClassifiedFailure;
use crate::runtime::state::model::types::{RuntimeConnectionRoute, RuntimeRetrySelectionPenalty};

pub(in crate::runtime) fn emit_failure_classified(
    state: &RuntimeState,
    target: SocketAddr,
    failure: &RuntimeClassifiedFailure,
    host: Option<&str>,
) {
    if !RuntimeState::should_track_strategy_target(target) || !state.reports_failures() {
        return;
    }
    state.emit(RuntimeTelemetryEvent::FailureClassified { target, failure, host });
}

pub(super) fn emit_route_advance_telemetry(
    state: &RuntimeState,
    target: SocketAddr,
    previous_route: &RuntimeConnectionRoute,
    next_route: Option<&RuntimeConnectionRoute>,
    trigger: u32,
    failure: &RuntimeClassifiedFailure,
    host: Option<&str>,
    retry_penalties: &BTreeMap<usize, RuntimeRetrySelectionPenalty>,
) {
    if let Some(next_route) = next_route {
        state.maybe_emit_candidate_diversification(target, next_route, retry_penalties);
    }
    if let Some(next_route) = next_route {
        state.emit(RuntimeTelemetryEvent::RouteAdvanced {
            target,
            from_group: previous_route.group_index,
            to_group: next_route.group_index,
            trigger,
            host,
        });
        state.emit(RuntimeTelemetryEvent::AdaptiveOverride {
            target,
            group_index: next_route.group_index,
            trigger_mask: trigger,
            failure_class: failure.class.as_str(),
            host,
            reason: "route_advance",
        });
    }
}

#[cfg(test)]
mod tests {
    use std::sync::{Arc, Mutex};

    use ripdpi_proxy_runtime_adapter::model::runtime_api::{RuntimeTelemetryEvent, RuntimeTelemetrySink};

    use super::*;
    use crate::runtime::state::model::config::RuntimeConfig;
    use crate::runtime::state::model::failure::{RuntimeFailureAction, RuntimeFailureClass, RuntimeFailureStage};

    #[derive(Default)]
    struct Recorder(Mutex<usize>);

    impl RuntimeTelemetrySink for Recorder {
        fn on_event(&self, event: RuntimeTelemetryEvent<'_>) {
            if let RuntimeTelemetryEvent::FailureClassified { .. } = event {
                *self.0.lock().unwrap() += 1;
            }
        }
    }

    #[test]
    fn a_background_probe_state_reports_no_failures() {
        let telemetry = Arc::new(Recorder::default());
        let state = RuntimeState::test_with_telemetry(RuntimeConfig::default(), Some(telemetry.clone()));
        let target = SocketAddr::from(([203, 0, 113, 10], 443));
        let failure = RuntimeClassifiedFailure::new(
            RuntimeFailureClass::TcpReset,
            RuntimeFailureStage::FirstResponse,
            RuntimeFailureAction::RetryWithMatchingGroup,
            "reset",
        );

        emit_failure_classified(&state, target, &failure, None);
        assert_eq!(*telemetry.0.lock().unwrap(), 1);

        emit_failure_classified(&state.for_background_probe(), target, &failure, None);
        assert_eq!(*telemetry.0.lock().unwrap(), 1);
    }
}
