use ripdpi_dns_resolver::{
    EncryptedDnsConnectHooks, EncryptedDnsEndpoint, EncryptedDnsEndpointSpec, EncryptedDnsSocks5Credentials,
    EncryptedDnsTransport, EncryptedDnsUnixPath, HttpsRr,
};
use ripdpi_ech_dns::{EchResolutionOutcome, EncryptedDnsLookup};

use crate::transport::TransportConfig;
use crate::types::DnsTarget;
use ripdpi_diagnostics_contracts::util::bounded_scan_io_timeout;

pub(crate) fn encrypted_dns_transport(transport: &TransportConfig) -> EncryptedDnsTransport {
    match transport {
        TransportConfig::Direct { .. } => EncryptedDnsTransport::Direct,
        TransportConfig::Socks5 { host, port, credentials } => {
            let credentials = credentials.as_ref().map(|credentials| EncryptedDnsSocks5Credentials {
                username: credentials.username().to_string(),
                password: credentials.password().to_string(),
            });
            EncryptedDnsTransport::Socks5 { host: host.clone(), port: *port, credentials }
        }
        TransportConfig::Socks5Unix { path, credentials } => {
            let credentials = credentials.as_ref().map(|credentials| EncryptedDnsSocks5Credentials {
                username: credentials.username().to_string(),
                password: credentials.password().to_string(),
            });
            EncryptedDnsTransport::Socks5Unix { path: EncryptedDnsUnixPath::new(path.as_str()), credentials }
        }
    }
}

pub fn encrypted_dns_endpoint_for_target(target: &DnsTarget) -> Result<(EncryptedDnsEndpoint, Vec<String>), String> {
    ripdpi_dns_resolver::encrypted_dns_endpoint_from_spec(&EncryptedDnsEndpointSpec {
        resolver_id: target.encrypted_resolver_id.as_deref(),
        protocol: target.encrypted_protocol.as_deref(),
        host: target.encrypted_host.as_deref(),
        port: target.encrypted_port,
        tls_server_name: target.encrypted_tls_server_name.as_deref(),
        bootstrap_ips: &target.encrypted_bootstrap_ips,
        doh_url: target.encrypted_doh_url.as_deref(),
        dnscrypt_provider_name: target.encrypted_dnscrypt_provider_name.as_deref(),
        dnscrypt_public_key: target.encrypted_dnscrypt_public_key.as_deref(),
    })
}

pub fn resolve_via_encrypted_dns_with_cancel(
    domain: &str,
    endpoint: EncryptedDnsEndpoint,
    transport: &TransportConfig,
    should_cancel: &dyn Fn() -> bool,
) -> Result<Vec<String>, String> {
    let transport = encrypted_dns_transport(transport);
    EncryptedDnsLookup::new(endpoint, &transport, &bounded_scan_io_timeout, EncryptedDnsConnectHooks::new())
        .addresses(domain, should_cancel)
}

pub fn resolve_https_ech_configs_via_encrypted_dns_with_endpoint_and_abort(
    domain: &str,
    port: Option<u16>,
    endpoint: EncryptedDnsEndpoint,
    transport: &TransportConfig,
    should_abort: &dyn Fn() -> Option<&'static str>,
) -> EchResolutionOutcome {
    let transport = encrypted_dns_transport(transport);
    EncryptedDnsLookup::new(endpoint, &transport, &bounded_scan_io_timeout, EncryptedDnsConnectHooks::new()).https_ech(
        domain,
        port,
        should_abort,
    )
}

pub fn resolve_https_service_bindings_via_encrypted_dns_with_endpoint(
    domain: &str,
    endpoint: EncryptedDnsEndpoint,
    transport: &TransportConfig,
) -> Result<Vec<HttpsRr>, String> {
    let transport = encrypted_dns_transport(transport);
    EncryptedDnsLookup::new(endpoint, &transport, &bounded_scan_io_timeout, EncryptedDnsConnectHooks::new())
        .https_service_bindings(domain)
}

#[cfg(test)]
mod tests {
    use std::time::Instant;

    use ripdpi_diagnostics_contracts::types::InPathUnixPath;
    use ripdpi_diagnostics_contracts::util::with_scan_io_deadline;
    use ripdpi_dns_resolver::EncryptedDnsProtocol;

    use super::*;
    use crate::transport::Socks5Credentials;

