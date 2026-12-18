use std::io;
use std::net::{IpAddr, SocketAddr};
use std::sync::Arc;

use ripdpi_relay_mux::{RelayCapabilities, RelaySession, RelaySessionFactory};
use tokio::io::{AsyncRead, AsyncWrite};

use crate::session_registry::{OwnedSession, Registered, SessionRegistry};

use crate::util::to_io_error;

pub use ripdpi_anytls::pin::parse_certificate_pin_sha256;
pub use ripdpi_anytls::session::AnyTlsClientConfig;

#[derive(Clone)]
pub struct AnyTlsSessionFactory {
    client_config: AnyTlsClientConfig,
    sessions: Arc<SessionRegistry<AnyTlsCarrier>>,
    /// Outlives each carrier, so a scheme the server pushed is not lost on eviction.
    padding: ripdpi_anytls::session::SharedPaddingScheme,
}

impl AnyTlsSessionFactory {
    pub fn new(client_config: AnyTlsClientConfig) -> Self {
        Self {
            client_config,
            sessions: Arc::default(),
            padding: ripdpi_anytls::session::SharedPaddingScheme::default(),
        }
    }
}

/// A registry-owned carrier; callers hold it as [`AnyTlsSession`].
pub struct AnyTlsCarrier {
    client: ripdpi_anytls::session::AnyTlsClient,
}

pub struct AnyTlsUdpSession {
    udp: ripdpi_anytls::session::AnyTlsUdpOverTcp,
}

/// Dropping the last handle aborts the carrier.
pub type AnyTlsSession = Registered<AnyTlsCarrier>;

impl OwnedSession for AnyTlsCarrier {
    fn abort(&self) {
        self.client.cancel();
    }
    async fn close(&self) -> io::Result<()> {
        self.client.close().await.map_err(to_io_error)
    }
}

impl RelaySession for AnyTlsSession {
    type Stream = ripdpi_anytls::session::AnyTlsIo;
    type Datagram = AnyTlsUdpSession;
    type Error = io::Error;

    async fn open_stream(&self, target: &str) -> Result<Self::Stream, Self::Error> {
        let (addr, port) = target_to_anytls(target)?;
        let stream = self.client.open_tcp(addr, port).await.map_err(open_error)?;
        stream.into_io().map_err(to_io_error)
    }

    async fn open_datagram(&self) -> Result<Self::Datagram, Self::Error> {
        let udp = self.client.open_udp_over_tcp().await.map_err(open_error)?;
        Ok(AnyTlsUdpSession { udp })
    }

    /// Every open uses its own carrier session, so a failed open never spoils
    /// the client's pool. A refusal of one destination (`ConnectionRefused`)
    /// must therefore keep this relay session, whose other streams and idle
    /// sessions stay usable; evicting it would drop that pool for nothing.
    fn is_carrier_failure(&self, error: &Self::Error) -> bool {
        error.kind() != io::ErrorKind::ConnectionRefused
    }
}

/// Maps an open error; a server's refusal of the destination keeps its own kind.
fn open_error(error: ripdpi_anytls::session::AnyTlsError) -> io::Error {
    match error {
        ripdpi_anytls::session::AnyTlsError::StreamOpenRejected(_) => {
            io::Error::new(io::ErrorKind::ConnectionRefused, error.to_string())
        }
        other => to_io_error(other),
    }
}

impl RelaySessionFactory for AnyTlsSessionFactory {
    async fn shutdown(&self) -> Result<(), Self::Error> {
        self.sessions.shutdown().await
    }

    type Session = AnyTlsSession;
    type Error = io::Error;

    fn capabilities(&self) -> RelayCapabilities {
        RelayCapabilities { tcp: true, udp: true, reusable: true }
    }

    async fn create_session(&self) -> Result<Arc<Self::Session>, Self::Error> {
        self.sessions
            .create(async {
                let client = ripdpi_anytls::session::AnyTlsClient::with_padding_scheme(
                    self.client_config.clone(),
                    self.padding.clone(),
                )
                .map_err(to_io_error)?;
                Ok(AnyTlsCarrier { client })
            })
            .await
    }
}

impl AnyTlsUdpSession {
    pub async fn send_to(&mut self, target: &str, payload: &[u8]) -> io::Result<()> {
        let (addr, port) = target_to_anytls(target)?;
        self.udp.send_datagram(addr, port, payload).await.map_err(to_io_error)
    }

    pub async fn recv_from(&mut self) -> io::Result<(String, Vec<u8>)> {
        let datagram = self.udp.recv_datagram().await.map_err(to_io_error)?;
        Ok((anytls_authority(datagram.target, datagram.port), datagram.payload))
    }
}

/// One AnyTLS hop of a relay chain. Clones share the hop's session pool and
/// padding scheme, so the entry hop reuses carrier sessions across
/// connections and keeps a scheme the server pushed.
#[derive(Clone)]
pub struct AnyTlsChainHop {
    config: AnyTlsClientConfig,
    client: ripdpi_anytls::session::AnyTlsClient,
}

