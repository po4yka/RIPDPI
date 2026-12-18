use std::future::Future;
use std::io;
use std::net::{IpAddr, Ipv4Addr, Ipv6Addr, SocketAddr};
use std::pin::Pin;
use std::sync::Arc;
use std::task::{self, Poll, ready};
use std::time::Duration;

use ripdpi_network_time::NetworkTimeProvider;
use ripdpi_relay_mux::{RelayCapabilities, RelaySession, RelaySessionFactory};
use ripdpi_shadowsocks::UdpAssociation;
use shadowsocks::{
    config::ServerConfig,
    context::SharedContext,
    net::UdpSocket as ProxyUdpSocket,
    relay::{
        socks5::Address,
        tcprelay::ProxyClientStream,
        udprelay::{
            ProxySocket,
            proxy_socket::{ProxySocketError, UdpSocketType},
        },
    },
};
use socket2::{Domain, Protocol, Socket, Type};
use tokio::io::{AsyncRead, AsyncWrite, ReadBuf};
use tokio::net::{TcpSocket, TcpStream, UdpSocket};
use tokio::time::{Sleep, sleep};

const BUFFER_SIZE: usize = 65_536;

/// How long a read-first caller waits before the header goes out alone. SIP022 section 3.1 lets a
/// client wait a short time for client-first protocols before it sends a padded header-only request.
const CLIENT_FIRST_WAIT: Duration = Duration::from_millis(250);

const FIRST_WRITE_LIMIT: usize = 8 * 1024;

enum HeaderState {
    Deferred,
    Waiting(Pin<Box<Sleep>>),
    Sending,
    Flushing,
    Sent,
}

/// The upstream stream owns its carrier; shutdown preserves the response direction.
///
/// The address header rides with the first written payload. A caller that reads first, flushes or
/// shuts down before any write sends the header alone, so the server still opens the stream.
/// Poll reads and writes from one task (as `copy_bidirectional` does): the header path shares
/// the carrier's single write waker.
pub struct ShadowsocksStream {
    inner: ProxyClientStream<Box<dyn crate::trojan::AsyncIo>>,
    header: HeaderState,
    config: Arc<ShadowsocksClientConfig>,
}

impl ShadowsocksStream {
    /// Sends the header with an empty write, then flushes. `wait` keeps the client-first timer.
    fn poll_header(&mut self, cx: &mut task::Context<'_>, wait: bool) -> Poll<io::Result<()>> {
        loop {
            match &mut self.header {
                HeaderState::Sent => return Poll::Ready(Ok(())),
                HeaderState::Deferred if wait => self.header = HeaderState::Waiting(Box::pin(sleep(CLIENT_FIRST_WAIT))),
                HeaderState::Deferred => self.header = HeaderState::Sending,
                HeaderState::Waiting(timer) => {
                    if wait && timer.as_mut().poll(cx).is_pending() {
                        return Poll::Pending;
                    }
                    self.header = HeaderState::Sending;
                }
                HeaderState::Sending => {
                    ready!(Pin::new(&mut self.inner).poll_write(cx, &[]))?;
                    self.header = HeaderState::Flushing;
                }
                HeaderState::Flushing => {
                    ready!(Pin::new(&mut self.inner).poll_flush(cx))?;
                    self.header = HeaderState::Sent;
                }
            }
        }
    }
}

impl AsyncRead for ShadowsocksStream {
    fn poll_read(self: Pin<&mut Self>, cx: &mut task::Context<'_>, buf: &mut ReadBuf<'_>) -> Poll<io::Result<()>> {
        let this = self.get_mut();
        if let Poll::Ready(result) = Pin::new(&mut this.inner).poll_read(cx, buf) {
            if result.is_ok()
                && let Some(timestamp) = this.inner.take_authenticated_peer_timestamp()
            {
                this.config.calibrate_peer_time(timestamp);
            }
            return Poll::Ready(result);
        }
        match this.poll_header(cx, true) {
            Poll::Ready(Err(error)) => Poll::Ready(Err(error)),
            _ => Poll::Pending,
        }
    }
}

