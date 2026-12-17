use std::io;
use std::sync::Arc;

use ripdpi_relay_tls_transports::SocketProtectionPolicy;
use ripdpi_xhttp::XhttpSocketProtector;

use crate::backend::RelayBackend;
use crate::backend::builder::{BuildContext, builders};
use crate::config::ResolvedRelayRuntimeConfig;
use crate::runtime_validation::{parse_outbound_bind_ip, pool_config_for_backend};
use crate::telemetry::QuicMigrationTelemetryState;
use crate::transport_descriptor::relay_transport_registration;

/// Build the in-process [`RelayBackend`] for `config`.
///
/// Dispatch is by `relay_kind`: the [`relay_transport_registration`] for the
/// config's kind supplies the backend builder. A kind with no registration
/// (`"off"`, an unknown kind) or no builder (the NaiveProxy subprocess-fallback
/// kind) yields `RelayBackend::Unsupported` — the relay then runs out-of-process
/// or fails fast, exactly as before this dispatch moved onto the registry.
#[cfg(test)]
pub(crate) async fn build_backend(config: &ResolvedRelayRuntimeConfig) -> io::Result<RelayBackend> {
    build_backend_with_socket_protector(config, None).await
}

pub(crate) async fn build_backend_with_socket_protector(
    config: &ResolvedRelayRuntimeConfig,
    protector: Option<Arc<dyn ripdpi_relay_tls_transports::ProtectCallback>>,
) -> io::Result<RelayBackend> {
    let socket_protection = config.common.socket_protection.policy(protector);
    let socket_protector = match &socket_protection {
        SocketProtectionPolicy::Inactive => None,
        SocketProtectionPolicy::VpnRequired(protector) => Some(XhttpSocketProtector::Vpn(Arc::clone(protector))),
    };
    let outbound_bind_ip = parse_outbound_bind_ip(&config.common.outbound_bind_ip)?;
    let masque_ech_config =
        builders::resolve_masque_ech_before_build(config, outbound_bind_ip, &socket_protection).await?;
    let context = BuildContext {
        outbound_bind_ip,
        socket_protector,
        socket_protection,
        pool_config: pool_config_for_backend(config),
        quic_migration: QuicMigrationTelemetryState::default(),
        masque_ech_config,
    };

    match relay_transport_registration(config.kind_id()).and_then(|registration| registration.builder) {
        Some(build) => build(config, &context),
        None => Ok(RelayBackend::Unsupported { kind: config.kind_id().to_string() }),
    }
}
