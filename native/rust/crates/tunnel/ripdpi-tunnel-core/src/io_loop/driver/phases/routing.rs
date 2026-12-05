use crate::stats::TunFault;
use std::net::{IpAddr, Ipv4Addr, SocketAddr};
use std::time::Instant;

use ripdpi_flow_app_attribution::FlowRegistrationId;

use crate::IpClass;
use crate::classify::{classify_ip_packet_with_parse_status, is_dns_query, is_public_ipv4};
use crate::dns::dns_query_name;
use crate::uid_policy::{PROTO_TCP, PROTO_UDP, Verdict};

use crate::io_loop::dns_intercept::{resolve_mapped_destination, route_dns_packet, sync_direct_dns_mapping_generation};
use crate::io_loop::driver::state::pending_uid::{pin_packet_mapping, unpin_packet_mapping};
use crate::io_loop::driver::state::{LoopState, PendingUidRetainOutcome};
use crate::io_loop::packet::defrag::Reassembly;
use crate::io_loop::packet::{
    Ipv6OptionDisposition, TcpFlowKey, ipv6_option_disposition, is_injected_rst, normalize_ipv6_tcp_packet,
    tcp_packet_endpoints,
};
use crate::io_loop::reply::{build_ipv6_option_error, build_tcp_reset};
use crate::io_loop::tcp_accept::ensure_pending_listen_for_syn;
use crate::io_loop::udp_assoc::{
    forward_udp_payload, release_unowned_udp_attribution, retire_obsolete_udp_registration,
};

const STUN_HEADER_LEN: usize = 20;
const STUN_MAGIC_COOKIE: [u8; 4] = 0x2112_A442_u32.to_be_bytes();

pub(in crate::io_loop) fn route_tun_packet(packet: &[u8], state: &mut LoopState) {
    if packet.first().is_some_and(|byte| byte >> 4 == 4)
        && !smoltcp::wire::Ipv4Packet::new_checked(packet).is_ok_and(|ip| ip.verify_checksum())
    {
        state.stats.tun.record_fault(TunFault::ParseFailure);
        return;
    }
    if drop_invalid_ipv6_options(packet, state, true) {
        return;
    }
    // UDP fragments wait here until the datagram is whole: the UDP path proxies whole datagrams.
    match state.ip_defrag.accept(packet, Instant::now()) {
        Reassembly::NotFragment => route_tun_packet_inner(packet, state, None, true),
        Reassembly::Complete(datagram) => route_tun_packet_inner(&datagram, state, None, false),
        Reassembly::Held => {}
    }
}

fn drop_invalid_ipv6_options(packet: &[u8], state: &mut LoopState, original_wire_packet: bool) -> bool {
    match ipv6_option_disposition(packet) {
        Ipv6OptionDisposition::Accept => false,
        disposition => {
            state.stats.tun.record_fault(TunFault::ParseFailure);
            if let Ipv6OptionDisposition::ParameterProblem(pointer) = disposition
                && original_wire_packet
                && !state.cancel.is_cancelled()
                && !state.runtime.uid_policy.is_enforcing()
                && let Some(source) = state.iface.ip_addrs().iter().find_map(|address| match address.address() {
                    smoltcp::wire::IpAddress::Ipv6(source) if !source.is_unspecified() && !source.is_multicast() => {
                        Some(source)
                    }
                    _ => None,
                })
                && let Some(error) = build_ipv6_option_error(packet, pointer, source, state.device.mtu)
                && state.runtime.udp_error_originator.allow(Instant::now())
            {
                state.device.queue_tx(error);
            }
            true
        }
    }
}