impl AsyncWrite for ShadowsocksStream {
    fn poll_write(self: Pin<&mut Self>, cx: &mut task::Context<'_>, buf: &[u8]) -> Poll<io::Result<usize>> {
        let this = self.get_mut();
        if matches!(this.header, HeaderState::Sent) {
            return Pin::new(&mut this.inner).poll_write(cx, buf);
        }
        // The upstream writer prepends the header to this first payload and writes both as one
        // chunk, so the payload must stay under the smallest AEAD chunk limit minus the header.
        // The vendored AEAD writers accept a first slice without waiting on the carrier, so a
        // pending header-only write cannot hold upstream's saved first buffer here.
        let first = &buf[..buf.len().min(FIRST_WRITE_LIMIT)];
        let written = ready!(Pin::new(&mut this.inner).poll_write(cx, first))?;
        this.header = HeaderState::Sent;
        Poll::Ready(Ok(written))
    }

    fn poll_flush(self: Pin<&mut Self>, cx: &mut task::Context<'_>) -> Poll<io::Result<()>> {
        let this = self.get_mut();
        ready!(this.poll_header(cx, false))?;
        Pin::new(&mut this.inner).poll_flush(cx)
    }

    fn poll_shutdown(self: Pin<&mut Self>, cx: &mut task::Context<'_>) -> Poll<io::Result<()>> {
        let this = self.get_mut();
        ready!(this.poll_header(cx, false))?;
        Pin::new(&mut this.inner).poll_shutdown(cx)
    }
}

#[derive(Clone)]
pub struct ShadowsocksSessionFactory {
    config: Arc<ShadowsocksClientConfig>,
}

pub struct ShadowsocksSession {
    config: Arc<ShadowsocksClientConfig>,
}

pub struct ShadowsocksUdpSession {
    socket: ProxySocket<ProxyUdpSocket>,
    context: SharedContext,
    config: Arc<ShadowsocksClientConfig>,
    association: Box<UdpAssociation>,
    receive_buffer: Vec<u8>,
    calibrated: bool,
}

struct ShadowsocksClientConfig {
    server_host: String,
    server_port: u16,
    server: ServerConfig,
    time: Arc<NetworkTimeProvider>,
    context: SharedContext,
    outbound_bind_ip: Option<IpAddr>,
    socket_protection: ripdpi_native_protect::SocketProtectionPolicy,
}

impl ShadowsocksClientConfig {
    fn calibrate_peer_time(&self, timestamp: u64) -> bool {
        use shadowsocks::relay::tcprelay::proxy_stream::protocol::v2::SERVER_STREAM_TIMESTAMP_MAX_DIFF;

        let Ok(timestamp) = i64::try_from(timestamp) else { return false };
        let received = self.time.sample();
        // Apply the SIP022 tolerance against the same profile sample used to calibrate.
        // UDP may have validated against a separate association snapshot.
        if received.unix_secs().abs_diff(timestamp) > SERVER_STREAM_TIMESTAMP_MAX_DIFF {
            return false;
        }
        self.time.calibrate_at(timestamp, 1, received)
    }
}

impl ShadowsocksSessionFactory {
    pub fn supports_udp(method: &str) -> bool {
        ripdpi_shadowsocks::method(method).is_ok_and(|cipher| cipher.is_aead_2022())
    }

    pub fn new(
        server_host: String,
        server_port: u16,
        method: String,
        password: String,
        outbound_bind_ip: Option<IpAddr>,
        socket_protection: ripdpi_native_protect::SocketProtectionPolicy,
    ) -> io::Result<Self> {
        let server = ripdpi_shadowsocks::server_config(server_host.clone(), server_port, &method, password)?;
        let time = Arc::new(NetworkTimeProvider::system());
        let context = ripdpi_shadowsocks::client_context(Arc::clone(&time));
        Ok(Self {
            config: Arc::new(ShadowsocksClientConfig {
                server_host,
                server_port,
                server,
                time,
                context,
                outbound_bind_ip,
                socket_protection,
            }),
        })
    }
}