impl AnyTlsChainHop {
    pub fn new(config: AnyTlsClientConfig) -> io::Result<Self> {
        let padding = ripdpi_anytls::session::SharedPaddingScheme::default();
        let client =
            ripdpi_anytls::session::AnyTlsClient::with_padding_scheme(config.clone(), padding).map_err(to_io_error)?;
        Ok(Self { config, client })
    }

    pub fn config(&self) -> &AnyTlsClientConfig {
        &self.config
    }

    /// Stop admission and signal every carrier and stream owned by this hop.
    pub fn cancel(&self) {
        self.client.cancel();
    }

    /// # Cancel safety:
    /// cancel-safe: the client retains unfinished joins for a repeated shutdown.
    pub async fn shutdown(&self) -> io::Result<()> {
        self.client.close().await.map_err(to_io_error)
    }
}

/// Opens a stream on the entry hop's pooled client.
///
/// # Cancel safety
/// cancel-safe: the client's owned worker returns an unused session to the pool.
pub(crate) async fn connect_anytls_tcp(
    hop: &AnyTlsChainHop,
    target: &str,
) -> io::Result<impl AsyncRead + AsyncWrite + Unpin + Send + use<>> {
    let (addr, port) = target_to_anytls(target)?;
    let stream = hop.client.open_tcp(addr, port).await.map_err(to_io_error)?;
    stream.into_io().map_err(to_io_error)
}

/// Layers the hop over the previous hop's stream. The transport is consumed, so
/// no session is pooled; the hop's padding scheme is shared across calls.
///
/// # Cancel safety
/// cancel-safe: cancellation signals the owned handshake; hop shutdown retains its join.
pub(crate) async fn connect_anytls_tcp_over<S>(
    hop: &AnyTlsChainHop,
    transport: S,
    target: &str,
) -> io::Result<impl AsyncRead + AsyncWrite + Unpin + Send + use<S>>
where
    S: AsyncRead + AsyncWrite + Unpin + Send + 'static,
{
    let (addr, port) = target_to_anytls(target)?;
    let stream = hop.client.open_tcp_on_transport(transport, addr, port).await.map_err(to_io_error)?;
    stream.into_io().map_err(to_io_error)
}

pub(crate) fn anytls_proxy_target(config: &AnyTlsClientConfig) -> String {
    format!("{}:{}", config.server_host, config.server_port)
}

fn target_to_anytls(target: &str) -> io::Result<(ripdpi_anytls::session::TargetAddr, u16)> {
    if let Ok(addr) = target.parse::<SocketAddr>() {
        let target = match addr.ip() {
            IpAddr::V4(ip) => ripdpi_anytls::session::TargetAddr::Ipv4(ip),
            IpAddr::V6(ip) => ripdpi_anytls::session::TargetAddr::Ipv6(ip),
        };
        return Ok((target, addr.port()));
    }
    let (host, port) = crate::util::split_target_authority(target)?;
    Ok((ripdpi_anytls::session::TargetAddr::Domain(host.to_string()), port))
}

fn anytls_authority(addr: ripdpi_anytls::session::TargetAddr, port: u16) -> String {
    match addr {
        ripdpi_anytls::session::TargetAddr::Ipv4(ip) => SocketAddr::new(IpAddr::V4(ip), port).to_string(),
        ripdpi_anytls::session::TargetAddr::Ipv6(ip) => SocketAddr::new(IpAddr::V6(ip), port).to_string(),
        ripdpi_anytls::session::TargetAddr::Domain(host) => format!("{host}:{port}"),
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    /// Regression test (audit H4): a bare IPv6 literal must be rejected with
    /// `InvalidInput` instead of being silently split into a corrupted host
    /// (`"2001:db8:"`) and a bogus port (`1`).
    #[test]
    fn target_to_anytls_rejects_bare_ipv6_target() {
        let error = target_to_anytls("2001:db8::1").expect_err("bare IPv6 target must be rejected");
        assert_eq!(error.kind(), io::ErrorKind::InvalidInput);
    }

    #[test]
    fn a_refused_destination_is_not_a_carrier_failure() {
        let refused = open_error(ripdpi_anytls::session::AnyTlsError::StreamOpenRejected("dial failed".to_owned()));
        assert_eq!(refused.kind(), io::ErrorKind::ConnectionRefused);
        assert!(refused.to_string().contains("dial failed"));
        let broken = open_error(ripdpi_anytls::session::AnyTlsError::SessionClosed);
        assert_ne!(broken.kind(), io::ErrorKind::ConnectionRefused, "a closed session still evicts the relay session");
    }

    #[test]
    fn target_to_anytls_accepts_domain_target() {
        let (_, port) = target_to_anytls("example.com:443").expect("domain target parses");
        assert_eq!(port, 443);
    }

    #[test]
    fn target_to_anytls_accepts_bracketed_ipv6_target() {
        let (_, port) = target_to_anytls("[2001:db8::1]:443").expect("bracketed IPv6 target parses");
        assert_eq!(port, 443);
    }
}
