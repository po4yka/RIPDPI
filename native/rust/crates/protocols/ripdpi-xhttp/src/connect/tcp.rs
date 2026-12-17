use std::io;
use std::net::{IpAddr, SocketAddr};
use std::os::fd::AsRawFd;

use tokio::net::{TcpSocket, TcpStream};

use crate::config::XhttpSocketProtector;

/// # Cancel safety:
/// cancel-safe: DNS/TCP futures and the not-yet-returned owned socket are
/// dropped on cancellation; no connected stream is published to the caller.
pub(super) async fn connect_tcp_stream(
    server: &str,
    port: u16,
    bind_ip: Option<IpAddr>,
    socket_protector: Option<&XhttpSocketProtector>,
) -> io::Result<TcpStream> {
    let targets = match socket_protector {
        Some(XhttpSocketProtector::Vpn(protector)) => {
            ripdpi_native_protect::SocketProtectionPolicy::VpnRequired(std::sync::Arc::clone(protector))
                .resolve_host(server, port)
                .await?
                .into_iter()
                .filter(|address| bind_ip.is_none_or(|ip| address.is_ipv4() == ip.is_ipv4()))
                .collect()
        }
        other => {
            let protect = other.cloned().map(|protector| {
                Box::new(move |fd| protector.protect(fd)) as Box<ripdpi_vless::endpoint_resolver::SocketProtectFn>
            });
            ripdpi_vless::endpoint_resolver::resolve_server_addrs(server, port, bind_ip, protect).await?
        }
    };
    ripdpi_vless::endpoint_resolver::connect_candidates(targets, |target| {
        connect_tcp_target(target, bind_ip, socket_protector)
    })
    .await
}

/// # Cancel safety:
/// cancel-safe: the unconnected or connected socket remains owned until return.
pub(super) async fn connect_tcp_target(
    target: SocketAddr,
    bind_ip: Option<IpAddr>,
    socket_protector: Option<&XhttpSocketProtector>,
) -> io::Result<TcpStream> {
    let socket = match target {
        SocketAddr::V4(_) => TcpSocket::new_v4()?,
        SocketAddr::V6(_) => TcpSocket::new_v6()?,
    };
    if let Some(protector) = socket_protector {
        protector.protect(socket.as_raw_fd())?;
    }
    if let Some(bind_ip) = bind_ip {
        let bind_addr = match (bind_ip, target) {
            (IpAddr::V4(ip), SocketAddr::V4(_)) => SocketAddr::new(IpAddr::V4(ip), 0),
            (IpAddr::V6(ip), SocketAddr::V6(_)) => SocketAddr::new(IpAddr::V6(ip), 0),
            _ => {
                return Err(io::Error::new(
                    io::ErrorKind::InvalidInput,
                    "outbound bind IP family does not match xHTTP server address family",
                ));
            }
        };
        socket.bind(bind_addr)?;
    }
    let stream = socket.connect(target).await?;
    stream.set_nodelay(true)?;
    Ok(stream)
}
