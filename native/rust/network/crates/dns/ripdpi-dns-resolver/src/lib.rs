#![forbid(unsafe_code)]

mod dnscrypt;
mod doh_pipeline;
mod endpoints;
mod health;
mod https_service_binding;
mod odoh;
mod pool;
mod resolver;
mod shared_exchange;
mod transport;
mod types;

#[cfg(test)]
mod tests;

// Public API re-exports
pub use doh_pipeline::{
    DohBatchLookup, DohBatchRecordResponse, DohBatchRecordType, DohIpAnswerCandidate, DohIpFamily, DohResolverPipeline,
    DohResolverPipelineBuilder, DohResolverRole, doh_ip_answer_candidates,
};
pub use endpoints::{
    EncryptedDnsEndpointSpec, bootstrap_ips_for_resolver, build_fallback_encrypted_dns_endpoints,
    encrypted_dns_endpoint_for_resolver_id, encrypted_dns_endpoint_from_spec, encrypted_dns_protocol,
    parse_bootstrap_ips, parse_url_host,
};
pub use health::{HealthRegistry, HealthScoreSnapshot};
pub use https_service_binding::{
    EchCipherSuite, EchConfig, EchConfigEntry, EchExtension, HttpsRr, HttpsRrRecordType, HttpsServiceSelection,
    HttpsSvcbParseError, parse_ech_config_list, parse_https_service_bindings, select_https_service_bindings,
};
pub use odoh::{
    ODOH_MESSAGE_MEDIA_TYPE, OdohConfigLookupSecurity, OdohConfigSource, OdohConfigSourceKind, OdohEncryptedQuery,
    OdohError, OdohPlainResponse, OdohQueryContext, OdohResolvedConfig, OdohTargetConfig,
};
pub use pool::{ResolverPool, ResolverPoolBuilder};
pub use resolver::EncryptedDnsResolver;
pub use shared_exchange::DnsExchangeGroup;
pub use transport::{
    IpAnswerFamily, IpAnswerRecord, ensure_response_matches_query, extract_ip_answer_records, extract_ip_answers,
    extract_ip_answers_for_query, validate_dns_response_for_query,
};
pub use types::{
    BoxedDnsTcpStream, DirectTcpConnection, DoqErrorKind, EncryptedDnsConnectHooks, EncryptedDnsEndpoint,
    EncryptedDnsError, EncryptedDnsErrorKind, EncryptedDnsExchangeSuccess, EncryptedDnsProtocol,
    EncryptedDnsSocks5Credentials, EncryptedDnsTransport, EncryptedDnsUnixPath, OdohEndpointConfig,
    ResolverNetworkScope, ResolverOracleObservation, TlsPinVerifier, sha256_array,
};

// Internal re-exports for test access
#[allow(unused_imports)]
pub(crate) use dnscrypt::{
    DNSCRYPT_CERT_MAGIC, DNSCRYPT_CERT_SIZE, DNSCRYPT_ES_VERSION_XCHACHA, DNSCRYPT_ES_VERSION_XSALSA,
    DNSCRYPT_NONCE_SIZE, DNSCRYPT_PADDING_BLOCK_SIZE, DNSCRYPT_QUERY_NONCE_HALF, DNSCRYPT_RESPONSE_MAGIC,
    DnsCryptCipher, dnscrypt_pad, dnscrypt_unpad, parse_dnscrypt_certificate,
};
#[cfg(test)]
#[allow(unused_imports)]
pub(crate) use transport::{DEFAULT_TIMEOUT, DNS_MESSAGE_MEDIA_TYPE, build_dns_query, unix_time_secs};
#[allow(unused_imports)]
pub(crate) use types::DnsCryptCachedCertificate;
