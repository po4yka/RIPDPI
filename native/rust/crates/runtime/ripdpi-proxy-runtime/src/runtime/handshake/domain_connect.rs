use std::cell::Cell;
use std::net::{IpAddr, SocketAddr};
use std::time::Instant;

use super::{ClientStream, ConnectRelayError, RuntimeState, SuccessReply, connect_and_relay, forbidden_target_reason};
use crate::feedback::now_millis;
use crate::runtime::state::model::destination_routing::DestinationEgress;
use crate::runtime::state::model::types::RuntimeTransportProtocol;
use crate::runtime_api::AttemptCorrelationId;

#[derive(Default)]
pub(super) struct HandshakeAnswers(Cell<Vec<IpAddr>>);

impl HandshakeAnswers {
    pub(super) fn resolve(&self, state: &RuntimeState, name: &str, deadline: Instant) -> Option<SocketAddr> {
        let addresses = state.resolve_tcp_addresses(name, deadline);
        let first = addresses.first().copied()?;
        self.0.set(addresses);
        Some(SocketAddr::new(first, 0))
    }

    pub(super) fn connect(
        self,
        client: &mut ClientStream,
        first: SocketAddr,
        state: &RuntimeState,
        host: Option<String>,
        token: Option<AttemptCorrelationId>,
        reply: SuccessReply,
    ) -> Result<(), ConnectRelayError> {
        let scoped = state.for_retry_series(first, host.as_deref(), token.is_some());
        let result = self.connect_targets(client, first, &scoped, host, token, reply);
        if result
            .as_ref()
            .err()
            .is_none_or(|err| matches!(err.kind(), std::io::ErrorKind::TimedOut | std::io::ErrorKind::WouldBlock))
        {
            scoped.finish_retry_series();
        }
        result
    }

    fn connect_targets(
        self,
        client: &mut ClientStream,
        first: SocketAddr,
        state: &RuntimeState,
        host: Option<String>,
        token: Option<AttemptCorrelationId>,
        reply: SuccessReply,
    ) -> Result<(), ConnectRelayError> {
        let addresses = self.0.into_inner();
        if addresses.len() < 2 {
            return connect_and_relay(client, first, state, host, token, reply);
        }
        let mut batches = address_batches(client, state, first.port(), host.as_deref(), addresses)?.into_iter();
        let Some(mut addresses) = batches.next() else {
            if state.control.direct_path().owned_stack_required_for_transparent_target(
                first,
                host.as_deref(),
                now_millis(),
            ) {
                return Err(ConnectRelayError::owned_stack_required());
            }
            return Err(ConnectRelayError::ruleset_denied("no eligible proxy destination"));
        };
        loop {
            let target = addresses[0];
            let scoped = state.with_domain_candidates(addresses, host.clone());
            let result = connect_and_relay(client, target, &scoped, host.clone(), token.clone(), reply.clone());
            match result {
                Err(ref err)
                    if !err.success_reply_sent()
                        && !scoped.automatic_retries_paused()
                        && !scoped.handshake.domain_connection_started()
                        && !state.control.shutdown_requested() =>
                {
                    let Some(next) = batches.next() else { return result };
                    state.silent_retries.note_upstream_timeout(false);
                    addresses = next;
                }
                _ => return result,
            }
        }
    }
}

fn address_batches(
    client: &ClientStream,
    state: &RuntimeState,
    port: u16,
    host: Option<&str>,
    addresses: Vec<IpAddr>,
) -> std::io::Result<Vec<Vec<SocketAddr>>> {
    let peer = client.peer()?;
    let local = client.local_addr()?;
    let mut batches = Vec::new();
    let mut ordinary = Vec::new();
    let now = now_millis();
    for ip in addresses {
        let addr = SocketAddr::new(ip, port);
        if forbidden_target_reason(peer, local, addr, state).is_some()
            || !state.handshake.transparent_target_allowed(addr)
            || state.routes.destination_egress(addr, host, RuntimeTransportProtocol::Tcp) == DestinationEgress::Block
            || state.select_initial_route(addr, None, host, true, RuntimeTransportProtocol::Tcp).is_none()
        {
            continue;
        }
        let preferred = state.preferred_targets_for_transport(addr, host, RuntimeTransportProtocol::Tcp, now);
        if preferred.is_empty() {
            continue;
        }
        if preferred != [addr]
            || state.relay.should_ws_tunnel_first(addr).is_some()
            || state.relay.should_ws_tunnel_fallback(addr).is_some()
        {
            if !ordinary.is_empty() {
                batches.push(std::mem::take(&mut ordinary));
            }
            batches.push(vec![addr]);
        } else {
            ordinary.push(addr);
        }
    }
    if !ordinary.is_empty() {
        batches.push(ordinary);
    }
    Ok(batches)
}
