mod address_race;
pub(in crate::runtime::routing) use domain::connect_domain_addresses;
mod domain;

use std::io;
use std::net::{IpAddr, Ipv4Addr, Ipv6Addr, SocketAddr, TcpStream};
use std::time::Instant;

use super::super::super::state::{RouteConnectPolicy, RuntimeState};
use super::error::ConnectAttemptError;
use super::post_connect::{apply_group_socket_options, bound_deferred_first_write, record_connect_telemetry};
use super::socket::connect_socket_detailed_observed;
use super::socks::connect_via_socks;
use crate::runtime::state::model::destination_routing::DestinationEgress;

pub(in crate::runtime::routing) fn connect_target_candidates_via_group(
    targets: &[SocketAddr],
    logical_target: Option<&str>,
    state: &RuntimeState,
    group_index: usize,
    payload: Option<&[u8]>,
    allow_tfo: bool,
    acquire_cap_slot: bool,
    egress: DestinationEgress,
) -> Result<(TcpStream, Option<ripdpi_session_limit::ExitIpSessionGuard>), ConnectAttemptError> {
    let policy =
        state.routes.connect_policy(group_index, payload, allow_tfo, egress).ok_or_else(missing_group_error)?;
    connect_target_candidates_with_policy(targets, logical_target, state, group_index, &policy, acquire_cap_slot)
}

pub(in crate::runtime::routing) fn missing_group_error() -> ConnectAttemptError {
    ConnectAttemptError {
        source: io::Error::new(io::ErrorKind::NotFound, "missing desync group"),
        tcp_total_retransmissions: None,
        tcp_fast_open_enabled: false,
    }
}

pub(in crate::runtime) fn connect_target_candidates_with_policy(
    targets: &[SocketAddr],
    logical_target: Option<&str>,
    state: &RuntimeState,
    group_index: usize,
    policy: &RouteConnectPolicy,
    acquire_cap_slot: bool,
) -> Result<(TcpStream, Option<ripdpi_session_limit::ExitIpSessionGuard>), ConnectAttemptError> {
    // This budget counts direct sockets; relay carriers own a separate limiter.
    let acquire_cap_slot = acquire_cap_slot && policy.upstream_socks_addr.is_none();
    let connect = |candidate| {
        let (stream, started) = connect_target_via_group_with_policy(candidate, logical_target, state, policy, None)?;
        state.handshake.note_connected_domain_candidate(candidate, false);
        record_connect_telemetry(state, &stream, candidate, group_index, started);
        Ok(stream)
    };
    let mut last_error = None;
    let mut any_capped = false;
    for &candidate in targets {
        // Per-exit-IP concurrent-session cap (route-preference): if this exit IP
        // is already at cap, skip to the next candidate rather than opening
        // another concurrent session to it.
        let guard = if acquire_cap_slot {
            match state.limits.try_acquire_exit_session(candidate.ip()) {
                Some(guard) => Some(guard),
                None => {
                    any_capped = true;
                    // Privacy: never log the destination/exit IP (network-fingerprint-privacy rule).
                    tracing::debug!(
                        target: "ripdpi::proxy::exit_ip_cap",
                        "per-exit-IP concurrent-session cap reached; preferring an alternate route candidate"
                    );
                    continue;
                }
            }
        } else {
            None
        };
        match connect(candidate) {
            Ok(stream) => return Ok((stream, guard)),
            Err(err) => {
                last_error = Some(err); // guard drops here -> slot freed for the failed candidate
                if state.control.shutdown_requested() || state.automatic_retries_paused() {
                    // Each additional candidate can consume a full connect timeout.
                    break;
                }
            }
        }
    }
    // Every candidate either errored or was at cap. If all were capped (no connect
    // error), the cap is advisory throughput shaping (NOT a hard block) -- preserve
    // connectivity by connecting to the first candidate without holding a slot.
    let advisory_fallback_candidate =
        if acquire_cap_slot && any_capped && last_error.is_none() { targets.first().copied() } else { None };
    if let Some(candidate) = advisory_fallback_candidate {
        tracing::debug!(
            target: "ripdpi::proxy::exit_ip_cap",
            "all route candidates at per-exit-IP cap; proceeding without a slot (advisory cap)"
        );
        match connect(candidate) {
            Ok(stream) => return Ok((stream, None)),
            Err(err) => last_error = Some(err),
        }
    }
    Err(last_error.unwrap_or_else(|| ConnectAttemptError {
        source: io::Error::new(io::ErrorKind::AddrNotAvailable, "no target candidates available"),
        tcp_total_retransmissions: None,
        tcp_fast_open_enabled: policy.tfo_enabled,
    }))
}

