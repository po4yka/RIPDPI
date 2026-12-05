use std::net::Ipv6Addr;

use etherparse::PacketBuilder;

pub(crate) fn build_ipv6_option_error(packet: &[u8], pointer: u32, source: Ipv6Addr, mtu: usize) -> Option<Vec<u8>> {
    use etherparse::{Icmpv6Type, IpNumber, TransportSlice, icmpv6};
    if source.is_unspecified() || source.is_multicast() {
        return None;
    }
    let parsed = etherparse::SlicedPacket::from_ip(packet).ok()?;
    let etherparse::NetSlice::Ipv6(ip) = parsed.net.as_ref()? else { return None };
    let destination = ip.header().source_addr();
    if ip.header().payload_length() == 0
        || destination.is_unspecified()
        || destination.is_multicast()
        || ip.payload().fragmented
    {
        return None;
    }
    // Do not send an error for a corrupt upper-layer packet or another ICMPv6 error.
    match parsed.transport.as_ref()? {
        TransportSlice::Udp(_) if crate::classify::classify_ip_packet_with_parse_status(packet, None).1 => {}
        TransportSlice::Tcp(tcp)
            if smoltcp::wire::TcpPacket::new_checked(tcp.slice()).ok()?.verify_checksum(
                &smoltcp::wire::IpAddress::Ipv6(ip.header().source_addr()),
                &smoltcp::wire::IpAddress::Ipv6(ip.header().destination_addr()),
            ) => {}
        TransportSlice::Icmpv6(icmp)
            if ip.payload().ip_number == IpNumber::IPV6_ICMP
                && icmp.type_u8() >= 128
                && icmp.is_checksum_valid(ip.header().source(), ip.header().destination()) => {}
        _ => return None,
    }
    let quote_len =
        packet.len().min(40 + usize::from(ip.header().payload_length())).min(mtu.min(1280).checked_sub(48)?);
    let mut result = Vec::new();
    PacketBuilder::ipv6(source.octets(), destination.octets(), 64)
        .icmpv6(Icmpv6Type::ParameterProblem(icmpv6::ParameterProblemHeader {
            code: icmpv6::ParameterProblemCode::UnrecognizedIpv6Option,
            pointer,
        }))
        .write(&mut result, &packet[..quote_len])
        .ok()?;
    Some(result)
}
