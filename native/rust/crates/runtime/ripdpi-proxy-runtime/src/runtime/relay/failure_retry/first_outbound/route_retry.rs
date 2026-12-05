use ripdpi_proxy_runtime_adapter::model::runtime_api::RuntimeTelemetryEvent;
use ripdpi_ws_transport_port::ClientStream;
use std::io::{self, Write};
use std::net::{SocketAddr, TcpStream};

use ripdpi_session_limit::ExitIpSessionGuard;

use crate::runtime::relay::failure_retry::retry_logic::{
    classify_bounded_first_write_failure, classify_first_write_failure, should_retry_syn_data_without_tfo,
};
use crate::runtime::relay::session::{FirstOutboundSession, FirstResponseVerdict};
use crate::runtime::routing::{
    advance_route_for_failure, emit_failure_classified, reconnect_target, reconnect_target_without_tfo,
};
use crate::runtime::state::RuntimeState;
use crate::runtime::state::model::desync::{EvolutionAttempt, FakeTtlAttempt, OutboundSendError};
use crate::runtime::state::model::failure::{RuntimeClassifiedFailure, RuntimeFailureAction, RuntimeFailureClass};
use crate::runtime::state::model::types::RuntimeConnectionRoute;

#[derive(Default)]
pub(super) struct RouteRetryState {
    syn_data_retry_attempted: bool,
}

pub(super) struct ReconnectedRoute {
    pub(super) upstream: TcpStream,
    pub(super) cap_guard: Option<ExitIpSessionGuard>,
    pub(super) route: RuntimeConnectionRoute,
}

pub(super) struct FirstResponseFailureContext<'a> {
    pub(super) state: &'a RuntimeState,
    pub(super) target: SocketAddr,
    pub(super) route: &'a RuntimeConnectionRoute,
    pub(super) host: Option<String>,
    pub(super) original_request: &'a [u8],
    /// Whether the socket that failed used TCP Fast Open.
    pub(super) socket_used_tfo: bool,
    pub(super) failure: &'a RuntimeClassifiedFailure,
    pub(super) response_bytes: Option<Vec<u8>>,
}

pub(super) struct FirstWriteFailureContext<'a> {
    pub(super) state: &'a RuntimeState,
    pub(super) target: SocketAddr,
    pub(super) route: &'a RuntimeConnectionRoute,
    pub(super) host: Option<String>,
    pub(super) original_request: &'a [u8],
    pub(super) upstream: &'a TcpStream,
    pub(super) err: OutboundSendError,
    pub(super) fake_ttl_attempt: Option<FakeTtlAttempt>,
    pub(super) evolution_attempt: Option<EvolutionAttempt>,
}

pub(super) fn handle_first_write_failure(
    context: FirstWriteFailureContext<'_>,
    retry_state: &mut RouteRetryState,
) -> io::Result<ReconnectedRoute> {
    let FirstWriteFailureContext {
        state,
        target,
        route,
        host,
        original_request,
        upstream,
        err,
        fake_ttl_attempt,
        evolution_attempt,
    } = context;
    if state.shutdown_requested() {
        return Err(err.into_io_error());
    }
    let socket_used_tfo = ripdpi_proxy_runtime_adapter::platform::connect::tcp_fast_open_connect_active(upstream);
    // The connect path sets the write timeout only on a deferred TFO socket. A WouldBlock means a
    // silent drop only while the handshake is still unanswered.
    let send_bounded = upstream.write_timeout().ok().flatten().is_some()
        && ripdpi_proxy_runtime_adapter::platform::connect::tcp_fast_open_deferred(upstream);
    let failure =
        if send_bounded { classify_bounded_first_write_failure(&err) } else { classify_first_write_failure(&err) };
    if !state.automatic_retries_paused() && should_retry_syn_data(socket_used_tfo, &failure, retry_state) {
        state.discard_evolver_attempt(evolution_attempt);
        tracing::debug!(
            group_index = route.group_index,
            "retrying first outbound connect without TCP Fast Open for SynData"
        );
        return reconnect_without_tfo(state, target, route, host, original_request, retry_state);
    }

    emit_failure_classified(state, target, &failure, host.as_deref());
    let Some(next_route) = advance_route_for_failure(
        state,
        target,
        route,
        host.clone(),
        Some(original_request),
        &failure,
        fake_ttl_attempt,
        evolution_attempt,
    )?
    else {
        state.note_upstream_timeout(failure.class == RuntimeFailureClass::SilentDrop);
        return Err(err.into_io_error());
    };
    reconnect_route(state, target, next_route, host, original_request)
}

