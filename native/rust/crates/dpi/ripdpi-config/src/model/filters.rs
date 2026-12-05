use std::net::IpAddr;

use ipnet::IpNet;

/// Largest accepted `count` for a `quic_padding_ladder` UDP step: 8-byte rungs
/// that fit between the 1200-byte Initial minimum and a 1452-byte datagram.
pub const MAX_QUIC_PADDING_LADDER_COUNT: i32 = 31;

#[derive(Debug, Clone, Default, PartialEq, Eq)]
pub struct FilterSet {
    pub hosts: Vec<String>,
    pub ipset: Vec<IpNet>,
    pub excluded_ipset: Vec<IpNet>,
    pub geoip_countries: Vec<String>,
    pub geosite_categories: Vec<String>,
}

impl FilterSet {
    pub fn host_filters_empty(&self) -> bool {
        self.hosts.is_empty() && self.geosite_categories.is_empty()
    }

    pub fn ipset_match(&self, ip: IpAddr) -> bool {
        self.matching_ip_rule(ip)
            .map_or_else(|| self.ipset.is_empty() && !self.excluded_ipset.is_empty(), |(include, _)| include)
    }

    pub fn matching_ip_rule(&self, ip: IpAddr) -> Option<(bool, &IpNet)> {
        self.excluded_ipset
            .iter()
            .find(|net| net.contains(&ip))
            .map(|net| (false, net))
            .or_else(|| self.ipset.iter().find(|net| net.contains(&ip)).map(|net| (true, net)))
    }

    pub fn has_ipset(&self) -> bool {
        !self.ipset.is_empty() || !self.excluded_ipset.is_empty()
    }

    pub fn ip_filters_empty(&self) -> bool {
        !self.has_ipset() && self.geoip_countries.is_empty()
    }
}

pub(crate) fn common_suffix_match(host: &str, rule: &str) -> bool {
    if host.len() == rule.len() {
        return host.eq_ignore_ascii_case(rule);
    }
    let Some(start) = host.len().checked_sub(rule.len()) else { return false };
    start > 0 && host.as_bytes()[start - 1] == b'.' && host.as_bytes()[start..].eq_ignore_ascii_case(rule.as_bytes())
}

impl FilterSet {
    pub fn hosts_match(&self, host: &str) -> bool {
        self.host_rule_decision(host) == Some(true)
    }

    pub fn host_rule_decision(&self, host: &str) -> Option<bool> {
        self.matching_host_rule(host).map(|rule| !rule.starts_with('!'))
    }

    pub fn matching_host_rule(&self, host: &str) -> Option<&str> {
        let host = host.trim_end_matches('.');
        let mut best_len = 0;
        let mut decision = None;
        for entry in &self.hosts {
            let rule = entry.strip_prefix('!').unwrap_or(entry);
            let exact = rule.strip_prefix('^');
            let name = exact.unwrap_or(rule);
            if name.len() <= best_len || !common_suffix_match(host, name) {
                continue;
            }
            if name.len() == host.len() {
                return Some(entry);
            }
            if exact.is_none() {
                best_len = name.len();
                decision = Some(entry.as_str());
            }
        }
        decision
    }
}
