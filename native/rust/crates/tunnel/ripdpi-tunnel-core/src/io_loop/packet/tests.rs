use std::net::{IpAddr, Ipv4Addr, Ipv6Addr, SocketAddr};

use super::*;

fn ipv4_tcp_rst(ip_id: u16) -> Vec<u8> {
    let mut pkt = vec![0u8; 40];
    pkt[0] = 0x45; // IPv4, IHL=5
    pkt[3] = 40; // total length
    pkt[4] = (ip_id >> 8) as u8; // IP ID high
    pkt[5] = (ip_id & 0xFF) as u8; // IP ID low
    pkt[8] = 64; // TTL
    pkt[9] = 6; // TCP
    pkt[12..16].copy_from_slice(&[10, 0, 0, 1]); // src IP
    pkt[16..20].copy_from_slice(&[10, 0, 0, 2]); // dst IP
    pkt[32] = 0x50; // TCP data offset = 5
    pkt[33] = 0x04; // RST flag
    pkt
}

fn ipv4_tcp_syn() -> Vec<u8> {
    ipv4_tcp_syn_with_ports(12345, 443)
}

fn ipv4_tcp_syn_with_ports(src_port: u16, dst_port: u16) -> Vec<u8> {
    build_ipv4_tcp_syn_packet(Ipv4Addr::new(10, 0, 0, 1), Ipv4Addr::new(10, 0, 0, 2), src_port, dst_port)
}

fn ipv4_tcp_ack(dst_port: u16) -> Vec<u8> {
    let mut pkt = vec![0u8; 40];
    pkt[0] = 0x45;
    pkt[3] = 40;
    pkt[9] = 6;
    pkt[12..16].copy_from_slice(&[10, 0, 0, 1]);
    pkt[16..20].copy_from_slice(&[10, 0, 0, 2]);
    pkt[20..22].copy_from_slice(&12345u16.to_be_bytes());
    pkt[22..24].copy_from_slice(&dst_port.to_be_bytes());
    pkt[32] = 0x50;
    pkt[33] = 0x10; // ACK
    pkt
}

fn ipv6_tcp_syn(dst_port: u16) -> Vec<u8> {
    ipv6_tcp_syn_with_ports(12345, dst_port)
}

fn ipv6_tcp_syn_with_ports(src_port: u16, dst_port: u16) -> Vec<u8> {
    build_ipv6_tcp_syn_packet(Ipv6Addr::LOCALHOST, Ipv6Addr::LOCALHOST, src_port, dst_port)
}

#[test]
fn injected_rst_with_ip_id_zero_is_detected() {
    assert!(is_injected_rst(&ipv4_tcp_rst(0x0000)));
}

#[test]
fn injected_rst_with_ip_id_one_is_detected() {
    assert!(is_injected_rst(&ipv4_tcp_rst(0x0001)));
}

#[test]
fn real_rst_with_normal_ip_id_is_not_injected() {
    assert!(!is_injected_rst(&ipv4_tcp_rst(0x1234)));
}

#[test]
fn tcp_syn_is_not_injected_rst() {
    assert!(!is_injected_rst(&ipv4_tcp_syn()));
}

#[test]
fn short_packet_is_not_injected_rst() {
    assert!(!is_injected_rst(&[0x45, 0x00, 0x00]));
}

#[test]
fn packet_with_zero_ihl_is_not_injected_rst() {
    let mut pkt = vec![0u8; 40];
    pkt[0] = 0x40; // IPv4, IHL=0 (malformed)
    pkt[3] = 40;
    pkt[9] = 6; // TCP
    pkt[33] = 0x04; // RST flag (at byte 33, which is IHL+13 only if IHL=20)
    assert!(!is_injected_rst(&pkt), "malformed IHL=0 packet should not be detected as injected RST");
}

#[test]
fn tcp_syn_detects_ipv6_packets() {
    assert!(is_tcp_syn(&ipv6_tcp_syn(443)));
}

#[test]
fn ipv4_transport_helpers_reject_wrong_protocol_and_extract_ports() {
    assert_eq!(tcp_dst_port(&ipv4_tcp_syn()), Some(443));
    assert_eq!(tcp_dst_port(&ipv4_tcp_ack(8443)), Some(8443));
    assert!(!is_tcp_syn(&ipv4_tcp_ack(8443)));
}

#[test]
fn tcp_dst_port_extracts_ipv6_destination_port() {
    assert_eq!(tcp_dst_port(&ipv6_tcp_syn(8443)), Some(8443));
}

