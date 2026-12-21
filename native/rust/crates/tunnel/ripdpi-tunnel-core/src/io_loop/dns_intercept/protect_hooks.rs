use std::io;
use std::net::{SocketAddr, TcpStream, UdpSocket};
use std::os::fd::AsRawFd;
use std::time::{Duration, Instant};

use ripdpi_dns_resolver::EncryptedDnsConnectHooks;
use socket2::{Domain, Protocol, SockAddr, Socket, Type};

pub(in crate::io_loop) fn encrypted_dns_connect_hooks(protect_path: Option<String>) -> EncryptedDnsConnectHooks {
    let tcp_protect_path = protect_path.clone();
    let udp_protect_path = protect_path;
    EncryptedDnsConnectHooks::new()
        .with_direct_tcp_connector(move |target, timeout| {
            let tcp_protect_path = tcp_protect_path.clone();
            // protect and connect_timeout block; off the runtime threads the resolver's
            // timeout can fire and the shared runtime keeps relaying.
            async move {
                tokio::task::spawn_blocking(move || connect_protected_tcp(target, timeout, tcp_protect_path.as_deref()))
                    .await
                    .map_err(|error| io::Error::other(format!("encrypted DNS connect task failed: {error}")))?
            }
        })
        .with_direct_udp_binder(move |bind_addr| bind_protected_udp(bind_addr, udp_protect_path.as_deref()))
}

fn connect_protected_tcp(target: SocketAddr, timeout: Duration, protect_path: Option<&str>) -> io::Result<TcpStream> {
    let domain = match target {
        SocketAddr::V4(_) => Domain::IPV4,
        SocketAddr::V6(_) => Domain::IPV6,
    };
    let deadline = Instant::now() + timeout;
    let socket = Socket::new(domain, Type::STREAM, Some(Protocol::TCP))?;
    // Loopback targets never leave the device, so they cannot be captured by the TUN
    // route and are exempt from the protect invariant (vpnservice-protect-invariant.md).
    if !target.ip().is_loopback() {
        // shortcut: the JNI VpnService.protect callback cannot be interrupted, so a stalled
        // VpnService holds this blocking-pool thread past the deadline (at most one per
        // in-flight DNS connect; the socket-server path has a 1 s timeout per step); give the
        // protect callback a deadline if teardown stalls show up in practice.
        protect_non_loopback_socket(&socket, protect_path)?;
    }
    let remaining = deadline.saturating_duration_since(Instant::now());
    if remaining.is_zero() {
        return Err(io::Error::new(io::ErrorKind::TimedOut, "protect used the whole encrypted DNS connect timeout"));
    }
    socket.connect_timeout(&SockAddr::from(target), remaining)?;
    let stream: TcpStream = socket.into();
    stream.set_nodelay(true)?;
    Ok(stream)
}

fn bind_protected_udp(bind_addr: SocketAddr, protect_path: Option<&str>) -> io::Result<UdpSocket> {
    let socket = Socket::new(Domain::for_address(bind_addr), Type::DGRAM, Some(Protocol::UDP))?;
    if bind_addr.is_ipv6() {
        // Dual-stack, so one socket reaches both IPv4 (mapped) and IPv6 bootstrap IPs.
        socket.set_only_v6(false)?;
    }
    // The bind address is unspecified and does not reveal the remote, so we cannot prove
    // a loopback destination here; the binder always requires protection (fail closed).
    protect_non_loopback_socket(&socket, protect_path)?;
    socket.bind(&bind_addr.into())?;
    Ok(socket.into())
}

/// Protects a socket whose traffic targets a non-loopback address under the active TUN.
///
/// Fails closed: when neither a registered protect callback nor a `protect_path` is
/// available there is no mechanism to keep the socket out of the TUN route, so the
/// connection is refused instead of silently dialing unprotected (the dns_intercept
/// path always runs under an active TUN — see vpnservice-protect-invariant.md).
fn protect_non_loopback_socket<T: AsRawFd>(socket: &T, protect_path: Option<&str>) -> io::Result<()> {
    if ripdpi_protect_registry::has_protect_callback() {
        return ripdpi_protect_registry::protect_socket_via_callback(socket.as_raw_fd()).map_err(|error| {
            io::Error::new(error.kind(), format!("protect encrypted DNS socket via callback: {error}"))
        });
    }
    let Some(protect_path) = protect_path else {
        return Err(io::Error::new(
            io::ErrorKind::NotConnected,
            "no protect mechanism (callback or socket path) available for non-loopback encrypted DNS socket under active TUN",
        ));
    };
    #[cfg(target_os = "ios")]
    {
        let _ = protect_path;
        Err(io::Error::new(io::ErrorKind::NotConnected, "no socket protection callback"))
    }
    #[cfg(not(target_os = "ios"))]
    {
        ripdpi_privileged_ops::protect_socket(socket, Some(protect_path)).map_err(|error| {
            io::Error::new(error.kind(), format!("protect encrypted DNS socket via socket server: {error}"))
        })
    }
}

#[cfg(test)]
mod tests {
    use super::*;
    use ripdpi_native_protect::ProtectCallback;
    use ripdpi_protect_registry::{register_protect_callback, unregister_protect_callback};
    use std::sync::Arc;

    struct UnboundSocketRequired;
    impl ProtectCallback for UnboundSocketRequired {
        fn protect(&self, fd: std::os::fd::RawFd) -> io::Result<()> {
            let local =
                nix::sys::socket::getsockname::<nix::sys::socket::SockaddrStorage>(fd).map_err(io::Error::from)?;
            let port = local
                .as_sockaddr_in()
                .map(nix::sys::socket::SockaddrIn::port)
                .or_else(|| local.as_sockaddr_in6().map(nix::sys::socket::SockaddrIn6::port))
                .expect("IP socket");
            if port != 0 {
                return Err(io::Error::new(io::ErrorKind::InvalidInput, "protect received an already bound socket"));
            }
            Ok(())
        }
    }

    /// # Cancel safety:
    /// cancel-safe: no socket outlives this current-thread test runtime.
    #[tokio::test(flavor = "current_thread")]
    async fn encrypted_dns_udp_is_protected_before_bind() {
        let _guard = crate::PROTECT_CALLBACK_TEST_LOCK.lock().await;
        register_protect_callback(Arc::new(UnboundSocketRequired));
        let results =
            ["0.0.0.0:0", "[::]:0"].map(|address| bind_protected_udp(address.parse().expect("bind address"), None));
        unregister_protect_callback();
        for result in results {
            assert_ne!(result.expect("protect before bind").local_addr().expect("bound").port(), 0);
        }
    }
}
