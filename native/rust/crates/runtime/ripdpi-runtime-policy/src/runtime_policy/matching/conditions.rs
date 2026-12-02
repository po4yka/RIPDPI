use std::net::IpAddr;

use ipnet::IpNet;
use ripdpi_config::DesyncGroup;
use ripdpi_packets::IS_IPV4;

use super::GeoMatcher;

#[derive(Clone, Copy)]
pub(super) enum Condition<'a> {
    Pass,
    Host(&'a str),
    Subnet(&'a IpNet),
    GeoIp(&'a str),
    GeoSite(&'a str),
    ExcludedHost(&'a str),
    ExcludedSubnet(&'a IpNet),
    Miss,
    NeedsIp,
    NeedsGeo,
}

impl Condition<'_> {
    pub(super) fn matches(self) -> bool {
        matches!(self, Self::Pass | Self::Host(_) | Self::Subnet(_) | Self::GeoIp(_) | Self::GeoSite(_))
    }
}

fn geo_condition<'a>(
    rules: &'a [String],
    mut lookup: impl FnMut(&str) -> Option<bool>,
    matched: impl Fn(&'a str) -> Condition<'a>,
) -> Condition<'a> {
    let mut result = Condition::Miss;
    for rule in rules {
        match lookup(rule) {
            Some(true) => return matched(rule),
            Some(false) => {}
            None => result = Condition::NeedsGeo,
        }
    }
    result
}

pub(super) fn ip_condition<'a>(
    group: &'a DesyncGroup,
    ip: Option<IpAddr>,
    geo: Option<&dyn GeoMatcher>,
) -> Condition<'a> {
    let filters = &group.matches.filters;
    let ipv4_only = group.matches.proto & IS_IPV4 != 0;
    let Some(ip) = ip else {
        return if ipv4_only || !filters.ip_filters_empty() { Condition::NeedsIp } else { Condition::Pass };
    };
    if ipv4_only && !ip.is_ipv4() {
        return Condition::Miss;
    }
    let subnet = match filters.matching_ip_rule(ip) {
        Some((false, net)) => return Condition::ExcludedSubnet(net),
        Some((true, net)) => Condition::Subnet(net),
        None if !filters.ipset.is_empty() => return Condition::Miss,
        None => Condition::Pass,
    };
    if filters.geoip_countries.is_empty() {
        return subnet;
    }
    geo_condition(&filters.geoip_countries, |code| geo?.country_match(code, ip), Condition::GeoIp)
}

pub(super) fn host_condition<'a>(
    group: &'a DesyncGroup,
    host: Option<&str>,
    geo: Option<&dyn GeoMatcher>,
) -> Condition<'a> {
    let filters = &group.matches.filters;
    if filters.host_filters_empty() {
        return Condition::Pass;
    }
    let Some(host) = host else {
        return Condition::Miss;
    };
    match filters.matching_host_rule(host) {
        Some(rule) if rule.starts_with('!') => Condition::ExcludedHost(rule),
        Some(rule) => Condition::Host(rule),
        None => geo_condition(
            &filters.geosite_categories,
            |category| geo?.geosite_match(category, host),
            Condition::GeoSite,
        ),
    }
}
