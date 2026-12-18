use std::sync::Arc;
use std::time::Duration;

use rustls::client::danger::ServerCertVerifier;
use rustls::pki_types::CertificateDer;
use tokio::runtime::Builder;

use crate::transport::DEFAULT_TIMEOUT;
use crate::types::*;

mod address_candidates;
mod connection;
mod dispatch;
mod dnscrypt_transport;
mod doh;
mod doq;
mod dot;
mod dot_connection;
mod proxy_stream;
mod state;
mod tcp;

use state::{ResolverInner, ResolverTlsVerifiers};

/// Stages after the bootstrap connects that the overall deadline gives a full
/// per-stage timeout each: the handshake and the query exchange.
const EXCHANGE_DEADLINE_EXTRA_STAGES: u32 = 2;

#[derive(Debug, Clone)]
pub struct EncryptedDnsResolver {
    inner: Arc<ResolverInner>,
}

impl EncryptedDnsResolver {
    pub fn new(endpoint: EncryptedDnsEndpoint, transport: EncryptedDnsTransport) -> Result<Self, EncryptedDnsError> {
        Self::with_timeout(endpoint, transport, DEFAULT_TIMEOUT)
    }

    pub fn with_connect_hooks(
        endpoint: EncryptedDnsEndpoint,
        transport: EncryptedDnsTransport,
        connect_hooks: EncryptedDnsConnectHooks,
    ) -> Result<Self, EncryptedDnsError> {
        Self::with_timeout_and_connect_hooks(endpoint, transport, DEFAULT_TIMEOUT, connect_hooks)
    }

    pub fn with_timeout(
        endpoint: EncryptedDnsEndpoint,
        transport: EncryptedDnsTransport,
        timeout: Duration,
    ) -> Result<Self, EncryptedDnsError> {
        Self::with_timeout_and_connect_hooks(endpoint, transport, timeout, EncryptedDnsConnectHooks::default())
    }

    pub fn with_timeout_and_connect_hooks(
        endpoint: EncryptedDnsEndpoint,
        transport: EncryptedDnsTransport,
        timeout: Duration,
        connect_hooks: EncryptedDnsConnectHooks,
    ) -> Result<Self, EncryptedDnsError> {
        Self::with_extra_tls_roots_and_connect_hooks(endpoint, transport, timeout, Vec::new(), connect_hooks)
    }

    pub fn with_tls_verifier(
        endpoint: EncryptedDnsEndpoint,
        transport: EncryptedDnsTransport,
        tls_verifier: Option<Arc<dyn ServerCertVerifier>>,
    ) -> Result<Self, EncryptedDnsError> {
        Self::with_tls_verifier_and_connect_hooks(
            endpoint,
            transport,
            tls_verifier,
            EncryptedDnsConnectHooks::default(),
        )
    }

    pub fn with_tls_verifier_and_connect_hooks(
        endpoint: EncryptedDnsEndpoint,
        transport: EncryptedDnsTransport,
        tls_verifier: Option<Arc<dyn ServerCertVerifier>>,
        connect_hooks: EncryptedDnsConnectHooks,
    ) -> Result<Self, EncryptedDnsError> {
        Self::with_health(
            endpoint,
            transport,
            DEFAULT_TIMEOUT,
            Vec::new(),
            None,
            ResolverTlsVerifiers { tls_verifier, dot_pin_verifier: None },
            connect_hooks,
        )
    }

    /// Uses the supplied pinned verifier as the peer identity policy, including for DoT.
    /// It replaces default CA/name validation; the TLS handshake still verifies
    /// possession of the leaf private key.
    pub fn with_pinned_tls_verifier(
        endpoint: EncryptedDnsEndpoint,
        transport: EncryptedDnsTransport,
        tls_verifier: Arc<dyn ServerCertVerifier>,
    ) -> Result<Self, EncryptedDnsError> {
        Self::with_pinned_tls_verifier_and_connect_hooks(
            endpoint,
            transport,
            tls_verifier,
            EncryptedDnsConnectHooks::default(),
        )
    }

    /// Applies the same pin-only policy as [`Self::with_pinned_tls_verifier`] with transport hooks.
    pub fn with_pinned_tls_verifier_and_connect_hooks(
        endpoint: EncryptedDnsEndpoint,
        transport: EncryptedDnsTransport,
        tls_verifier: Arc<dyn ServerCertVerifier>,
        connect_hooks: EncryptedDnsConnectHooks,
    ) -> Result<Self, EncryptedDnsError> {
        Self::with_health(
            endpoint,
            transport,
            DEFAULT_TIMEOUT,
            Vec::new(),
            None,
            ResolverTlsVerifiers { tls_verifier: Some(tls_verifier.clone()), dot_pin_verifier: Some(tls_verifier) },
            connect_hooks,
        )
    }