    #[test]
    fn probe_transport_maps_to_the_resolver_transport() {
        let resolver_credentials =
            Some(EncryptedDnsSocks5Credentials { username: "user".to_string(), password: "secret".to_string() });

        assert_eq!(
            encrypted_dns_transport(&TransportConfig::Direct { route_experiment: None }),
            EncryptedDnsTransport::Direct
        );
        assert_eq!(
            encrypted_dns_transport(&TransportConfig::Socks5 {
                host: "127.0.0.1".to_string(),
                port: 1080,
                credentials: Socks5Credentials::new("user", "secret"),
            }),
            EncryptedDnsTransport::Socks5 {
                host: "127.0.0.1".to_string(),
                port: 1080,
                credentials: resolver_credentials.clone(),
            }
        );
        assert_eq!(
            encrypted_dns_transport(&TransportConfig::Socks5Unix {
                path: InPathUnixPath::new("/tmp/probe.sock"),
                credentials: Socks5Credentials::new("user", "secret"),
            }),
            EncryptedDnsTransport::Socks5Unix {
                path: EncryptedDnsUnixPath::new("/tmp/probe.sock"),
                credentials: resolver_credentials,
            }
        );
        assert_eq!(
            encrypted_dns_transport(&TransportConfig::Socks5 {
                host: "127.0.0.1".to_string(),
                port: 1080,
                credentials: None
            }),
            EncryptedDnsTransport::Socks5 { host: "127.0.0.1".to_string(), port: 1080, credentials: None }
        );
    }

    fn dnscrypt_target() -> DnsTarget {
        DnsTarget {
            domain: "example.com".to_string(),
            udp_server: None,
            encrypted_resolver_id: Some("custom".to_string()),
            encrypted_protocol: Some("dnscrypt".to_string()),
            encrypted_host: Some("resolver.example".to_string()),
            encrypted_port: Some(8443),
            encrypted_tls_server_name: Some("tls.example".to_string()),
            encrypted_bootstrap_ips: vec!["192.0.2.7".to_string()],
            encrypted_doh_url: Some("https://doh.example/dns-query".to_string()),
            encrypted_dnscrypt_provider_name: Some("2.dnscrypt-cert.example".to_string()),
            encrypted_dnscrypt_public_key: Some("public-key".to_string()),
            expected_ips: Vec::new(),
        }
    }

    #[test]
    fn target_endpoint_keeps_each_encrypted_field() {
        let (endpoint, bootstrap_ips) = encrypted_dns_endpoint_for_target(&dnscrypt_target()).expect("endpoint");

        assert_eq!(
            endpoint,
            EncryptedDnsEndpoint {
                protocol: EncryptedDnsProtocol::DnsCrypt,
                resolver_id: Some("custom".to_string()),
                host: "resolver.example".to_string(),
                port: 8443,
                tls_server_name: Some("tls.example".to_string()),
                bootstrap_ips: vec!["192.0.2.7".parse().expect("bootstrap address")],
                doh_url: Some("https://doh.example/dns-query".to_string()),
                dnscrypt_provider_name: Some("2.dnscrypt-cert.example".to_string()),
                dnscrypt_public_key: Some("public-key".to_string()),
                odoh: None,
            }
        );
        assert_eq!(bootstrap_ips, vec!["192.0.2.7"]);
    }

    #[test]
    fn lookups_do_not_start_after_the_scan_deadline() {
        let (endpoint, _) = encrypted_dns_endpoint_for_target(&dnscrypt_target()).expect("endpoint");
        let transport = TransportConfig::Direct { route_experiment: None };

        with_scan_io_deadline(Some(Instant::now()), || {
            assert_eq!(
                resolve_via_encrypted_dns_with_cancel("example.com", endpoint.clone(), &transport, &|| false),
                Err("scan_deadline_exceeded".to_string())
            );
            assert_eq!(
                resolve_https_service_bindings_via_encrypted_dns_with_endpoint(
                    "example.com",
                    endpoint.clone(),
                    &transport
                ),
                Err("scan_deadline_exceeded".to_string())
            );
            let outcome = resolve_https_ech_configs_via_encrypted_dns_with_endpoint_and_abort(
                "example.com",
                None,
                endpoint,
                &transport,
                &|| None,
            );
            assert!(
                matches!(&outcome, EchResolutionOutcome::ResolutionFailed(error) if error == "scan_deadline_exceeded"),
                "{outcome:?}"
            );
        });
    }
}
