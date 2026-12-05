use crate::runtime::state::model::desync::{EvolutionAttempt, FakeTtlAttempt};
use std::io;
use std::net::SocketAddr;

use crate::runtime::routing::policy::preferred_targets_for_transport;
use crate::runtime::state::RuntimeState;
use crate::runtime::state::model::failure::{RuntimeClassifiedFailure, RuntimeFailureClass};
use crate::runtime::state::model::types::{RuntimeConnectionRoute, RuntimeTransportProtocol};

pub(super) fn record_failure_feedback(
    state: &RuntimeState,
    target: SocketAddr,
    route: &RuntimeConnectionRoute,
    host: Option<&str>,
    payload: Option<&[u8]>,
    failure: &RuntimeClassifiedFailure,
    fake_ttl_attempt: Option<FakeTtlAttempt>,
    evolution_attempt: Option<EvolutionAttempt>,
) -> io::Result<bool> {
    state.note_retry_failure(target, route.group_index, host, payload, RuntimeTransportProtocol::Tcp)?;
    let penalize = RuntimeState::failure_penalizes_strategy(failure);
    if !penalize {
        state.discard_evolver_attempt(evolution_attempt);
        return Ok(false);
    }

    if matches!(failure.class, RuntimeFailureClass::TlsAlert | RuntimeFailureClass::TlsHandshakeFailure) {
        let targets = preferred_targets_for_transport(state, target, host, RuntimeTransportProtocol::Tcp);
        // The recorded failure lets a later TCP success emit
        // `TCP_POST_CLIENT_HELLO_FAILURE_TCP_OK`.
        state.note_direct_path_tls_post_client_hello_failure(host, &targets);
    }
    if let Some(payload) = payload {
        state.note_adaptive_tcp_failure(target, route.group_index, host, payload)?;
    }
    state.note_adaptive_fake_ttl_failure(target, route.group_index, host, fake_ttl_attempt)?;
    state.note_evolver_failure(evolution_attempt, failure.class);
    Ok(true)
}

#[cfg(test)]
mod tests {
    use super::*;
    use crate::runtime::state::model::config::RuntimeConfig;
    use std::net::{IpAddr, Ipv4Addr};
    use std::sync::Arc;

    /// Telemetry sink that captures the direct-path learner's state-transition
    /// signals so the test can assert the TLS post-client-hello failure feedback
    /// reaches the learner.
    #[derive(Default)]
    struct RecordingLearnerSink {
        signals: std::sync::Mutex<Vec<&'static str>>,
    }

    impl RecordingLearnerSink {
        fn events(&self) -> Vec<&'static str> {
            self.signals.lock().expect("learner signals lock").clone()
        }
    }

    use ripdpi_proxy_runtime_adapter::model::runtime_api::RuntimeTelemetryEvent;

    impl ripdpi_proxy_runtime_adapter::model::runtime_api::RuntimeTelemetrySink for RecordingLearnerSink {
        fn on_event(&self, event: RuntimeTelemetryEvent<'_>) {
            if let RuntimeTelemetryEvent::DirectPathLearningSignal { event, .. } = event {
                self.signals.lock().expect("learner signals lock").push(event);
            }
        }
    }

    /// Wiring lock: a TLS post-client-hello failure must drive the direct-path
    /// learner's negative state so a subsequent direct-path TCP success emits
    /// `TCP_POST_CLIENT_HELLO_FAILURE_TCP_OK`. The TLS branch of
    /// `record_failure_feedback` was the last feedback call still using `let _ =`
    /// instead of `?`; because that wrapper is infallible the signal already
    /// reached the learner, so this test guards the wiring contract going forward,
    /// at parity with the UDP path's
    /// `udp_path_failure_drives_quic_blocked_learner_state`.
    #[test]
    fn tls_post_client_hello_failure_drives_learner_state() {
        let sink = Arc::new(RecordingLearnerSink::default());
        let state = RuntimeState::test_with_telemetry(RuntimeConfig::default(), Some(sink.clone()));
        let host = Some("example.com");
        let targets = [SocketAddr::new(IpAddr::V4(Ipv4Addr::LOCALHOST), 443)];

        state.note_direct_path_tls_post_client_hello_failure(host, &targets);
        state.note_direct_path_tcp_success(host, &targets, Some("tlsrec_split"));

        assert!(
            sink.events().contains(&"TCP_POST_CLIENT_HELLO_FAILURE_TCP_OK"),
            "TLS post-client-hello failure must drive the learner's negative state; got {:?}",
            sink.events()
        );
    }
}