pub(super) fn handle_first_response_failure(
    client: &mut ClientStream,
    session_state: &mut FirstOutboundSession,
    retry_state: &mut RouteRetryState,
    context: FirstResponseFailureContext<'_>,
) -> io::Result<Option<ReconnectedRoute>> {
    if !context.state.automatic_retries_paused()
        && should_retry_syn_data(context.socket_used_tfo, context.failure, retry_state)
    {
        session_state.record_first_response(context.state, FirstResponseVerdict::Abandoned);
        tracing::debug!(
            group_index = context.route.group_index,
            "retrying first response path without TCP Fast Open for SynData"
        );
        return reconnect_without_tfo(
            context.state,
            context.target,
            context.route,
            context.host,
            context.original_request,
            retry_state,
        )
        .map(Some);
    }

    // read_first_response already noted this failure's block signal.
    emit_failure_classified(context.state, context.target, context.failure, context.host.as_deref());
    if let Some(next_route) = advance_route_for_failure(
        context.state,
        context.target,
        context.route,
        context.host.clone(),
        Some(context.original_request),
        context.failure,
        session_state.fake_ttl_attempt(),
        session_state.evolution_attempt(),
    )? {
        return reconnect_route(context.state, context.target, next_route, context.host, context.original_request)
            .map(Some);
    }

    if context.failure.action == RuntimeFailureAction::ResolverOverrideRecommended {
        return Err(io::Error::new(io::ErrorKind::ConnectionReset, context.failure.evidence.summary.clone()));
    }
    if let Some(bytes) = context.response_bytes {
        session_state.observe_retry_response_payload(&bytes);
        client.write_all(&bytes)?;
        context.state.emit(RuntimeTelemetryEvent::ApplicationTraffic { sent: 0, received: bytes.len() as u64 });
        return Ok(None);
    }
    if context.failure.class == RuntimeFailureClass::SilentDrop {
        return Ok(None);
    }
    Err(io::Error::new(io::ErrorKind::ConnectionReset, context.failure.evidence.summary.clone()))
}

fn should_retry_syn_data(
    socket_used_tfo: bool,
    failure: &RuntimeClassifiedFailure,
    retry_state: &RouteRetryState,
) -> bool {
    should_retry_syn_data_without_tfo(socket_used_tfo, failure, retry_state.syn_data_retry_attempted)
}

fn reconnect_without_tfo(
    state: &RuntimeState,
    target: SocketAddr,
    route: &RuntimeConnectionRoute,
    host: Option<String>,
    original_request: &[u8],
    retry_state: &mut RouteRetryState,
) -> io::Result<ReconnectedRoute> {
    retry_state.syn_data_retry_attempted = true;
    let (upstream, route, cap_guard) =
        reconnect_target_without_tfo(target, state, route.clone(), host, Some(original_request))?;
    Ok(ReconnectedRoute { upstream, cap_guard, route })
}

fn reconnect_route(
    state: &RuntimeState,
    target: SocketAddr,
    route: RuntimeConnectionRoute,
    host: Option<String>,
    original_request: &[u8],
) -> io::Result<ReconnectedRoute> {
    let (upstream, route, cap_guard) = reconnect_target(target, state, route, host, Some(original_request))?;
    Ok(ReconnectedRoute { upstream, cap_guard, route })
}

#[cfg(test)]
mod tests {
    use super::*;
    use crate::runtime::state::model::config::RuntimeConfig;
    use crate::runtime::state::model::failure::RuntimeFailureStage;
    use std::io::Read;
    use std::net::{Ipv4Addr, TcpListener};
    use std::time::Duration;

    fn connected_pair() -> (TcpStream, TcpStream) {
        let listener = TcpListener::bind((Ipv4Addr::LOCALHOST, 0)).expect("bind listener");
        let addr = listener.local_addr().expect("listener addr");
        let client = TcpStream::connect(addr).expect("connect client");
        let (server, _) = listener.accept().expect("accept client");
        (client, server)
    }

