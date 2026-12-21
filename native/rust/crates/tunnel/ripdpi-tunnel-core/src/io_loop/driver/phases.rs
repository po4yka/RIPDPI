use crate::stats::TunFault;
use std::io;

use ripdpi_packet_io::PacketIo;
use smoltcp::iface::PollResult;
use smoltcp::time::Instant;
use tracing::warn;

use crate::io_loop::bridge::{TunFlushOutcome, flush_device_tx_queue, pump_active_sessions};
use crate::io_loop::dns_intercept::drain_dns_responses;
use crate::io_loop::driver::state::LoopState;
use crate::io_loop::tcp_accept::{reconcile_pending_listeners, spawn_new_tcp_sessions};
use crate::io_loop::{IO_PHASE_WORK_BUDGET, LOSS_EMIT_INTERVAL};

mod housekeeping;
mod routing;

pub(in crate::io_loop) use housekeeping::gc_pending_listens;
use routing::retry_pending_uid_packets;
pub(in crate::io_loop) use routing::route_tun_packet;

/// Keep one busy TUN producer from monopolising the single-owner io loop. The
/// cap matches the existing maximum TUN write batch, keeping packet work
/// symmetric while guaranteeing every tick reaches timers and cancellation.
///
/// # Cancel safety:
///
/// cancel-safe: this function has no suspension point and finishes routing
/// each packet before it returns.
pub(in crate::io_loop) fn drain_tun(
    state: &mut LoopState,
    mut recv: impl FnMut(&mut [u8]) -> io::Result<usize>,
) -> io::Result<()> {
    let mut tun_read_buf = std::mem::take(&mut state.tun_read_buf);
    let result = (|| {
        for _ in 0..IO_PHASE_WORK_BUDGET {
            let n = match recv(&mut tun_read_buf) {
                Ok(0) => return Err(io::Error::new(io::ErrorKind::UnexpectedEof, "TUN packet device reached EOF")),
                Ok(n) => n,
                Err(error) if matches!(error.kind(), io::ErrorKind::WouldBlock | io::ErrorKind::Interrupted) => break,
                Err(error) => return Err(error),
            };

            let packet = tun_read_buf.get(..n).ok_or_else(|| {
                io::Error::new(io::ErrorKind::InvalidData, "packet length exceeds the receive buffer")
            })?;
            state.stats.tun.record_read(n);
            // Feed the inbound (TUN -> userspace) packet to the optional
            // synchronous observer (e.g. PCAP capture-set) before routing. No
            // `.await`, no allocation when no observer is installed --
            // cancel-safety of `drain_tun` is preserved.
            state.stats.packets.on_inbound(packet);
            // Observe TCP retransmits for loss-percentage tracking.
            // O(1) amortised; no logging on the hot path.
            state.retransmit_tracker.observe(packet);
            route_tun_packet(packet, state);
            state.release_closed_strategy_flows();
        }
        Ok(())
    })();

    state.tun_read_buf = tun_read_buf;
    result.inspect_err(|error| {
        warn!("TUN read error: {error}");
        state.stats.tun.record_fault(TunFault::ReadError);
    })
}

pub(in crate::io_loop) fn drain_dns(state: &mut LoopState) {
    if let (Some(_), Some(cache)) = (state.runtime.mapdns_runtime, state.dns_cache.as_mut()) {
        drain_dns_responses(
            &mut state.device,
            &state.stats,
            cache,
            &mut state.dns_resp_rx,
            &mut state.dns_req_tx,
            &mut state.active_direct_dns_generation,
        );
    }
}

pub(in crate::io_loop) fn retry_pending_udp_admission(state: &mut LoopState) {
    retry_pending_uid_packets(state);
}

pub(in crate::io_loop) fn poll_smoltcp(state: &mut LoopState) {
    if state.iface.poll(Instant::now(), &mut state.device, &mut state.socket_set) == PollResult::SocketStateChanged {
        state.sessions.start_bridge_sweep();
    }
    state.sessions.remove_retired_sockets(&mut state.socket_set);
    reconcile_pending_listeners(&mut state.pending_listens, &state.socket_set);
}

/// Emit the current retransmit-derived loss percentage via
/// `TelemetryCallbacks::emit_loss_pct` every `LOSS_EMIT_INTERVAL` loop iterations.
/// Synchronous, O(1). No `.await`, no per-packet logging.
///
/// Cancel-safety: synchronous; cannot introduce cancel-safety issues.
pub(in crate::io_loop) fn emit_loss_sample(state: &mut LoopState) {
    if state.loop_iteration.wrapping_sub(state.last_loss_emit_iteration) < LOSS_EMIT_INTERVAL {
        return;
    }
    state.last_loss_emit_iteration = state.loop_iteration;
    let loss_pct = state.retransmit_tracker.current_loss_pct();
    state.stats.callbacks.emit_loss_pct(loss_pct);
}

pub(in crate::io_loop) fn admit_tcp_sessions(state: &mut LoopState) {
    let resetting = spawn_new_tcp_sessions(
        &mut state.socket_set,
        &mut state.sessions,
        &mut state.pending_listens,
        &mut state.tcp_admission_cursor,
        &state.runtime.proxy_sockaddr,
        &state.runtime.auth,
        state.runtime.protect_path.as_deref(),
        state.runtime.tcp_connect_timeout,
        state.runtime.tcp_read_write_timeout,
        &state.cancel,
        &state.stats,
        &mut state.dns_cache,
        Some(&mut state.active_direct_dns_generation),
        &state.runtime.uid_policy,
        state.runtime.mapdns_runtime,
        state.dns_req_tx.clone(),
        state.runtime.split_dns_policy.clone(),
    );
    if resetting.is_empty() {
        return;
    }

    // `TcpSocket::abort()` schedules a RST; smoltcp must poll the socket once
    // before it is removed or the reset never reaches the kernel-side peer.
    poll_smoltcp(state);
    for handle in resetting {
        state.socket_set.remove(handle);
    }
}

/// # Cancel safety
///
/// Cancel-safe: the delegated bridge pump has no suspension point.
pub(in crate::io_loop) async fn pump_bridges(state: &mut LoopState) {
    pump_active_sessions(&mut state.socket_set, &mut state.sessions, &mut state.dns_cache).await;
}

/// # Cancel safety
///
/// NOT cancel-safe: the delegated flush can remove a packet from the TX queue
/// before awaiting TUN write readiness.
pub(in crate::io_loop) async fn flush_tun(tun: &impl PacketIo, state: &mut LoopState) -> io::Result<TunFlushOutcome> {
    flush_device_tx_queue(
        tun,
        &state.stats,
        &mut state.device,
        &mut state.runtime.tun_ingress_interceptor,
        &state.cancel,
    )
    .await
    .map_err(|e| io::Error::other(format!("flush TUN tx queue: {e}")))
}

#[cfg(test)]
mod tests {
    use std::collections::{HashMap, HashSet};
    use std::net::{IpAddr, Ipv4Addr, Ipv6Addr, SocketAddr};
    use std::os::fd::RawFd;
    use std::sync::atomic::{AtomicUsize, Ordering};
    use std::sync::{Arc, Mutex, PoisonError};
    use std::time::Duration;

