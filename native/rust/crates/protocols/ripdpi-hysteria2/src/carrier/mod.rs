use std::fmt;
use std::io;

use crate::quic_transport;

mod salamander;

pub(crate) use salamander::SalamanderUdpSocket;

#[derive(Clone)]
pub(crate) struct ClientSocketSpec {
    pub(crate) ipv6: bool,
    pub(crate) bind_low_port: bool,
    pub(crate) salamander_key: Option<String>,
    pub(crate) socket_protection: ripdpi_native_protect::SocketProtectionPolicy,
}

impl fmt::Debug for ClientSocketSpec {
    fn fmt(&self, formatter: &mut fmt::Formatter<'_>) -> fmt::Result {
        formatter
            .debug_struct("ClientSocketSpec")
            .field("ipv6", &self.ipv6)
            .field("bind_low_port", &self.bind_low_port)
            .field("salamander_key", &self.salamander_key.as_ref().map(|_| "<redacted>"))
            .field("socket_protection", &self.socket_protection)
            .finish()
    }
}

pub(crate) fn build_client_udp_socket(socket_spec: &ClientSocketSpec) -> io::Result<std::net::UdpSocket> {
    quic_transport::build_client_udp_socket_with_policy(
        socket_spec.ipv6,
        socket_spec.bind_low_port,
        &socket_spec.socket_protection,
    )
}
