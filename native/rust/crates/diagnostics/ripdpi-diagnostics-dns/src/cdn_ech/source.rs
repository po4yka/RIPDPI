use crate::cdn_ech::catalog::CLOUDFLARE_ECH_CONFIG_LIST;

#[derive(Debug)]
pub enum EchSourceError {
    NotImplemented(&'static str),
    InvalidConfig(String),
}

impl std::fmt::Display for EchSourceError {
    fn fmt(&self, formatter: &mut std::fmt::Formatter<'_>) -> std::fmt::Result {
        match self {
            Self::NotImplemented(message) => write!(formatter, "not implemented: {message}"),
            Self::InvalidConfig(message) => write!(formatter, "invalid ECH config: {message}"),
        }
    }
}

pub trait EchConfigSource: Send + Sync {
    fn fetch(&self) -> Result<Vec<u8>, EchSourceError>;
}

pub struct BundledEchConfigSource;

impl EchConfigSource for BundledEchConfigSource {
    fn fetch(&self) -> Result<Vec<u8>, EchSourceError> {
        Ok(CLOUDFLARE_ECH_CONFIG_LIST.to_vec())
    }
}

const REMOTE_ECH_DEFAULT_DOMAIN: &str = "cloudflare-dns.com";

const REMOTE_ECH_DEFAULT_RESOLVER: &str = "cloudflare";

pub struct RemoteEchConfigSource {
    pub(crate) domain: String,
    pub(crate) resolver_id: String,
}

impl Default for RemoteEchConfigSource {
    fn default() -> Self {
        Self::new()
    }
}

impl RemoteEchConfigSource {
    pub fn new() -> Self {
        Self { domain: REMOTE_ECH_DEFAULT_DOMAIN.to_string(), resolver_id: REMOTE_ECH_DEFAULT_RESOLVER.to_string() }
    }

    pub fn with_domain(mut self, domain: impl Into<String>) -> Self {
        self.domain = domain.into();
        self
    }

    pub fn with_resolver(mut self, resolver_id: impl Into<String>) -> Self {
        self.resolver_id = resolver_id.into();
        self
    }
}

impl EchConfigSource for RemoteEchConfigSource {
    fn fetch(&self) -> Result<Vec<u8>, EchSourceError> {
        use crate::dns::EchResolutionOutcome;
        use crate::dns::encrypted_dns_endpoint_for_resolver_id;
        use ripdpi_diagnostics_contracts::util::bounded_scan_io_timeout;
        use ripdpi_dns_resolver::{EncryptedDnsConnectHooks, EncryptedDnsTransport};
        use ripdpi_ech_dns::resolve_https_ech_configs_via_encrypted_dns_with_hooks;

        let endpoint = encrypted_dns_endpoint_for_resolver_id(&self.resolver_id);
        let hooks = EncryptedDnsConnectHooks::new()
            .require_direct_tcp_connector()
            .with_direct_tcp_socket(ripdpi_diagnostics_transport::transport::protected_tcp_socket);
        let outcome = resolve_https_ech_configs_via_encrypted_dns_with_hooks(
            &self.domain,
            endpoint,
            &EncryptedDnsTransport::Direct,
            &bounded_scan_io_timeout,
            hooks,
        );
        let bytes = match outcome {
            EchResolutionOutcome::Available(bytes) => bytes,
            EchResolutionOutcome::NotPublished => {
                return Err(EchSourceError::InvalidConfig(format!(
                    "no ECHConfigList published for {} via {} DoH",
                    self.domain, self.resolver_id
                )));
            }
            EchResolutionOutcome::ResolutionFailed(error) | EchResolutionOutcome::InvalidConfig(error) => {
                return Err(EchSourceError::InvalidConfig(format!(
                    "DoH HTTPS-RR query for {} via {} failed: {error}",
                    self.domain, self.resolver_id
                )));
            }
        };
        validate_ech_config_list_bytes(&bytes)?;
        Ok(bytes)
    }
}

pub fn validate_ech_config_list_bytes(bytes: &[u8]) -> Result<usize, EchSourceError> {
    if bytes.len() < 4 {
        return Err(EchSourceError::InvalidConfig(format!("ECHConfigList too short: {} bytes", bytes.len())));
    }
    let declared = u16::from_be_bytes([bytes[0], bytes[1]]) as usize;
    if declared + 2 != bytes.len() {
        return Err(EchSourceError::InvalidConfig(format!(
            "ECHConfigList length prefix {declared} does not match buffer length {}",
            bytes.len()
        )));
    }
    let config = ripdpi_dns_resolver::parse_ech_config_list(bytes)
        .map_err(|error| EchSourceError::InvalidConfig(error.to_string()))?;
    if config.supported_config_list().is_none() {
        return Err(EchSourceError::InvalidConfig("ECHConfigList has no supported entry".to_string()));
    }
    Ok(bytes.len())
}
