use std::net::{IpAddr, Ipv4Addr, Ipv6Addr, SocketAddr};

use super::*;
use crate::io_loop::packet::{checksum_sum, finalize_checksum};

#[test]
fn build_udp_response_supports_ipv4() {
    let src = SocketAddr::new(IpAddr::V4(Ipv4Addr::new(198, 18, 0, 10)), 53);
    let dst = SocketAddr::new(IpAddr::V4(Ipv4Addr::new(10, 0, 0, 2)), 5353);
    let payload = b"dns";

    let pkt = build_udp_response(src, dst, payload);

    assert_eq!(pkt.len(), 20 + 8 + payload.len());
    assert_eq!(pkt[0] >> 4, 4);
    assert_eq!(pkt[9], 17);
    assert_eq!(u16::from_be_bytes([pkt[20], pkt[21]]), 53);
    assert_eq!(u16::from_be_bytes([pkt[22], pkt[23]]), 5353);
    assert_ne!(u16::from_be_bytes([pkt[26], pkt[27]]), 0);
    assert_eq!(&pkt[28..], payload);
}

#[test]
fn build_udp_response_supports_ipv6() {
    let src = SocketAddr::new(IpAddr::V6(std::net::Ipv6Addr::LOCALHOST), 53);
    let dst = SocketAddr::new(IpAddr::V6(std::net::Ipv6Addr::LOCALHOST), 5353);
    let payload = b"dns";

    let pkt = build_udp_response(src, dst, payload);

    assert_eq!(pkt.len(), 40 + 8 + payload.len());
    assert_eq!(pkt[0] >> 4, 6);
    assert_eq!(pkt[6], 17);
    assert_eq!(u16::from_be_bytes([pkt[40], pkt[41]]), 53);
    assert_eq!(u16::from_be_bytes([pkt[42], pkt[43]]), 5353);
    assert_ne!(u16::from_be_bytes([pkt[46], pkt[47]]), 0);
    assert_eq!(&pkt[48..], payload);
}

#[test]
fn build_udp_response_rejects_oversized_payloads() {
    let payload = vec![0u8; usize::from(u16::MAX)];
    let src = SocketAddr::new(IpAddr::V4(Ipv4Addr::LOCALHOST), 53);
    let dst = SocketAddr::new(IpAddr::V4(Ipv4Addr::LOCALHOST), 5353);

    assert!(build_udp_response(src, dst, &payload).is_empty());
}

#[test]
fn build_udp_port_unreachable_supports_ipv4() {
    let src = SocketAddr::new(IpAddr::V4(Ipv4Addr::new(10, 0, 0, 2)), 53000);
    let dst = SocketAddr::new(IpAddr::V4(Ipv4Addr::new(157, 240, 229, 174)), 443);
    let expected_src = match dst.ip() {
        IpAddr::V4(value) => value.octets(),
        IpAddr::V6(_) => panic!("expected ipv4"),
    };
    let expected_dst = match src.ip() {
        IpAddr::V4(value) => value.octets(),
        IpAddr::V6(_) => panic!("expected ipv4"),
    };

    let pkt = build_udp_port_unreachable(&build_udp_response(src, dst, b"quic"));

    assert_eq!(pkt[0] >> 4, 4);
    assert_eq!(pkt[9], 1);
    assert_eq!(pkt[20], 3);
    assert_eq!(pkt[21], 3);
    assert_eq!(&pkt[12..16], &expected_src);
    assert_eq!(&pkt[16..20], &expected_dst);
    assert!(!pkt[28..].is_empty());
}

#[test]
fn build_udp_port_unreachable_supports_ipv6() {
    let src = SocketAddr::new(IpAddr::V6(Ipv6Addr::LOCALHOST), 53000);
    let dst = SocketAddr::new(IpAddr::V6(Ipv6Addr::LOCALHOST), 443);

    let pkt = build_udp_port_unreachable(&build_udp_response(src, dst, b"quic"));

    assert_eq!(pkt[0] >> 4, 6);
    assert_eq!(pkt[6], 58);
    assert_eq!(pkt[40], 1);
    assert_eq!(pkt[41], 4);
    assert!(!pkt[48..].is_empty());
}

#[test]
fn build_udp_response_mismatched_families_returns_empty() {
    let src = SocketAddr::new(IpAddr::V4(Ipv4Addr::LOCALHOST), 53);
    let dst = SocketAddr::new(IpAddr::V6(Ipv6Addr::LOCALHOST), 5353);

    assert!(build_udp_response(src, dst, b"data").is_empty());
}

#[test]
fn build_udp_response_empty_payload_ipv4() {
    let src = SocketAddr::new(IpAddr::V4(Ipv4Addr::new(10, 0, 0, 1)), 53);
    let dst = SocketAddr::new(IpAddr::V4(Ipv4Addr::new(10, 0, 0, 2)), 5353);

    let pkt = build_udp_response(src, dst, b"");

    assert_eq!(pkt.len(), 20 + 8); // IP header + UDP header, no payload
    assert_eq!(pkt[9], 17); // UDP protocol
    assert_eq!(&pkt[28..], b""); // empty payload
}