    use hickory_proto::op::{Message, OpCode, Query, ResponseCode};
    use hickory_proto::rr::rdata::A;
    use hickory_proto::rr::{Name, RData, Record, RecordType};
    use ripdpi_tunnel_config::{
        SplitDnsAction, SplitDnsDomainMatcher, SplitDnsMatcherKind, SplitDnsNetwork, SplitDnsPolicyConfig, SplitDnsRule,
    };
    use smoltcp::iface::{Config as IfaceConfig, Interface, SocketSet};
    use smoltcp::time::Instant;
    use smoltcp::wire::HardwareAddress;
    use tokio::net::TcpListener;
    use tokio::sync::mpsc;
    use tokio_util::sync::CancellationToken;

    use crate::session::{Auth, ProxyUpstream};
    use crate::{ActiveSessions, Stats, TunDevice};
    use ripdpi_tunnel_intercept::egress::TunEgressPacketHandler;
    use ripdpi_tunnel_intercept::ingress::{RawSynAckPacketInjector, TunIngressInterceptor};

    use super::*;
    use crate::io_loop::driver::retransmit::RetransmitTracker;
    use crate::io_loop::driver::state::{
        LoopRuntime, LoopState, PENDING_UID_CAPACITY, PENDING_UID_POOL_CAPACITY, PendingUidPackets,
    };
    use crate::io_loop::driver::wait::{WaitEvent, WaitOutcome, handle_wait_event};
    use crate::io_loop::packet::{build_ipv4_tcp_ack_packet, build_ipv4_tcp_syn_packet, tcp_seq_ack};

    mod checksum_validation;
    mod ipv6_extensions;
    mod mapped_egress_filters;
    mod udp_attribution_grace;
    mod udp_errors;
    mod udp_mapdns_scope_wire;
    mod udp_owner_reuse;
    mod udp_raw_owner;
    mod uid_admission;

    struct GenerationBinder(u64);

    impl crate::dns::DirectDnsSocketBinder for GenerationBinder {
        fn current_generation(&self) -> Option<u64> {
            Some(self.0)
        }

        fn is_current(&self, generation: u64) -> bool {
            generation == self.0
        }

        fn bind_socket(&self, _fd: RawFd, generation: u64) -> io::Result<()> {
            if self.is_current(generation) { Ok(()) } else { Err(io::ErrorKind::NotConnected.into()) }
        }
    }

    #[tokio::test]
    async fn consumed_egress_udp_packet_bypasses_normal_udp_routing() {
        let seen_packets = Arc::new(Mutex::new(Vec::new()));
        let mut state = test_loop_state(Box::new(RecordingEgressHandler::new(true, Arc::clone(&seen_packets))));
        let packet = ipv4_udp_packet(55000, 443, b"quic");

        route_tun_packet(&packet, &mut state);

        assert_eq!(seen_packets.lock().expect("seen packets")[0], packet);
        assert_eq!(state.stats.dht.dht_trigger_observations.load(Ordering::Relaxed), 0);
        assert_eq!(state.stats.tun.forwarding_evidence().tun_interceptor_drops, 1);
        assert!(state.udp_associations.is_empty());
    }

    #[tokio::test]
    async fn non_consuming_egress_tcp_packet_continues_to_smoltcp() {
        let seen_packets = Arc::new(Mutex::new(Vec::new()));
        let mut state = test_loop_state(Box::new(RecordingEgressHandler::new(false, Arc::clone(&seen_packets))));
        let packet = ipv4_tcp_packet(55000, 443);

        route_tun_packet(&packet, &mut state);

        assert_eq!(seen_packets.lock().expect("seen packets")[0], packet);
        assert_eq!(state.device.rx_queue.front().expect("smoltcp packet"), &packet);
    }

    #[test]
    fn malformed_tun_packet_records_parse_failure_evidence() {
        let seen_packets = Arc::new(Mutex::new(Vec::new()));
        let mut state = test_loop_state(Box::new(RecordingEgressHandler::new(false, Arc::clone(&seen_packets))));
        let packet = vec![0_u8; 5];

        route_tun_packet(&packet, &mut state);

        assert_eq!(state.stats.tun.forwarding_evidence().tun_parse_failures, 1);
        assert_eq!(seen_packets.lock().expect("seen packets")[0], packet);
        assert_eq!(state.device.rx_queue.front().expect("legacy smoltcp path"), &packet);
    }

    #[test]
    fn armed_uid_policy_blocks_icmp_before_egress_interceptor_and_smoltcp() {
        for packet in [
            ipv4_icmp_packet(),
            ipv6_icmp_packet(),
            ipv4_icmp_fragment(true),
            ipv4_icmp_fragment(false),
            ipv6_icmp_fragment(true),
        ] {
            let seen_packets = Arc::new(Mutex::new(Vec::new()));
            let mut state = test_loop_state(Box::new(RecordingEgressHandler::new(false, Arc::clone(&seen_packets))));
            state.runtime.uid_policy = crate::uid_policy::UidFlowPolicy::enforcing(HashSet::from([10_123]));

            route_tun_packet(&packet, &mut state);

            assert_eq!(state.stats.tun.icmp_ingress_packets(), 1);
            assert_eq!(state.stats.tun.forwarding_evidence().tun_policy_drops, 1);
            assert!(seen_packets.lock().expect("seen packets").is_empty());
            assert!(state.device.rx_queue.is_empty());
        }
    }

    #[test]
    fn orphan_ipv6_fragments_do_not_reach_policy_sensitive_packet_owners() {
        for (enforcing, allow_icmp) in [(false, false), (true, false), (true, true)] {
            let seen_packets = Arc::new(Mutex::new(Vec::new()));
            let mut state = test_loop_state(Box::new(RecordingEgressHandler::new(false, Arc::clone(&seen_packets))));
            if enforcing {
                state.runtime.uid_policy = crate::uid_policy::UidFlowPolicy::enforcing(HashSet::from([10_123]));
            }
            state.runtime.uid_policy_allow_icmp = allow_icmp;

            // RFC 8200 uses the offset-zero header; this orphan may still belong to UDP.
            route_tun_packet(&ipv6_icmp_fragment(false), &mut state);
            assert_eq!(state.stats.tun.icmp_ingress_packets(), 0);
            assert!(seen_packets.lock().expect("seen packets").is_empty());
            assert!(state.device.rx_queue.is_empty());
            assert!(state.device.tx_queue.is_empty());
            assert!(state.udp_associations.is_empty());
            assert!(state.pending_listens.is_empty());

            if enforcing && !allow_icmp {
                route_tun_packet(&ipv6_icmp_fragment(true), &mut state);
                assert_eq!(state.stats.tun.icmp_ingress_packets(), 1);
                assert_eq!(state.stats.tun.forwarding_evidence().tun_policy_drops, 1);
                assert!(seen_packets.lock().expect("seen packets").is_empty());
                assert!(state.device.rx_queue.is_empty());
            }
        }
    }

    #[test]
    fn armed_uid_policy_opt_in_preserves_icmp_path() {
        let seen_packets = Arc::new(Mutex::new(Vec::new()));
        let mut state = test_loop_state(Box::new(RecordingEgressHandler::new(false, Arc::clone(&seen_packets))));
        state.runtime.uid_policy = crate::uid_policy::UidFlowPolicy::enforcing(HashSet::from([10_123]));
        state.runtime.uid_policy_allow_icmp = true;
        let packet = ipv4_icmp_packet();

        route_tun_packet(&packet, &mut state);

        assert_eq!(seen_packets.lock().expect("seen packets").as_slice(), [packet.as_slice()]);
        assert_eq!(state.device.rx_queue.front().expect("smoltcp packet"), &packet);
    }

