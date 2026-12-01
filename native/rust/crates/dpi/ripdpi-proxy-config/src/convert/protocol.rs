use ripdpi_config::{DesyncGroup, QuicFakeProfile, QuicInitialMode, RuntimeConfig};
use ripdpi_packets::{
    IS_HTTP, IS_HTTPS, IS_UDP, MH_DMIX, MH_HMIX, MH_HOSTEXTRASPACE, MH_HOSTPAD, MH_HOSTTAB, MH_METHODEOL,
    MH_METHODSPACE, MH_SPACE, MH_UNIXEOL,
};

use crate::types::{
    HOSTS_BLACKLIST, HOSTS_DISABLE, HOSTS_WHITELIST, ProxyConfigError, ProxyUiHostsConfig, ProxyUiParserEvasionConfig,
    ProxyUiProtocolConfig, ProxyUiQuicConfig,
};

#[derive(Clone, Copy)]
pub(crate) struct GroupProtocolState {
    pub(crate) tcp_proto: u32,
    pub(crate) udp_enabled: bool,
}

pub(crate) fn apply_protocol_section(
    config: &mut RuntimeConfig,
    protocols: &ProxyUiProtocolConfig,
    quic: &ProxyUiQuicConfig,
) -> Result<(), ProxyConfigError> {
    config.network.resolve = protocols.resolve_domains;
    // Unset (`None`) preserves the historical always-on default; `Some(false)`
    // disables SOCKS5 UDP ASSOCIATE end-to-end.
    config.network.udp = protocols.udp_associate_enabled.unwrap_or(true);
    config.quic.initial_mode = parse_quic_initial_mode(&quic.initial_mode)?;
    config.quic.support_v1 = quic.support_v1;
    config.quic.support_v2 = quic.support_v2;
    Ok(())
}

fn profile_filters(hosts: &ProxyUiHostsConfig) -> Result<ripdpi_config::FilterSet, ProxyConfigError> {
    ripdpi_config::FilterSet::from_profile_entries(hosts.entries.as_deref().unwrap_or_default())
        .map_err(|_| ProxyConfigError::InvalidConfig("Invalid hosts list".to_owned()))
}

pub(crate) fn append_whitelist_group(
    groups: &mut Vec<DesyncGroup>,
    hosts: &ProxyUiHostsConfig,
) -> Result<(), ProxyConfigError> {
    if hosts.mode == HOSTS_WHITELIST {
        let mut whitelist = DesyncGroup::new(groups.len());
        whitelist.matches.filters = profile_filters(hosts)?;
        groups.push(whitelist);
    }
    Ok(())
}

pub(crate) fn build_primary_group(
    index: usize,
    hosts: &ProxyUiHostsConfig,
    protocols: &ProxyUiProtocolConfig,
    quic: &ProxyUiQuicConfig,
    parser_evasions: &ProxyUiParserEvasionConfig,
) -> Result<(DesyncGroup, GroupProtocolState), ProxyConfigError> {
    let mut group = DesyncGroup::new(index);
    match hosts.mode.as_str() {
        HOSTS_DISABLE | HOSTS_WHITELIST => {}
        HOSTS_BLACKLIST => {
            group.matches.filters = profile_filters(hosts)?;
        }
        _ => return Err(ProxyConfigError::InvalidConfig("Unknown hostsMode".to_string())),
    }

    let tcp_proto = (u32::from(protocols.desync_http) * IS_HTTP) | (u32::from(protocols.desync_https) * IS_HTTPS);
    group.matches.proto = tcp_proto;
    group.actions.quic_fake_profile = parse_quic_fake_profile(&quic.fake_profile)?;
    group.actions.quic_fake_host = {
        let host = quic.fake_host.trim();
        if host.is_empty() { None } else { ripdpi_config::normalize_quic_fake_host(host).ok() }
    };
    group.actions.mod_http = (u32::from(parser_evasions.host_mixed_case) * MH_HMIX)
        | (u32::from(parser_evasions.domain_mixed_case) * MH_DMIX)
        | (u32::from(parser_evasions.host_remove_spaces) * MH_SPACE)
        | (u32::from(parser_evasions.http_method_eol) * MH_METHODEOL)
        | (u32::from(parser_evasions.http_method_space) * MH_METHODSPACE)
        | (u32::from(parser_evasions.http_unix_eol) * MH_UNIXEOL)
        | (u32::from(parser_evasions.http_host_pad) * MH_HOSTPAD)
        | (u32::from(parser_evasions.http_host_extra_space) * MH_HOSTEXTRASPACE)
        | (u32::from(parser_evasions.http_host_tab) * MH_HOSTTAB);

    Ok((group, GroupProtocolState { tcp_proto, udp_enabled: protocols.desync_udp }))
}

pub(crate) fn append_udp_group(
    groups: &mut Vec<DesyncGroup>,
    primary_group: &DesyncGroup,
    fixed_fake_ttl: i32,
    udp_enabled: bool,
) -> Result<(), ProxyConfigError> {
    if !udp_enabled {
        return Ok(());
    }

    let mut udp_group = DesyncGroup::new(groups.len());
    udp_group.matches.proto = IS_UDP;
    udp_group.matches.filters = primary_group.matches.filters.clone();
    udp_group.actions.ttl = if fixed_fake_ttl > 0 {
        Some(u8::try_from(fixed_fake_ttl).map_err(|_| ProxyConfigError::InvalidConfig("Invalid fakeTtl".to_string()))?)
    } else {
        None
    };
    udp_group.actions.udp_chain = primary_group.actions.udp_chain.clone();
    udp_group.actions.ip_id_mode = primary_group.actions.ip_id_mode;
    udp_group.actions.quic_fake_profile = primary_group.actions.quic_fake_profile;
    udp_group.actions.quic_fake_host = primary_group.actions.quic_fake_host.clone();
    udp_group.actions.quic_fake_version = primary_group.actions.quic_fake_version;
    udp_group.matches.activation_filter = primary_group.matches.activation_filter;
    groups.push(udp_group);
    Ok(())
}

pub fn parse_quic_initial_mode(value: &str) -> Result<QuicInitialMode, ProxyConfigError> {
    match value.trim().to_ascii_lowercase().as_str() {
        "disabled" => Ok(QuicInitialMode::Disabled),
        "route" => Ok(QuicInitialMode::Route),
        "route_and_cache" => Ok(QuicInitialMode::RouteAndCache),
        _ => Err(ProxyConfigError::InvalidConfig(format!("Unknown quicInitialMode: {value}"))),
    }
}

pub fn parse_quic_fake_profile(value: &str) -> Result<QuicFakeProfile, ProxyConfigError> {
    match value.trim().to_ascii_lowercase().as_str() {
        "disabled" | "" => Ok(QuicFakeProfile::Disabled),
        "compat_default" => Ok(QuicFakeProfile::CompatDefault),
        "realistic_initial" => Ok(QuicFakeProfile::RealisticInitial),
        _ => Err(ProxyConfigError::InvalidConfig(format!("Unknown quicFakeProfile: {value}"))),
    }
}

#[cfg(test)]
mod tests;
