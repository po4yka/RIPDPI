#![forbid(unsafe_code)]

mod anytls;
mod chain_hop;
mod mieru;
mod protect;
mod session_registry;
mod shadowsocks;
mod shadowtls;
#[cfg(feature = "snell")]
#[path = "snell/enabled.rs"]
mod snell;
#[cfg(not(feature = "snell"))]
#[path = "snell/disabled.rs"]
mod snell;
mod ssh;
#[cfg(feature = "tor")]
mod tor;
#[cfg(not(feature = "tor"))]
#[path = "tor_disabled.rs"]
mod tor;
mod trojan;
mod util;

pub use anytls::{
    AnyTlsChainHop, AnyTlsClientConfig, AnyTlsSession, AnyTlsSessionFactory, AnyTlsUdpSession,
    parse_certificate_pin_sha256,
};
pub use chain_hop::TlsChainHop;
pub use mieru::{MieruConfig, MieruMux, MieruProtocol, MieruSession, MieruSessionFactory, MieruTrafficPattern};
/// Shared explicit policy re-exported through the relay transport facade so
/// relay-core does not depend on Android callback registry implementation details.
pub use ripdpi_native_protect::{MissingProtector, ProtectCallback, SocketProtectionPolicy};
pub use shadowsocks::{ShadowsocksSession, ShadowsocksSessionFactory, ShadowsocksStream, ShadowsocksUdpSession};
pub use shadowtls::{
    ShadowTlsClientConfig, ShadowTlsInnerConfig, ShadowTlsSessionFactory, is_shadowtls_version_mismatch,
};
pub use snell::{SnellSession, SnellSessionFactory};
pub use ssh::{SshAuth, SshConfig, SshHostKeyPolicy, SshSession, SshSessionFactory};
pub use tor::{TorBridgePtRelayConfig, TorPluggableTransportConfig, TorRelayBackend, TorRelayStream, TorRelayTarget};
pub use trojan::{TrojanClientConfig, TrojanSession, TrojanSessionFactory, TrojanUdpSession};