    fn runtime_state() -> RuntimeState {
        RuntimeState::test(RuntimeConfig::default())
    }

    fn route() -> RuntimeConnectionRoute {
        RuntimeConnectionRoute { group_index: 0, attempted_mask: 1, route_advances: 0 }
    }

    fn failure(
        class: RuntimeFailureClass,
        action: RuntimeFailureAction,
        summary: &'static str,
    ) -> RuntimeClassifiedFailure {
        RuntimeClassifiedFailure::new(class, RuntimeFailureStage::FirstResponse, action, summary)
    }

    #[test]
    fn stopped_first_write_failure_does_not_start_tfo_retry() {
        use ripdpi_proxy_runtime_adapter::model::config::{DesyncGroup, OffsetExpr, TcpChainStep, TcpChainStepKind};
        use ripdpi_proxy_runtime_adapter::model::runtime_api::EmbeddedProxyControl;
        let mut config = RuntimeConfig::default();
        let mut group = DesyncGroup::new(0);
        group.actions.tcp_chain.push(TcpChainStep::new(TcpChainStepKind::SynData, OffsetExpr::absolute(1)));
        config.groups = vec![group];
        let control = std::sync::Arc::new(EmbeddedProxyControl::new(None));
        let state = RuntimeState::test_with_control(config, control.clone());
        control.request_shutdown();
        let listener = TcpListener::bind((Ipv4Addr::LOCALHOST, 0)).expect("bind target");
        listener.set_nonblocking(true).expect("nonblocking target");
        let upstream_listener = TcpListener::bind((Ipv4Addr::LOCALHOST, 0)).expect("bind upstream");
        let upstream =
            std::net::TcpStream::connect(upstream_listener.local_addr().expect("upstream")).expect("connect upstream");
        let mut retry = RouteRetryState::default();
        let result = handle_first_write_failure(
            FirstWriteFailureContext {
                state: &state,
                target: listener.local_addr().expect("target"),
                route: &route(),
                host: None,
                original_request: b"request",
                upstream: &upstream,
                err: OutboundSendError::transport(io::Error::from(io::ErrorKind::ConnectionReset)),
                fake_ttl_attempt: None,
                evolution_attempt: None,
            },
            &mut retry,
        );
        let Err(error) = result else {
            panic!("stopped write must not reconnect");
        };
        assert_eq!(error.kind(), io::ErrorKind::ConnectionReset);
        assert!(!retry.syn_data_retry_attempted);
        assert_eq!(listener.accept().expect_err("no replay connection").kind(), io::ErrorKind::WouldBlock);
    }

    #[test]
    fn first_response_failure_surfaces_resolver_override_without_retry() {
        let state = runtime_state();
        let route = route();
        let target = SocketAddr::new(Ipv4Addr::LOCALHOST.into(), 443);
        let failure = failure(
            RuntimeFailureClass::DnsTampering,
            RuntimeFailureAction::ResolverOverrideRecommended,
            "resolver override",
        );
        let (client, _peer) = connected_pair();
        let mut client = ClientStream::Tcp(client);
        let mut session = FirstOutboundSession::new();
        let mut retry_state = RouteRetryState::default();

        let result = handle_first_response_failure(
            &mut client,
            &mut session,
            &mut retry_state,
            FirstResponseFailureContext {
                state: &state,
                target,
                route: &route,
                host: Some("example.com".to_string()),
                original_request: b"GET / HTTP/1.1\r\n\r\n",
                socket_used_tfo: false,
                failure: &failure,
                response_bytes: None,
            },
        );
        let Err(err) = result else {
            panic!("resolver override should surface");
        };

        assert_eq!(err.kind(), io::ErrorKind::ConnectionReset);
    }

