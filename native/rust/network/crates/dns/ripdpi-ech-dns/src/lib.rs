//! Lower-level encrypted-DNS ECH resolution primitives.
//!
//! Relay transports (e.g. `ripdpi-masque`) depend on this ECH lookup without
//! the diagnostics-DNS scan stack: no diagnostics crate is a dependency. See
//! NATIVE_RUST.md crate layering.
//!
//! A caller passes each lookup the resolver transport and an [`ExchangeTimeoutFn`].
//! That function gets the default timeout of one exchange and returns the
//! timeout to use, or the reason that no exchange may start. A caller with no
//! deadline passes `&Ok`. `ripdpi-diagnostics-dns` adapts both for scans.
#![forbid(unsafe_code)]

mod encrypted;
mod wire;

pub use ripdpi_dns_resolver::EncryptedDnsConnectHooks;

pub use encrypted::{
    EchResolutionOutcome, EncryptedDnsEchResolver, EncryptedDnsLookup, ExchangeTimeoutFn, ech_public_name,
    extract_ech_config_list_from_https_response, resolve_outbound_ech_config_via_encrypted_dns,
    resolve_outbound_ech_config_via_encrypted_dns_async, supported_ech_config,
};
pub use wire::{
    DNS_RECORD_TYPE_A, build_diagnostic_dns_query, build_dns_query_with_type, parse_dns_response,
    parse_dns_response_for_query, skip_dns_name,
};
