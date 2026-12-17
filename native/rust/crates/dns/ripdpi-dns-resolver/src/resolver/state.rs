use std::net::IpAddr;
use std::sync::{Arc, Mutex, OnceLock};
use std::time::{Duration, Instant};

use ripdpi_tls_profiles::EchSetup;
use rustls::ClientConfig;
use rustls::client::danger::ServerCertVerifier;
use rustls::pki_types::CertificateDer;
use tokio::runtime::Runtime;
use tokio::sync::Mutex as AsyncMutex;

use super::connection::ConnectionPool;
use super::dot_connection::DotConnection;
use crate::health::HealthRegistry;
use crate::transport::{
    build_client_config, build_doh_client, build_doh_fallback_client, build_manual_doh_tls_config,
    build_unix_doh_tls_config, normalize_endpoint,
};
use crate::types::{
    DnsCryptCachedCertificate, EncryptedDnsConnectHooks, EncryptedDnsEndpoint, EncryptedDnsError, EncryptedDnsProtocol,
    EncryptedDnsTransport, ResolverNetworkScope,
};

#[derive(Clone, Debug)]
pub(in crate::resolver) struct DohH2Connection {
    id: u64,
    authority: String,
    runtime: tokio::runtime::Id,
    sender: DohH2Sender,
}

type DohH2Sender = hyper::client::conn::http2::SendRequest<http_body_util::Full<bytes::Bytes>>;

impl DohH2Connection {
    pub(in crate::resolver) fn new(id: u64, authority: String, sender: DohH2Sender) -> Self {
        Self { id, authority, runtime: tokio::runtime::Handle::current().id(), sender }
    }

    pub(in crate::resolver) fn id(&self) -> u64 {
        self.id
    }

    pub(in crate::resolver) fn is_closed(&self) -> bool {
        self.sender.is_closed()
    }

    pub(in crate::resolver) fn serves(&self, authority: &str) -> bool {
        self.authority == authority && self.runtime == tokio::runtime::Handle::current().id()
    }

    pub(in crate::resolver) fn clone_sender(&self) -> DohH2Sender {
        self.sender.clone()
    }
}

#[derive(Debug)]
pub(in crate::resolver) struct DoqState {
    pub(in crate::resolver) runtime: tokio::runtime::Id,
    pub(in crate::resolver) endpoint: quinn::Endpoint,
    pub(in crate::resolver) connection: Option<quinn::Connection>,
    pub(in crate::resolver) connect_failed_at: Option<tokio::time::Instant>,
}

/// A DNSCrypt certificate and its fetch time as (monotonic, Unix seconds).
pub(crate) type DnsCryptCacheEntry = (DnsCryptCachedCertificate, Option<(Instant, u32)>);

#[derive(Debug)]
pub(crate) struct ResolverInner {
    pub(super) exchanges: crate::DnsExchangeGroup<Option<tokio::time::Instant>>,
    pub(crate) endpoint: EncryptedDnsEndpoint,
    pub(crate) transport: EncryptedDnsTransport,
    pub(crate) timeout: Duration,
    /// `None` selects the manual HTTP/1.1 path (hooked or protect-required connects).
    pub(crate) doh_client: Option<reqwest::Client>,
    /// The reqwest client without GREASE ECH (TLS 1.2 allowed), for a server that refuses TLS 1.3 only.
    pub(crate) doh_fallback_client: Option<reqwest::Client>,
    pub(crate) connect_hooks: EncryptedDnsConnectHooks,
    pub(crate) dot_tls_config: Arc<ClientConfig>,
    /// TLS of the manual (hooked) DoH and ODoH path; the DoT config for other protocols.
    pub(crate) manual_doh_tls_config: Arc<ClientConfig>,
    /// The manual DoH TLS without GREASE ECH (so TLS 1.2 is allowed), for a
    /// server that refuses the TLS 1.3-only handshake.
    pub(crate) manual_doh_fallback_tls_config: Arc<ClientConfig>,
    pub(crate) dot_extra_roots: Vec<CertificateDer<'static>>,
    pub(crate) dot_pin_verifier: Option<Arc<dyn ServerCertVerifier>>,
    pub(crate) dot_unpinned_custom_verifier_requested: bool,
    /// The selected DNSCrypt certificate and when it was fetched (monotonic and
    /// Unix time); `None` means a refresh is due although the certificate may
    /// still be used. Lock order: `dnscrypt_refresh` before `dnscrypt_state`.
    pub(crate) dnscrypt_state: Mutex<Option<DnsCryptCacheEntry>>,
    /// Held while one query refreshes the DNSCrypt certificate for all of them;
    /// it stores when the last fetched refresh failed and why.
    pub(crate) dnscrypt_refresh: AsyncMutex<Option<(Instant, String)>>,
    pub(crate) connection_pool: ConnectionPool,
    pub(super) doh_h2: Mutex<Option<DohH2Connection>>,
    pub(super) doh_h2_connect: AsyncMutex<()>,
    /// The DoT connection shared by concurrent queries.
    pub(super) dot_connection: AsyncMutex<Option<Arc<DotConnection>>>,
    pub(crate) health: Option<HealthRegistry>,
    pub(crate) network_scope: ResolverNetworkScope,
    /// Built on first use inside the runtime that drives it, and rebuilt when a query runs on another one.
    pub(super) doq: AsyncMutex<Option<DoqState>>,
    /// Runtime reused by every blocking exchange, so state such as the DoQ endpoint outlives one call.
    pub(crate) blocking_runtime: OnceLock<BlockingRuntime>,
}