fn connect_target_via_group_with_policy(
    target: SocketAddr,
    logical_target: Option<&str>,
    state: &RuntimeState,
    policy: &RouteConnectPolicy,
    race_cancelled: Option<&dyn Fn() -> bool>,
) -> Result<(TcpStream, Instant), ConnectAttemptError> {
    for endpoint in std::iter::once(target).chain(policy.upstream_socks_addr) {
        state.listener.reject_listener_target(endpoint).map_err(|source| ConnectAttemptError {
            source,
            tcp_total_retransmissions: None,
            tcp_fast_open_enabled: false,
        })?;
    }
    let started = std::time::Instant::now();
    let connect_result = if let Some(upstream_addr) = policy.upstream_socks_addr {
        connect_via_socks(
            target,
            upstream_addr,
            unspecified_ip_for(upstream_addr),
            policy.protect_path.as_deref(),
            policy.tfo_enabled,
            policy.connect_timeout,
            state,
            race_cancelled,
        )
        .map_err(|source| ConnectAttemptError {
            source,
            tcp_total_retransmissions: None,
            tcp_fast_open_enabled: policy.tfo_enabled,
        })
    } else {
        connect_socket_detailed_observed(
            target,
            unspecified_ip_for(target),
            policy.protect_path.as_deref(),
            policy.tfo_enabled,
            policy.connect_timeout,
            policy.pre_connect_rcvbuf,
            state,
            &|| state.control.shutdown_requested() || race_cancelled.is_some_and(|cancel| cancel()),
        )
    };
    let stream = match connect_result {
        Ok(stream) => stream,
        Err(err) => {
            if race_cancelled.is_some_and(|cancel| cancel()) || err.is_local_failure(state.control.shutdown_requested())
            {
                return Err(err);
            }
            // Emit failure-path timing symmetrically with the success-path
            // `record_connect_telemetry` path so QualityWindow sees both arms.
            let rtt_ms = started.elapsed().as_millis() as u64;
            let kind = err.source.kind();
            state.limits.note_candidate_upstream_connect_failed(target, logical_target, kind);
            state.control.note_upstream_connect_failed(target, rtt_ms, kind);
            return Err(err);
        }
    };

    if let Err(err) = apply_group_socket_options(&stream, policy) {
        let rtt_ms = started.elapsed().as_millis() as u64;
        let kind = err.source.kind();
        state.limits.note_candidate_upstream_connect_failed(target, logical_target, kind);
        state.control.note_upstream_connect_failed(target, rtt_ms, kind);
        return Err(err);
    }
    bound_deferred_first_write(&stream, policy.connect_timeout);
    Ok((stream, started))
}

