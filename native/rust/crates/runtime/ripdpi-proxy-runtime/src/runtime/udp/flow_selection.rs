use ripdpi_proxy_runtime_adapter::model::runtime_api::RuntimeTelemetryEvent;
use std::collections::HashMap;
use std::io;
use std::net::{SocketAddr, UdpSocket};
use std::time::Instant;

use crate::sync::{Arc, AtomicBool, Ordering};

use super::feedback::note_udp_flow_timeout_failure;
use super::flow::{UdpClientPacket, UdpFlowActivationState, UdpFlowKey, udp_flow_at_capacity};
use super::session::UdpFlowSession;
use super::sockets::build_udp_upstream_socket;
use super::upstream_send::send_udp_flow_payload_with_host;
use super::upstream_socks::{UpstreamUdpSocks, open_upstream_udp_associate};
use crate::runtime::routing::{preferred_targets_for_transport, select_route_for_transport};
use crate::runtime::state::model::destination_routing::DestinationEgress;
use crate::runtime::state::model::types::{RuntimeConnectionRoute, RuntimeTransportProtocol};
use crate::runtime::state::model::udp::UdpFlowGroupPolicy;
use crate::runtime::state::{RuntimeState, UDP_FLOW_IDLE_TIMEOUT};
use ripdpi_proxy_runtime_adapter::model::runtime_api::AttemptCorrelationId;
use std::collections::hash_map::Entry;

struct UdpFlowSelection<U> {
    target: SocketAddr,
    target_index: usize,
    route: RuntimeConnectionRoute,
    policy: UdpFlowGroupPolicy,
    upstream: U,
}

/// Build the protected upstream UDP socket for a flow, plus (when the group
/// configures `ext_socks`) the live SOCKS5 UDP ASSOCIATE session.
///
/// Direct path: the upstream socket connects straight to `target`.
/// Upstream-SOCKS path: a protected control TCP runs the ASSOCIATE handshake to
/// learn the relay `BND.ADDR:BND.PORT`, then the protected upstream UDP socket
/// connects to that relay endpoint (NOT `target`). Both sockets are protected by
/// their respective platform constructors before any connect/bind.
fn build_udp_flow_upstream(
    state: &RuntimeState,
    target: SocketAddr,
    protect_path: Option<&str>,
    group_policy: &UdpFlowGroupPolicy,
    running: &Arc<AtomicBool>,
) -> io::Result<(UdpSocket, Option<UpstreamUdpSocks>)> {
    ensure_running(state, running)?;
    let Some(upstream_socks_addr) = group_policy.upstream_socks_addr else {
        let socket = build_udp_upstream_socket(target, protect_path, group_policy.socket.bind_low_port)?;
        return Ok((socket, None));
    };
    let session =
        open_upstream_udp_associate(upstream_socks_addr, protect_path, group_policy.connect_timeout, state, running)?;
    let socket = build_udp_upstream_socket(session.relay_endpoint, protect_path, group_policy.socket.bind_low_port)?;
    Ok((socket, Some(session)))
}

pub(super) fn ensure_udp_flow_selected(
    state: &RuntimeState,
    protect_path: Option<&str>,
    flow_state: &mut HashMap<UdpFlowKey, UdpFlowActivationState>,
    flow_limit: usize,
    packet: &UdpClientPacket<'_>,
    now: Instant,
    attempt_token: Option<&AttemptCorrelationId>,
    running: &Arc<AtomicBool>,
) -> io::Result<bool> {
    let flow_key = packet.flow_key();
    if flow_state
        .get(&flow_key)
        .is_some_and(|entry| entry.upstream_socks.as_ref().is_some_and(|control| !control.is_open()))
    {
        flow_state.remove(&flow_key);
    }
    if udp_flow_at_capacity(flow_state, &flow_key, flow_limit) {
        tracing::warn!(flows = flow_state.len(), limit = flow_limit, "UDP flow rejected: at capacity");
        state.emit(RuntimeTelemetryEvent::ClientSlotExhausted);
        return Ok(false);
    }

    let entry = match flow_state.entry(flow_key) {
        Entry::Occupied(entry) => entry.into_mut(),
        Entry::Vacant(entry) => {
            let Some(initial_entry) =
                build_initial_udp_flow_entry(state, protect_path, packet, now, attempt_token, running)?
            else {
                return Ok(false);
            };
            entry.insert(initial_entry);
            return Ok(true);
        }
    };
    update_udp_flow_selection(state, protect_path, entry, packet)
}