/// Owns the blocking-exchange runtime and shuts it down without blocking, so the resolver can drop anywhere.
#[derive(Debug)]
pub(crate) struct BlockingRuntime(Option<Runtime>);

impl BlockingRuntime {
    pub(crate) fn new(runtime: Runtime) -> Self {
        Self(Some(runtime))
    }

    pub(crate) fn get(&self) -> &Runtime {
        // Infallible: only `Drop` takes the runtime out, and nothing can borrow `self` after that.
        self.0.as_ref().expect("blocking runtime is present until drop")
    }
}

impl Drop for BlockingRuntime {
    fn drop(&mut self) {
        if let Some(runtime) = self.0.take() {
            runtime.shutdown_background();
        }
    }
}

#[derive(Clone, Default)]
pub(crate) struct ResolverTlsVerifiers {
    pub(crate) tls_verifier: Option<Arc<dyn ServerCertVerifier>>,
    pub(crate) dot_pin_verifier: Option<Arc<dyn ServerCertVerifier>>,
}

pub(crate) fn build_inner(
    endpoint: EncryptedDnsEndpoint,
    transport: EncryptedDnsTransport,
    timeout: Duration,
    tls_roots: Vec<CertificateDer<'static>>,
    health: Option<HealthRegistry>,
    network_scope: ResolverNetworkScope,
    tls_verifiers: ResolverTlsVerifiers,
    connect_hooks: EncryptedDnsConnectHooks,
) -> Result<ResolverInner, EncryptedDnsError> {
    let normalized = normalize_endpoint(endpoint, &transport)?;
    let dot_tls_config = build_client_config(tls_verifiers.tls_verifier.as_ref(), &tls_roots)?;
    let (doh_client, doh_fallback_client) = build_doh_client_for_endpoint(
        &normalized,
        &transport,
        timeout,
        &tls_roots,
        health.as_ref(),
        &network_scope,
        tls_verifiers.tls_verifier.as_ref(),
        &connect_hooks,
    )?;
    let (manual_doh_tls_config, manual_doh_fallback_tls_config) = if doh_client.is_none()
        && matches!(normalized.protocol, EncryptedDnsProtocol::Doh | EncryptedDnsProtocol::Odoh)
    {
        let verifier = tls_verifiers.tls_verifier.as_ref();
        let build = if matches!(transport, EncryptedDnsTransport::Socks5Unix { .. }) {
            build_unix_doh_tls_config
        } else {
            build_manual_doh_tls_config
        };
        (build(&tls_roots, verifier, &EchSetup::Grease)?, build(&tls_roots, verifier, &EchSetup::OptedOut)?)
    } else {
        (dot_tls_config.clone(), dot_tls_config.clone())
    };
    let dot_extra_roots = tls_roots;
    let dot_unpinned_custom_verifier_requested =
        tls_verifiers.tls_verifier.is_some() && tls_verifiers.dot_pin_verifier.is_none();

    Ok(ResolverInner {
        exchanges: crate::DnsExchangeGroup::default(),
        endpoint: normalized,
        transport,
        timeout,
        doh_client,
        doh_fallback_client,
        connect_hooks,
        dot_tls_config,
        manual_doh_tls_config,
        manual_doh_fallback_tls_config,
        dot_extra_roots,
        dot_pin_verifier: tls_verifiers.dot_pin_verifier,
        dot_unpinned_custom_verifier_requested,
        dnscrypt_state: Mutex::new(None),
        dnscrypt_refresh: AsyncMutex::new(None),
        connection_pool: ConnectionPool::default(),
        doh_h2: Mutex::new(None),
        doh_h2_connect: AsyncMutex::new(()),
        dot_connection: AsyncMutex::new(None),
        health,
        network_scope,
        doq: AsyncMutex::new(None),
        blocking_runtime: OnceLock::new(),
    })
}

/// The reqwest DoH client and its TLS 1.2 fallback, or `(None, None)` for the manual HTTP/1.1 path.
/// The manual path is the one whose connects go through the hooks: direct transport, or a
/// SOCKS5 proxy that is not a loopback IP literal (a hostname takes the hooked path too).
fn build_doh_client_for_endpoint(
    endpoint: &EncryptedDnsEndpoint,
    transport: &EncryptedDnsTransport,
    timeout: Duration,
    tls_roots: &[CertificateDer<'static>],
    health: Option<&HealthRegistry>,
    network_scope: &ResolverNetworkScope,
    tls_verifier: Option<&Arc<dyn ServerCertVerifier>>,
    connect_hooks: &EncryptedDnsConnectHooks,
) -> Result<(Option<reqwest::Client>, Option<reqwest::Client>), EncryptedDnsError> {
    if !matches!(endpoint.protocol, EncryptedDnsProtocol::Doh | EncryptedDnsProtocol::Odoh) {
        return Ok((None, None));
    }
    let hooked = !matches!(connect_hooks.direct_tcp(), Ok(None));
    let needs_hook = match transport {
        EncryptedDnsTransport::Direct => true,
        EncryptedDnsTransport::Socks5 { host, .. } => {
            host.trim_matches(['[', ']']).parse::<IpAddr>().map_or(true, |ip| !ip.is_loopback())
        }
        EncryptedDnsTransport::Socks5Unix { .. } => return Ok((None, None)),
    };
    if hooked && needs_hook {
        return Ok((None, None));
    }

    let client = build_doh_client(
        endpoint,
        transport,
        timeout,
        tls_roots,
        health,
        network_scope,
        tls_verifier,
        &EchSetup::Grease,
    )?;
    let fallback =
        build_doh_fallback_client(endpoint, transport, timeout, tls_roots, health, network_scope, tls_verifier)?;
    Ok((Some(client), fallback))
}