pub(super) fn unspecified_ip_for(addr: SocketAddr) -> IpAddr {
    match addr {
        SocketAddr::V4(_) => IpAddr::V4(Ipv4Addr::UNSPECIFIED),
        SocketAddr::V6(_) => IpAddr::V6(Ipv6Addr::UNSPECIFIED),
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn outbound_connects_do_not_reuse_listener_bind_ip() {
        assert_eq!(unspecified_ip_for(SocketAddr::from(([203, 0, 113, 7], 443))), IpAddr::V4(Ipv4Addr::UNSPECIFIED));
        assert_eq!(
            unspecified_ip_for(SocketAddr::from(([0u16, 0, 0, 0, 0, 0, 0, 1], 443))),
            IpAddr::V6(Ipv6Addr::UNSPECIFIED),
        );
    }
}

#[cfg(all(test, not(feature = "loom")))]
mod exit_ip_cap_wiring_tests {
    use super::*;
    use crate::runtime::state::model::config::RuntimeConfig;
    use ripdpi_proxy_runtime_adapter::model::config::{DesyncGroup, UpstreamSocksConfig};
    use ripdpi_session_limit::DEFAULT_EXIT_IP_SESSION_CAP;
    use std::io::{Read, Write};
    use std::net::TcpListener;
    use std::sync::mpsc;
    use std::thread;

    /// Stands up a loopback listener that accepts exactly one connection and
    /// holds it open until the returned channel is signalled. Returns the bound
    /// address, the release sender, and the accept thread join handle.
    fn accept_once() -> (SocketAddr, mpsc::Sender<()>, thread::JoinHandle<()>) {
        let listener = TcpListener::bind((Ipv4Addr::LOCALHOST, 0)).expect("bind candidate listener");
        let addr = listener.local_addr().expect("listener addr");
        let (release_tx, release_rx) = mpsc::channel();
        let handle = thread::spawn(move || {
            let (_stream, _) = listener.accept().expect("accept candidate");
            release_rx.recv().expect("wait for test release");
        });
        (addr, release_tx, handle)
    }

    fn state_with_one_group() -> RuntimeState {
        let config = RuntimeConfig { groups: vec![DesyncGroup::new(0)], ..Default::default() };
        RuntimeState::test(config)
    }

    #[test]
    fn acquired_slot_is_held_for_session_and_freed_on_guard_drop() {
        let (addr, release_tx, accept_thread) = accept_once();
        let state = state_with_one_group();
        let exit_ip = addr.ip();

        // Connecting with cap-slot acquisition must return a live guard and
        // increment the in-flight session count for this exit IP.
        let (stream, guard) = connect_target_candidates_via_group(
            &[addr],
            None,
            &state,
            0,
            None,
            true,
            true,
            DestinationEgress::Tunneled,
        )
        .expect("connect candidate");
        assert!(guard.is_some(), "acquire_cap_slot=true must yield a slot guard on a clear path");
        assert_eq!(state.limits.active_exit_sessions(exit_ip), 1, "an acquired slot must be counted in-flight");

        // Dropping the guard (end of relay session) frees the slot.
        drop(guard);
        assert_eq!(state.limits.active_exit_sessions(exit_ip), 0, "dropping the guard frees the slot");

        drop(stream);
        release_tx.send(()).expect("release accept thread");
        accept_thread.join().expect("accept thread finished");
    }

    #[test]
    fn route_preference_skips_an_at_cap_candidate_in_favor_of_an_alternate() {
        // Candidate A is a distinct exit IP that is driven to its per-exit-IP
        // cap. Because the loop skips an at-cap candidate BEFORE connecting, A
        // never needs a real listener — only its IP is pre-saturated. Candidate
        // B is the real loopback listener the loop must prefer.
        let addr_a = SocketAddr::from(([203, 0, 113, 1], 443));
        let (addr_b, release_tx_b, accept_thread_b) = accept_once();
        let state = state_with_one_group();

        // Saturate candidate A's exit IP at the default cap so every slot is taken.
        let held: Vec<_> = (0..DEFAULT_EXIT_IP_SESSION_CAP)
            .map(|_| state.limits.try_acquire_exit_session(addr_a.ip()).expect("pre-acquire A slot"))
            .collect();
        assert_eq!(state.limits.active_exit_sessions(addr_a.ip()), DEFAULT_EXIT_IP_SESSION_CAP);
        assert!(state.limits.try_acquire_exit_session(addr_a.ip()).is_none(), "candidate A must be at cap");

        // A is first in the candidate list but at cap, so the loop must skip it
        // and connect to B instead, holding a slot on B.
        let (stream, guard) = connect_target_candidates_via_group(
            &[addr_a, addr_b],
            None,
            &state,
            0,
            None,
            true,
            true,
            DestinationEgress::Tunneled,
        )
        .expect("connect prefers alternate candidate");
        assert_eq!(stream.peer_addr().expect("peer addr"), addr_b, "must connect to the alternate candidate B");
        assert!(guard.is_some(), "a slot must be held on the alternate candidate");
        assert_eq!(state.limits.active_exit_sessions(addr_b.ip()), 1, "the slot is counted for candidate B");
        // Candidate A's count is unchanged (no new session opened to it).
        assert_eq!(state.limits.active_exit_sessions(addr_a.ip()), DEFAULT_EXIT_IP_SESSION_CAP);

        drop(guard);
        drop(held);
        drop(stream);
        release_tx_b.send(()).expect("release accept thread B");
        accept_thread_b.join().expect("accept thread B finished");
    }

    #[test]
    fn all_candidates_at_cap_fall_back_without_a_slot() {
        // Every candidate exit IP is at cap. The cap is advisory throughput
        // shaping, not a hard block, so the loop must still connect -- to the
        // first candidate, WITHOUT holding a slot -- rather than refusing the
        // user's connection.
        let (addr, release_tx, accept_thread) = accept_once();
        let state = state_with_one_group();
        let exit_ip = addr.ip();

        // Saturate the only candidate's exit IP at the default cap.
        let held: Vec<_> = (0..DEFAULT_EXIT_IP_SESSION_CAP)
            .map(|_| state.limits.try_acquire_exit_session(exit_ip).expect("pre-acquire slot"))
            .collect();
        assert!(state.limits.try_acquire_exit_session(exit_ip).is_none(), "candidate must be at cap");

        let (stream, guard) = connect_target_candidates_via_group(
            &[addr],
            None,
            &state,
            0,
            None,
            true,
            true,
            DestinationEgress::Tunneled,
        )
        .expect("advisory fallback must still connect when every candidate is at cap");
        assert!(guard.is_none(), "the advisory-fallback connection must NOT hold a slot");
        // The count is unchanged: the fallback did not open a counted session.
        assert_eq!(
            state.limits.active_exit_sessions(exit_ip),
            DEFAULT_EXIT_IP_SESSION_CAP,
            "advisory fallback must not push the count past the cap",
        );

        drop(guard);
        drop(held);
        drop(stream);
        release_tx.send(()).expect("release accept thread");
        accept_thread.join().expect("accept thread finished");
    }

    #[test]
    fn a_real_connect_error_is_returned_even_when_another_candidate_is_capped() {
        // Mixed case: candidate A is at cap (skipped), candidate B errors. The
        // loop must propagate B's connect error, NOT spuriously fall back as if
        // every candidate were merely at cap.
        let addr_a = SocketAddr::from(([203, 0, 113, 1], 443));
        // A refused loopback port: bind then drop so connecting to it is refused.
        let refused = TcpListener::bind((Ipv4Addr::LOCALHOST, 0)).expect("bind to claim a port");
        let addr_b = refused.local_addr().expect("refused addr");
        drop(refused);
        let state = state_with_one_group();

        let held: Vec<_> = (0..DEFAULT_EXIT_IP_SESSION_CAP)
            .map(|_| state.limits.try_acquire_exit_session(addr_a.ip()).expect("pre-acquire A slot"))
            .collect();

        let result = connect_target_candidates_via_group(
            &[addr_a, addr_b],
            None,
            &state,
            0,
            None,
            true,
            true,
            DestinationEgress::Tunneled,
        );
        assert!(result.is_err(), "a real connect error must propagate, not be masked by an at-cap sibling candidate");
        // B's failed attempt must not leak a slot.
        assert_eq!(state.limits.active_exit_sessions(addr_b.ip()), 0, "a failed connect frees its slot");

        drop(held);
    }

    #[test]
    fn upstream_socks_targets_do_not_consume_direct_session_slots() {
        let listener = TcpListener::bind((Ipv4Addr::LOCALHOST, 0)).expect("bind upstream SOCKS listener");
        let upstream = listener.local_addr().expect("upstream address");
        let flows = DEFAULT_EXIT_IP_SESSION_CAP + 1;
        let server = thread::spawn(move || {
            let mut peers = Vec::new();
            for octet in 1..=flows as u8 {
                let (mut peer, _) = listener.accept().expect("accept upstream connection");
                peer.set_read_timeout(Some(std::time::Duration::from_secs(2))).expect("peer read timeout");
                let mut greeting = [0; 3];
                peer.read_exact(&mut greeting).expect("read SOCKS greeting");
                assert_eq!(greeting, [5, 1, 0]);
                peer.write_all(&[5, 0]).expect("accept no-auth method");
                let mut request = [0; 10];
                peer.read_exact(&mut request).expect("read CONNECT request");
                assert_eq!(request, [5, 1, 0, 1, 198, 51, 100, octet, 1, 187]);
                peer.write_all(&[5, 0, 0, 1, 127, 0, 0, 1, 0, 0]).expect("accept CONNECT");
                let mut payload = [0; 4];
                peer.read_exact(&mut payload).expect("read payload");
                assert_eq!(&payload, b"ping");
                peer.write_all(b"pong").expect("reply payload");
                peers.push(peer);
            }
            peers
        });
        let mut config = RuntimeConfig::default();
        config.groups[0].policy.ext_socks = Some(UpstreamSocksConfig { addr: upstream, auth: None });
        let state = RuntimeState::test(config);
        let mut connections = Vec::new();
        for octet in 1..=flows as u8 {
            let target = SocketAddr::from(([198, 51, 100, octet], 443));
            let (mut stream, guard) = connect_target_candidates_via_group(
                &[target],
                None,
                &state,
                0,
                None,
                false,
                true,
                DestinationEgress::Tunneled,
            )
            .expect("connect through upstream SOCKS");
            stream.set_read_timeout(Some(std::time::Duration::from_secs(2))).expect("read timeout");
            assert_eq!(stream.peer_addr().expect("physical peer"), upstream);
            stream.write_all(b"ping").expect("send payload");
            let mut reply = [0; 4];
            stream.read_exact(&mut reply).expect("read payload reply");
            assert_eq!(&reply, b"pong");
            connections.push((stream, guard));
        }
        let peers = server.join().expect("upstream server finished");
        assert_eq!(peers.len(), flows);
        assert!(connections.iter().all(|(_, guard)| guard.is_none()), "upstream destinations are not direct peers");
        for octet in 1..=flows as u8 {
            assert_eq!(state.limits.active_exit_sessions(IpAddr::V4(Ipv4Addr::new(198, 51, 100, octet))), 0);
        }
        assert_eq!(state.limits.active_exit_sessions(upstream.ip()), 0, "the relay owner has a separate budget");
    }

    #[test]
    fn direct_egress_keeps_admission_when_an_upstream_is_configured() {
        let (target, release, server) = accept_once();
        let unused_upstream = TcpListener::bind((Ipv4Addr::LOCALHOST, 0)).expect("bind unused upstream");
        unused_upstream.set_nonblocking(true).expect("nonblocking upstream");
        let mut config = RuntimeConfig::default();
        config.groups[0].policy.ext_socks =
            Some(UpstreamSocksConfig { addr: unused_upstream.local_addr().expect("upstream address"), auth: None });
        let state = RuntimeState::test(config);
        let (stream, guard) = connect_target_candidates_via_group(
            &[target],
            None,
            &state,
            0,
            None,
            false,
            true,
            DestinationEgress::Direct,
        )
        .expect("connect directly");
        assert_eq!(stream.peer_addr().expect("direct peer"), target);
        assert!(guard.is_some());
        assert_eq!(state.limits.active_exit_sessions(target.ip()), 1);
        assert_eq!(unused_upstream.accept().expect_err("upstream must be unused").kind(), io::ErrorKind::WouldBlock);
        drop(stream);
        drop(guard);
        assert_eq!(state.limits.active_exit_sessions(target.ip()), 0);
        release.send(()).expect("release direct peer");
        server.join().expect("direct peer finished");
    }
}