    #[test]
    fn disarmed_uid_policy_preserves_icmp_path_regardless_of_flag() {
        for allow_icmp in [false, true] {
            let seen_packets = Arc::new(Mutex::new(Vec::new()));
            let mut state = test_loop_state(Box::new(RecordingEgressHandler::new(false, Arc::clone(&seen_packets))));
            state.runtime.uid_policy_allow_icmp = allow_icmp;
            let packet = ipv6_icmp_packet();

            route_tun_packet(&packet, &mut state);

            assert_eq!(seen_packets.lock().expect("seen packets").as_slice(), [packet.as_slice()]);
            assert_eq!(state.device.rx_queue.front().expect("smoltcp packet"), &packet);
        }
    }

    #[test]
    fn background_tcp_udp_cannot_satisfy_icmp_ingress_counter() {
        let seen_packets = Arc::new(Mutex::new(Vec::new()));
        let mut state = test_loop_state(Box::new(RecordingEgressHandler::new(false, Arc::clone(&seen_packets))));
        state.runtime.uid_policy = crate::uid_policy::UidFlowPolicy::enforcing(HashSet::from([10_123]));
        let tcp_packet = ipv4_tcp_packet(55_000, 443);
        let udp_packet = ipv4_udp_packet(55_001, 443, b"uid-gated");

        route_tun_packet(&tcp_packet, &mut state);
        route_tun_packet(&udp_packet, &mut state);

        assert_eq!(state.stats.tun.icmp_ingress_packets(), 0);
        assert!(seen_packets.lock().expect("seen packets").is_empty());
        assert!(state.device.rx_queue.is_empty());
        assert_eq!(state.pending_uid_packets.len(), 2);
    }

    #[test]
    fn invalid_packet_length_is_rejected_before_accounting() {
        let mut state = test_loop_state(Box::new(RecordingEgressHandler::new(false, Arc::new(Mutex::new(Vec::new())))));
        let err = drain_tun(&mut state, |buf| Ok(buf.len() + 1)).unwrap_err();
        assert_eq!(err.kind(), std::io::ErrorKind::InvalidData);
        assert_eq!(state.stats.tun.tx_packets.load(Ordering::Relaxed), 0);
    }

    #[test]
    fn tun_drain_stops_at_per_tick_packet_budget() {
        let mut state = test_loop_state(Box::new(RecordingEgressHandler::new(false, Arc::new(Mutex::new(Vec::new())))));
        let packet = ipv4_tcp_packet(55000, 443);
        let mut reads = 0;

        drain_tun(&mut state, |buffer| {
            reads += 1;
            buffer[..packet.len()].copy_from_slice(&packet);
            Ok(packet.len())
        })
        .expect("drain packet budget without failure");

        assert_eq!(reads, IO_PHASE_WORK_BUDGET);
        assert_eq!(state.stats.tun.tx_packets.load(Ordering::Relaxed), IO_PHASE_WORK_BUDGET as u64);
    }

    #[tokio::test]
    async fn udp_association_setup_does_not_block_packet_routing() {
        let listener = TcpListener::bind("127.0.0.1:0").await.expect("bind stalled proxy");
        let proxy_addr = listener.local_addr().expect("proxy address");
        let stalled_proxy = tokio::spawn(async move {
            let (_stream, _) = listener.accept().await.expect("accept association setup");
            std::future::pending::<()>().await;
        });
        let mut state = test_loop_state(Box::new(RecordingEgressHandler::new(false, Arc::new(Mutex::new(Vec::new())))));
        state.runtime.proxy_sockaddr = ProxyUpstream::Tcp(proxy_addr);
        let packet = ipv4_udp_packet(55000, 443, b"quic");

        route_tun_packet(&packet, &mut state);
        let tcp_packet = ipv4_tcp_packet(55001, 443);
        route_tun_packet(&tcp_packet, &mut state);

        assert_eq!(state.device.rx_queue.front().expect("smoltcp packet"), &tcp_packet);
        stalled_proxy.abort();
    }

    #[tokio::test]
    async fn udp_admission_waits_for_cached_uid_and_drops_denied_flow() {
        let seen_packets = Arc::new(Mutex::new(Vec::new()));
        let mut state = test_loop_state(Box::new(RecordingEgressHandler::new(false, Arc::clone(&seen_packets))));
        state.runtime.uid_policy = crate::uid_policy::UidFlowPolicy::enforcing(HashSet::from([10_123]));
        let packet = ipv4_udp_packet(55_123, 443, b"uid-gated");
        let request = ripdpi_flow_app_attribution::FlowResolveRequest {
            protocol: crate::uid_policy::PROTO_UDP,
            local: "10.0.0.2:55123".parse().expect("local endpoint"),
            remote: "93.184.216.34:443".parse().expect("remote endpoint"),
        };

        route_tun_packet(&packet, &mut state);
        assert!(state.udp_associations.is_empty(), "pending UID must not create an association");
        assert_eq!(state.pending_uid_packets.len(), 1, "pending UDP datagram must be retained");

        let job = ripdpi_flow_app_attribution::take_pending_request(request).expect("denied flow job");
        ripdpi_flow_app_attribution::store_uid_resolution(&job, Some(20_000));
        retry_pending_uid_packets(&mut state);
        assert!(state.udp_associations.is_empty(), "denied UID must remain dropped");
        assert!(state.pending_uid_packets.is_empty(), "denied UDP datagram must be released");
        assert_eq!(state.stats.tun.forwarding_evidence().tun_policy_drops, 1);
        assert_eq!(
            ripdpi_flow_app_attribution::lookup_flow_uid(request.protocol, request.local, request.remote,),
            ripdpi_flow_app_attribution::FlowUidLookup::Missing,
            "denied UDP admission must evict its exact-tuple UID cache registration",
        );

        let allowed_packet = ipv4_udp_packet(55_124, 443, b"uid-allowed");
        let allowed_request = ripdpi_flow_app_attribution::FlowResolveRequest {
            protocol: crate::uid_policy::PROTO_UDP,
            local: "10.0.0.2:55124".parse().expect("local endpoint"),
            remote: "93.184.216.34:443".parse().expect("remote endpoint"),
        };
        route_tun_packet(&allowed_packet, &mut state);
        assert_eq!(state.pending_uid_packets.len(), 1, "allowed flow waits for UID resolution");
        let job = ripdpi_flow_app_attribution::take_pending_request(allowed_request).expect("allowed flow job");
        ripdpi_flow_app_attribution::store_uid_resolution(&job, Some(10_123));
        retry_pending_uid_packets(&mut state);
        assert_eq!(state.udp_associations.len(), 1, "allowed UID may create the association");
        assert!(state.pending_uid_packets.is_empty(), "admitted UDP datagram must leave pending queue");
        assert_eq!(
            seen_packets.lock().expect("seen packets").len(),
            1,
            "only the admitted packet may invoke egress interceptor side effects"
        );
        state.shutdown().await;
    }

