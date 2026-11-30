use ripdpi_dns_resolver::{EncryptedDnsEndpoint, EncryptedDnsProtocol};

use super::catalog::{
    DEFAULT_DOH_HOST, DEFAULT_DOH_URL, bootstrap_strings_for_resolver, default_port, resolver_catalog_entry,
    resolver_entry_endpoint,
};
use super::parse::{encrypted_dns_protocol, parse_bootstrap_ips, parse_url_host};

#[derive(Clone, Copy, Default)]
pub struct EncryptedDnsEndpointSpec<'a> {
    pub resolver_id: Option<&'a str>,
    pub protocol: Option<&'a str>,
    pub host: Option<&'a str>,
    pub port: Option<u16>,
    pub tls_server_name: Option<&'a str>,
    pub bootstrap_ips: &'a [String],
    pub doh_url: Option<&'a str>,
    pub dnscrypt_provider_name: Option<&'a str>,
    pub dnscrypt_public_key: Option<&'a str>,
}

pub fn encrypted_dns_endpoint_from_spec(
    spec: &EncryptedDnsEndpointSpec<'_>,
) -> Result<(EncryptedDnsEndpoint, Vec<String>), String> {
    let protocol = encrypted_dns_protocol(spec.protocol);
    let doh_url = spec
        .doh_url
        .map(str::to_string)
        .or_else(|| (protocol == EncryptedDnsProtocol::Doh).then(|| DEFAULT_DOH_URL.to_string()));
    let url_host = doh_url.as_deref().and_then(parse_url_host);
    if protocol == EncryptedDnsProtocol::Doh && url_host.is_none() {
        return Err("invalid_doh_url".to_string());
    }
    let host = spec.host.map(str::to_string).or(url_host.clone()).unwrap_or_else(|| {
        if protocol == EncryptedDnsProtocol::Doh { DEFAULT_DOH_HOST.to_string() } else { String::new() }
    });
    let resolver_id = spec.resolver_id.unwrap_or("adguard");
    let catalog = resolver_catalog_entry(resolver_id);
    let catalog_matches = resolver_id == catalog.resolver_id
        && host.eq_ignore_ascii_case(catalog.host)
        && (protocol != EncryptedDnsProtocol::Doh || url_host == parse_url_host(catalog.doh_url));
    let bootstrap_strings = if !spec.bootstrap_ips.is_empty() {
        spec.bootstrap_ips.to_vec()
    } else if catalog_matches {
        bootstrap_strings_for_resolver(Some(resolver_id))
    } else {
        Vec::new()
    };
    let port = spec.port.unwrap_or_else(|| default_port(protocol));

    Ok((
        EncryptedDnsEndpoint {
            protocol,
            resolver_id: spec
                .resolver_id
                .map(str::to_string)
                .or_else(|| Some(if catalog_matches { catalog.resolver_id } else { protocol.as_str() }.to_string())),
            host,
            port,
            tls_server_name: spec.tls_server_name.map(str::to_string),
            bootstrap_ips: parse_bootstrap_ips(&bootstrap_strings)?,
            doh_url,
            dnscrypt_provider_name: spec.dnscrypt_provider_name.map(str::to_string),
            dnscrypt_public_key: spec.dnscrypt_public_key.map(str::to_string),
            odoh: None,
        },
        bootstrap_strings,
    ))
}

pub fn encrypted_dns_endpoint_for_resolver_id(resolver_id: &str) -> EncryptedDnsEndpoint {
    resolver_entry_endpoint(resolver_catalog_entry(resolver_id))
}
