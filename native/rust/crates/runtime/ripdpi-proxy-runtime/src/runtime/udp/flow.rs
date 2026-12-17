use std::collections::HashMap;
use std::io;
use std::net::{SocketAddr, UdpSocket};
use std::time::Instant;

use crate::sync::{Arc, AtomicBool, Ordering};

use super::remote_feedback::{Nonce, send_frame, udp_feedback};
use super::session::UdpFlowSession;
use super::sockets::ClientDatagrams;
use super::upstream_socks::UpstreamUdpSocks;
use crate::runtime::state::model::destination_routing::DestinationEgress;
use crate::runtime::state::model::types::RuntimeConnectionRoute;
use crate::runtime::state::model::udp::{
    RuntimeUdpPacketSettings, RuntimeUdpSocketSettings, RuntimeUdpSourceRebindPolicy,
};
use crate::runtime::state::{RuntimeState, UDP_FLOW_IDLE_TIMEOUT};
use ripdpi_proxy_runtime_adapter::model::runtime_api::AttemptCorrelationId;
use ripdpi_proxy_runtime_adapter::platform::udp_error_queue;

#[derive(Clone, Debug, PartialEq, Eq, Hash)]
/// A flow is one client endpoint talking to one target. The payload-derived host is
/// flow metadata, not identity: only a QUIC Initial carries an SNI, and its follow-up
/// datagrams must keep the same upstream socket and source port (RFC 9000 section 9).
/// A host the client names in the SOCKS5 header is part of the target: every datagram
/// carries it, and two names that resolve to one address are two flows, so a reply is
/// labelled with the host its request named.
pub(super) struct UdpFlowKey {
    pub(super) client: SocketAddr,
    pub(super) target: SocketAddr,
    pub(super) preserve_host_in_response: bool,
    pub(super) authoritative_host: Option<String>,
}

pub(super) struct UdpClientPacket<'a> {
    pub(super) sender: SocketAddr,
    pub(super) original_target: SocketAddr,
    pub(super) payload: &'a [u8],
    pub(super) host: Option<String>,
    pub(super) preserve_host_in_response: bool,
    pub(super) cache_host: bool,
    /// `host` came from the SOCKS5 header, not from the payload.
    pub(super) host_is_authoritative: bool,
    pub(super) quic_sni: Option<String>,
}

impl UdpClientPacket<'_> {
    pub(super) fn flow_key(&self) -> UdpFlowKey {
        UdpFlowKey {
            client: self.sender,
            target: self.original_target,
            preserve_host_in_response: self.preserve_host_in_response,
            authoritative_host: self.host.clone().filter(|_| self.host_is_authoritative),
        }
    }
}

pub(super) struct UdpFlowActivationState {
    // This stop flag publishes no data; its readers only need relaxed loads.
    pub(super) running: Arc<AtomicBool>,
    pub(super) lua_flow: Option<std::sync::Arc<ripdpi_proxy_runtime_adapter::desync_platform::SocketLuaFlow>>,
    pub(super) session: UdpFlowSession,
    pub(super) last_used: Instant,
    pub(super) route: RuntimeConnectionRoute,
    pub(super) destination_egress: DestinationEgress,
    pub(super) socket_settings: RuntimeUdpSocketSettings,
    pub(super) packet_settings: RuntimeUdpPacketSettings,
    pub(super) source_rebind_policy: RuntimeUdpSourceRebindPolicy,
    pub(super) execution_family: Option<&'static str>,
    pub(super) attempt_token: Option<AttemptCorrelationId>,
    pub(super) evolution_attempt: Option<crate::runtime::state::model::desync::EvolutionAttempt>,
    pub(super) host: Option<String>,
    pub(super) payload: Vec<u8>,
    pub(super) awaiting_response: bool,
    /// A response attributed to real traffic arrived on the current target. Later client datagrams then
    /// never re-arm `awaiting_response`, so idle expiry cannot judge the flow unanswered.
    pub(super) answered: bool,
    pub(super) upstream: UdpSocket,
    pub(super) remote_feedback: super::remote_feedback::FlowFeedback,
    pub(super) quic_migrated: bool,
    pub(super) logical_target: SocketAddr,
    pub(super) current_target: SocketAddr,
    pub(super) target_candidates: Vec<SocketAddr>,
    pub(super) target_index: usize,
    pub(super) cache_host: bool,
    /// Live upstream SOCKS5 UDP ASSOCIATE session, present iff this flow's route
    /// group configures `ext_socks`. Owning it keeps the control TCP open for
    /// the flow lifetime (RFC 1928 ties the relay binding to that connection).
    pub(super) upstream_socks: Option<UpstreamUdpSocks>,
}

