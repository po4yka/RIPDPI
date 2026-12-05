pub(in crate::io_loop) mod defrag;
mod endpoint;
mod ipv6_options;
mod ipv6_tcp;
mod parse;
mod tcp_flags;

pub(crate) use endpoint::endpoint_to_socketaddr;
pub(crate) use ipv6_options::{Ipv6OptionDisposition, ipv6_option_disposition};
pub(crate) use ipv6_tcp::normalize_ipv6_tcp_packet;
pub(crate) use parse::{parse_tcp_slices, tcp_packet_endpoints};
pub(crate) use tcp_flags::{TcpFlowKey, is_injected_rst, tcp_syn_flow_key};

#[cfg(test)]
pub(crate) use parse::tcp_dst_port;
#[cfg(test)]
mod test_fixtures;
#[cfg(test)]
pub(crate) use tcp_flags::is_tcp_syn;
#[cfg(test)]
pub(crate) use test_fixtures::{
    build_ipv4_tcp_ack_packet, build_ipv4_tcp_syn_packet, build_ipv6_tcp_syn_packet, checksum_sum, finalize_checksum,
    tcp_seq_ack,
};

#[cfg(test)]
mod tests {
    include!("packet/tests.rs");
}