fn route_tun_packet_inner(
    packet: &[u8],
    state: &mut LoopState,
    pending: Option<(&FlowRegistrationId, Instant)>,
    original_wire_packet: bool,
) {
    if drop_invalid_ipv6_options(packet, state, original_wire_packet) {
        return;
    }
    let (ip_class, parsed_ip) = classify_ip_packet_with_parse_status(packet, state.runtime.mapdns_classify);
    if !parsed_ip {
        state.stats.tun.record_fault(TunFault::ParseFailure);
        if matches!(ip_class, IpClass::Udp { .. } | IpClass::UdpDns { .. }) {
            return;
        }
    }
    // A resolver reached by its synthetic address would otherwise get the plaintext query relayed to it.
    let ip_class = match ip_class {
        IpClass::Udp { src, dst, payload } if is_mapped_public_dns_query(state, dst, payload) => {
            IpClass::UdpDns { src, dst, payload }
        }
        other => other,
    };
    let is_icmp = matches!(ip_class, IpClass::Icmp);
    if is_icmp {
        state.stats.tun.record_icmp_ingress();
    }
    if is_icmp && state.runtime.uid_policy.is_enforcing() && !state.runtime.uid_policy_allow_icmp {
        state.stats.tun.record_fault(TunFault::PolicyDrop);
        return;
    }

    match ip_class {
        IpClass::TcpOrOther => {
            if state.runtime.uid_policy.is_enforcing() {
                let Some((src, dst)) = tcp_packet_endpoints(packet) else {
                    state.stats.tun.record_fault(TunFault::PolicyDrop);
                    return;
                };
                let key = TcpFlowKey { src, dst };
                // Allocate a parked listener before queuing UID work. It owns
                // the generation, but no unadmitted bytes reach smoltcp.
                ensure_pending_listen_for_syn(
                    packet,
                    &mut state.pending_listens,
                    &mut state.socket_set,
                    state.runtime.tcp_buffer_size,
                );
                let registration_id = pending.map_or_else(
                    || {
                        state.pending_listens.get(&key).map_or_else(
                            || ripdpi_flow_app_attribution::note_flow(PROTO_TCP, src, dst).registration_id,
                            |listener| *listener.attribution_id(),
                        )
                    },
                    |(registration_id, _)| *registration_id,
                );
                match state.runtime.uid_policy.admit_registration(&registration_id) {
                    Verdict::Pending => {
                        retain_pending_uid_packet(
                            packet,
                            state,
                            registration_id,
                            pending.map(|(_, time)| time),
                            original_wire_packet,
                        );
                        return;
                    }
                    Verdict::ResetTcp | Verdict::DropUdp => {
                        retire_denied_tcp_flow(state, key);
                        state.runtime.tun_egress_interceptor.close_flow(PROTO_TCP, src, dst);
                        ripdpi_flow_app_attribution::evict_flow_if_current(registration_id);
                        state.stats.tun.record_fault(TunFault::PolicyDrop);
                        if let Some(reset) = build_tcp_reset(packet) {
                            state.device.queue_tx(reset);
                        }
                        return;
                    }
                    Verdict::Allow => {}
                }
                if intercept_packet(packet, state) {
                    if !state
                        .pending_listens
                        .get(&key)
                        .is_some_and(|listener| listener.attribution_id() == &registration_id)
                        && !state
                            .sessions
                            .iter_mut()
                            .any(|(_, entry)| entry.attribution_id.as_ref() == Some(&registration_id))
                    {
                        ripdpi_flow_app_attribution::evict_flow_if_current(registration_id);
                    }
                    return;
                }
            } else if intercept_packet(packet, state) {
                return;
            }
            route_tcp_or_other_packet(packet, state);
        }
        IpClass::Icmp => {
            if !intercept_packet(packet, state) {
                route_tcp_or_other_packet(packet, state);
            }
        }
        IpClass::UdpDns { src, dst, payload } => {
            if state.runtime.uid_policy.is_enforcing() {
                let registration_id = pending.map_or_else(
                    || ripdpi_flow_app_attribution::request_uid_admission(PROTO_UDP, src, dst),
                    |(registration_id, _)| *registration_id,
                );
                match state.runtime.uid_policy.admit_registration(&registration_id) {
                    Verdict::Pending => {
                        retain_pending_uid_packet(
                            packet,
                            state,
                            registration_id,
                            pending.map(|(_, time)| time),
                            original_wire_packet,
                        );
                        return;
                    }
                    Verdict::DropUdp | Verdict::ResetTcp => {
                        state.stats.tun.record_fault(TunFault::PolicyDrop);
                        return;
                    }
                    Verdict::Allow => {}
                }
            }
            if intercept_packet(packet, state) {
                return;
            }
            sync_direct_dns_mapping_generation(state.dns_cache.as_mut(), &mut state.active_direct_dns_generation);
            let host = dns_query_name(payload);
            route_dns_packet(
                &mut state.device,
                &state.stats,
                state.runtime.mapdns_runtime,
                state.dns_cache.as_ref(),
                state.runtime.split_dns_policy.as_deref(),
                &mut state.dns_req_tx,
                &mut state.dns_resp_rx,
                src,
                dst,
                payload,
                host,
            );
        }
        IpClass::Udp { src, dst, payload } => {
            if let IpAddr::V4(ip) = dst.ip()
                && state.dns_cache.as_ref().is_some_and(|cache| cache.network().contains(u32::from(ip)))
            {
                sync_direct_dns_mapping_generation(state.dns_cache.as_mut(), &mut state.active_direct_dns_generation);
            }
            let mapping_pin = pin_packet_mapping(&mut state.dns_cache, dst);
            route_registered_udp_packet(packet, state, pending, original_wire_packet, src, dst, payload);
            unpin_packet_mapping(&mut state.dns_cache, mapping_pin);
        }
    }
}

