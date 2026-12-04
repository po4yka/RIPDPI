use std::io;

use ripdpi_vless::AsyncIo;
use tokio::io::{AsyncRead, AsyncWrite};

use crate::anytls::{AnyTlsChainHop, anytls_proxy_target, connect_anytls_tcp, connect_anytls_tcp_over};
use crate::shadowsocks::{
    ShadowsocksSessionFactory, connect_shadowsocks_tcp, connect_shadowsocks_tcp_over, shadowsocks_proxy_target,
};
use crate::shadowtls::{
    ShadowTlsSessionFactory, connect_shadowtls_tcp, connect_shadowtls_tcp_over, shadowtls_proxy_target,
};
use crate::trojan::{TrojanClientConfig, connect_trojan_tcp, connect_trojan_tcp_over, trojan_proxy_target};

#[derive(Clone)]
pub enum TlsChainHop {
    Trojan(TrojanClientConfig),
    AnyTls(AnyTlsChainHop),
    Shadowsocks(ShadowsocksSessionFactory),
    ShadowTls(ShadowTlsSessionFactory),
}

impl TlsChainHop {
    pub fn proxy_target(&self) -> String {
        match self {
            Self::Trojan(config) => trojan_proxy_target(config),
            Self::AnyTls(hop) => anytls_proxy_target(hop.config()),
            Self::Shadowsocks(factory) => shadowsocks_proxy_target(factory),
            Self::ShadowTls(factory) => shadowtls_proxy_target(factory),
        }
    }

    /// # Cancel safety
    ///
    /// cancel-safe: drops the partially-built stream on cancellation.
    pub async fn connect(&self, target: &str) -> io::Result<Box<dyn AsyncIo>> {
        Ok(match self {
            Self::Trojan(config) => Box::new(connect_trojan_tcp(config, target).await?),
            Self::AnyTls(hop) => Box::new(connect_anytls_tcp(hop, target).await?),
            Self::Shadowsocks(factory) => Box::new(connect_shadowsocks_tcp(factory, target).await?),
            Self::ShadowTls(factory) => connect_shadowtls_tcp(factory, target).await?,
        })
    }

    /// # Cancel safety
    ///
    /// cancel-safe: drops the half-built handshake and closes `transport` on cancellation.
    pub async fn connect_over<S>(&self, transport: S, target: &str) -> io::Result<Box<dyn AsyncIo>>
    where
        S: AsyncRead + AsyncWrite + Unpin + Send + 'static,
    {
        Ok(match self {
            Self::Trojan(config) => Box::new(connect_trojan_tcp_over(config, transport, target).await?),
            Self::AnyTls(hop) => Box::new(connect_anytls_tcp_over(hop, transport, target).await?),
            Self::Shadowsocks(factory) => Box::new(connect_shadowsocks_tcp_over(factory, transport, target).await?),
            Self::ShadowTls(factory) => connect_shadowtls_tcp_over(factory, transport, target).await?,
        })
    }

    pub fn cancel(&self) {
        if let Self::AnyTls(hop) = self {
            hop.cancel();
        }
    }

    /// # Cancel safety
    ///
    /// cancel-safe: the AnyTLS hop retains unfinished joins and a repeated shutdown resumes cleanup.
    pub async fn shutdown(&self) -> io::Result<()> {
        match self {
            Self::AnyTls(hop) => hop.shutdown().await,
            Self::Trojan(_) | Self::Shadowsocks(_) | Self::ShadowTls(_) => Ok(()),
        }
    }
}