#[test]
fn build_udp_response_empty_payload_ipv6() {
    let src = SocketAddr::new(IpAddr::V6(Ipv6Addr::LOCALHOST), 53);
    let dst = SocketAddr::new(IpAddr::V6(Ipv6Addr::LOCALHOST), 5353);

    let pkt = build_udp_response(src, dst, b"");

    assert_eq!(pkt.len(), 40 + 8);
    assert_eq!(pkt[6], 17);
    assert_eq!(&pkt[48..], b"");
}

#[test]
fn build_udp_response_ipv4_round_trip_parses() {
    let src = SocketAddr::new(IpAddr::V4(Ipv4Addr::new(192, 168, 1, 1)), 53);
    let dst = SocketAddr::new(IpAddr::V4(Ipv4Addr::new(10, 0, 0, 2)), 5353);
    let payload = b"round trip test data";

    let pkt = build_udp_response(src, dst, payload);

    // Re-parse with etherparse to verify structural correctness
    let parsed = etherparse::SlicedPacket::from_ip(&pkt).expect("parse built packet");
    let net = parsed.net.expect("has net layer");
    let ipv4 = match net {
        etherparse::NetSlice::Ipv4(v4) => v4,
        other => panic!("expected Ipv4, got {other:?}"),
    };
    assert_eq!(ipv4.header().source_addr(), Ipv4Addr::new(192, 168, 1, 1));
    assert_eq!(ipv4.header().destination_addr(), Ipv4Addr::new(10, 0, 0, 2));
    assert_eq!(ipv4.header().protocol(), etherparse::IpNumber::UDP);
    assert_eq!(ipv4.header().ttl(), 64);

    let udp = match parsed.transport.expect("has transport") {
        etherparse::TransportSlice::Udp(u) => u,
        other => panic!("expected Udp, got {other:?}"),
    };
    assert_eq!(udp.source_port(), 53);
    assert_eq!(udp.destination_port(), 5353);
    assert_eq!(udp.payload(), payload);
}

#[test]
fn build_udp_response_ipv6_round_trip_parses() {
    let src_ip = Ipv6Addr::new(0x2001, 0xdb8, 0, 0, 0, 0, 0, 1);
    let dst_ip = Ipv6Addr::new(0x2001, 0xdb8, 0, 0, 0, 0, 0, 2);
    let src = SocketAddr::new(IpAddr::V6(src_ip), 53);
    let dst = SocketAddr::new(IpAddr::V6(dst_ip), 5353);
    let payload = b"ipv6 round trip";

    let pkt = build_udp_response(src, dst, payload);

    let parsed = etherparse::SlicedPacket::from_ip(&pkt).expect("parse built packet");
    let net = parsed.net.expect("has net layer");
    let ipv6 = match net {
        etherparse::NetSlice::Ipv6(v6) => v6,
        other => panic!("expected Ipv6, got {other:?}"),
    };
    assert_eq!(ipv6.header().source_addr(), src_ip);
    assert_eq!(ipv6.header().destination_addr(), dst_ip);
    assert_eq!(ipv6.header().hop_limit(), 64);

    let udp = match parsed.transport.expect("has transport") {
        etherparse::TransportSlice::Udp(u) => u,
        other => panic!("expected Udp, got {other:?}"),
    };
    assert_eq!(udp.source_port(), 53);
    assert_eq!(udp.destination_port(), 5353);
    assert_eq!(udp.payload(), payload);
}

#[test]
fn build_udp_response_ipv4_has_valid_checksums() {
    let src = SocketAddr::new(IpAddr::V4(Ipv4Addr::new(10, 0, 0, 1)), 1234);
    let dst = SocketAddr::new(IpAddr::V4(Ipv4Addr::new(10, 0, 0, 2)), 5678);

    let pkt = build_udp_response(src, dst, b"checksum test");

    // IP header checksum: sum of all 16-bit words in header should be 0xFFFF
    let ip_check = checksum_sum(&pkt[..20]);
    assert_eq!(finalize_checksum(ip_check), 0, "IP header checksum should validate to zero");
}

#[test]
fn build_udp_response_ipv6_oversized_rejects() {
    // UDP payload that would overflow u16 payload_length
    let payload = vec![0u8; usize::from(u16::MAX)];
    let src = SocketAddr::new(IpAddr::V6(Ipv6Addr::LOCALHOST), 53);
    let dst = SocketAddr::new(IpAddr::V6(Ipv6Addr::LOCALHOST), 5353);

    assert!(build_udp_response(src, dst, &payload).is_empty());
}

#[test]
fn udp_unreachable_preserves_original_header_fields() {
    // Independent input: Scapy 2.6.1, TOS 0xb8, ID 0x4321, DF, TTL 37.
    let original =
        hex::decode("45b8002c432140002511cbdc0a000002cb007109cf0801bb00181a1830313233343536373839414243444546")
            .unwrap();
    let response = build_udp_port_unreachable(&original);
    assert_eq!(&response[28..], &original[..response.len() - 28]);
}
