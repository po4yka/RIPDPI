use std::io;
use std::net::SocketAddr;

use crate::runtime::relay::session::AdaptiveFeedbackAttempts;
use crate::runtime::routing::{note_route_success, preferred_targets_for_transport};
use crate::runtime::state::RuntimeState;
use crate::runtime::state::learning::notes::retry::note_retry_success;
use crate::runtime::state::learning::notes::{
    note_adaptive_fake_ttl_success, note_adaptive_tcp_success, note_direct_path_tcp_success, note_server_ttl_for_route,
};
use crate::runtime::state::model::desync::OutboundSendError;
use crate::runtime::state::model::failure::RuntimeClassifiedFailure;
use crate::runtime::state::model::types::{RuntimeConnectionRoute, RuntimeTransportProtocol};

pub(crate) fn record_stream_relay_success(
    state: &RuntimeState,
    target: SocketAddr,
    route: &RuntimeConnectionRoute,
    success_host: Option<&str>,
    success_payload: Option<&[u8]>,
    strategy_family: Option<&str>,
    primary_strategy_family: Option<&str>,
    attempts: AdaptiveFeedbackAttempts,
) -> io::Result<()> {
    let AdaptiveFeedbackAttempts { fake_ttl: fake_ttl_attempt, server_ttl, evolution: evolution_attempt } = attempts;
    if !RuntimeState::should_track_strategy_target(target) {
        state.discard_evolver_attempt(evolution_attempt);
        return Ok(());
    }
    if let Some(request) = success_payload {
        let targets = preferred_targets_for_transport(state, target, success_host, RuntimeTransportProtocol::Tcp);
        note_adaptive_tcp_success(state, target, route.group_index, success_host, request)?;
        note_retry_success(
            state,
            target,
            route.group_index,
            success_host,
            Some(request),
            RuntimeTransportProtocol::Tcp,
        )?;
        note_direct_path_tcp_success(state, success_host, &targets, strategy_family.or(primary_strategy_family))?;
    }
    if let Some(ttl) = server_ttl {
        note_server_ttl_for_route(state, target, route.group_index, success_host, ttl, fake_ttl_attempt)?;
    }
    note_adaptive_fake_ttl_success(state, target, route.group_index, success_host, fake_ttl_attempt)?;
    state.note_evolver_success(evolution_attempt);
    note_route_success(state, target, route, success_host)?;
    Ok(())
}

pub(crate) fn classify_first_write_failure(error: &OutboundSendError) -> RuntimeClassifiedFailure {
    RuntimeState::classify_first_write_failure(error)
}

pub(crate) fn classify_bounded_first_write_failure(error: &OutboundSendError) -> RuntimeClassifiedFailure {
    RuntimeState::classify_first_write_failure_with_bound(error, true)
}

pub(crate) fn should_retry_syn_data_without_tfo(
    route_requests_direct_syn_data_tfo: bool,
    failure: &RuntimeClassifiedFailure,
    already_retried: bool,
) -> bool {
    RuntimeState::first_write_failure_retries_syn_data_without_tfo(
        route_requests_direct_syn_data_tfo,
        failure,
        already_retried,
    )
}