impl RelaySession for ShadowsocksSession {
    type Stream = ShadowsocksStream;
    type Datagram = ShadowsocksUdpSession;
    type Error = io::Error;

    /// # Cancel safety:
    /// cancel-safe: cancellation drops the owned transport and stream state.
    async fn open_stream(&self, target: &str) -> io::Result<Self::Stream> {
        connect_tcp(Arc::clone(&self.config), target).await
    }

    /// # Cancel safety:
    /// cancel-safe: cancellation drops the owned socket before it is returned.
    async fn open_datagram(&self) -> io::Result<Self::Datagram> {
        let config = Arc::clone(&self.config);
        if !config.server.method().is_aead_2022() {
            return Err(io::Error::new(io::ErrorKind::Unsupported, "Shadowsocks UDP requires SS2022"));
        }
        let addrs = config.socket_protection.resolve_host(&config.server_host, config.server_port).await?;
        let server_addr = ordered_server_addrs(addrs, config.outbound_bind_ip).into_iter().next().ok_or_else(|| {
            io::Error::new(io::ErrorKind::AddrNotAvailable, "no server address matches socket family")
        })?;
        let socket = bind_udp(config.outbound_bind_ip, server_addr, &config.socket_protection)?;
        socket.connect(server_addr).await?;
        // Keep packet freshness and replay-window retirement on the same stable timeline.
        let clock = config
            .time
            .snapshot()
            .ok_or_else(|| io::Error::other("cannot capture a current clock for Shadowsocks UDP"))?;
        let context = config.context.with_timestamp_provider(Arc::new(move || clock.now_unix_u64()));
        let socket = ProxySocket::from_socket(
            UdpSocketType::Client,
            Arc::clone(&context),
            &config.server,
            ProxyUdpSocket::from(socket),
        );
        Ok(ShadowsocksUdpSession {
            socket,
            context,
            config,
            association: Box::default(),
            receive_buffer: vec![0; BUFFER_SIZE],
            calibrated: false,
        })
    }
}

impl RelaySessionFactory for ShadowsocksSessionFactory {
    type Session = ShadowsocksSession;
    type Error = io::Error;

    /// # Cancel safety:
    /// cancel-safe: no asynchronous resource is owned by the factory.
    async fn shutdown(&self) -> io::Result<()> {
        Ok(())
    }

    fn capabilities(&self) -> RelayCapabilities {
        RelayCapabilities { tcp: true, udp: self.config.server.method().is_aead_2022(), reusable: false }
    }

    /// # Cancel safety:
    /// cancel-safe: this future has no suspension point.
    async fn create_session(&self) -> io::Result<Arc<Self::Session>> {
        Ok(Arc::new(ShadowsocksSession { config: Arc::clone(&self.config) }))
    }
}

impl ShadowsocksUdpSession {
    /// # Cancel safety:
    /// cancel-safe: cancellation can skip a packet ID but never reuse it.
    pub async fn send_to(&mut self, target: &str, payload: &[u8]) -> io::Result<()> {
        let address = target_address(target)?;
        let control = self.association.next_control()?;
        self.socket.send_with_ctrl(&address, &control, payload).await.map_err(|error| {
            let error = io::Error::from(error);
            // Encryption includes address and identity overhead; the OS decides what fits.
            if error.raw_os_error() == Some(libc::EMSGSIZE) {
                io::Error::new(io::ErrorKind::InvalidInput, error)
            } else {
                error
            }
        })?;
        Ok(())
    }