impl UdpFlowActivationState {
    /// `true` when datagrams to `upstream` must be RFC 1928-framed for a SOCKS5
    /// UDP relay rather than sent raw to the target.
    pub(super) fn socks_framed(&self) -> bool {
        self.upstream_socks.is_some()
    }

    pub(super) fn pending_payload(&self) -> &[u8] {
        self.session.pending_initial().unwrap_or(&self.payload)
    }

    pub(super) fn is_active(&self, state: &RuntimeState) -> bool {
        self.running.load(Ordering::Relaxed)
            && !state.shutdown_requested()
            && self.upstream_socks.as_ref().is_none_or(super::upstream_socks::UpstreamUdpSocks::is_open)
    }
}

#[derive(Debug, Default)]
pub(super) struct UdpFlowExpirySchedule {
    next_deadline: Option<Instant>,
}

impl UdpFlowExpirySchedule {
    pub(super) fn refresh(&mut self, last_used: impl Iterator<Item = Instant>) {
        self.next_deadline = last_used.map(|last_used| last_used + UDP_FLOW_IDLE_TIMEOUT).min();
    }

    pub(super) fn next_deadline(&self) -> Option<Instant> {
        self.next_deadline
    }

    pub(super) fn is_due(&self, now: Instant) -> bool {
        self.next_deadline.is_some_and(|deadline| now >= deadline)
    }
}

pub(super) fn udp_flow_at_capacity<T>(
    flow_state: &HashMap<UdpFlowKey, T>,
    flow_key: &UdpFlowKey,
    flow_limit: usize,
) -> bool {
    ripdpi_proxy_runtime_adapter::model::config::udp_flow_at_capacity(
        flow_state.contains_key(flow_key),
        flow_state.len(),
        flow_limit,
    )
}

pub(super) fn drain_errors(
    state: &crate::runtime::state::RuntimeState,
    client_relay: &impl ClientDatagrams,
    key: &UdpFlowKey,
    entry: &mut UdpFlowActivationState,
    nonce: Option<&Nonce>,
) -> io::Result<bool> {
    let Some(nonce) = nonce else { return Ok(false) };
    if !entry.remote_feedback.enabled || !entry.is_active(state) {
        return Ok(false);
    }
    let Ok(errors) = udp_error_queue::drain(&entry.upstream) else {
        entry.remote_feedback.reset_socket();
        return Ok(false);
    };
    let progressed = !errors.is_empty();
    for error in errors {
        if error.target != entry.current_target
            || error.source.is_ipv4() != entry.logical_target.is_ipv4()
            || entry.current_target.is_ipv4() != entry.logical_target.is_ipv4()
        {
            continue;
        }
        let Some(id) = entry.remote_feedback.matching_id(&error.payload_prefix) else { continue };
        let error = udp_feedback::RemoteError {
            source: error.source,
            target: entry.logical_target,
            icmp_type: error.icmp_type,
            icmp_code: error.icmp_code,
            info: error.info,
        };
        let Ok(frame) = udp_feedback::encode_error(nonce, id, &error) else { continue };
        if !entry.is_active(state) {
            break;
        }
        send_frame(client_relay, key.client, &frame)?;
    }
    Ok(progressed)
}
