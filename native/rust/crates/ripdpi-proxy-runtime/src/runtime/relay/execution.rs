use crate::runtime::relay::session::AdaptiveFeedbackAttempts;
use ripdpi_ws_transport_port::ClientStream;
use std::io;
use std::net::{SocketAddr, TcpStream};

use super::super::routing::{advance_route_for_failure, emit_failure_classified, note_block_signal_for_failure};
use super::super::state::RuntimeState;
use super::failure_retry::record_stream_relay_success;
use super::session::RelaySession;
use super::stream_copy::{RelayStreamSettings, relay_freeze_point, relay_streams};
use crate::runtime::types::{RuntimeConnectionRoute, RuntimeRelayTimeouts};

#[inline(never)]
pub(super) fn relay_established_streams(
    client: ClientStream,
    upstream: TcpStream,
    state: &RuntimeState,
    route: RuntimeConnectionRoute,
    session_state: RelaySession,
    success_host: Option<String>,
) -> io::Result<RelaySession> {
    let _active_upstream = state.register_active_upstream_tcp_socket(&upstream)?;
    let relay_settings = relay_stream_settings(state, route.group_index)?;
    relay_streams(client, upstream, state, route.group_index, relay_settings, session_state, success_host)
}

fn relay_stream_settings(state: &RuntimeState, group_index: usize) -> io::Result<RelayStreamSettings> {
    Ok(RelayStreamSettings {
        group: state.relay_group(group_index)?,
        rotation_seed: state.relay_rotation_seed(group_index)?,
    })
}

pub(super) struct RelayResultContext<'a> {
    pub(super) relay_timeouts: RuntimeRelayTimeouts,
    pub(super) target: SocketAddr,
    pub(super) route: &'a RuntimeConnectionRoute,
    pub(super) success_host: Option<&'a str>,
    pub(super) success_payload: Option<&'a [u8]>,
    pub(super) success_strategy_family: Option<&'a str>,
    pub(super) primary_strategy_family: Option<&'a str>,
}

#[inline(never)]
pub(super) fn record_relay_result(
    relay_result: &io::Result<RelaySession>,
    state: &RuntimeState,
    context: RelayResultContext<'_>,
) -> io::Result<()> {
    if let Ok(final_state) = relay_result
        && final_state.permits_success()
        && final_state.has_inbound_payload()
    {
        record_stream_relay_success(
            state,
            context.target,
            context.route,
            context.success_host,
            context.success_payload,
            context.success_strategy_family,
            context.primary_strategy_family,
            AdaptiveFeedbackAttempts {
                fake_ttl: final_state.fake_ttl_attempt,
                server_ttl: final_state.server_ttl,
                evolution: final_state.evolution_attempt,
            },
        )?;
    }
    if let Err(err) = relay_result
        && let Some(stall) = relay_freeze_point(err)
    {
        let failure = RuntimeState::classify_relay_connection_freeze(stall, context.relay_timeouts);
        note_block_signal_for_failure(state, context.success_host, &failure, None);
        emit_failure_classified(state, context.target, &failure, context.success_host);
        // A freeze after the first response revokes nothing that was recorded, so the failure
        // trains the route cache, keyed on the target, before the next connection picks a group.
        // Autolearn stays host-only, so this is also the path IP-only flows learn through.
        advance_route_for_failure(
            state,
            context.target,
            context.route,
            context.success_host.map(str::to_owned),
            context.success_payload,
            &failure,
            None,
            None,
        )?;
    }
    Ok(())
}