    #[doc(hidden)]
    pub fn with_extra_tls_roots(
        endpoint: EncryptedDnsEndpoint,
        transport: EncryptedDnsTransport,
        timeout: Duration,
        tls_roots: Vec<CertificateDer<'static>>,
    ) -> Result<Self, EncryptedDnsError> {
        Self::with_extra_tls_roots_and_connect_hooks(
            endpoint,
            transport,
            timeout,
            tls_roots,
            EncryptedDnsConnectHooks::default(),
        )
    }

    #[doc(hidden)]
    pub fn with_extra_tls_roots_and_connect_hooks(
        endpoint: EncryptedDnsEndpoint,
        transport: EncryptedDnsTransport,
        timeout: Duration,
        tls_roots: Vec<CertificateDer<'static>>,
        connect_hooks: EncryptedDnsConnectHooks,
    ) -> Result<Self, EncryptedDnsError> {
        Self::with_health(endpoint, transport, timeout, tls_roots, None, ResolverTlsVerifiers::default(), connect_hooks)
    }

    pub(crate) fn with_health(
        endpoint: EncryptedDnsEndpoint,
        transport: EncryptedDnsTransport,
        timeout: Duration,
        tls_roots: Vec<CertificateDer<'static>>,
        health: Option<crate::health::HealthRegistry>,
        tls_verifiers: ResolverTlsVerifiers,
        connect_hooks: EncryptedDnsConnectHooks,
    ) -> Result<Self, EncryptedDnsError> {
        Self::with_health_in_scope(
            endpoint,
            transport,
            timeout,
            tls_roots,
            health,
            ResolverNetworkScope::global(),
            tls_verifiers,
            connect_hooks,
        )
    }

    pub(crate) fn with_health_in_scope(
        endpoint: EncryptedDnsEndpoint,
        transport: EncryptedDnsTransport,
        timeout: Duration,
        tls_roots: Vec<CertificateDer<'static>>,
        health: Option<crate::health::HealthRegistry>,
        network_scope: ResolverNetworkScope,
        tls_verifiers: ResolverTlsVerifiers,
        connect_hooks: EncryptedDnsConnectHooks,
    ) -> Result<Self, EncryptedDnsError> {
        Ok(Self {
            inner: Arc::new(state::build_inner(
                endpoint,
                transport,
                timeout,
                tls_roots,
                health,
                network_scope,
                tls_verifiers,
                connect_hooks,
            )?),
        })
    }

    pub(crate) fn with_health_in_scope_default_tls(
        endpoint: EncryptedDnsEndpoint,
        transport: EncryptedDnsTransport,
        timeout: Duration,
        tls_roots: Vec<CertificateDer<'static>>,
        health: Option<crate::health::HealthRegistry>,
        network_scope: ResolverNetworkScope,
        connect_hooks: EncryptedDnsConnectHooks,
    ) -> Result<Self, EncryptedDnsError> {
        Self::with_health_in_scope(
            endpoint,
            transport,
            timeout,
            tls_roots,
            health,
            network_scope,
            ResolverTlsVerifiers::default(),
            connect_hooks,
        )
    }

    #[cfg(test)]
    pub(crate) fn ranked_bootstrap_ips_for_test(&self) -> Vec<std::net::IpAddr> {
        if let Some(health) = &self.inner.health {
            health.rank_bootstrap_ips_in_scope(
                &self.inner.network_scope,
                &self.inner.endpoint.bootstrap_ips,
                self.inner.endpoint.port,
                self.inner.endpoint.protocol == EncryptedDnsProtocol::Doq,
            )
        } else {
            self.inner.endpoint.bootstrap_ips.clone()
        }
    }

    pub fn endpoint(&self) -> &EncryptedDnsEndpoint {
        &self.inner.endpoint
    }

    /// Runs one query, bounded by one overall deadline: one configured timeout
    /// per bootstrap IP (two for DoT, which fails over after TCP and after TLS)
    /// plus [`EXCHANGE_DEADLINE_EXTRA_STAGES`]. Each stage (connect per bootstrap
    /// IP, TLS, exchange, a retry on a broken reused connection) also has its own
    /// timeout. The deadline lets every bootstrap IP be tried once but stops
    /// retries from stacking the stages further.
    ///
    /// # Cancel safety:
    /// cancel-safe: each caller releases its own interest. The last caller cancels the
    /// underlying exchange, including its transport-specific stream or pending DoT ID.
    pub async fn exchange_with_metadata(
        &self,
        query_bytes: &[u8],
    ) -> Result<EncryptedDnsExchangeSuccess, EncryptedDnsError> {
        let resolver = self.clone();
        self.inner
            .exchanges
            .exchange(None, query_bytes, move |query| async move { resolver.exchange_once(&query).await })
            .await
    }

