use std::net::IpAddr;

use ripdpi_config::{DesyncGroup, QuicInitialMode, RuntimeConfig};
use ripdpi_packets::{IS_HTTP, IS_HTTPS, IS_IPV4, IS_TCP, IS_UDP};
use serde::{Deserialize, Serialize};

use super::conditions::{Condition, host_condition, ip_condition};
use super::predicates::{protocol_matches, transport_port_matches};
use super::{GeoMatcher, TransportProtocol};

#[derive(Debug, Deserialize)]
#[serde(deny_unknown_fields)]
pub struct ProfileLookupTarget {
    host: Option<String>,
    ip: Option<IpAddr>,
    port: u16,
    protocol: Protocol,
}

#[derive(Debug, Deserialize, Clone, Copy, PartialEq, Eq)]
#[serde(rename_all = "lowercase")]
enum Protocol {
    Http,
    Tls,
    Tcp,
    Udp,
    Quic,
}

#[derive(Debug, Default, Serialize)]
#[serde(rename_all = "camelCase")]
pub struct ProfileLookupResult {
    group_index: Option<usize>,
    reason: &'static str,
    rule: Option<String>,
    excluded_group_index: Option<usize>,
    excluded_reason: Option<&'static str>,
    excluded_rule: Option<String>,
}

impl ProfileLookupResult {
    fn unmatched() -> Self {
        Self { reason: "noMatch", ..Self::default() }
    }

    fn matched(mut self, group_index: Option<usize>, reason: &'static str, rule: Option<String>) -> Self {
        self.group_index = group_index;
        self.reason = reason;
        self.rule = rule;
        self
    }

    fn fall_back_to_exclusion(mut self) -> Self {
        if let Some(reason) = self.excluded_reason {
            self.reason = reason;
            self.rule.clone_from(&self.excluded_rule);
        }
        self
    }

    fn record_exclusion(&mut self, index: usize, reason: &'static str, rule: impl FnOnce() -> String) {
        if self.excluded_group_index.is_none() {
            self.excluded_group_index = Some(index);
            self.excluded_reason = Some(reason);
            self.excluded_rule = Some(rule());
        }
    }
}

pub fn preview_profile(
    config: &RuntimeConfig,
    target: &ProfileLookupTarget,
    geo: Option<&dyn GeoMatcher>,
) -> Result<ProfileLookupResult, &'static str> {
    let host = target.host.as_deref().map(str::trim).filter(|name| !name.is_empty());
    if target.port == 0 || (host.is_none() && target.ip.is_none()) {
        return Err("A port and a host or IP are required");
    }
    if host.is_some_and(|name| !valid_hostname(name)) {
        return Err("Invalid host");
    }
    let host = match target.protocol {
        Protocol::Udp => None,
        Protocol::Quic
            if config.quic.initial_mode == QuicInitialMode::Disabled
                || !(config.quic.support_v1 || config.quic.support_v2) =>
        {
            None
        }
        _ => host,
    };
    let transport = match target.protocol {
        Protocol::Udp | Protocol::Quic => TransportProtocol::Udp,
        _ => TransportProtocol::Tcp,
    };
    let mut hint = TcpHint::Available;
    let mut result = ProfileLookupResult::unmatched();
    for (index, group) in config.groups.iter().enumerate() {
        if group.matches.detect != 0 || !transport_port_matches(group, target.port, transport) {
            continue;
        }
        let address = ip_condition(group, target.ip, geo);
        let current_hint = hint;
        if target.protocol == Protocol::Tcp {
            hint.observe(address);
        }
        if !protocol_matches(group, target.protocol == Protocol::Http, target.protocol == Protocol::Tls) {
            continue;
        }
        let name = host_condition(group, host, geo);
        let name = if target.protocol == Protocol::Tcp { current_hint.filter(name) } else { name };
        let decision = group_condition(address, name);
        let (reason, rule) = match decision {
            Condition::Miss => continue,
            Condition::ExcludedHost(rule) => {
                result.record_exclusion(index, "excludedHost", || rule.to_owned());
                continue;
            }
            Condition::ExcludedSubnet(net) => {
                result.record_exclusion(index, "excludedSubnet", || format!("!{net}"));
                continue;
            }
            Condition::NeedsIp => ("ipRequired", None),
            Condition::NeedsGeo => ("geoUnavailable", None),
            Condition::Host(rule) => {
                (if rule.starts_with('^') { "exactHost" } else { "domain" }, Some(rule.to_owned()))
            }
            Condition::Subnet(net) => ("subnet", Some(net.to_string())),
            Condition::GeoIp(rule) => ("geoip", Some(rule.to_owned())),
            Condition::GeoSite(rule) => ("geosite", Some(rule.to_owned())),
            Condition::Pass => endpoint_reason(group, target),
        };
        return Ok(result.matched(decision.matches().then_some(index), reason, rule));
    }
    Ok(result.fall_back_to_exclusion())
}

