use std::io;
use std::mem::MaybeUninit;
use std::net::{IpAddr, SocketAddr};
use std::os::fd::BorrowedFd;
use std::time::{Duration, Instant};

use crate::experimental_tier3::{
    IcmpWrappedUdpRecvFilter, IcmpWrappedUdpRole, IcmpWrappedUdpSpec, ReceivedIcmpWrappedUdp,
    encode_icmp_wrapped_udp_envelope, match_received_envelope,
};

use super::checksum::{checksum_sum, finalize_checksum, icmpv6_checksum};
use super::raw_socket::{open_icmp_recv_socket, send_icmp_packet, sock_addr_ip};

pub fn send_icmp_wrapped_udp(
    spec: &IcmpWrappedUdpSpec,
    protect: impl FnOnce(BorrowedFd<'_>) -> io::Result<()>,
) -> io::Result<()> {
    let envelope = encode_icmp_wrapped_udp_envelope(spec)?;
    let packet = build_icmp_echo_packet(spec.peer, spec.icmp_code, spec.ttl, spec.session_id, spec.role, &envelope)?;
    send_icmp_packet(spec.peer.ip(), spec.ttl, &packet, protect)
}

pub fn recv_icmp_wrapped_udp(
    filter: IcmpWrappedUdpRecvFilter,
    _protect_path: Option<&str>,
) -> io::Result<ReceivedIcmpWrappedUdp> {
    let socket = open_icmp_recv_socket(filter.bind_ip)?;
    socket.set_read_timeout(Some(filter.timeout()))?;
    let deadline = Instant::now() + filter.timeout();
    // A whole IP datagram, so the largest envelope is never truncated.
    let mut buf = vec![MaybeUninit::<u8>::uninit(); usize::from(u16::MAX)];

    // Layout identity relied on by the `buf.as_ptr().cast::<u8>()` read below:
    // `MaybeUninit<u8>` is guaranteed by `core` to share `u8`'s size and
    // alignment, so the pointer cast is sound (not merely a same-size coincidence).
    const _: () = {
        assert!(core::mem::size_of::<MaybeUninit<u8>>() == core::mem::size_of::<u8>());
        assert!(core::mem::align_of::<MaybeUninit<u8>>() == core::mem::align_of::<u8>());
    };

    loop {
        let now = Instant::now();
        if now >= deadline {
            return Err(io::Error::new(io::ErrorKind::TimedOut, "timed out waiting for ICMP-wrapped UDP payload"));
        }
        socket.set_read_timeout(Some(deadline.saturating_duration_since(now).max(Duration::from_millis(1))))?;

        let (received, addr) = match socket.recv_from(&mut buf) {
            Ok(result) => result,
            Err(error)
                if matches!(
                    error.kind(),
                    io::ErrorKind::WouldBlock | io::ErrorKind::TimedOut | io::ErrorKind::Interrupted
                ) =>
            {
                continue;
            }
            Err(error) => return Err(error),
        };

        let peer_ip = sock_addr_ip(&addr).unwrap_or(filter.bind_ip);
        // SAFETY: `recv_from` initialized the first `received` bytes of `buf`, and
        // `received <= buf.len()`. `MaybeUninit<u8>` is layout-identical to `u8`
        // (size and alignment asserted in the const block above), so
        // `buf.as_ptr().cast::<u8>()` is a correctly-aligned pointer to `received`
        // initialized `u8`s — exactly the precondition `from_raw_parts` requires.
        let packet = unsafe { std::slice::from_raw_parts(buf.as_ptr().cast::<u8>(), received) };
        let Some((role, code, payload)) = extract_icmp_envelope(peer_ip, packet) else {
            continue;
        };
        if let Some(decoded) = match_received_envelope(&filter, peer_ip, role, code, payload) {
            return Ok(decoded);
        }
    }
}

fn build_icmp_echo_packet(
    peer: SocketAddr,
    icmp_code: u8,
    ttl: u8,
    session_id: u32,
    role: IcmpWrappedUdpRole,
    payload: &[u8],
) -> io::Result<Vec<u8>> {
    match peer {
        SocketAddr::V4(_) => {
            let icmp_type = match role {
                IcmpWrappedUdpRole::ClientRequest => 8u8,
                IcmpWrappedUdpRole::ServerReply => 0u8,
            };
            let mut packet = Vec::with_capacity(8 + payload.len());
            packet.push(icmp_type);
            packet.push(icmp_code);
            packet.extend_from_slice(&0u16.to_be_bytes());
            packet.extend_from_slice(&(session_id as u16).to_be_bytes());
            packet.extend_from_slice(&((session_id >> 16) as u16).to_be_bytes());
            packet.extend_from_slice(payload);
            let checksum = finalize_checksum(checksum_sum(&packet));
            packet[2..4].copy_from_slice(&checksum.to_be_bytes());
            let _ = ttl;
            Ok(packet)
        }
        SocketAddr::V6(destination) => {
            let icmp_type = match role {
                IcmpWrappedUdpRole::ClientRequest => 128u8,
                IcmpWrappedUdpRole::ServerReply => 129u8,
            };
            let mut packet = Vec::with_capacity(8 + payload.len());
            packet.push(icmp_type);
            packet.push(icmp_code);
            packet.extend_from_slice(&0u16.to_be_bytes());
            packet.extend_from_slice(&(session_id as u16).to_be_bytes());
            packet.extend_from_slice(&((session_id >> 16) as u16).to_be_bytes());
            packet.extend_from_slice(payload);
            let checksum = icmpv6_checksum([0; 16], destination.ip().octets(), &packet);
            packet[2..4].copy_from_slice(&checksum.to_be_bytes());
            let _ = ttl;
            Ok(packet)
        }
    }
}

fn extract_icmp_envelope(peer_ip: IpAddr, packet: &[u8]) -> Option<(IcmpWrappedUdpRole, u8, &[u8])> {
    match peer_ip {
        IpAddr::V4(_) => extract_icmpv4_envelope(packet),
        IpAddr::V6(_) => extract_icmpv6_envelope(packet),
    }
}

fn extract_icmpv4_envelope(packet: &[u8]) -> Option<(IcmpWrappedUdpRole, u8, &[u8])> {
    let icmp = if packet.first().is_some_and(|version| version >> 4 == 4) {
        let ihl = usize::from(packet[0] & 0x0f) * 4;
        if packet.len() < ihl + 8 || packet.get(9).copied()? != libc::IPPROTO_ICMP as u8 {
            return None;
        }
        &packet[ihl..]
    } else {
        if packet.len() < 8 {
            return None;
        }
        packet
    };
    if finalize_checksum(checksum_sum(icmp)) != 0 {
        return None;
    }
    let role = match icmp.first().copied()? {
        8 => IcmpWrappedUdpRole::ClientRequest,
        0 => IcmpWrappedUdpRole::ServerReply,
        _ => return None,
    };
    Some((role, icmp.get(1).copied()?, &icmp[8..]))
}

fn extract_icmpv6_envelope(packet: &[u8]) -> Option<(IcmpWrappedUdpRole, u8, &[u8])> {
    let icmp = if packet.first().is_some_and(|version| version >> 4 == 6) {
        if packet.len() < 48 || packet.get(6).copied()? != libc::IPPROTO_ICMPV6 as u8 {
            return None;
        }
        &packet[40..]
    } else {
        if packet.len() < 8 {
            return None;
        }
        packet
    };
    let role = match icmp.first().copied()? {
        128 => IcmpWrappedUdpRole::ClientRequest,
        129 => IcmpWrappedUdpRole::ServerReply,
        _ => return None,
    };
    Some((role, icmp.get(1).copied()?, &icmp[8..]))
}

#[cfg(test)]
mod tests {
    use etherparse::Ipv4Header;

    use crate::experimental_tier3::{
        IcmpWrappedUdpRole, IcmpWrappedUdpSpec, decode_icmp_wrapped_udp_envelope, encode_icmp_wrapped_udp_envelope,
    };

    use super::{build_icmp_echo_packet, extract_icmpv4_envelope};

    #[test]
    fn extract_icmpv4_envelope_rejects_corrupted_fixed_messages() {
        // Independent RFC 792 vectors include both odd and even message lengths.
        let even = b"\x00\x00\xfa\xed\x00\x01\x00\x00RDP1\x01\x01\x00\x35\x00\x00\x00\x01\x00\x02ab";
        let odd = b"\x00\x00\x97\xec\x00\x01\x00\x00RDP1\x01\x01\x00\x35\x00\x00\x00\x01\x00\x03abc";
        let ipv4_header = b"\x45\x00\x00\x2d\x12\x34\x00\x00\x40\x01\x6a\x9a\x7f\x00\x00\x01\x7f\x00\x00\x01";
        let prefixed = [ipv4_header.as_slice(), odd.as_slice()].concat();
        let even_envelope = b"RDP1\x01\x01\x00\x35\x00\x00\x00\x01\x00\x02ab";
        let odd_envelope = b"RDP1\x01\x01\x00\x35\x00\x00\x00\x01\x00\x03abc";

        for (packet, icmp_offset, expected) in [
            (even.as_slice(), 0, even_envelope.as_slice()),
            (odd.as_slice(), 0, odd_envelope.as_slice()),
            (prefixed.as_slice(), 20, odd_envelope.as_slice()),
        ] {
            let (role, code, envelope) = extract_icmpv4_envelope(packet).expect("valid fixed checksum");
            assert_eq!(role, IcmpWrappedUdpRole::ServerReply);
            assert_eq!(code, 0);
            assert_eq!(envelope, expected);

            for offset in [0, 1, 2, 7, packet.len() - icmp_offset - 1] {
                let mut corrupted = packet.to_vec();
                corrupted[icmp_offset + offset] ^= if offset == 0 { 8 } else { 1 };
                assert!(
                    extract_icmpv4_envelope(&corrupted).is_none(),
                    "corrupt ICMP byte {offset} must be rejected with prefix length {icmp_offset}"
                );
            }
        }
    }

    #[test]
    fn extract_icmpv4_envelope_accepts_ip_prefixed_packets() {
        let spec = IcmpWrappedUdpSpec {
            peer: "203.0.113.40:0".parse().expect("peer"),
            service_port: 53,
            payload: b"dns over icmp".to_vec(),
            session_id: 42,
            icmp_code: 199,
            ttl: 32,
            role: IcmpWrappedUdpRole::ClientRequest,
            xor_payload: false,
        };
        let envelope = encode_icmp_wrapped_udp_envelope(&spec).expect("encode");
        let icmp = build_icmp_echo_packet(spec.peer, spec.icmp_code, spec.ttl, spec.session_id, spec.role, &envelope)
            .expect("icmp");
        let total_len = u16::try_from(Ipv4Header::MIN_LEN + icmp.len()).expect("len");
        let mut ip =
            Ipv4Header::new(total_len, spec.ttl, etherparse::IpNumber::ICMP, [203, 0, 113, 40], [192, 0, 2, 10])
                .expect("ip");
        ip.header_checksum = ip.calc_header_checksum();
        let mut packet = Vec::new();
        ip.write(&mut packet).expect("write ip");
        packet.extend_from_slice(&icmp);

        let (role, code, payload) = extract_icmpv4_envelope(&packet).expect("extract");
        assert_eq!(role, spec.role);
        assert_eq!(code, spec.icmp_code);
        let decoded = decode_icmp_wrapped_udp_envelope(spec.peer.ip(), code, payload).expect("decode");
        assert_eq!(decoded.payload, spec.payload);
        assert_eq!(decoded.service_port, spec.service_port);
    }
}