    #[test]
    fn direct_mapdns_admission_routes_only_after_uid_allow() {
        struct CountingBinder {
            binds: AtomicUsize,
        }
        impl crate::dns::DirectDnsSocketBinder for CountingBinder {
            fn current_generation(&self) -> Option<u64> {
                Some(41)
            }
            fn is_current(&self, generation: u64) -> bool {
                generation == 41
            }
            fn bind_socket(&self, _fd: RawFd, generation: u64) -> io::Result<()> {
                self.binds.fetch_add(1, Ordering::Relaxed);
                if self.is_current(generation) { Ok(()) } else { Err(io::ErrorKind::NotConnected.into()) }
            }
        }
        let _binder_guard = crate::dns::TEST_BINDER_LOCK.lock().unwrap_or_else(PoisonError::into_inner);
        let binder = Arc::new(CountingBinder { binds: AtomicUsize::new(0) });
        let _registration = crate::dns::register_test_direct_dns_socket_binder(binder.clone());
        let runtime = tokio::runtime::Builder::new_current_thread().enable_all().build().expect("test runtime");
        runtime.block_on(async {
            let seen_packets = Arc::new(Mutex::new(Vec::new()));
            let mut state = mapdns_loop_state(Box::new(RecordingEgressHandler::new(false, Arc::clone(&seen_packets))));
            state.runtime.uid_policy = crate::uid_policy::UidFlowPolicy::enforcing(HashSet::from([10_123]));
            state.runtime.split_dns_policy = Some(Arc::new(
                crate::dns::SplitDnsPolicy::compile(&SplitDnsPolicyConfig {
                    canonical_digest: "a".repeat(64),
                    destination_routing_digest: "b".repeat(64),
                    default_action: SplitDnsAction::Tunneled,
                    rules: vec![SplitDnsRule {
                        action: SplitDnsAction::Direct,
                        network: SplitDnsNetwork::Both,
                        domains: vec![SplitDnsDomainMatcher {
                            kind: SplitDnsMatcherKind::Exact,
                            value: "example.test".to_string(),
                        }],
                        has_ip_ranges: false,
                        has_ports: false,
                    }],
                    direct_resolver_candidates: vec!["192.0.2.53".parse().expect("resolver")],
                    bootstrap_pins: Vec::new(),
                    geosite_db_path: None,
                    coverage_reason: None,
                })
                .expect("split DNS policy"),
            ));
            let (tx, mut rx) = mpsc::channel(8);
            state.dns_req_tx = Some(tx);
            let packet = mapdns_dns_packet(53_101);
            let request = ripdpi_flow_app_attribution::FlowResolveRequest {
                protocol: crate::uid_policy::PROTO_UDP,
                local: "10.0.0.2:53101".parse().expect("local endpoint"),
                remote: "198.18.0.10:53".parse().expect("remote endpoint"),
            };

            route_tun_packet(&packet, &mut state);

            assert_eq!(state.pending_uid_packets.len(), 1);
            assert!(rx.try_recv().is_err(), "pending admission must not reach the DNS worker");
            assert!(state.device.tx_queue.is_empty(), "pending admission must not synthesize a response");
            let job = ripdpi_flow_app_attribution::take_pending_request(request).expect("exact DNS tuple request");
            assert_eq!(job.kind(), ripdpi_flow_app_attribution::FlowResolutionKind::AdmissionOnly);
            ripdpi_flow_app_attribution::store_uid_resolution(&job, Some(20_000));

            retry_pending_uid_packets(&mut state);

            assert!(state.pending_uid_packets.is_empty());
            assert!(rx.try_recv().is_err(), "denied DNS must not reach the worker");
            assert!(state.device.tx_queue.is_empty(), "denied DNS must be silently dropped");
            assert!(seen_packets.lock().expect("seen packets").is_empty(), "denied DNS must never reach interception");

            let unresolved_packet = mapdns_dns_packet(53_104);
            let unresolved_request = ripdpi_flow_app_attribution::FlowResolveRequest {
                protocol: crate::uid_policy::PROTO_UDP,
                local: "10.0.0.2:53104".parse().expect("local endpoint"),
                remote: request.remote,
            };
            route_tun_packet(&unresolved_packet, &mut state);
            let unresolved_job = ripdpi_flow_app_attribution::take_pending_request(unresolved_request)
                .expect("unresolved DNS tuple request");
            ripdpi_flow_app_attribution::store_uid_resolution(&unresolved_job, None);
            retry_pending_uid_packets(&mut state);
            assert!(rx.try_recv().is_err(), "unresolved DNS must not reach the worker");
            assert!(state.device.tx_queue.is_empty(), "unresolved DNS must be silently dropped");

            let allowed_packet = mapdns_dns_packet(53_105);
            let allowed_request = ripdpi_flow_app_attribution::FlowResolveRequest {
                protocol: crate::uid_policy::PROTO_UDP,
                local: "10.0.0.2:53105".parse().expect("local endpoint"),
                remote: request.remote,
            };
            route_tun_packet(&allowed_packet, &mut state);
            assert!(rx.try_recv().is_err(), "pending allowed query must not route early");
            assert_eq!(binder.binds.load(Ordering::Relaxed), 0, "UID admission precedes direct socket binding");
            let allowed_job =
                ripdpi_flow_app_attribution::take_pending_request(allowed_request).expect("allowed DNS tuple request");
            ripdpi_flow_app_attribution::store_uid_resolution(&allowed_job, Some(10_123));
            retry_pending_uid_packets(&mut state);
            let routed = rx.try_recv().expect("allowed direct DNS reaches worker exactly once");
            assert_eq!(routed.direct.as_ref().map(|direct| direct.generation), Some(41));
            assert!(rx.try_recv().is_err(), "one admitted packet produces one routed request");
            assert_eq!(binder.binds.load(Ordering::Relaxed), 0, "worker owns the later bind operation");
            state.shutdown().await;
        });
    }

    /// # Cancel safety
    /// Cancel-safe: the sole suspension point is `state.shutdown().await`; before it,
    /// the state has no TCP sessions or UDP associations, so cancellation cannot strand
    /// a partially shut-down session or association.
    #[tokio::test]
    async fn mapdns_dns_admission_allows_retry_and_reuses_uid_resolution() {
        let seen_packets = Arc::new(Mutex::new(Vec::new()));
        let mut state = mapdns_loop_state(Box::new(RecordingEgressHandler::new(false, Arc::clone(&seen_packets))));
        state.runtime.uid_policy = crate::uid_policy::UidFlowPolicy::enforcing(HashSet::from([10_123]));
        let (tx, mut rx) = mpsc::channel(8);
        state.dns_req_tx = Some(tx);
        let packet = mapdns_dns_packet(53_102);
        let request = ripdpi_flow_app_attribution::FlowResolveRequest {
            protocol: crate::uid_policy::PROTO_UDP,
            local: "10.0.0.2:53102".parse().expect("local endpoint"),
            remote: "198.18.0.10:53".parse().expect("remote endpoint"),
        };

        route_tun_packet(&packet, &mut state);
        let job = ripdpi_flow_app_attribution::take_pending_request(request).expect("exact DNS tuple request");
        ripdpi_flow_app_attribution::store_uid_resolution(&job, Some(10_123));
        retry_pending_uid_packets(&mut state);
        let first = rx.try_recv().expect("allowed DNS reaches worker");
        assert_eq!(first.src, request.local);
        assert_eq!(first.host.as_deref(), Some("example.test"));

        route_tun_packet(&packet, &mut state);
        assert!(rx.try_recv().is_ok(), "cached UID allows a repeated query immediately");
        assert!(ripdpi_flow_app_attribution::take_pending_request(request).is_none());
        assert_eq!(seen_packets.lock().expect("seen packets").len(), 2, "retry must not replay interception");
        state.shutdown().await;
    }

