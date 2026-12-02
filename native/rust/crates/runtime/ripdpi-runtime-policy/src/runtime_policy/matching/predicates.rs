use std::net::SocketAddr;

use ripdpi_config::{DesyncGroup, RuntimeConfig, TcpChainStepKind};
use ripdpi_packets::{IS_HTTP, IS_HTTPS, IS_IPV4, IS_TCP, IS_UDP};

use super::GeoMatcher;
use super::conditions::{host_condition, ip_condition};
use super::facts::MatchFacts;
use crate::runtime_policy::TransportProtocol;

pub(super) fn group_requires_payload(group: &DesyncGroup) -> bool {
    let active_proto = group.matches.proto & !group.matches.payload_disable;
    !group.matches.filters.hosts.is_empty()
        || (active_proto & (IS_HTTP | IS_HTTPS)) != 0
        || group.actions.tcp_chain.iter().any(|step| step.kind() == TcpChainStepKind::SynData)
}

pub(super) fn group_matches(
    config: &RuntimeConfig,
    group: &DesyncGroup,
    dest: SocketAddr,
    payload: Option<&[u8]>,
    allow_unknown_payload: bool,
    transport: TransportProtocol,
) -> bool {
    group_matches_with_geo(config, group, dest, payload, allow_unknown_payload, transport, None)
}

pub(super) fn group_matches_with_geo(
    config: &RuntimeConfig,
    group: &DesyncGroup,
    dest: SocketAddr,
    payload: Option<&[u8]>,
    allow_unknown_payload: bool,
    transport: TransportProtocol,
    geo: Option<&dyn GeoMatcher>,
) -> bool {
    if !matches_l34_with_geo(group, dest, transport, geo) {
        return false;
    }
    match payload {
        Some(payload) => matches_facts_with_geo(group, &MatchFacts::from_payload(config, payload), geo),
        None if allow_unknown_payload => true,
        None => group.matches.filters.host_filters_empty() && payload_proto_known(group),
    }
}

pub(super) fn payload_proto_known(group: &DesyncGroup) -> bool {
    group.matches.any_protocol || group.matches.proto == 0 || (group.matches.proto & (IS_HTTP | IS_HTTPS)) == 0
}

#[cfg(test)]
pub(super) fn matches_l34(group: &DesyncGroup, dest: SocketAddr, transport: TransportProtocol) -> bool {
    matches_l34_with_geo(group, dest, transport, None)
}

pub(super) fn matches_l34_with_geo(
    group: &DesyncGroup,
    dest: SocketAddr,
    transport: TransportProtocol,
    geo: Option<&dyn GeoMatcher>,
) -> bool {
    transport_port_matches(group, dest.port(), transport) && ip_condition(group, Some(dest.ip()), geo).matches()
}

pub(super) fn transport_port_matches(group: &DesyncGroup, port: u16, transport: TransportProtocol) -> bool {
    let proto = group.matches.proto;
    (proto & IS_UDP == 0 || transport == TransportProtocol::Udp)
        && (proto & IS_TCP == 0 || transport == TransportProtocol::Tcp)
        && group.matches.port_filter.is_none_or(|(start, end)| (start..=end).contains(&port))
}

#[cfg(test)]
pub(super) fn matches_facts(group: &DesyncGroup, facts: &MatchFacts) -> bool {
    matches_facts_with_geo(group, facts, None)
}

pub(super) fn matches_facts_with_geo(group: &DesyncGroup, facts: &MatchFacts, geo: Option<&dyn GeoMatcher>) -> bool {
    protocol_matches(group, facts.is_http, facts.is_tls_client_hello)
        && matches_host_filter(group, facts.host.as_ref().map(|host| host.host.as_str()), geo)
}

pub(super) fn protocol_matches(group: &DesyncGroup, is_http: bool, is_tls: bool) -> bool {
    let l7 = group.matches.proto & !(IS_TCP | IS_UDP | IS_IPV4);
    let active = l7 & !group.matches.payload_disable;
    group.matches.any_protocol || l7 == 0 || (active & IS_HTTP != 0 && is_http) || (active & IS_HTTPS != 0 && is_tls)
}

pub(super) fn matches_host_filter(group: &DesyncGroup, host: Option<&str>, geo: Option<&dyn GeoMatcher>) -> bool {
    host_condition(group, host, geo).matches()
}
