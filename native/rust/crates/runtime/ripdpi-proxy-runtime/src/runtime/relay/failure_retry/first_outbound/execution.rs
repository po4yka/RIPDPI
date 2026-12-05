use std::net::{SocketAddr, TcpStream};

use crate::runtime::relay::session::FirstOutboundSession;
use crate::runtime::state::RuntimeState;
use crate::runtime::state::model::desync::{DesyncSendRequest, OutboundSendError};
use crate::runtime::state::model::types::RuntimeConnectionRoute;
use ripdpi_proxy_runtime_adapter::model::runtime_api::AttemptCorrelationId;

impl FirstOutboundSession {
    #[allow(clippy::too_many_arguments)]
    pub(super) fn execute_first_write(
        &mut self,
        upstream: &mut TcpStream,
        state: &RuntimeState,
        target: SocketAddr,
        route: &RuntimeConnectionRoute,
        original_request: &[u8],
        host: Option<&str>,
        attempt_token: Option<&AttemptCorrelationId>,
    ) -> Result<Option<&'static str>, OutboundSendError> {
        self.discard_evolution_attempt(state);
        self.start_lua_flow(state);
        let progress = self.observe_first_outbound_payload(original_request);
        let send_result = state.send_tcp_desync_payload(
            upstream,
            DesyncSendRequest {
                fake_ttl_attempt: Some(&mut self.fake_ttl_attempt),
                evolution_attempt: Some(&mut self.evolution_attempt),
                lua_flow: self.lua_flow.as_deref(),
                group_index: route.group_index,
                group_override: None,
                payload: original_request,
                progress: progress.into_adapter(),
                host,
                target,
            },
        );
        state.note_upstream_application_send_result(&send_result);
        let execution_receipt = match &send_result {
            Ok(outcome) => Some(&outcome.execution_receipt),
            Err(error) => error.execution_receipt(),
        };
        if let Some(execution_receipt) = execution_receipt {
            state.record_desync_execution_evidence(attempt_token, execution_receipt);
        }
        let send_outcome = send_result?;
        tracing::debug!(
            strategy_family = send_outcome.strategy_family.unwrap_or("plain"),
            bytes_committed = send_outcome.bytes_committed,
            "first outbound payload forwarded"
        );
        Ok(send_outcome.strategy_family)
    }
}