    /// # Cancel safety
    /// Cancel-safe: the sole suspension point is `state.shutdown().await`; before it,
    /// the state has no TCP sessions or UDP associations, so cancellation cannot strand
    /// a partially shut-down session or association.
    #[tokio::test]
    async fn disarmed_mapdns_dns_is_immediate_and_creates_no_uid_attribution() {
        let mut state =
            mapdns_loop_state(Box::new(RecordingEgressHandler::new(false, Arc::new(Mutex::new(Vec::new())))));
        let (tx, mut rx) = mpsc::channel(8);
        state.dns_req_tx = Some(tx);
        let packet = mapdns_dns_packet(53_103);
        let request = ripdpi_flow_app_attribution::FlowResolveRequest {
            protocol: crate::uid_policy::PROTO_UDP,
            local: "10.0.0.2:53103".parse().expect("local endpoint"),
            remote: "198.18.0.10:53".parse().expect("remote endpoint"),
        };

        route_tun_packet(&packet, &mut state);

        assert!(rx.try_recv().is_ok());
        assert!(state.pending_uid_packets.is_empty());
        assert_eq!(
            ripdpi_flow_app_attribution::lookup_flow_uid(request.protocol, request.local, request.remote),
            ripdpi_flow_app_attribution::FlowUidLookup::Missing
        );
        assert!(ripdpi_flow_app_attribution::lookup_flow(request.remote.ip()).is_none());
        state.shutdown().await;
    }

    /// # Cancel safety
    /// Cancel-safe: the sole suspension point is `state.shutdown().await`; the query never
    /// creates a UDP association, so cancellation cannot strand one.
    #[tokio::test]
    async fn plaintext_dns_to_synthetic_public_resolver_is_intercepted() {
        let mut state =
            mapdns_loop_state(Box::new(RecordingEgressHandler::new(false, Arc::new(Mutex::new(Vec::new())))));
        state.runtime.mapdns_classify = Some((u32::from(Ipv4Addr::new(198, 18, 0, 10)), u32::MAX, 53));
        let synthetic_ip = state
            .dns_cache
            .as_mut()
            .expect("DNS cache")
            .find("dns.public.test", u32::from(Ipv4Addr::new(9, 9, 9, 9)))
            .expect("synthetic mapping")
            .0;
        let (tx, mut rx) = mpsc::channel(8);
        state.dns_req_tx = Some(tx);
        let mut packet = ipv4_udp_packet(53_104, 53, &mapdns_dns_query());
        packet[16..20].copy_from_slice(&synthetic_ip.to_be_bytes());
        fill_ipv4_checksum(&mut packet);

        route_tun_packet(&packet, &mut state);

        let request = rx.try_recv().expect("query goes to the encrypted resolver");
        assert_eq!(request.dst, SocketAddr::new(Ipv4Addr::from(synthetic_ip).into(), 53));
        assert!(state.udp_associations.is_empty(), "query must not be relayed in plaintext");
        state.shutdown().await;
    }

    #[tokio::test]
    async fn mapdns_udp_admission_uses_kernel_visible_synthetic_tuple() {
        let mut state = {
            let _binder_guard = crate::dns::TEST_BINDER_LOCK.lock().unwrap_or_else(PoisonError::into_inner);
            let mut state =
                test_loop_state(Box::new(RecordingEgressHandler::new(false, Arc::new(Mutex::new(Vec::new())))));
            state.active_direct_dns_generation = crate::dns::current_direct_dns_generation();
            state.runtime.uid_policy = crate::uid_policy::UidFlowPolicy::enforcing(HashSet::from([10_123]));
            let real_ip = Ipv4Addr::new(93, 184, 216, 34);
            let mut cache = crate::dns::DnsCache::new(0xC612_0000, 0xFFFE_0000, 8).expect("valid cache");
            let synthetic_ip = cache.find("udp-mapdns.test", u32::from(real_ip)).expect("synthetic mapping").0;
            state.dns_cache = Some(cache);

            let mut packet = ipv4_udp_packet(55_125, 3478, b"stun");
            packet[16..20].copy_from_slice(&synthetic_ip.to_be_bytes());
            fill_ipv4_checksum(&mut packet);
            let local = "10.0.0.2:55125".parse().expect("local endpoint");
            let synthetic_remote = SocketAddr::new(Ipv4Addr::from(synthetic_ip).into(), 3478);

            route_tun_packet(&packet, &mut state);
            assert_eq!(state.pending_uid_packets.len(), 1, "MapDNS UDP waits for UID resolution");
            let request = ripdpi_flow_app_attribution::FlowResolveRequest {
                protocol: crate::uid_policy::PROTO_UDP,
                local,
                remote: synthetic_remote,
            };
            let job = ripdpi_flow_app_attribution::take_pending_request(request)
                .expect("UID lookup must use the kernel-visible synthetic tuple");
            ripdpi_flow_app_attribution::store_uid_resolution(&job, Some(10_123));

            retry_pending_uid_packets(&mut state);

            assert_eq!(state.udp_associations.len(), 1, "resolved MapDNS UDP may create the SOCKS association");
            assert!(state.pending_uid_packets.is_empty(), "admitted datagram must leave the pending queue");
            state
        };
        state.shutdown().await;
    }

    #[test]
    fn ordinary_udp_rejects_stale_synthetic_mapping_after_generation_change_without_dns() {
        use crate::dns::{TEST_BINDER_LOCK, register_direct_dns_socket_binder, unregister_direct_dns_socket_binder_if};

        let _guard = TEST_BINDER_LOCK.lock().unwrap_or_else(PoisonError::into_inner);
        let registration_a = register_direct_dns_socket_binder(Arc::new(GenerationBinder(31))).expect("A registration");
        let mut state =
            mapdns_loop_state(Box::new(RecordingEgressHandler::new(false, Arc::new(Mutex::new(Vec::new())))));
        state.active_direct_dns_generation = Some(31);
        let synthetic_ip =
            state.dns_cache.as_mut().expect("DNS cache").find("stale-udp.test", 0x5db8_d822).expect("mapping").0;
        let registration_b = register_direct_dns_socket_binder(Arc::new(GenerationBinder(32))).expect("B registration");
        let mut packet = ipv4_udp_packet(55_130, 443, b"stale");
        packet[16..20].copy_from_slice(&synthetic_ip.to_be_bytes());
        fill_ipv4_checksum(&mut packet);

        route_tun_packet(&packet, &mut state);

        assert!(state.udp_associations.is_empty(), "stale synthetic UDP must not create an association");
        assert!(state.dns_cache.as_mut().expect("DNS cache").lookup(synthetic_ip).is_none());
        assert_eq!(state.active_direct_dns_generation, Some(32));
        assert!(!unregister_direct_dns_socket_binder_if(registration_a));
        assert!(unregister_direct_dns_socket_binder_if(registration_b));
    }

