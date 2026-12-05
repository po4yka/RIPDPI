use std::collections::HashSet;

use ipnet::IpNet;
use ripdpi_packets::ip::parse_cidr;

use crate::{ConfigError, FilterSet};

pub fn parse_hosts_spec(spec: &str) -> Result<Vec<String>, ConfigError> {
    let filters = parse_host_filter_spec(spec)?;
    if filters.has_ipset() || (!spec.trim().is_empty() && filters.hosts.is_empty()) {
        return Err(ConfigError::invalid("--hosts", Some(spec)));
    }
    Ok(filters.hosts)
}

pub fn parse_profile_entries(spec: &str) -> Result<FilterSet, ConfigError> {
    parse_filter_entries(spec, false)
}

pub(crate) fn parse_host_filter_spec(spec: &str) -> Result<FilterSet, ConfigError> {
    parse_filter_entries(spec, true)
}

fn parse_filter_entries(spec: &str, allow_geo: bool) -> Result<FilterSet, ConfigError> {
    let mut filters = FilterSet::default();
    let strict =
        !allow_geo || spec.split_whitespace().any(|token| token.starts_with(['!', '^']) || token.contains('/'));
    for token in spec.split_whitespace() {
        if allow_geo && let Some(country) = token.strip_prefix("geoip:") {
            filters.geoip_countries.push(normalize_geo_token(country, "geoip")?);
        } else if allow_geo && let Some(category) = token.strip_prefix("geosite:") {
            filters.geosite_categories.push(normalize_geo_token(category, "geosite")?);
        } else if token.contains('/') {
            parse_network_entry(&mut filters, token)?;
        } else if let Some(host) = normalize_host_token(token)? {
            filters.hosts.push(host);
        } else if strict {
            return Err(ConfigError::invalid("--hosts", Some(token)));
        }
    }
    if !spec.trim().is_empty() && filters.host_filters_empty() && filters.ip_filters_empty() {
        return Err(ConfigError::invalid("--hosts", Some(spec)));
    }
    unique_host_rules(&mut filters.hosts);
    Ok(filters)
}

pub(crate) fn extend_filter_profile(filters: &mut FilterSet, other: FilterSet) {
    filters.hosts.extend(other.hosts);
    unique_host_rules(&mut filters.hosts);
    filters.ipset.extend(other.ipset);
    filters.excluded_ipset.extend(other.excluded_ipset);
    filters.geoip_countries.extend(other.geoip_countries);
    filters.geosite_categories.extend(other.geosite_categories);
}

pub(crate) fn parse_ipset_entries(filters: &mut FilterSet, spec: &str) -> Result<(), ConfigError> {
    for token in spec.split_whitespace() {
        parse_network_entry(filters, token)?;
    }
    Ok(())
}

fn parse_network_entry(filters: &mut FilterSet, token: &str) -> Result<(), ConfigError> {
    if let Some(excluded) = token.strip_prefix('!') {
        filters.excluded_ipset.push(parse_ip_token(excluded)?);
    } else {
        filters.ipset.push(parse_ip_token(token)?);
    }
    Ok(())
}

fn unique_host_rules(hosts: &mut Vec<String>) {
    let mut seen = HashSet::with_capacity(hosts.len());
    hosts.retain(|host| seen.insert(host.trim_start_matches(['!', '^']).to_owned()));
}

fn normalize_host_token(token: &str) -> Result<Option<String>, ConfigError> {
    let name = token.trim_start_matches(['!', '^']);
    let flags = &token[..token.len() - name.len()];
    let prefix = match flags {
        "" | "!" | "^" => flags,
        "!^" | "^!" => "!^",
        _ => return Err(ConfigError::invalid("--hosts", Some(token))),
    };
    let name = name.trim_end_matches('.');
    if name.is_empty() || !name.bytes().all(|ch| ch.is_ascii_alphanumeric() || matches!(ch, b'-' | b'.' | b'_')) {
        return if prefix.is_empty() { Ok(None) } else { Err(ConfigError::invalid("--hosts", Some(token))) };
    }
    let mut result = String::with_capacity(prefix.len() + name.len());
    result.push_str(prefix);
    result.push_str(name);
    result.make_ascii_lowercase();
    Ok(Some(result))
}

fn normalize_geo_token(token: &str, prefix: &str) -> Result<String, ConfigError> {
    let normalized = token.trim().to_ascii_lowercase();
    if normalized.is_empty()
        || !normalized.chars().all(|ch| ch.is_ascii_lowercase() || ch.is_ascii_digit() || matches!(ch, '-' | '_'))
    {
        return Err(ConfigError::invalid("--hosts", Some(format!("{prefix}:{token}"))));
    }
    Ok(normalized)
}

fn parse_ip_token(token: &str) -> Result<IpNet, ConfigError> {
    parse_cidr(token, Some((32, 128)))
        .map(|network| network.trunc())
        .map_err(|_| ConfigError::invalid("--ipset", Some(token)))
}

pub fn parse_ipset_spec(spec: &str) -> Result<Vec<IpNet>, ConfigError> {
    let mut out = Vec::new();
    for token in spec.split_whitespace() {
        out.push(parse_ip_token(token)?);
    }
    Ok(out)
}
