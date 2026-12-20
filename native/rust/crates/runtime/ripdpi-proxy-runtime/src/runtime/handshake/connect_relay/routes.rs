use std::net::{SocketAddr, TcpStream};

use super::super::super::state::RuntimeState;
use super::ConnectRelayError;
use crate::SameSniProfileGuard;
use crate::runtime::state::model::types::RuntimeConnectionRoute;
use ripdpi_session_limit::ExitIpSessionGuard;

pub(super) struct UpstreamRoute {
    pub(super) upstream: TcpStream,
    pub(super) route: RuntimeConnectionRoute,
    pub(super) seed_request: Option<Vec<u8>>,
    /// Physical-session slot transferred with `upstream` into the relay and
    /// replaced together with the socket when the first exchange retries.
    pub(super) cap_guard: Option<ExitIpSessionGuard>,
    pub(super) same_sni_guard: Option<SameSniProfileGuard>,
    /// Client host hint the upstream was opened with; a replacement connect must reuse it.
    pub(super) host_hint: Option<String>,
}

pub(super) fn connect_immediate_route(
    target: SocketAddr,
    state: &RuntimeState,
    host_hint: Option<String>,
) -> Result<UpstreamRoute, ConnectRelayError> {
    let same_sni_guard = acquire_same_sni_guard(state, host_hint.as_deref());
    let (upstream, route, cap_guard) =
        super::super::super::routing::connect_target(target, state, None, false, host_hint.clone())
            .map_err(|err| ConnectRelayError::new(err, false))?;
    Ok(UpstreamRoute { upstream, route, seed_request: None, cap_guard, same_sni_guard, host_hint })
}

pub(super) fn connect_provisional_route(
    target: SocketAddr,
    state: &RuntimeState,
    route: RuntimeConnectionRoute,
    host: Option<String>,
) -> Result<UpstreamRoute, ConnectRelayError> {
    let same_sni_guard = acquire_same_sni_guard(state, host.as_deref());
    let (upstream, route, cap_guard) =
        super::super::super::routing::connect_provisional_target_with_route(target, state, route, host.clone())
            .map_err(|err| ConnectRelayError::new(err, false))?;
    Ok(UpstreamRoute { upstream, route, cap_guard, same_sni_guard, seed_request: None, host_hint: host })
}

pub(super) fn connect_delayed_route(
    target: SocketAddr,
    state: &RuntimeState,
    host_hint: Option<String>,
    route: RuntimeConnectionRoute,
    payload: Vec<u8>,
) -> Result<UpstreamRoute, ConnectRelayError> {
    let host = state.relay.extract_relay_payload_host(&payload).or(host_hint);
    let same_sni_guard = acquire_same_sni_guard(state, host.as_deref());
    let (upstream, route, cap_guard) =
        super::super::super::routing::connect_target_with_route(target, state, route, Some(&payload), host.clone())
            .map_err(|err| ConnectRelayError::with_seed_request(err, true, Some(payload.clone())))?;
    Ok(UpstreamRoute { upstream, route, seed_request: Some(payload), cap_guard, same_sni_guard, host_hint: host })
}

pub(super) fn connect_ws_seed_route(
    target: SocketAddr,
    state: &RuntimeState,
    host_hint: Option<String>,
    seed_request: Vec<u8>,
) -> Result<UpstreamRoute, ConnectRelayError> {
    let same_sni_guard = acquire_same_sni_guard(state, host_hint.as_deref());
    let seed_request = (!seed_request.is_empty()).then_some(seed_request);
    let (upstream, route, cap_guard) =
        super::super::super::routing::connect_target(target, state, seed_request.as_deref(), true, host_hint.clone())
            .map_err(|err| ConnectRelayError::new(err, true))?;
    Ok(UpstreamRoute { upstream, route, seed_request, cap_guard, same_sni_guard, host_hint })
}

/// Pass-through flows carry the client's own TLS stack, so the learned
/// same-SNI/profile cap (which targets owned-stack fingerprints) is advisory
/// here, like the per-exit-IP cap: at cap the flow proceeds without a slot.
pub(super) fn acquire_same_sni_guard(state: &RuntimeState, host: Option<&str>) -> Option<SameSniProfileGuard> {
    let guard = state.limits.try_acquire_pass_through_sni_session(host?);
    if guard.is_none() {
        // Privacy: never log the host (network-fingerprint-privacy rule).
        tracing::debug!(
            target: "ripdpi::proxy::same_sni_cap",
            "pass-through same-SNI concurrency above cap; proceeding without a slot (advisory cap)"
        );
    }
    guard
}
