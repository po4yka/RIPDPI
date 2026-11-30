use tokio::io::{AsyncRead, AsyncWrite};

mod chain;
mod hysteria2;
mod masque;
mod shadowtls;
mod tor;
mod tuic;
mod vless;
mod xhttp;

pub(crate) trait AsyncIo: AsyncRead + AsyncWrite + Unpin + Send {}
impl<T> AsyncIo for T where T: AsyncRead + AsyncWrite + Unpin + Send {}
pub(crate) type BoxedIo = Box<dyn AsyncIo>;

pub(crate) use chain::{ChainHopConnector, ChainRelaySessionFactory};
pub(crate) use hysteria2::{Hysteria2Session, Hysteria2SessionFactory};
pub(crate) use masque::{MasqueSession, MasqueSessionFactory};
pub(crate) use ripdpi_relay_tls_transports::{
    AnyTlsSession, AnyTlsSessionFactory, AnyTlsUdpSession, MieruSessionFactory, ShadowTlsSessionFactory,
    ShadowsocksSession, ShadowsocksSessionFactory, ShadowsocksUdpSession, SnellSessionFactory, SshSessionFactory,
    TrojanSession, TrojanSessionFactory, TrojanUdpSession,
};
pub(crate) use shadowtls::classify_shadowtls_handshake_error;
pub(crate) use tor::{TorBridgePtRelayConfig, TorPluggableTransportConfig, TorRelayBackend};
pub(crate) use tuic::{TuicSession, TuicSessionFactory};
pub(crate) use vless::{VlessRealitySession, VlessRealitySessionFactory};
pub(crate) use xhttp::{XhttpSession, XhttpSessionFactory, XhttpSessionMode};