#[derive(Clone, Copy)]
enum TcpHint {
    Available,
    Consumed,
    DependsOnIp,
    DependsOnGeo,
}

impl TcpHint {
    fn observe(&mut self, address: Condition<'_>) {
        if address.matches() {
            *self = Self::Consumed;
        } else if matches!(self, Self::Available) {
            match address {
                Condition::NeedsIp => *self = Self::DependsOnIp,
                Condition::NeedsGeo => *self = Self::DependsOnGeo,
                _ => {}
            }
        }
    }

    fn filter(self, name: Condition<'_>) -> Condition<'_> {
        if matches!(name, Condition::Pass) || matches!(self, Self::Available) {
            return name;
        }
        match (self, name) {
            (Self::DependsOnIp, Condition::Host(_) | Condition::GeoSite(_) | Condition::NeedsGeo) => Condition::NeedsIp,
            (Self::DependsOnGeo, Condition::Host(_) | Condition::GeoSite(_) | Condition::NeedsGeo) => {
                Condition::NeedsGeo
            }
            _ => Condition::Miss,
        }
    }
}

fn group_condition<'a>(address: Condition<'a>, name: Condition<'a>) -> Condition<'a> {
    match (address, name) {
        (Condition::Miss, _) | (_, Condition::Miss) => Condition::Miss,
        (_, Condition::ExcludedHost(_)) => name,
        (Condition::ExcludedSubnet(_), _) => address,
        (_, Condition::NeedsGeo) => name,
        (Condition::NeedsIp | Condition::NeedsGeo, _) | (_, Condition::Pass) => address,
        _ => name,
    }
}

fn endpoint_reason(group: &DesyncGroup, target: &ProfileLookupTarget) -> (&'static str, Option<String>) {
    if let Some((start, end)) = group.matches.port_filter {
        let range = if start == end { start.to_string() } else { format!("{start}-{end}") };
        return ("port", Some(range));
    }
    let proto = group.matches.proto;
    let rule = if !group.matches.any_protocol && proto & IS_HTTP != 0 && target.protocol == Protocol::Http {
        "HTTP"
    } else if !group.matches.any_protocol && proto & IS_HTTPS != 0 && target.protocol == Protocol::Tls {
        "TLS"
    } else if proto & IS_UDP != 0 {
        "UDP"
    } else if proto & IS_TCP != 0 {
        "TCP"
    } else if proto & IS_IPV4 != 0 {
        "IPv4"
    } else {
        return ("default", None);
    };
    ("protocol", Some(rule.to_owned()))
}

fn valid_hostname(name: &str) -> bool {
    let name = name.strip_suffix('.').unwrap_or(name);
    name.len() <= 253
        && name.parse::<IpAddr>().is_err()
        && name.split('.').all(|label| {
            !label.is_empty()
                && label.len() <= 63
                && !label.starts_with('-')
                && !label.ends_with('-')
                && label.bytes().all(|ch| ch.is_ascii_alphanumeric() || ch == b'-' || ch == b'_')
        })
}

#[cfg(test)]
mod tests;