    /// # Cancel safety:
    /// cancel-safe: dropping the future releases the protocol exchange and its deadline.
    async fn exchange_once(&self, query_bytes: &[u8]) -> Result<EncryptedDnsExchangeSuccess, EncryptedDnsError> {
        let started = std::time::Instant::now();
        let deadline = self.exchange_deadline();
        let response_bytes =
            tokio::time::timeout(deadline, self.exchange_protocol(query_bytes, None)).await.map_err(|_| {
                EncryptedDnsError::Request(format!("encrypted DNS exchange timed out after {deadline:?}"))
            })??;

        let elapsed = started.elapsed();
        let protocol_str = self.inner.endpoint.protocol.as_str();
        let label = self.endpoint_label();
        metrics::histogram!(
            "ripdpi_dns_resolution_duration_seconds",
            "resolver_id" => label.clone(),
            "protocol" => protocol_str.to_string(),
        )
        .record(elapsed.as_secs_f64());

        Ok(EncryptedDnsExchangeSuccess {
            response_bytes,
            endpoint_label: label,
            latency_ms: elapsed.as_millis().try_into().unwrap_or(u64::MAX),
        })
    }

    /// # Cancel safety:
    /// cancel-safe: a cancelled caller releases its interest in the shared exchange.
    pub async fn exchange(&self, query_bytes: &[u8]) -> Result<Vec<u8>, EncryptedDnsError> {
        self.exchange_with_metadata(query_bytes).await.map(|success| success.response_bytes)
    }

    /// Run a DoQ query within the caller's absolute deadline. Shares the connection
    /// budget across bootstrap IPs and reserves time for the query.
    ///
    /// # Cancel safety:
    /// cancel-safe: dropping the last caller releases the stream. Other callers retain their own deadline.
    pub async fn exchange_doq_until(
        &self,
        query_bytes: &[u8],
        deadline: std::time::Instant,
    ) -> Result<Vec<u8>, EncryptedDnsError> {
        if self.inner.endpoint.protocol != EncryptedDnsProtocol::Doq {
            return Err(EncryptedDnsError::InvalidEndpoint("expected a DoQ endpoint".to_string()));
        }
        let deadline = deadline.into();
        let resolver = self.clone();
        let exchange = self.inner.exchanges.exchange(Some(deadline), query_bytes, move |query| async move {
            let started = std::time::Instant::now();
            let response_bytes = resolver.exchange_protocol(&query, Some(deadline)).await?;
            Ok(EncryptedDnsExchangeSuccess {
                response_bytes,
                endpoint_label: resolver.endpoint_label(),
                latency_ms: started.elapsed().as_millis().try_into().unwrap_or(u64::MAX),
            })
        });
        tokio::time::timeout_at(deadline, exchange)
            .await
            .map_err(|_| crate::DoqErrorKind::QueryTimeout.error("DoQ exchange timeout"))?
            .map(|response| response.response_bytes)
    }

    pub fn exchange_blocking_with_metadata(
        &self,
        query_bytes: &[u8],
    ) -> Result<EncryptedDnsExchangeSuccess, EncryptedDnsError> {
        self.blocking_runtime()?.get().block_on(self.exchange_with_metadata(query_bytes))
    }

    /// Run a blocking exchange until the caller cancels it.
    /// The callback must return quickly and stay true after cancellation.
    pub fn exchange_blocking_with_cancel(
        &self,
        query_bytes: &[u8],
        should_cancel: &dyn Fn() -> bool,
    ) -> Result<Vec<u8>, EncryptedDnsError> {
        self.blocking_runtime()?.get().block_on(self.exchange_until_cancel(query_bytes, should_cancel))
    }

    /// # Cancel safety:
    /// cancel-safe: cancellation detaches the caller. The last caller drops the pending exchange.
    async fn exchange_until_cancel(
        &self,
        query_bytes: &[u8],
        should_cancel: &dyn Fn() -> bool,
    ) -> Result<Vec<u8>, EncryptedDnsError> {
        let mut exchange = std::pin::pin!(self.exchange_with_metadata(query_bytes));
        loop {
            if should_cancel() {
                return Err(EncryptedDnsError::Request("encrypted DNS exchange cancelled".to_string()));
            }
            // Timeout drops only this borrow; the same exchange keeps its progress between checks.
            if let Ok(result) = tokio::time::timeout(Duration::from_millis(100), exchange.as_mut()).await {
                return result.map(|success| success.response_bytes);
            }
        }
    }