    #[test]
    fn tcp_admission_rejects_stale_synthetic_mapping_after_generation_change_without_dns() {
        use crate::dns::{TEST_BINDER_LOCK, register_direct_dns_socket_binder, unregister_direct_dns_socket_binder_if};

        let _guard = TEST_BINDER_LOCK.lock().unwrap_or_else(PoisonError::into_inner);
        let registration_a = register_direct_dns_socket_binder(Arc::new(GenerationBinder(41))).expect("A registration");
        let mut state =
            mapdns_loop_state(Box::new(RecordingEgressHandler::new(false, Arc::new(Mutex::new(Vec::new())))));
        state.active_direct_dns_generation = Some(41);
        let synthetic_ip =
            state.dns_cache.as_mut().expect("DNS cache").find("stale-tcp.test", 0x5db8_d822).expect("mapping").0;
        let client_ip = Ipv4Addr::new(10, 0, 0, 99);
        let target_ip = Ipv4Addr::from(synthetic_ip);
        let client_port = 51_100;
        let target_port = 443;
        state.iface.update_ip_addrs(|addrs| {
            addrs
                .push(smoltcp::wire::IpCidr::new(smoltcp::wire::IpAddress::v4(10, 0, 0, 2), 24))
                .expect("test address capacity");
        });
        state
            .iface
            .routes_mut()
            .add_default_ipv4_route(smoltcp::wire::Ipv4Address::new(10, 0, 0, 2))
            .expect("default IPv4 route");
        state.iface.set_any_ip(true);

        let syn = build_ipv4_tcp_syn_packet(client_ip, target_ip, client_port, target_port);
        crate::io_loop::tcp_accept::ensure_pending_listen_for_syn(
            &syn,
            &mut state.pending_listens,
            &mut state.socket_set,
            crate::io_loop::TCP_SOCKET_BUF,
        );
        state.device.rx_queue.push_back(syn);
        state.iface.poll(Instant::now(), &mut state.device, &mut state.socket_set);
        let syn_ack = state.device.tx_queue.pop_front().expect("SYN-ACK");
        let (server_seq, _) = tcp_seq_ack(&syn_ack);
        state.device.rx_queue.push_back(build_ipv4_tcp_ack_packet(
            client_ip,
            target_ip,
            client_port,
            target_port,
            1,
            server_seq + 1,
        ));
        state.iface.poll(Instant::now(), &mut state.device, &mut state.socket_set);
        let registration_b = register_direct_dns_socket_binder(Arc::new(GenerationBinder(42))).expect("B registration");

        admit_tcp_sessions(&mut state);

        assert!(state.sessions.is_empty(), "stale synthetic TCP must not create an upstream session");
        assert!(state.pending_listens.is_empty(), "unresolvable stale flow must leave pending admission");
        assert!(state.dns_cache.as_mut().expect("DNS cache").lookup(synthetic_ip).is_none());
        assert_eq!(state.active_direct_dns_generation, Some(42));
        assert!(!unregister_direct_dns_socket_binder_if(registration_a));
        assert!(unregister_direct_dns_socket_binder_if(registration_b));
    }

    #[tokio::test]
    async fn webrtc_protection_drops_stun_before_udp_admission() {
        let mut state = test_loop_state(Box::new(RecordingEgressHandler::new(false, Arc::new(Mutex::new(Vec::new())))));
        state.runtime.webrtc_protection_enabled = true;
        state.runtime.uid_policy = crate::uid_policy::UidFlowPolicy::enforcing(HashSet::from([10_123]));
        let mut stun_request = [0_u8; 20];
        stun_request[0..2].copy_from_slice(&1_u16.to_be_bytes());
        stun_request[4..8].copy_from_slice(&0x2112_A442_u32.to_be_bytes());

        route_tun_packet(&ipv4_udp_packet(55_126, 3478, &stun_request), &mut state);

        assert!(state.pending_uid_packets.is_empty(), "blocked STUN must not enter UID admission");
        assert!(state.udp_associations.is_empty(), "blocked STUN must not create a SOCKS association");
        assert_eq!(state.stats.tun.forwarding_evidence().tun_policy_drops, 1);
        state.shutdown().await;
    }

    #[tokio::test]
    async fn webrtc_protection_preserves_non_stun_udp() {
        let mut state = test_loop_state(Box::new(RecordingEgressHandler::new(false, Arc::new(Mutex::new(Vec::new())))));
        state.runtime.webrtc_protection_enabled = true;
        state.runtime.uid_policy = crate::uid_policy::UidFlowPolicy::enforcing(HashSet::from([10_123]));

        route_tun_packet(&ipv4_udp_packet(55_127, 443, b"not-stun"), &mut state);

        assert_eq!(state.pending_uid_packets.len(), 1, "non-STUN UDP must continue to UID admission");
        state.shutdown().await;
    }

    #[test]
    fn dns_wait_event_suppresses_stale_a_response_after_b_replacement_and_loss() {
        use crate::dns::{TEST_BINDER_LOCK, register_direct_dns_socket_binder, unregister_direct_dns_socket_binder_if};
        use crate::io_loop::dns_intercept::DnsResponse;

        let _guard = TEST_BINDER_LOCK.lock().unwrap_or_else(PoisonError::into_inner);
        let registration_a = register_direct_dns_socket_binder(Arc::new(GenerationBinder(11))).expect("A registration");
        let registration_b = register_direct_dns_socket_binder(Arc::new(GenerationBinder(12))).expect("B registration");
        let mut state =
            mapdns_loop_state(Box::new(RecordingEgressHandler::new(false, Arc::new(Mutex::new(Vec::new())))));
        state.active_direct_dns_generation = Some(12);
        let query = mapdns_dns_query();

        let queue_stale_a = |state: &mut LoopState, host: &str, mapping_survives: bool| {
            state
                .dns_cache
                .as_mut()
                .expect("DNS cache")
                .rewrite_response(&query, &mapdns_dns_response(Ipv4Addr::new(203, 0, 113, 7)))
                .expect("prepopulate unleased mapping");
            assert!(matches!(
                handle_wait_event(
                    state,
                    WaitEvent::Dns(Some(DnsResponse {
                        src: SocketAddr::new(IpAddr::V4(Ipv4Addr::new(10, 0, 0, 2)), 53_000),
                        dst: SocketAddr::new(IpAddr::V4(Ipv4Addr::new(198, 18, 0, 10)), 53),
                        query: query.clone(),
                        host: Some(host.to_string()),
                        upstream: Err("late direct response".to_string()),
                        resolver_error_kind: None,
                        resolver_endpoint_label: None,
                        direct_generation: Some(11),
                        tcp_reply: None,
                    })),
                ),
                WaitOutcome::Continue
            ));
            assert_eq!(
                state.dns_cache.as_mut().expect("DNS cache").lookup(u32::from(Ipv4Addr::new(198, 18, 0, 0))).is_some(),
                mapping_survives,
                "only a generation transition may clear the mapping",
            );
        };

        queue_stale_a(&mut state, "replaced.test", true);
        assert_eq!(state.stats.dns.direct_dns_outcomes(), (0, 1));
        assert_eq!(state.device.tx_queue.len(), 1, "stale response after A -> B must become SERVFAIL");
        assert_eq!(state.active_direct_dns_generation, Some(12));

        assert!(unregister_direct_dns_socket_binder_if(registration_b));
        queue_stale_a(&mut state, "lost.test", false);
        assert_eq!(state.stats.dns.direct_dns_outcomes(), (0, 2));
        assert_eq!(state.device.tx_queue.len(), 2, "stale response after underlay loss must become SERVFAIL");
        assert_eq!(
            state.active_direct_dns_generation, None,
            "binding loss must invalidate B without allowing stale A to become active"
        );
        assert!(!unregister_direct_dns_socket_binder_if(registration_a), "stale unregister cannot clear state");
    }

    struct RecordingEgressHandler {
        consume: bool,
        seen_packets: Arc<Mutex<Vec<Vec<u8>>>>,
    }

    impl RecordingEgressHandler {
        fn new(consume: bool, seen_packets: Arc<Mutex<Vec<Vec<u8>>>>) -> Self {
            Self { consume, seen_packets }
        }
    }

    impl TunEgressPacketHandler for RecordingEgressHandler {
        fn handle_packet(&mut self, packet: &[u8]) -> bool {
            self.seen_packets.lock().expect("seen packets").push(packet.to_vec());
            self.consume
        }
    }

