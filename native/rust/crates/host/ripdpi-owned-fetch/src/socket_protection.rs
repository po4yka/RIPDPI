use std::io;
use std::net::SocketAddr;
use std::os::fd::AsRawFd;

use ripdpi_runtime_platform::protect::{has_protect_callback, protect_socket_via_callback};
use tokio::net::TcpSocket;

pub(crate) fn tcp_socket_for(target: SocketAddr) -> io::Result<TcpSocket> {
    match target {
        SocketAddr::V4(_) => TcpSocket::new_v4(),
        SocketAddr::V6(_) => TcpSocket::new_v6(),
    }
}

pub(crate) fn protect_socket_if_available(socket: &TcpSocket) -> io::Result<()> {
    if has_protect_callback() {
        protect_socket_via_callback(socket.as_raw_fd())
            .map_err(|error| io::Error::new(error.kind(), format!("protect native TLS fetch socket: {error}")))?;
    }
    Ok(())
}
