pub(crate) mod builders;

use std::net::IpAddr;

use ripdpi_relay_mux::RelayPoolConfig;
use ripdpi_relay_tls_transports::SocketProtectionPolicy;
use ripdpi_xhttp::XhttpSocketProtector;

use crate::telemetry::QuicMigrationTelemetryState;

pub(crate) struct BuildContext {
    pub(crate) outbound_bind_ip: Option<IpAddr>,
    pub(crate) socket_protector: Option<XhttpSocketProtector>,
    pub(crate) socket_protection: SocketProtectionPolicy,
    pub(crate) pool_config: RelayPoolConfig,
    pub(crate) quic_migration: QuicMigrationTelemetryState,
    /// The MASQUE proxy's ECH config, resolved asynchronously before the sync
    /// builder runs; `None` for other kinds or when none is published.
    pub(crate) masque_ech_config: Option<ripdpi_masque::config::OutboundEchConfig>,
}