    /// # Cancel safety:
    /// cancel-safe: the test owns the loop state and its workers.
    #[tokio::test]
    async fn forwarded_udp_association_reports_a_split_quic_name_after_completion() {
        let flight = ripdpi_packets::test_support::quic_initial::COALESCED_V1;
        let handler = RecordingEgressHandler::new(false, Arc::default());
        let mut state = test_loop_state(Box::new(handler));
        for (index, part) in flight.as_chunks::<600>().0.iter().enumerate() {
            let mut datagram = part.to_vec();
            datagram.resize(1200, 0x40);
            route_tun_packet(&ipv4_udp_packet(45891, 443, &datagram), &mut state);
            assert_eq!(state.stats.dns_snapshot().last_host.as_deref(), (index == 1).then_some("example.com"));
        }
        state.shutdown().await;
    }

    #[test]
    fn closed_udp_source_reaches_tun_egress_handler_once() {
        struct CloseRecorder(Arc<Mutex<Vec<std::net::SocketAddr>>>);
        impl TunEgressPacketHandler for CloseRecorder {
            fn handle_packet(&mut self, _packet: &[u8]) -> bool {
                false
            }

            fn close_udp_source(&mut self, src: std::net::SocketAddr) {
                self.0.lock().expect("close records").push(src);
            }
        }

        let closed = Arc::new(Mutex::new(Vec::new()));
        let mut state = test_loop_state(Box::new(CloseRecorder(Arc::clone(&closed))));
        let src = "10.0.0.2:50000".parse().expect("source address");
        state.closed_udp_sources.push(src);
        state.release_closed_strategy_flows();
        state.release_closed_strategy_flows();
        assert_eq!(*closed.lock().expect("close records"), vec![src]);
    }

    fn test_loop_state(tun_egress_interceptor: Box<dyn TunEgressPacketHandler>) -> LoopState {
        let mut device = TunDevice::new(1500);
        let iface_cfg = IfaceConfig::new(HardwareAddress::Ip);
        let iface = Interface::new(iface_cfg, &mut device, Instant::now());
        let (udp_tx, udp_rx) = mpsc::channel(1);
        let stats = Arc::new(Stats::new());
        device.set_tun_queue_drop_stats(Arc::clone(&stats));

        LoopState {
            device,
            iface,
            socket_set: SocketSet::new(vec![]),
            sessions: ActiveSessions::new(0),
            cancel: CancellationToken::new(),
            stats,
            dns_cache: None,
            runtime: LoopRuntime {
                proxy_sockaddr: ProxyUpstream::Tcp("127.0.0.1:1080".parse::<SocketAddr>().expect("proxy address")),
                auth: Auth::NoAuth,
                mapdns_runtime: None,
                mapdns_classify: None,
                split_dns_policy: None,
                filter_injected_resets: false,
                webrtc_protection_enabled: false,
                uid_policy: crate::uid_policy::UidFlowPolicy::disarmed(),
                uid_policy_allow_icmp: false,
                udp_error_originator: crate::io_loop::udp_assoc::UdpErrorOriginator::new(
                    &ripdpi_tunnel_config::TunnelConfig::default(),
                ),
                tun_ingress_interceptor: TunIngressInterceptor::new(None, RawSynAckPacketInjector::new(None)),
                tun_egress_interceptor,
                udp_idle_timeout: Duration::from_secs(1),
                tcp_buffer_size: crate::io_loop::TCP_SOCKET_BUF,
                tcp_connect_timeout: Duration::from_secs(10),
                tcp_read_write_timeout: Duration::from_secs(300),
                protect_path: None,
            },
            pending_listens: HashMap::new(),
            tcp_admission_cursor: 0,
            loop_iteration: 0,
            udp_tx,
            udp_rx,
            udp_associations: crate::io_loop::udp_assoc::UdpAssociations::new(),
            closed_udp_sources: Vec::new(),
            udp_memory_budget: crate::session::udp::UdpMemoryBudget::for_tunnel_mtu(1500),
            next_udp_association_id: 1,
            pending_uid_packets: PendingUidPackets::new(1564),
            dns_req_tx: None,
            dns_resp_rx: None,
            active_direct_dns_generation: None,
            tun_read_buf: vec![0u8; 1500],
            retransmit_tracker: RetransmitTracker::new(),
            last_loss_emit_iteration: 0,
            ip_defrag: crate::io_loop::packet::defrag::IpDefrag::default(),
        }
    }

    #[test]
    fn pending_uid_udp_storage_is_bounded_and_reuses_preallocated_buffers() {
        let mut packets = PendingUidPackets::new(64);
        assert_eq!(packets.free_len(), PENDING_UID_POOL_CAPACITY);
        let registration_id = ripdpi_flow_app_attribution::note_flow(
            17,
            "10.0.0.2:55800".parse().unwrap(),
            "203.0.113.1:443".parse().unwrap(),
        )
        .registration_id;
        let captured_at = std::time::Instant::now();

        for byte in 0..=PENDING_UID_CAPACITY {
            assert!(packets.retain(&[byte as u8; 32], registration_id, captured_at, true, &mut None).is_stored());
        }
        assert_eq!(packets.len(), PENDING_UID_CAPACITY);
        assert_eq!(packets.free_len(), 1);

        let packet = packets.pop_front().expect("queued packet");
        let allocation = packet.bytes.as_ptr();
        packets.recycle(packet, &mut None);
        assert_eq!(packets.free_len(), 2);
        assert!(packets.retain(&[7; 32], registration_id, captured_at, true, &mut None).is_stored());
        assert_eq!(packets.back_ptr(), Some(allocation), "retention must reuse a preallocated buffer");
        assert_eq!(packets.free_len() + packets.len(), PENDING_UID_POOL_CAPACITY);
        drop(packets);
        assert_eq!(
            ripdpi_flow_app_attribution::lookup_registered_flow_uid(&registration_id),
            ripdpi_flow_app_attribution::FlowUidLookup::Pending,
            "discarding packet references must not unregister their live flow"
        );
        assert!(ripdpi_flow_app_attribution::evict_flow_if_current(registration_id));
    }

    #[test]
    fn pending_uid_udp_overflow_records_queue_drop_evidence() {
        let mut state = test_loop_state(Box::new(RecordingEgressHandler::new(false, Arc::new(Mutex::new(Vec::new())))));
        state.runtime.uid_policy = crate::uid_policy::UidFlowPolicy::enforcing(HashSet::from([10_123]));

        for offset in 0..=PENDING_UID_CAPACITY {
            let port = 40_000 + u16::try_from(offset).expect("test port offset");
            let packet = ipv4_udp_packet(port, 443, b"uid-pending");
            route_tun_packet(&packet, &mut state);
        }

        assert_eq!(state.pending_uid_packets.len(), PENDING_UID_CAPACITY);
        assert_eq!(state.stats.tun.forwarding_evidence().tun_queue_drops, 1);
    }

    fn mapdns_loop_state(tun_egress_interceptor: Box<dyn TunEgressPacketHandler>) -> LoopState {
        let mut state = test_loop_state(tun_egress_interceptor);
        let synthetic_net = u32::from(Ipv4Addr::new(198, 18, 0, 0));
        let synthetic_mask = u32::from(Ipv4Addr::new(255, 254, 0, 0));
        state.runtime.mapdns_classify = Some((synthetic_net, synthetic_mask, 53));
        state.runtime.mapdns_runtime = Some(crate::io_loop::dns_intercept::MapDnsRuntime {
            intercept_addr: "198.18.0.10:53".parse().expect("intercept endpoint"),
            synthetic_net,
            synthetic_mask,
            intercept_port: 53,
        });
        state.dns_cache = Some(crate::dns::DnsCache::new(synthetic_net, synthetic_mask, 8).expect("DNS cache"));
        state
    }