    /// Drops invalid datagrams without ending the association.
    /// # Cancel safety:
    /// cancel-safe: receive is cancellation safe; validation and delivery have no await point.
    pub async fn recv_from(&mut self) -> io::Result<(String, Vec<u8>)> {
        loop {
            let (read, address, _, control) = match self.socket.recv_with_ctrl(&mut self.receive_buffer).await {
                Ok(packet) => packet,
                Err(ProxySocketError::IoError(error)) if error.kind() != io::ErrorKind::ConnectionRefused => {
                    return Err(error);
                }
                Err(_) => continue,
            };
            let now = self.context.now_timestamp();
            let Some(timestamp) = control.and_then(|control| self.association.accept(&control, now)) else {
                continue;
            };
            if !self.calibrated {
                self.calibrated = self.config.calibrate_peer_time(timestamp);
            }
            return Ok((address.to_string(), self.receive_buffer[..read].to_vec()));
        }
    }
}

/// # Cancel safety:
/// cancel-safe: cancellation drops owned transport and stream state.
pub(crate) async fn connect_shadowsocks_tcp(
    factory: &ShadowsocksSessionFactory,
    target: &str,
) -> io::Result<ShadowsocksStream> {
    connect_tcp(Arc::clone(&factory.config), target).await
}

/// # Cancel safety:
/// cancel-safe: cancellation drops owned transport and stream state.
pub(crate) async fn connect_shadowsocks_tcp_over<S>(
    factory: &ShadowsocksSessionFactory,
    transport: S,
    target: &str,
) -> io::Result<ShadowsocksStream>
where
    S: AsyncRead + AsyncWrite + Unpin + Send + 'static,
{
    connect_tcp_over_transport(Arc::clone(&factory.config), transport, target).await
}

pub(crate) fn shadowsocks_proxy_target(factory: &ShadowsocksSessionFactory) -> String {
    factory.config.server.addr().to_string()
}

/// # Cancel safety:
/// cancel-safe: cancellation drops owned transport and stream state.
async fn connect_tcp(config: Arc<ShadowsocksClientConfig>, target: &str) -> io::Result<ShadowsocksStream> {
    target_address(target)?;
    let socket = connect_server(&config).await?;
    connect_tcp_over_transport(config, socket, target).await
}

/// # Cancel safety:
/// cancel-safe: cancellation drops the upstream stream and its carrier together.
async fn connect_tcp_over_transport<S>(
    config: Arc<ShadowsocksClientConfig>,
    transport: S,
    target: &str,
) -> io::Result<ShadowsocksStream>
where
    S: AsyncRead + AsyncWrite + Unpin + Send + 'static,
{
    let transport: Box<dyn crate::trojan::AsyncIo> = Box::new(transport);
    let inner =
        ProxyClientStream::from_stream(Arc::clone(&config.context), transport, &config.server, target_address(target)?);
    Ok(ShadowsocksStream { inner, header: HeaderState::Deferred, config })
}

fn target_address(target: &str) -> io::Result<Address> {
    if let Ok(address) = target.parse::<SocketAddr>() {
        return Ok(Address::SocketAddress(address));
    }
    let (host, port) = crate::util::split_target_authority(target)?;
    if host.is_empty() || host.len() > 255 {
        return Err(io::Error::new(io::ErrorKind::InvalidInput, "invalid Shadowsocks target host"));
    }
    Ok(Address::DomainNameAddress(host.to_owned(), port))
}

/// Connect budget for one server address except the last, as in the Trojan and TUIC clients. A
/// blackholed address would otherwise hold the kernel connect timeout past the relay deadline.
const PER_ADDRESS_CONNECT_TIMEOUT: Duration =
    if cfg!(test) { Duration::from_millis(500) } else { Duration::from_secs(8) };

