use std::collections::HashMap;
use std::io;
use std::net::{SocketAddr, TcpStream};
use std::sync::OnceLock;
use std::time::Instant;

use super::{
    RuntimeState, address_race, connect_target_via_group_with_policy, missing_group_error, record_connect_telemetry,
};
use crate::runtime::routing::failure::{
    advance_route_for_failure, emit_failure_classified, note_block_signal_for_failure,
};
use crate::runtime::routing::select_route;
use crate::runtime::state::model::types::{RuntimeConnectionRoute, RuntimeTransportProtocol};
use ripdpi_session_limit::ExitIpSessionGuard;

pub(in crate::runtime::routing) fn connect_domain_addresses(
    targets: &[SocketAddr],
    state: &RuntimeState,
    original: SocketAddr,
    original_route: &RuntimeConnectionRoute,
    host: Option<&str>,
    payload: Option<&[u8]>,
    provisional: bool,
    allow_unknown_payload: bool,
) -> io::Result<(TcpStream, RuntimeConnectionRoute, Option<ExitIpSessionGuard>)> {
    let policy_for = |address, route: &RuntimeConnectionRoute| {
        let egress = state.routes.destination_egress(address, host, RuntimeTransportProtocol::Tcp);
        if provisional {
            state.routes.provisional_connect_policy(route, egress)
        } else {
            state.routes.connect_policy(route.group_index, payload, false, egress)
        }
    };
    let mut routes = HashMap::new();
    for &candidate in targets {
        let route = if candidate == original {
            original_route.clone()
        } else {
            let selected = select_route(state, candidate, payload, host, !provisional && allow_unknown_payload)
                .or_else(
                    |err| if provisional { select_route(state, candidate, payload, host, true) } else { Err(err) },
                );
            let Ok(route) = selected else { continue };
            route
        };
        routes.insert(candidate, (route, OnceLock::new()));
    }
    let mut addresses: Vec<_> = targets.iter().copied().filter(|ip| routes.contains_key(ip)).collect();
    loop {
        let first = *addresses.first().ok_or_else(|| missing_group_error().into_io_error())?;
        let budget = policy_for(first, &routes[&first].0)
            .ok_or_else(|| missing_group_error().into_io_error())?
            .connect_timeout
            .unwrap_or(crate::runtime::state::HANDSHAKE_TIMEOUT);
        let deadline = Instant::now() + budget;
        let race = |capped| {
            address_race::first_connected(
                &addresses,
                deadline.saturating_duration_since(Instant::now()),
                &|| state.control.shutdown_requested(),
                |candidate, stop, timeout| {
                    let (route, failure) = &routes[&candidate];
                    let mut policy = policy_for(candidate, route).ok_or_else(missing_group_error)?;
                    policy.tfo_enabled = false;
                    policy.connect_timeout = Some(policy.connect_timeout.map_or(timeout, |limit| limit.min(timeout)));
                    let permit = if capped && policy.upstream_socks_addr.is_none() {
                        let Some(guard) = state.limits.try_acquire_exit_session(candidate.ip()) else {
                            return Ok(None);
                        };
                        Some(guard)
                    } else {
                        None
                    };
                    let (stream, start) =
                        connect_target_via_group_with_policy(candidate, host, state, &policy, Some(stop)).inspect_err(
                            |err| {
                                let source = if err.source.kind() == io::ErrorKind::ConnectionAborted
                                    && stop()
                                    && Instant::now() >= deadline
                                {
                                    &io::ErrorKind::TimedOut.into()
                                } else {
                                    &err.source
                                };
                                let _ = failure.set(ripdpi_proxy_runtime_adapter::failure::classify_transport_error(
                                    ripdpi_proxy_runtime_adapter::failure::FailureStage::Connect,
                                    source,
                                ));
                            },
                        )?;
                    Ok(Some((stream, start, permit)))
                },
            )
        };
        let result = race(true).and_then(|winner| match winner {
            Some(_) => Ok(winner),
            None => race(false),
        });
        let error = match result {
            Ok(Some((addr, (stream, started, permit)))) => {
                let (route, _) = routes.remove(&addr).ok_or_else(|| missing_group_error().into_io_error())?;
                state.handshake.note_connected_domain_candidate(addr, true);
                state.control.note_route_selected(addr, route.group_index, host, "dns_address");
                record_connect_telemetry(state, &stream, addr, route.group_index, started);
                return Ok((stream, route, permit));
            }
            Ok(None) => missing_group_error(),
            Err(error) => error,
        };
        crate::runtime::routing::connect::refuse_after_shutdown(state)?;
        if error.is_local_failure(false) {
            return Err(error.into_io_error());
        }
        let failure = ripdpi_proxy_runtime_adapter::failure::classify_transport_error(
            ripdpi_proxy_runtime_adapter::failure::FailureStage::Connect,
            &error.source,
        );
        note_block_signal_for_failure(state, host, &failure, error.tcp_total_retransmissions);
        let mut next = HashMap::new();
        for &addr in &addresses {
            let (route, failure) = &routes[&addr];
            let Some(failure) = failure.get() else { continue };
            emit_failure_classified(state, addr, failure, host);
            if let Some(route) =
                advance_route_for_failure(state, addr, route, host.map(str::to_owned), payload, failure, None, None)?
            {
                next.insert(addr, (route, OnceLock::new()));
            }
        }
        if next.is_empty() {
            state.silent_retries.note_upstream_timeout(error.source.kind() == std::io::ErrorKind::TimedOut);
            state.control.direct_path().note_all_ips_failed(host, targets);
            return Err(error.into_io_error());
        }
        addresses.retain(|addr| next.contains_key(addr));
        routes = next;
    }
}
