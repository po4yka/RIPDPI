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
        !self.excluded_ipset.iter().any(|net| net.contains(&ip))
            && (self.ipset.iter().any(|net| net.contains(&ip))
                || (self.ipset.is_empty() && !self.excluded_ipset.is_empty()))
    }

    pub fn has_ipset(&self) -> bool {
        !self.ipset.is_empty() || !self.excluded_ipset.is_empty()
    }

    pub fn ip_filters_empty(&self) -> bool {
        !self.has_ipset() && self.geoip_countries.is_empty()
    }
}