/// Candidate server addresses in connection order: families interleaved from the resolver's first
/// family (RFC 8305 section 4), resolver order kept within a family, and only the bind-IP family
/// when a bind IP is set.
pub(crate) fn ordered_server_addrs(addrs: Vec<SocketAddr>, bind_ip: Option<IpAddr>) -> Vec<SocketAddr> {
    let first_is_ipv6 = addrs.first().is_some_and(SocketAddr::is_ipv6);
    let (preferred, other): (Vec<_>, Vec<_>) = addrs.into_iter().partition(|addr| addr.is_ipv6() == first_is_ipv6);
    let (mut preferred, mut other) = (preferred.into_iter(), other.into_iter());
    let mut ordered = Vec::new();
    loop {
        match (preferred.next(), other.next()) {
            (None, None) => break,
            (a, b) => ordered.extend(a.into_iter().chain(b)),
        }
    }
    ordered.retain(|addr| bind_ip.is_none_or(|ip| ip.is_ipv4() == addr.is_ipv4()));
    ordered
}

/// # Cancel safety:
/// cancel-safe: cancellation drops the protected socket.
async fn connect_server(config: &ShadowsocksClientConfig) -> io::Result<TcpStream> {
    let addrs = config.socket_protection.resolve_host(&config.server_host, config.server_port).await?;
    connect_first(
        ordered_server_addrs(addrs, config.outbound_bind_ip),
        config.outbound_bind_ip,
        &config.socket_protection,
    )
    .await
}

/// Tries each address in order; every attempt but the last gets [`PER_ADDRESS_CONNECT_TIMEOUT`].
/// A connect error or timeout moves to the next address and the last error is returned if all
/// fail. A protect or bind error is final.
///
/// # Cancel safety:
/// cancel-safe: cancellation drops the protected socket.
pub(crate) async fn connect_first(
    addrs: Vec<SocketAddr>,
    bind_ip: Option<IpAddr>,
    socket_protection: &ripdpi_native_protect::SocketProtectionPolicy,
) -> io::Result<TcpStream> {
    let mut last_error = io::Error::new(io::ErrorKind::AddrNotAvailable, "no usable relay server address");
    let last_index = addrs.len().saturating_sub(1);
    for (index, server_addr) in addrs.into_iter().enumerate() {
        let socket = match server_addr {
            SocketAddr::V4(_) => TcpSocket::new_v4()?,
            SocketAddr::V6(_) => TcpSocket::new_v6()?,
        };
        // VpnService.protect() invariant: protect the carrier fd BEFORE bind/connect
        // so this non-loopback socket bypasses the app's own TUN route (otherwise it
        // loops back into the tunnel the VPN owns). Loopback-skip and fail-closed are
        // handled by the shared helper. REL-1.
        crate::protect::protect_carrier_socket(&socket, server_addr, socket_protection)?;
        if let Some(ip) = bind_ip {
            socket.bind(SocketAddr::new(ip, 0))?;
        }
        let attempt = socket.connect(server_addr);
        let outcome = if index == last_index {
            attempt.await
        } else {
            tokio::time::timeout(PER_ADDRESS_CONNECT_TIMEOUT, attempt)
                .await
                .unwrap_or_else(|_| Err(io::Error::new(io::ErrorKind::TimedOut, "relay server connect timed out")))
        };
        match outcome {
            Ok(stream) => return Ok(stream),
            Err(error) => last_error = error,
        }
    }
    Err(last_error)
}

fn bind_udp(
    bind_ip: Option<IpAddr>,
    server_addr: SocketAddr,
    socket_protection: &ripdpi_native_protect::SocketProtectionPolicy,
) -> io::Result<UdpSocket> {
    let ip = bind_ip.unwrap_or(match server_addr {
        SocketAddr::V4(_) => IpAddr::V4(Ipv4Addr::UNSPECIFIED),
        SocketAddr::V6(_) => IpAddr::V6(Ipv6Addr::UNSPECIFIED),
    });
    let bind_addr = SocketAddr::new(ip, 0);
    let socket = Socket::new(Domain::for_address(bind_addr), Type::DGRAM, Some(Protocol::UDP))?;
    crate::protect::protect_carrier_socket(&socket, server_addr, socket_protection)?;
    socket.bind(&bind_addr.into())?;
    socket.set_nonblocking(true)?;
    UdpSocket::from_std(socket.into())
}

#[cfg(test)]
mod tests;
