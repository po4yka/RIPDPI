use std::convert::Infallible;
use std::io;
use std::net::IpAddr;
use std::sync::Arc;

use ripdpi_relay_mux::{RelayCapabilities, RelaySession, RelaySessionFactory};
use tokio::net::TcpStream;

#[derive(Clone)]
pub struct SnellSessionFactory(Infallible);

pub struct SnellSession(Infallible);

impl SnellSessionFactory {
    pub fn new(
        _server_host: String,
        _server_port: u16,
        _psk: String,
        _user_key: String,
        _outbound_bind_ip: Option<IpAddr>,
        _socket_protection: ripdpi_native_protect::SocketProtectionPolicy,
    ) -> io::Result<Self> {
        Err(io::Error::new(io::ErrorKind::Unsupported, "Snell relay support is not compiled into this build"))
    }
}

impl RelaySession for SnellSession {
    type Stream = TcpStream;
    type Datagram = !;
    type Error = io::Error;

    /// # Cancel safety:
    /// cancel-safe: the type has no value, so this future is never created.
    async fn open_stream(&self, _target: &str) -> io::Result<Self::Stream> {
        match self.0 {}
    }

    /// # Cancel safety:
    /// cancel-safe: the type has no value, so this future is never created.
    async fn open_datagram(&self) -> io::Result<Self::Datagram> {
        match self.0 {}
    }
}

impl RelaySessionFactory for SnellSessionFactory {
    type Session = SnellSession;
    type Error = io::Error;

    /// # Cancel safety:
    /// cancel-safe: the type has no value, so this future is never created.
    async fn shutdown(&self) -> io::Result<()> {
        match self.0 {}
    }

    fn capabilities(&self) -> RelayCapabilities {
        match self.0 {}
    }

    /// # Cancel safety:
    /// cancel-safe: the type has no value, so this future is never created.
    async fn create_session(&self) -> io::Result<Arc<Self::Session>> {
        match self.0 {}
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn a_snell_config_is_refused_as_unsupported_without_the_snell_feature() {
        let error = SnellSessionFactory::new(
            "example.org".to_owned(),
            443,
            "psk".to_owned(),
            String::new(),
            None,
            ripdpi_native_protect::SocketProtectionPolicy::Inactive,
        )
        .err()
        .expect("the build must refuse Snell");

        assert_eq!(io::ErrorKind::Unsupported, error.kind());
    }
}
