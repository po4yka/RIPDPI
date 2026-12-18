use std::convert::Infallible;
use std::future::Ready;
use std::io;
use std::path::PathBuf;
use std::pin::Pin;
use std::task::{Context, Poll};

use ripdpi_relay_mux::{RelayCapabilities, RelayPoolHealth};
use tokio::io::{AsyncRead, AsyncWrite, ReadBuf};

pub struct TorBridgePtRelayConfig {
    pub state_dir: PathBuf,
    pub cache_dir: PathBuf,
    pub bridge_lines: Vec<String>,
    pub transports: Vec<TorPluggableTransportConfig>,
}

pub struct TorPluggableTransportConfig {
    pub protocols: Vec<String>,
    pub binary_path: PathBuf,
    pub arguments: Vec<String>,
    pub run_on_startup: bool,
}

pub struct TorRelayBackend(Infallible);

pub struct TorRelayTarget(Infallible);

pub struct TorRelayStream(Infallible);

fn not_compiled() -> io::Error {
    io::Error::new(io::ErrorKind::Unsupported, "Tor relay support is not compiled into this build")
}

impl TorRelayBackend {
    pub fn from_bridge_pt_config(_config: TorBridgePtRelayConfig) -> io::Result<Self> {
        Err(not_compiled())
    }

    pub fn is_bootstrapped(&self) -> bool {
        match self.0 {}
    }

    pub fn capabilities(&self) -> RelayCapabilities {
        match self.0 {}
    }

    pub fn pool_health(&self) -> RelayPoolHealth {
        match self.0 {}
    }

    pub fn connect_tcp(&self, _target: &TorRelayTarget) -> Ready<io::Result<TorRelayStream>> {
        match self.0 {}
    }
}

impl TorRelayTarget {
    pub fn new(_host: String, _port: u16) -> io::Result<Self> {
        Err(not_compiled())
    }
}

impl AsyncRead for TorRelayStream {
    fn poll_read(self: Pin<&mut Self>, _cx: &mut Context<'_>, _buf: &mut ReadBuf<'_>) -> Poll<io::Result<()>> {
        match self.0 {}
    }
}

impl AsyncWrite for TorRelayStream {
    fn poll_write(self: Pin<&mut Self>, _cx: &mut Context<'_>, _buf: &[u8]) -> Poll<io::Result<usize>> {
        match self.0 {}
    }

    fn poll_flush(self: Pin<&mut Self>, _cx: &mut Context<'_>) -> Poll<io::Result<()>> {
        match self.0 {}
    }

    fn poll_shutdown(self: Pin<&mut Self>, _cx: &mut Context<'_>) -> Poll<io::Result<()>> {
        match self.0 {}
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn a_tor_config_is_refused_as_unsupported_without_the_tor_feature() {
        let config = TorBridgePtRelayConfig {
            state_dir: PathBuf::from("state"),
            cache_dir: PathBuf::from("cache"),
            bridge_lines: vec!["obfs4 192.0.2.1:443".to_owned()],
            transports: Vec::new(),
        };

        let error = TorRelayBackend::from_bridge_pt_config(config).err().expect("the build must refuse Tor");

        assert_eq!(io::ErrorKind::Unsupported, error.kind());
        assert_eq!(
            io::ErrorKind::Unsupported,
            TorRelayTarget::new("example.org".to_owned(), 443).err().map(|e| e.kind()).expect("refused")
        );
    }
}