    fn mapdns_dns_query() -> Vec<u8> {
        vec![
            0x12, 0x34, 0x01, 0x00, 0x00, 0x01, 0x00, 0x00, 0x00, 0x00, 0x00, 0x00, 0x07, b'e', b'x', b'a', b'm', b'p',
            b'l', b'e', 0x04, b't', b'e', b's', b't', 0x00, 0x00, 0x01, 0x00, 0x01,
        ]
    }

    fn mapdns_dns_response(ip: Ipv4Addr) -> Vec<u8> {
        let name = Name::from_ascii("example.test").expect("name");
        let mut message = Message::response(0x1234, OpCode::Query);
        message.metadata.recursion_desired = true;
        message.metadata.recursion_available = true;
        message.metadata.response_code = ResponseCode::NoError;
        message.add_query(Query::new(name.clone(), RecordType::A));
        message.add_answer(Record::from_rdata(name, 60, RData::A(A(ip))));
        message.to_vec().expect("response encodes")
    }

    fn mapdns_dns_packet(src_port: u16) -> Vec<u8> {
        let query = mapdns_dns_query();
        let mut packet = ipv4_udp_packet(src_port, 53, &query);
        packet[16..20].copy_from_slice(&[198, 18, 0, 10]);
        fill_ipv4_checksum(&mut packet);
        packet
    }

    fn fill_ipv4_checksum(packet: &mut [u8]) {
        smoltcp::wire::Ipv4Packet::new_checked(packet).expect("fixture header").fill_checksum();
    }

    fn ipv4_udp_packet(src_port: u16, dst_port: u16, payload: &[u8]) -> Vec<u8> {
        let udp_len = 8 + payload.len();
        let total_len = 20 + udp_len;
        let mut packet = vec![0u8; total_len];
        packet[0] = 0x45;
        packet[2..4].copy_from_slice(&(total_len as u16).to_be_bytes());
        packet[8] = 64;
        packet[9] = 17;
        packet[12..16].copy_from_slice(&[10, 0, 0, 2]);
        packet[16..20].copy_from_slice(&[93, 184, 216, 34]);
        packet[20..22].copy_from_slice(&src_port.to_be_bytes());
        packet[22..24].copy_from_slice(&dst_port.to_be_bytes());
        packet[24..26].copy_from_slice(&(udp_len as u16).to_be_bytes());
        packet[28..].copy_from_slice(payload);
        fill_ipv4_checksum(&mut packet);
        packet
    }

    /// Splits an IPv4 packet with a 20-byte header into fragments of `chunk` payload bytes.
    fn ipv4_fragments(packet: &[u8], chunk: usize) -> Vec<Vec<u8>> {
        let payload = &packet[20..];
        (0..payload.len())
            .step_by(chunk)
            .map(|offset| {
                let part = &payload[offset..(offset + chunk).min(payload.len())];
                let mut fragment = packet[..20].to_vec();
                fragment[2..4].copy_from_slice(&((20 + part.len()) as u16).to_be_bytes());
                let more = if offset + chunk < payload.len() { 0x2000 } else { 0 };
                fragment[6..8].copy_from_slice(&(more | (offset / 8) as u16).to_be_bytes());
                fragment.extend_from_slice(part);
                fill_ipv4_checksum(&mut fragment);
                fragment
            })
            .collect()
    }

    #[test]
    fn fragmented_udp_datagram_reaches_the_udp_path_whole() {
        let seen_packets = Arc::new(Mutex::new(Vec::new()));
        let mut state = test_loop_state(Box::new(RecordingEgressHandler::new(true, Arc::clone(&seen_packets))));
        let datagram = ipv4_udp_packet(55000, 4500, &[7u8; 2000]);

        for fragment in ipv4_fragments(&datagram, 1480) {
            route_tun_packet(&fragment, &mut state);
        }

        let seen = seen_packets.lock().expect("seen packets");
        assert_eq!(seen.len(), 1, "the fragments must reach routing as one datagram");
        match crate::classify::classify_ip_packet(&seen[0], None) {
            crate::IpClass::Udp { payload, .. } => assert_eq!(payload, &[7u8; 2000][..]),
            other => panic!("the reassembled datagram must route as UDP, got {other:?}"),
        }
    }

    fn ipv4_tcp_packet(src_port: u16, dst_port: u16) -> Vec<u8> {
        let mut packet = vec![0u8; 40];
        packet[0] = 0x45;
        packet[2..4].copy_from_slice(&40u16.to_be_bytes());
        packet[8] = 64;
        packet[9] = 6;
        packet[12..16].copy_from_slice(&[10, 0, 0, 2]);
        packet[16..20].copy_from_slice(&[93, 184, 216, 34]);
        packet[20..22].copy_from_slice(&src_port.to_be_bytes());
        packet[22..24].copy_from_slice(&dst_port.to_be_bytes());
        packet[32] = 0x50;
        packet[33] = 0x18;
        packet[34..36].copy_from_slice(&65535u16.to_be_bytes());
        fill_ipv4_checksum(&mut packet);
        packet
    }

    fn ipv4_icmp_packet() -> Vec<u8> {
        let mut packet = vec![0u8; 28];
        packet[0] = 0x45;
        packet[2..4].copy_from_slice(&28u16.to_be_bytes());
        packet[8] = 64;
        packet[9] = 1;
        packet[12..16].copy_from_slice(&[10, 0, 0, 2]);
        packet[16..20].copy_from_slice(&[93, 184, 216, 34]);
        packet[20] = 8;
        fill_ipv4_checksum(&mut packet);
        packet
    }

    fn ipv6_icmp_packet() -> Vec<u8> {
        let mut packet = vec![0u8; 48];
        packet[0] = 0x60;
        packet[4..6].copy_from_slice(&8u16.to_be_bytes());
        packet[6] = 58;
        packet[7] = 64;
        packet[8..24].copy_from_slice(&Ipv6Addr::LOCALHOST.octets());
        packet[24..40].copy_from_slice(&Ipv6Addr::LOCALHOST.octets());
        packet[40] = 128;
        packet
    }

    fn ipv4_icmp_fragment(first_fragment: bool) -> Vec<u8> {
        let mut packet = ipv4_icmp_packet();
        packet[6..8].copy_from_slice(&(if first_fragment { 0x2000_u16 } else { 0x0001_u16 }).to_be_bytes());
        fill_ipv4_checksum(&mut packet);
        packet
    }

    fn ipv6_icmp_fragment(first_fragment: bool) -> Vec<u8> {
        let mut packet = vec![0u8; 56];
        packet[0] = 0x60;
        packet[4..6].copy_from_slice(&16u16.to_be_bytes());
        packet[6] = 44;
        packet[7] = 64;
        packet[8..24].copy_from_slice(&Ipv6Addr::LOCALHOST.octets());
        packet[24..40].copy_from_slice(&Ipv6Addr::LOCALHOST.octets());
        packet[40] = 58;
        packet[42..44].copy_from_slice(&(if first_fragment { 0x0001_u16 } else { 0x0008_u16 }).to_be_bytes());
        packet
    }
}