    #[test]
    fn first_response_failure_forwards_retry_response_payload() {
        let state = runtime_state();
        let route = route();
        let target = SocketAddr::new(Ipv4Addr::LOCALHOST.into(), 443);
        let failure = failure(RuntimeFailureClass::Unknown, RuntimeFailureAction::None, "response available");
        let (client, mut peer) = connected_pair();
        let mut client = ClientStream::Tcp(client);
        let mut session = FirstOutboundSession::new();
        let mut retry_state = RouteRetryState::default();
        peer.set_read_timeout(Some(Duration::from_secs(1))).expect("set peer timeout");

        let reconnected = handle_first_response_failure(
            &mut client,
            &mut session,
            &mut retry_state,
            FirstResponseFailureContext {
                state: &state,
                target,
                route: &route,
                host: None,
                original_request: b"GET / HTTP/1.1\r\n\r\n",
                socket_used_tfo: false,
                failure: &failure,
                response_bytes: Some(b"HTTP/1.1 403 Forbidden\r\n\r\n".to_vec()),
            },
        )
        .expect("response forwarding succeeds");

        let mut forwarded = [0u8; 26];
        peer.read_exact(&mut forwarded).expect("read forwarded response");
        assert!(reconnected.is_none());
        assert_eq!(&forwarded, b"HTTP/1.1 403 Forbidden\r\n\r\n");
    }

    #[test]
    fn first_response_failure_treats_silent_drop_as_terminal_without_error() {
        let state = runtime_state();
        let route = route();
        let target = SocketAddr::new(Ipv4Addr::LOCALHOST.into(), 443);
        let failure = failure(RuntimeFailureClass::SilentDrop, RuntimeFailureAction::None, "silent drop");
        let (client, _peer) = connected_pair();
        let mut client = ClientStream::Tcp(client);
        let mut session = FirstOutboundSession::new();
        let mut retry_state = RouteRetryState::default();

        let reconnected = handle_first_response_failure(
            &mut client,
            &mut session,
            &mut retry_state,
            FirstResponseFailureContext {
                state: &state,
                target,
                route: &route,
                host: None,
                original_request: b"GET / HTTP/1.1\r\n\r\n",
                socket_used_tfo: false,
                failure: &failure,
                response_bytes: None,
            },
        )
        .expect("silent drop should not force reconnect");

        assert!(reconnected.is_none());
    }
    fn assert_response_retry_budget(budget: usize, group_count: usize) {
        use ripdpi_proxy_runtime_adapter::model::config::{DETECT_TCP_RESET, DesyncGroup};
        let mut config = RuntimeConfig {
            max_route_retries: budget,
            groups: (0..group_count).map(DesyncGroup::new).collect(),
            ..RuntimeConfig::default()
        };
        for group in &mut config.groups[1..] {
            group.matches.detect = DETECT_TCP_RESET;
        }
        let state = RuntimeState::test(config);
        let listener = TcpListener::bind((Ipv4Addr::LOCALHOST, 0)).expect("bind retry target");
        listener.set_nonblocking(true).expect("nonblocking target");
        let (client, _peer) = connected_pair();
        let mut client = ClientStream::Tcp(client);
        let mut session = FirstOutboundSession::new();
        let mut retry = RouteRetryState::default();
        let failure = failure(RuntimeFailureClass::TcpReset, RuntimeFailureAction::RetryWithMatchingGroup, "reset");
        let mut current_route = route();
        for index in 0..=budget {
            let result = handle_first_response_failure(
                &mut client,
                &mut session,
                &mut retry,
                FirstResponseFailureContext {
                    state: &state,
                    target: listener.local_addr().expect("target"),
                    route: &current_route,
                    host: None,
                    original_request: b"GET / HTTP/1.1\r\nHost: example.test\r\n\r\n",
                    socket_used_tfo: false,
                    failure: &failure,
                    response_bytes: None,
                },
            );
            if index < budget {
                let next = result.expect("retry is within budget").expect("new route");
                current_route = next.route;
                listener.accept().expect("one alternate connection");
            } else {
                assert!(result.is_err(), "successful reconnect must not replenish the route retry budget");
                assert_eq!(listener.accept().expect_err("no excess retry").kind(), io::ErrorKind::WouldBlock);
            }
        }
    }

    #[test]
    fn zero_route_retry_budget_opens_no_alternate_connection() {
        assert_response_retry_budget(0, 2);
    }

    #[test]
    fn route_retry_budget_survives_successful_reconnect() {
        assert_response_retry_budget(1, 3);
    }

    #[test]
    fn route_retry_budget_limits_ten_failing_groups() {
        assert_response_retry_budget(8, 10);
    }
}