fn select_udp_flow_target<U>(
    state: &RuntimeState,
    host: Option<&str>,
    quic_sni: Option<&str>,
    payload: &[u8],
    target_candidates: &[SocketAddr],
    start: (usize, &'static str),
    egress: DestinationEgress,
    mut upstream_for: impl FnMut(SocketAddr, &UdpFlowGroupPolicy) -> io::Result<U>,
) -> Option<UdpFlowSelection<U>> {
    let (start_index, phase) = start;
    if egress == DestinationEgress::Block {
        return None;
    }
    for (target_index, &target) in target_candidates.iter().enumerate().skip(start_index) {
        let route = match quic_sni {
            Some(sni) => state.select_observed_quic(target, payload, sni),
            None => {
                select_route_for_transport(state, target, Some(payload), host, false, RuntimeTransportProtocol::Udp)
                    .ok()
            }
        };
        let Some(route) = route else { continue };
        state.emit(RuntimeTelemetryEvent::RouteSelected { target, group_index: route.group_index, host, phase });
        let Some(policy) = state.udp_flow_group_policy(route.group_index, egress) else { continue };
        if let Ok(upstream) = upstream_for(target, &policy) {
            return Some(UdpFlowSelection { target, target_index, route, policy, upstream });
        }
    }
    None
}

pub(super) fn store_udp_route_hint(state: &RuntimeState, entry: &UdpFlowActivationState) -> io::Result<()> {
    if let Some(host) = entry.host.clone().filter(|_| entry.cache_host) {
        state.store_udp_route_hint(
            entry.logical_target,
            entry.route.group_index,
            entry.route.attempted_mask,
            Some(host),
        );
    }
    Ok(())
}

pub(super) fn try_advance_udp_preferred_target(
    state: &RuntimeState,
    protect_path: Option<&str>,
    entry: &mut UdpFlowActivationState,
    now: Instant,
) -> io::Result<bool> {
    let payload = entry.pending_payload().to_vec();
    let hello = entry.session.retry_hello().cloned();
    let quic_sni = hello
        .as_ref()
        .filter(|hello| {
            state.udp_quic_mode(hello.version) != ripdpi_proxy_runtime_adapter::model::config::QuicInitialMode::Disabled
        })
        .and_then(|hello| std::str::from_utf8(hello.host()).ok())
        .filter(|sni| !sni.is_empty());
    let mut next_index = entry.target_index + 1;
    while let Some(selection) = select_udp_flow_target(
        state,
        entry.host.as_deref(),
        quic_sni,
        payload.as_slice(),
        &entry.target_candidates,
        (next_index, "edge_fallback"),
        entry.destination_egress,
        |target, policy| build_udp_flow_upstream(state, target, protect_path, policy, &entry.running),
    ) {
        state.discard_evolver_attempt(entry.evolution_attempt.take());
        entry.route = selection.route;
        entry.socket_settings = selection.policy.socket;
        entry.packet_settings = selection.policy.packet;
        entry.source_rebind_policy = selection.policy.source_rebind;
        entry.execution_family = selection.policy.execution_family;
        entry.remote_feedback.reset_socket();
        entry.session.reset_response_evidence();
        entry.upstream = selection.upstream.0;
        entry.upstream_socks = selection.upstream.1;
        entry.current_target = selection.target;
        entry.target_index = selection.target_index;
        entry.quic_migrated = false;
        entry.answered = false;
        store_udp_route_hint(state, entry)?;
        ensure_running(state, &entry.running)?;
        match send_udp_flow_payload_with_host(state, entry, payload.as_slice(), now, protect_path, hello.as_ref(), None)
        {
            Ok(()) => return Ok(true),
            Err(_) => next_index = entry.target_index + 1,
        }
    }
    Ok(false)
}

fn build_initial_udp_flow_entry(
    state: &RuntimeState,
    protect_path: Option<&str>,
    packet: &UdpClientPacket<'_>,
    now: Instant,
    attempt_token: Option<&AttemptCorrelationId>,
    running: &Arc<AtomicBool>,
) -> io::Result<Option<UdpFlowActivationState>> {
    let destination_egress =
        state.destination_egress(packet.original_target, packet.host.as_deref(), RuntimeTransportProtocol::Udp);
    if destination_egress == DestinationEgress::Block {
        return Ok(None);
    }
    let target_candidates = preferred_targets_for_transport(
        state,
        packet.original_target,
        packet.host.as_deref(),
        RuntimeTransportProtocol::Udp,
    );
    let Some(selection) = select_udp_flow_target(
        state,
        packet.host.as_deref(),
        packet.quic_sni.as_deref(),
        packet.payload,
        &target_candidates,
        (0, "initial"),
        destination_egress,
        |target, policy| build_udp_flow_upstream(state, target, protect_path, policy, running),
    ) else {
        return Ok(None);
    };
    let entry = UdpFlowActivationState {
        running: running.clone(),
        lua_flow: state.new_lua_flow(),
        session: UdpFlowSession::new(),
        last_used: now,
        route: selection.route,
        destination_egress,
        socket_settings: selection.policy.socket,
        packet_settings: selection.policy.packet,
        source_rebind_policy: selection.policy.source_rebind,
        execution_family: selection.policy.execution_family,
        attempt_token: attempt_token.cloned(),
        evolution_attempt: None,
        host: packet.host.clone(),
        payload: Vec::new(),
        awaiting_response: true,
        answered: false,
        upstream: selection.upstream.0,
        remote_feedback: crate::runtime::udp::remote_feedback::FlowFeedback::default(),
        quic_migrated: false,
        logical_target: packet.original_target,
        current_target: selection.target,
        target_candidates,
        target_index: selection.target_index,
        cache_host: packet.cache_host,
        upstream_socks: selection.upstream.1,
    };
    store_udp_route_hint(state, &entry)?;
    Ok(Some(entry))
}

fn update_udp_flow_selection(
    state: &RuntimeState,
    protect_path: Option<&str>,
    entry: &mut UdpFlowActivationState,
    packet: &UdpClientPacket<'_>,
) -> io::Result<bool> {
    // Follow-up datagrams (QUIC Handshake or short header) carry no host and keep the
    // flow's upstream. Only a different known host reselects; a payload that no longer
    // matches the group does not, since a new socket would move the connection's source port.
    let Some(host) = packet.host.as_deref() else {
        return Ok(entry.destination_egress != DestinationEgress::Block);
    };
    if entry.host.as_deref() == Some(host) && packet.quic_sni.is_none() {
        return Ok(entry.destination_egress != DestinationEgress::Block);
    }
    let egress = state.destination_egress(packet.original_target, Some(host), RuntimeTransportProtocol::Udp);
    let active_policy = state.udp_flow_group_policy(entry.route.group_index, entry.destination_egress);
    let candidates =
        preferred_targets_for_transport(state, packet.original_target, Some(host), RuntimeTransportProtocol::Udp);
    let selection = select_udp_flow_target(
        state,
        Some(host),
        packet.quic_sni.as_deref(),
        packet.payload,
        &candidates,
        (0, "payload_reselect"),
        egress,
        |target, policy| {
            if target == entry.current_target
                && active_policy.is_some_and(|active| {
                    active.socket.bind_low_port == policy.socket.bind_low_port
                        && active.upstream_socks_addr == policy.upstream_socks_addr
                })
            {
                Ok(None)
            } else {
                build_udp_flow_upstream(state, target, protect_path, policy, &entry.running).map(Some)
            }
        },
    );
    let Some(selection) = selection else {
        entry.destination_egress = DestinationEgress::Block;
        return Ok(false);
    };
    let route_changed = entry.route.group_index != selection.route.group_index;
    let host_changed = entry.host.as_deref() != Some(host);
    if route_changed || host_changed {
        state.discard_evolver_attempt(entry.evolution_attempt.take());
    }
    if let Some((upstream, socks)) = selection.upstream {
        entry.remote_feedback.reset_socket();
        entry.session.reset_response_evidence();
        entry.upstream = upstream;
        entry.upstream_socks = socks;
        entry.quic_migrated = false;
        entry.answered = false;
    }
    entry.route = selection.route;
    entry.destination_egress = egress;
    entry.socket_settings = selection.policy.socket;
    entry.packet_settings = selection.policy.packet;
    entry.source_rebind_policy = selection.policy.source_rebind;
    entry.execution_family = selection.policy.execution_family;
    entry.current_target = selection.target;
    entry.target_candidates = candidates;
    entry.target_index = selection.target_index;
    entry.host.clone_from(&packet.host);
    entry.cache_host = packet.cache_host;
    if host_changed || route_changed {
        store_udp_route_hint(state, entry)?;
    }
    Ok(true)
}

fn ensure_running(state: &RuntimeState, running: &AtomicBool) -> io::Result<()> {
    if !running.load(Ordering::Relaxed) || state.shutdown_requested() {
        return Err(io::Error::new(io::ErrorKind::ConnectionAborted, "UDP association stopped"));
    }
    Ok(())
}

pub(super) fn expire_udp_flows(
    state: &RuntimeState,
    flow_state: &mut HashMap<UdpFlowKey, UdpFlowActivationState>,
    protect_path: Option<&str>,
    now: Instant,
    expired: &mut Vec<UdpFlowKey>,
) -> io::Result<()> {
    expired.clear();
    expired.extend(
        flow_state
            .iter()
            .filter(|(_, value)| now.duration_since(value.last_used) >= UDP_FLOW_IDLE_TIMEOUT)
            .map(|(key, _)| key.clone()),
    );

    for key in expired.iter() {
        let Some(mut entry) = flow_state.remove(key) else {
            continue;
        };
        if !entry.is_active(state)
            || !entry.awaiting_response
            || !entry.session.feedback_is_eligible()
            || entry.session.has_unverifiable_client_offer()
            || entry.session.has_provisional_retry()
        {
            state.discard_evolver_attempt(entry.evolution_attempt);
            continue;
        }
        if try_advance_udp_preferred_target(state, protect_path, &mut entry, now)? {
            flow_state.insert(key.clone(), entry);
            continue;
        }
        note_udp_flow_timeout_failure(state, &entry)?;
    }
    Ok(())
}

pub(super) fn retire_failed_udp_flow(
    state: &RuntimeState,
    flow_state: &mut HashMap<UdpFlowKey, UdpFlowActivationState>,
    key: &UdpFlowKey,
    protect_path: Option<&str>,
    now: Instant,
) -> io::Result<()> {
    let Some(mut entry) = flow_state.remove(key) else {
        return Ok(());
    };
    if !entry.is_active(state) {
        state.discard_evolver_attempt(entry.evolution_attempt);
        return Ok(());
    }
    if try_advance_udp_preferred_target(state, protect_path, &mut entry, now)? {
        flow_state.insert(key.clone(), entry);
        return Ok(());
    }
    note_udp_flow_timeout_failure(state, &entry)
}
