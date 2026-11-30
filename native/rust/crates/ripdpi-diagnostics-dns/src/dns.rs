mod nat64;
pub use nat64::{Nat64Discovery, Nat64Prefix, discover_nat64_prefixes, discover_network_nat64};
mod encrypted;
mod encrypted_observation;
#[cfg(test)]
mod measurement_tests;
mod semantics;
mod udp;
pub use encrypted_observation::resolve_via_encrypted_dns_with_observations;
pub use semantics::parse_dns_response_semantics;

pub(crate) use encrypted::encrypted_dns_transport;
pub use encrypted::{
    encrypted_dns_endpoint_for_target, resolve_https_ech_configs_via_encrypted_dns_with_endpoint_and_abort,
    resolve_https_service_bindings_via_encrypted_dns_with_endpoint, resolve_via_encrypted_dns_with_cancel,
};

pub use ripdpi_ech_dns::{
    EchResolutionOutcome, bootstrap_ips_for_resolver, build_dns_query_with_type,
    build_fallback_encrypted_dns_endpoints, ech_public_name, encrypted_dns_endpoint_for_resolver_id,
    encrypted_dns_protocol, extract_ech_config_list_from_https_response, parse_bootstrap_ips, parse_dns_response,
    parse_dns_response_for_query, parse_url_host, skip_dns_name,
};

pub use udp::{
    UdpDnsResolution, classify_udp_dns_error, is_retryable_udp_dns_error, resolve_via_udp_with_observations,
    resolve_via_udp_with_raw,
};
