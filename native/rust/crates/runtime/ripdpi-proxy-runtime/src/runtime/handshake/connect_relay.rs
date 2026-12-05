use ripdpi_ws_transport_port::ClientStream;
use std::io;
use std::net::{SocketAddr, TcpStream};

mod delay;
mod error;
#[cfg(all(test, not(feature = "loom")))]
mod http_connect_tests;
mod relay;
mod reply;
mod routes;
#[cfg(all(test, not(feature = "loom")))]
mod socks4_delay_tests;
#[cfg(all(test, not(feature = "loom")))]
mod socks5_delay_tests;
mod socks_delay;
#[cfg(all(test, not(feature = "loom")))]
mod tcp_reuse_tests;
#[cfg(all(test, not(feature = "loom")))]
mod tests;
#[cfg(all(test, not(feature = "loom")))]
mod transparent_tests;
mod ws_fallback;
mod ws_first;

use super::super::state::RuntimeState;
use super::protocol_io::HandshakeKind;
use super::ws_tunnel::{WsTunnelResult, run_ws_tunnel, run_ws_tunnel_with_seed};
use crate::runtime::state::model::destination_routing::DestinationEgress;
use crate::runtime::state::model::types::RuntimeConnectionRoute;
use crate::runtime::state::model::types::RuntimeTransportProtocol;
use delay::maybe_delay_connect;
use relay::{connect_after_ws_attempt, delayed_connect_relay, immediate_connect_relay};
use reply::write_success_reply;
use ripdpi_proxy_runtime_adapter::model::runtime_api::AttemptCorrelationId;
use socks_delay::DelayConnect;
use ws_fallback::run_ws_fallback_after_desync;
use ws_first::{AlwaysWsOutcome, run_ws_always_first};

pub(super) use error::{ConnectPolicyRejection, ConnectRelayError};
pub(super) use reply::SuccessReply;
pub(super) fn write_remote_success_reply(
    client: &mut ClientStream,
    reply: &SuccessReply,
    upstream: &TcpStream,
) -> io::Result<()> {
    write_success_reply(client, reply, Some(upstream))
}

/// Common connect/relay policy flow; plaintext address input does not use WS escalation.
///
/// Handles:
/// 1. WS tunnel Always mode attempt
/// 2. Delay connect (read first request before connecting)
/// 3. Route selection + upstream relay
/// 4. WS tunnel Fallback mode on desync failure
///
/// Returns the raw error on failure; callers handle protocol-specific error policy.
pub(super) fn connect_and_relay(
    client: &mut ClientStream,
    target: SocketAddr,
    state: &RuntimeState,
    host_hint: Option<String>,
    attempt_token: Option<AttemptCorrelationId>,
    reply: SuccessReply,
) -> Result<(), ConnectRelayError> {
    if !state.transparent_target_allowed(target) {
        return Err(ConnectRelayError::ruleset_denied("IPv6 is disabled for transparent proxy destinations"));
    }
    if let Some(reason) = super::forbidden_target_reason(client.peer()?, client.local_addr()?, target, state) {
        return Err(ConnectRelayError::ruleset_denied(reason));
    }
    connect_and_relay_with(
        client,
        target,
        state,
        host_hint,
        reply,
        attempt_token,
        write_success_reply,
        |client, state| run_ws_tunnel(client, target, state),
        |client, seed, state| run_ws_tunnel_with_seed(client, target, seed, state),
        maybe_delay_connect,
        immediate_connect_relay,
        delayed_connect_relay,
        connect_after_ws_attempt,
    )
}

#[allow(clippy::too_many_arguments)]
fn connect_and_relay_with<
    WriteSuccessReply,
    RunWsTunnel,
    RunWsTunnelWithSeed,
    MaybeDelayConnect,
    ImmediateConnectRelay,
    DelayedConnectRelay,
    ConnectAfterWsAttempt,
