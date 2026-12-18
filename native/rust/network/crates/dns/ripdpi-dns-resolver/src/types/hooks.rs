use std::fmt;
use std::future::Future;
use std::io;
use std::net::{SocketAddr, TcpStream, UdpSocket};
use std::pin::Pin;
use std::sync::Arc;
use std::time::Duration;

use boring::ssl::SslConnectorBuilder;
use tokio::io::{AsyncRead, AsyncWrite};

use super::EncryptedDnsError;

pub trait DnsTcpStream: AsyncRead + AsyncWrite + Unpin + Send {}
impl<T> DnsTcpStream for T where T: AsyncRead + AsyncWrite + Unpin + Send {}

pub type BoxedDnsTcpStream = Box<dyn DnsTcpStream>;
pub type DirectTcpConnectorFuture = Pin<Box<dyn Future<Output = io::Result<DirectTcpConnection>> + Send>>;
pub type DirectTcpConnector = dyn Fn(SocketAddr, Duration) -> DirectTcpConnectorFuture + Send + Sync;
pub type DirectUdpBinder = dyn Fn(SocketAddr) -> io::Result<UdpSocket> + Send + Sync;
pub type DotTlsConnectorBuilder = dyn Fn() -> Result<SslConnectorBuilder, String> + Send + Sync;

pub enum DirectTcpConnection {
    Std(TcpStream),
    Async(BoxedDnsTcpStream),
}

impl From<TcpStream> for DirectTcpConnection {
    fn from(stream: TcpStream) -> Self {
        Self::Std(stream)
    }
}

impl From<BoxedDnsTcpStream> for DirectTcpConnection {
    fn from(stream: BoxedDnsTcpStream) -> Self {
        Self::Async(stream)
    }
}

#[derive(Clone, Default)]
pub struct EncryptedDnsConnectHooks {
    pub direct_tcp_connector: Option<Arc<DirectTcpConnector>>,
    pub direct_udp_binder: Option<Arc<DirectUdpBinder>>,
    pub dot_tls_connector_builder: Option<Arc<DotTlsConnectorBuilder>>,
    direct_tcp_connector_required: bool,
    direct_udp_binder_required: bool,
}

impl EncryptedDnsConnectHooks {
    pub fn new() -> Self {
        Self::default()
    }

    /// Installs the connector that dials each bootstrap address (for example a
    /// socket protected from the VPN). The resolver awaits the returned future
    /// on a Tokio worker under its connect timeout, so the future must not block:
    /// run a blocking connect or protect call in `tokio::task::spawn_blocking`,
    /// or the worker stalls and the timeout cannot fire.
    pub fn with_direct_tcp_connector<F, Fut, S>(mut self, connector: F) -> Self
    where
        F: Fn(SocketAddr, Duration) -> Fut + Send + Sync + 'static,
        Fut: Future<Output = io::Result<S>> + Send + 'static,
        S: Into<DirectTcpConnection> + 'static,
    {
        self.direct_tcp_connector = Some(Arc::new(move |target, timeout| {
            let future = connector(target, timeout);
            Box::pin(async move { future.await.map(Into::into) })
        }));
        self
    }

    /// Create and protect an unconnected socket before its asynchronous connect.
    /// The factory must not block indefinitely; a pending connect owns and drops its socket on cancellation.
    /// The factory runs synchronously, so cancellation cannot interrupt it.
    pub fn with_direct_tcp_socket<F>(self, socket_factory: F) -> Self
    where
        F: Fn(SocketAddr) -> io::Result<TcpStream> + Send + Sync + 'static,
    {
        let socket_factory = Arc::new(socket_factory);
        self.with_direct_tcp_connector(move |target, _timeout| {
            connect_created_tcp_socket(Arc::clone(&socket_factory), target)
        })
    }

    pub fn require_direct_tcp_connector(mut self) -> Self {
        self.direct_tcp_connector_required = true;
        self
    }

    pub fn with_direct_udp_binder<F>(mut self, binder: F) -> Self
    where
        F: Fn(SocketAddr) -> io::Result<UdpSocket> + Send + Sync + 'static,
    {
        self.direct_udp_binder = Some(Arc::new(binder));
        self
    }

    /// Mandate a protected UDP binder for DoQ. When set without a binder,
    /// endpoint construction fails closed instead of binding an unprotected
    /// socket. Symmetric with [`Self::require_direct_tcp_connector`]; honors the
    /// `VpnService.protect()` invariant by construction rather than convention.
    pub fn require_direct_udp_binder(mut self) -> Self {
        self.direct_udp_binder_required = true;
        self
    }

    pub fn with_dot_tls_connector_builder<F>(mut self, builder: F) -> Self
    where
        F: Fn() -> Result<SslConnectorBuilder, String> + Send + Sync + 'static,
    {
        self.dot_tls_connector_builder = Some(Arc::new(builder));
        self
    }

    pub(crate) fn direct_tcp(&self) -> Result<Option<&Arc<DirectTcpConnector>>, EncryptedDnsError> {
        if self.direct_tcp_connector.is_none() && self.direct_tcp_connector_required {
            return Err(EncryptedDnsError::Request("direct TCP connector is required".to_string()));
        }
        Ok(self.direct_tcp_connector.as_ref())
    }

    pub(crate) fn bind_direct_udp(&self, bind_addr: SocketAddr) -> io::Result<Option<UdpSocket>> {
        match &self.direct_udp_binder {
            Some(binder) => binder(bind_addr).map(Some),
            None if self.direct_udp_binder_required => {
                Err(io::Error::new(io::ErrorKind::NotConnected, "direct UDP binder is required"))
            }
            None => Ok(None),
        }
    }

    pub(crate) fn dot_tls_builder(&self) -> Option<Result<SslConnectorBuilder, String>> {
        self.dot_tls_connector_builder.as_ref().map(|build| build())
    }
}

/// # Cancel safety:
/// cancel-safe: the connect future owns its socket and closes it when dropped; the factory runs before the await.
async fn connect_created_tcp_socket<F>(socket_factory: Arc<F>, target: SocketAddr) -> io::Result<TcpStream>
where
    F: Fn(SocketAddr) -> io::Result<TcpStream> + Send + Sync + 'static,
{
    let socket = socket_factory(target)?;
    socket.set_nonblocking(true)?;
    let stream = tokio::net::TcpSocket::from_std_stream(socket).connect(target).await?;
    stream.set_nodelay(true)?;
    stream.into_std()
}

impl fmt::Debug for EncryptedDnsConnectHooks {
    fn fmt(&self, formatter: &mut fmt::Formatter<'_>) -> fmt::Result {
        formatter
            .debug_struct("EncryptedDnsConnectHooks")
            .field("direct_tcp_connector", &self.direct_tcp_connector.is_some())
            .field("direct_tcp_connector_required", &self.direct_tcp_connector_required)
            .field("direct_udp_binder", &self.direct_udp_binder.is_some())
            .field("direct_udp_binder_required", &self.direct_udp_binder_required)
            .field("dot_tls_connector_builder", &self.dot_tls_connector_builder.is_some())
            .finish()
    }
}