#[test]
fn tcp_syn_flow_key_extracts_ipv4_endpoints() {
    let key = tcp_syn_flow_key(&ipv4_tcp_syn_with_ports(51000, 443)).expect("ipv4 syn flow key");

    assert_eq!(key.src, SocketAddr::new(IpAddr::V4(Ipv4Addr::new(10, 0, 0, 1)), 51000));
    assert_eq!(key.dst, SocketAddr::new(IpAddr::V4(Ipv4Addr::new(10, 0, 0, 2)), 443));
}

#[test]
fn tcp_syn_flow_key_distinguishes_parallel_https_flows() {
    let first = tcp_syn_flow_key(&ipv4_tcp_syn_with_ports(51000, 443)).expect("first flow");
    let second = tcp_syn_flow_key(&ipv4_tcp_syn_with_ports(51001, 443)).expect("second flow");

    assert_ne!(first, second);
}

#[test]
fn tcp_syn_flow_key_extracts_ipv6_endpoints() {
    let key = tcp_syn_flow_key(&ipv6_tcp_syn_with_ports(51000, 443)).expect("ipv6 syn flow key");

    assert_eq!(key.src, SocketAddr::new(IpAddr::V6(Ipv6Addr::LOCALHOST), 51000));
    assert_eq!(key.dst, SocketAddr::new(IpAddr::V6(Ipv6Addr::LOCALHOST), 443));
}

#[test]
fn is_tcp_syn_returns_false_for_udp_packet() {
    // IPv4 UDP packet -- not TCP at all
    let mut pkt = vec![0u8; 28];
    pkt[0] = 0x45;
    pkt[2..4].copy_from_slice(&28u16.to_be_bytes());
    pkt[9] = 17; // UDP
    pkt[12..16].copy_from_slice(&[10, 0, 0, 1]);
    pkt[16..20].copy_from_slice(&[10, 0, 0, 2]);

    assert!(!is_tcp_syn(&pkt));
}

#[test]
fn is_tcp_syn_returns_false_for_empty_input() {
    assert!(!is_tcp_syn(&[]));
}

#[test]
fn is_tcp_syn_returns_false_for_syn_ack() {
    // SYN+ACK has flags 0x12 (SYN=1, ACK=1)
    let mut pkt = ipv4_tcp_syn();
    pkt[33] = 0x12; // SYN+ACK
    assert!(!is_tcp_syn(&pkt));
}

#[test]
fn is_tcp_syn_detects_ipv4_syn() {
    assert!(is_tcp_syn(&ipv4_tcp_syn()));
}

#[test]
fn ipv6_rst_is_not_injected() {
    // is_injected_rst is IPv4-only; IPv6 RST should return false
    let mut pkt = vec![0u8; 60];
    pkt[0] = 0x60; // IPv6
    pkt[4..6].copy_from_slice(&20u16.to_be_bytes());
    pkt[6] = 6; // TCP
    pkt[7] = 64;
    pkt[8..24].copy_from_slice(&Ipv6Addr::LOCALHOST.octets());
    pkt[24..40].copy_from_slice(&Ipv6Addr::LOCALHOST.octets());
    pkt[52] = 0x50;
    pkt[53] = 0x04; // RST

    assert!(!is_injected_rst(&pkt));
}

#[test]
fn is_injected_rst_returns_false_for_empty_input() {
    assert!(!is_injected_rst(&[]));
}

#[test]
fn tcp_syn_flow_key_returns_none_for_ack() {
    assert!(tcp_syn_flow_key(&ipv4_tcp_ack(443)).is_none());
}

#[test]
fn tcp_syn_flow_key_returns_none_for_rst() {
    assert!(tcp_syn_flow_key(&ipv4_tcp_rst(0x1234)).is_none());
}

#[test]
fn tcp_syn_flow_key_returns_none_for_empty_input() {
    assert!(tcp_syn_flow_key(&[]).is_none());
}

#[test]
fn tcp_dst_port_returns_none_for_udp() {
    let mut pkt = vec![0u8; 28];
    pkt[0] = 0x45;
    pkt[2..4].copy_from_slice(&28u16.to_be_bytes());
    pkt[9] = 17; // UDP
    assert_eq!(tcp_dst_port(&pkt), None);
}

#[test]
fn tcp_dst_port_returns_none_for_empty_input() {
    assert_eq!(tcp_dst_port(&[]), None);
}