>(
    client: &mut ClientStream,
    target: SocketAddr,
    state: &RuntimeState,
    host_hint: Option<String>,
    reply: SuccessReply,
    attempt_token: Option<AttemptCorrelationId>,
    mut write_success_reply_fn: WriteSuccessReply,
    mut run_ws_tunnel_fn: RunWsTunnel,
    mut run_ws_tunnel_with_seed_fn: RunWsTunnelWithSeed,
    mut maybe_delay_connect_fn: MaybeDelayConnect,
    mut immediate_connect_relay_fn: ImmediateConnectRelay,
    mut delayed_connect_relay_fn: DelayedConnectRelay,
    mut connect_after_ws_attempt_fn: ConnectAfterWsAttempt,
) -> Result<(), ConnectRelayError>
where
    WriteSuccessReply: FnMut(&mut ClientStream, &SuccessReply, Option<&TcpStream>) -> io::Result<()>,
    RunWsTunnel: FnMut(ClientStream, &RuntimeState) -> WsTunnelResult,
    RunWsTunnelWithSeed: FnMut(ClientStream, Vec<u8>, &RuntimeState) -> WsTunnelResult,
    MaybeDelayConnect: FnMut(
        &mut ClientStream,
        &RuntimeState,
        SocketAddr,
        Option<&str>,
        Option<HandshakeKind>,
    ) -> Result<DelayConnect, ConnectRelayError>,
    ImmediateConnectRelay: FnMut(
        &mut ClientStream,
        SocketAddr,
        &RuntimeState,
        Option<String>,
        &SuccessReply,
        bool,
        Option<AttemptCorrelationId>,
    ) -> Result<(), ConnectRelayError>,
    DelayedConnectRelay: FnMut(
        &mut ClientStream,
        SocketAddr,
        &RuntimeState,
        Option<String>,
        RuntimeConnectionRoute,
        Vec<u8>,
        Option<AttemptCorrelationId>,
    ) -> Result<(), ConnectRelayError>,
    ConnectAfterWsAttempt:
        FnMut(&mut ClientStream, SocketAddr, &RuntimeState, Option<String>, Vec<u8>) -> Result<(), ConnectRelayError>,
{
    let destination_egress = state.destination_egress(target, host_hint.as_deref(), RuntimeTransportProtocol::Tcp);
    if destination_egress == DestinationEgress::Block {
        return Err(ConnectRelayError::ruleset_denied("destination blocked by routing policy"));
    }
    if state.owned_stack_required_for_transparent_target(
        target,
        host_hint.as_deref(),
        crate::runtime::state::learning::direct_path::now_millis(),
    ) {
        return Err(ConnectRelayError::owned_stack_required());
    }
    let defer_ws_for_destination = destination_egress == DestinationEgress::Direct
        || (host_hint.is_none() && state.destination_policy_may_need_host());

    if !matches!(reply, SuccessReply::PlainAddress)
        && !defer_ws_for_destination
        && let Some(outcome) =
            run_ws_always_first(client, target, state, &reply, &mut write_success_reply_fn, &mut run_ws_tunnel_fn)?
    {
        return match outcome {
            AlwaysWsOutcome::Handled => Ok(()),
            AlwaysWsOutcome::FallbackToDesync { seed_request } => {
                connect_after_ws_attempt_fn(client, target, state, host_hint, seed_request)
            }
            AlwaysWsOutcome::Failed(err) => Err(err),
            AlwaysWsOutcome::CarrierFailed(err) => {
                ws_first::normal_after_carrier_failure(client, target, state, host_hint, err)
            }
        };
    }

    let desync_result =
        match maybe_delay_connect_fn(client, state, target, host_hint.as_deref(), reply.handshake_kind())? {
            DelayConnect::Immediate { success_reply_sent } => {
                immediate_connect_relay_fn(client, target, state, host_hint, &reply, success_reply_sent, attempt_token)
            }
            DelayConnect::Delayed { route, payload } => {
                delayed_connect_relay_fn(client, target, state, host_hint, route, payload, attempt_token)
            }
            DelayConnect::Connected(upstream) => {
                relay::connected_relay(client, target, state, *upstream, attempt_token)
            }
            DelayConnect::Closed => Ok(()),
        };

    match desync_result {
        Ok(()) => Ok(()),
        // A stopped runtime refuses new connects; that is a stop, not a desync failure,
        // so it must not open a WS fallback connection after the drain.
        Err(err)
            if matches!(reply, SuccessReply::PlainAddress)
                || defer_ws_for_destination
                || state.automatic_retries_paused()
                || state.shutdown_requested() =>
        {
            Err(err)
        }
        Err(err) => run_ws_fallback_after_desync(
            client,
            target,
            state,
            &reply,
            err,
            &mut write_success_reply_fn,
            &mut run_ws_tunnel_fn,
            &mut run_ws_tunnel_with_seed_fn,
        ),
    }
}