fn route_registered_udp_packet(
    packet: &[u8],
    state: &mut LoopState,
    pending: Option<(&FlowRegistrationId, Instant)>,
    original_wire_packet: bool,
    src: SocketAddr,
    dst: SocketAddr,
    payload: &[u8],
) {
    let registration_id = pending.map_or_else(
        || ripdpi_flow_app_attribution::note_flow(PROTO_UDP, src, dst).registration_id,
        |(registration_id, _)| *registration_id,
    );
    retire_obsolete_udp_registration(&mut state.udp_associations, &mut state.dns_cache, registration_id);
    if state.runtime.webrtc_protection_enabled && is_stun_datagram(payload) {
        state.stats.tun.record_fault(TunFault::PolicyDrop);
        return;
    }
    if !state.runtime.uid_policy.is_enforcing() && intercept_packet(packet, state) {
        // Retain the finite-age UID result so repeated raw decisions do not
        // create a new resolver job for each datagram.
        return;
    }
    match state.runtime.uid_policy.admit_registration(&registration_id) {
        Verdict::Pending => {
            // Optional attribution must not drop this packet or evict an older one.
            if state.runtime.uid_policy.is_enforcing()
                || state.pending_uid_packets.can_retain_without_evicting(packet.len())
            {
                retain_pending_uid_packet(
                    packet,
                    state,
                    registration_id,
                    pending.map(|(_, time)| time),
                    original_wire_packet,
                );
                return;
            }
        }
        Verdict::DropUdp | Verdict::ResetTcp => {
            ripdpi_flow_app_attribution::evict_flow_if_current(registration_id);
            state.stats.tun.record_fault(TunFault::PolicyDrop);
            return;
        }
        Verdict::Allow => {}
    }
    // A raw hook can send even when it does not consume the packet.
    if state.runtime.uid_policy.is_enforcing() && intercept_packet(packet, state) {
        release_unowned_udp_attribution(&state.udp_associations, src, registration_id);
        return;
    }
    state.stats.dht.record_destination(dst);
    let synthetic_ip = match dst.ip() {
        std::net::IpAddr::V4(ip)
            if state.dns_cache.as_ref().is_some_and(|cache| cache.network().contains(u32::from(ip))) =>
        {
            Some(u32::from(ip))
        }
        _ => None,
    };
    if let Some(resolved) = resolve_mapped_destination(
        &state.stats,
        &mut state.dns_cache,
        // The outer packet scope synced the generation before acquiring its pin.
        None,
        dst,
    ) {
        let queued = forward_udp_payload(
            &state.runtime.proxy_sockaddr,
            &state.runtime.auth,
            src,
            dst,
            resolved.addr,
            resolved.host.as_deref(),
            synthetic_ip,
            payload,
            (original_wire_packet && state.runtime.udp_error_originator.can_originate(src.ip(), dst.ip()))
                .then_some(packet),
            &mut state.dns_cache,
            &mut state.closed_udp_sources,
            &mut state.udp_associations,
            &mut state.udp_eviction_heap,
            &state.udp_memory_budget,
            &mut state.next_udp_association_id,
            state.runtime.udp_idle_timeout,
            state.runtime.tcp_connect_timeout,
            state.runtime.protect_path.as_deref(),
            &state.cancel,
            &state.udp_tx,
            &state.stats,
            registration_id,
        );
        if let Some(registration_id) = queued {
            if let Some(association) = state.udp_associations.get_registration_mut(&registration_id)
                && original_wire_packet
                && association.pending_error.is_none()
            {
                association.pending_error =
                    state.runtime.udp_error_originator.capture(packet).map(|raw| (registration_id, raw));
            }
            state.runtime.tun_egress_interceptor.mark_udp_associated(src, dst);
        }
    }
}