    pub(crate) fn blocking_runtime(&self) -> Result<&state::BlockingRuntime, EncryptedDnsError> {
        if tokio::runtime::Handle::try_current().is_ok() {
            return Err(EncryptedDnsError::TaskJoin(
                "blocking encrypted DNS exchange cannot run inside a Tokio runtime".to_string(),
            ));
        }

        Ok(match self.inner.blocking_runtime.get() {
            Some(runtime) => runtime,
            None => {
                let runtime = Builder::new_current_thread().enable_all().build().map_err(|err| {
                    EncryptedDnsError::TaskJoin(format!("build blocking DNS exchange runtime: {err}"))
                })?;
                // A concurrent first call may win the race; its runtime is used and this one is dropped.
                self.inner.blocking_runtime.get_or_init(|| state::BlockingRuntime::new(runtime))
            }
        })
    }

    pub fn exchange_blocking(&self, query_bytes: &[u8]) -> Result<Vec<u8>, EncryptedDnsError> {
        self.exchange_blocking_with_metadata(query_bytes).map(|success| success.response_bytes)
    }

    pub fn endpoint_label(&self) -> String {
        self.inner
            .endpoint
            .doh_url
            .clone()
            .filter(|value| !value.trim().is_empty())
            .unwrap_or_else(|| format!("{}:{}", self.inner.endpoint.host, self.inner.endpoint.port))
    }

    fn exchange_deadline(&self) -> Duration {
        let ips = u32::try_from(self.inner.endpoint.bootstrap_ips.len().max(1)).unwrap_or(u32::MAX);
        // DoT fails over per IP after TCP and after TLS, so each IP may use both stages.
        let stages_per_ip = if self.inner.endpoint.protocol == EncryptedDnsProtocol::Dot { 2 } else { 1 };
        self.inner
            .timeout
            .saturating_mul(ips.saturating_mul(stages_per_ip).saturating_add(EXCHANGE_DEADLINE_EXTRA_STAGES))
    }
}

#[cfg(test)]
mod tests {
    use std::net::{IpAddr, Ipv4Addr, SocketAddr};
    use std::sync::Mutex;

    use super::*;

    #[tokio::test(start_paused = true)]
    async fn overall_deadline_lets_every_bootstrap_ip_be_tried() {
        let timeout = Duration::from_millis(100);
        let bootstrap_ips: Vec<IpAddr> = (1..=3).map(|last| IpAddr::V4(Ipv4Addr::new(198, 18, 0, last))).collect();
        let last_ip = bootstrap_ips[2];
        let endpoint = EncryptedDnsEndpoint {
            protocol: EncryptedDnsProtocol::Dot,
            resolver_id: Some("blackholed".to_string()),
            host: "dot.example".to_string(),
            port: 853,
            tls_server_name: Some("dot.example".to_string()),
            bootstrap_ips: bootstrap_ips.clone(),
            doh_url: None,
            dnscrypt_provider_name: None,
            dnscrypt_public_key: None,
            odoh: None,
        };
        // The first two bootstrap IPs are blackholed; the third answers late.
        let dialed = Arc::new(Mutex::new(Vec::new()));
        let record = dialed.clone();
        let hooks = EncryptedDnsConnectHooks::new().with_direct_tcp_connector(move |target: SocketAddr, timeout| {
            record.lock().expect("dialed lock").push(target.ip());
            async move {
                if target.ip() != last_ip {
                    std::future::pending::<()>().await;
                }
                tokio::time::sleep(timeout / 2).await;
                Err::<std::net::TcpStream, _>(std::io::Error::new(
                    std::io::ErrorKind::ConnectionRefused,
                    "third refused",
                ))
            }
        });
        let resolver = EncryptedDnsResolver::with_timeout_and_connect_hooks(
            endpoint,
            EncryptedDnsTransport::Direct,
            timeout,
            hooks,
        )
        .expect("resolver builds");

        let started = tokio::time::Instant::now();
        let error = resolver.exchange(&[0u8; 12]).await.expect_err("refused resolver must fail");

        assert_eq!(*dialed.lock().expect("dialed lock"), bootstrap_ips, "error: {error}");
        assert!(error.to_string().contains("third refused"), "error: {error}");
        assert_eq!(started.elapsed(), timeout * 2 + timeout / 2, "error: {error}");
    }
}
