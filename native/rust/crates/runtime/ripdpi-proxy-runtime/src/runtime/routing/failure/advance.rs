use crate::runtime::state::model::desync::{EvolutionAttempt, FakeTtlAttempt};
use std::io;
use std::net::SocketAddr;

use super::cache::advance_cache_route;
use super::feedback::record_failure_feedback;
use super::telemetry::emit_route_advance_telemetry;
use crate::runtime::state::RuntimeState;
use crate::runtime::state::learning::notes::retry::build_retry_selection_penalties;
use crate::runtime::state::model::failure::RuntimeClassifiedFailure;
use crate::runtime::state::model::types::{RuntimeConnectionRoute, RuntimeTransportProtocol};

pub(in crate::runtime) fn advance_route_for_failure(
    state: &RuntimeState,
    target: SocketAddr,
    route: &RuntimeConnectionRoute,
    host: Option<String>,
    payload: Option<&[u8]>,
    failure: &RuntimeClassifiedFailure,
    fake_ttl_attempt: Option<FakeTtlAttempt>,
    evolution_attempt: Option<EvolutionAttempt>,
) -> io::Result<Option<RuntimeConnectionRoute>> {
    if !RuntimeState::should_track_strategy_target(target) {
        state.discard_evolver_attempt(evolution_attempt);
        return Ok(None);
    }
    let Some(trigger) = state.retry_trigger_for_failure(failure) else {
        state.discard_evolver_attempt(evolution_attempt);
        return Ok(None);
    };

    let host_ref = host.as_deref();
    let penalize =
        record_failure_feedback(state, target, route, host_ref, payload, failure, fake_ttl_attempt, evolution_attempt)?;
    if state.automatic_retries_paused() {
        return Ok(None);
    }
    let retry_penalties =
        build_retry_selection_penalties(state, target, host_ref, payload, RuntimeTransportProtocol::Tcp)?;
    let next = advance_cache_route(state, target, route, host.clone(), payload, trigger, penalize, &retry_penalties)?;
    emit_route_advance_telemetry(state, target, route, next.as_ref(), trigger, failure, host_ref, &retry_penalties);
    Ok(next)
}