fn retire_denied_tcp_flow(state: &mut LoopState, key: TcpFlowKey) {
    if let Some(listener) = state.pending_listens.remove(&key) {
        state.sessions.retire_socket(&mut state.socket_set, listener.handle);
    }
    let handle = state.sessions.iter_mut().find_map(|(handle, entry)| {
        entry.attribution_id.as_ref().and_then(|registration_id| {
            let request = registration_id.request();
            (request.local == key.src && request.remote == key.dst).then_some(handle)
        })
    });
    if let Some(handle) = handle {
        crate::io_loop::bridge::remove_session(
            handle,
            &mut state.sessions,
            &mut state.socket_set,
            &mut state.dns_cache,
        );
    }
}

fn intercept_packet(packet: &[u8], state: &mut LoopState) -> bool {
    let consumed = state.runtime.tun_egress_interceptor.handle_packet_with_resolver(packet, &mut |ip| {
        let (Some(cache), IpAddr::V4(v4)) = (state.dns_cache.as_mut(), ip) else { return Some(ip) };
        let address = u32::from(v4);
        if !cache.network().contains(address) {
            return Some(ip);
        }
        sync_direct_dns_mapping_generation(Some(cache), &mut state.active_direct_dns_generation);
        cache.mapped_real_ip(address).map(|real| IpAddr::V4(Ipv4Addr::from(real)))
    });
    if consumed {
        state.stats.tun.record_fault(TunFault::InterceptorDrop);
    }
    consumed
}

fn retain_pending_uid_packet(
    packet: &[u8],
    state: &mut LoopState,
    registration_id: FlowRegistrationId,
    captured_at: Option<Instant>,
    original_wire_packet: bool,
) {
    match state.pending_uid_packets.retain(
        packet,
        registration_id,
        captured_at.unwrap_or_else(Instant::now),
        original_wire_packet,
        &mut state.dns_cache,
    ) {
        PendingUidRetainOutcome::Stored => {}
        PendingUidRetainOutcome::EvictedOldest | PendingUidRetainOutcome::Rejected => {
            state.stats.tun.record_fault(TunFault::QueueDrop);
        }
    }
}

fn is_mapped_public_dns_query(state: &LoopState, dst: SocketAddr, payload: &[u8]) -> bool {
    let (Some(mapdns), Some(cache), IpAddr::V4(ip)) =
        (state.runtime.mapdns_runtime, state.dns_cache.as_ref(), dst.ip())
    else {
        return false;
    };
    dst.port() == mapdns.intercept_port
        && cache.mapped_real_ip(u32::from(ip)).is_some_and(|real| is_public_ipv4(Ipv4Addr::from(real)))
        && is_dns_query(payload)
}

fn is_stun_datagram(payload: &[u8]) -> bool {
    if payload.len() < STUN_HEADER_LEN || payload[0] & 0b1100_0000 != 0 || payload[4..8] != STUN_MAGIC_COOKIE {
        return false;
    }

    let declared_len = usize::from(u16::from_be_bytes([payload[2], payload[3]]));
    declared_len.is_multiple_of(4) && STUN_HEADER_LEN.saturating_add(declared_len) <= payload.len()
}

pub(in crate::io_loop) fn retry_pending_uid_packets(state: &mut LoopState) {
    let attempts = state.pending_uid_packets.len().min(crate::io_loop::IO_PHASE_WORK_BUDGET);
    for _ in 0..attempts {
        let Some(packet) = state.pending_uid_packets.pop_front() else {
            break;
        };
        if packet.expired()
            || matches!(
                ripdpi_flow_app_attribution::lookup_registered_flow_uid(&packet.registration_id),
                ripdpi_flow_app_attribution::FlowUidLookup::Missing
            )
        {
            state.stats.tun.record_fault(TunFault::PolicyDrop);
        } else {
            route_tun_packet_inner(
                &packet.bytes,
                state,
                Some((&packet.registration_id, packet.captured_at)),
                packet.original_wire_packet,
            );
        }
        state.pending_uid_packets.recycle(packet, &mut state.dns_cache);
    }
}

fn route_tcp_or_other_packet(packet: &[u8], state: &mut LoopState) {
    let normalized = normalize_ipv6_tcp_packet(packet);
    let packet = normalized.as_deref().unwrap_or(packet);
    if state.runtime.filter_injected_resets && is_injected_rst(packet) {
        state.stats.tun.record_fault(TunFault::PolicyDrop);
        return;
    }

    ensure_pending_listen_for_syn(
        packet,
        &mut state.pending_listens,
        &mut state.socket_set,
        state.runtime.tcp_buffer_size,
    );
    if !state.device.push_rx(packet.to_vec()) {
        state.stats.tun.record_fault(TunFault::QueueDrop);
    }
}
