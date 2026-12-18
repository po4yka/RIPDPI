use std::io;

use crate::backend::builder::BuildContext;
use crate::backend::builder::builders::common::{parse_pin, required_secret};
use crate::backend::{PooledRelayBackend, RelayBackend};
use crate::config::{RelayBackendConfig, ResolvedRelayRuntimeConfig};
use crate::protocols::AnyTlsSessionFactory;

pub(crate) fn build(config: &ResolvedRelayRuntimeConfig, context: &BuildContext) -> io::Result<RelayBackend> {
    let RelayBackendConfig::AnyTls(anytls) = &config.backend else {
        return Err(io::Error::new(io::ErrorKind::InvalidInput, "expected AnyTLS config"));
    };
    let server_port = u16::try_from(config.common.server_port)
        .map_err(|_| io::Error::new(io::ErrorKind::InvalidInput, "AnyTLS server port must fit u16"))?;
    let password = required_secret(anytls.password.as_deref(), "AnyTLS password")?.to_string();
    let certificate_pin_sha256 = parse_pin(anytls.certificate_pin_sha256.as_deref(), "AnyTLS")?;
    Ok(RelayBackend::AnyTls(PooledRelayBackend::new(
        AnyTlsSessionFactory::new(ripdpi_relay_tls_transports::AnyTlsClientConfig {
            server_host: config.common.server.clone(),
            server_port,
            server_name: config.common.server_name.clone(),
            password,
            tls_fingerprint_profile: config.common.tls_fingerprint_profile.clone(),
            root_certificate_pem: anytls.root_certificate_pem.clone(),
            certificate_pin_sha256,
            client_name: "ripdpi-anytls/0.1.0".to_string(),
            socket_protection: context.socket_protection.clone(),
            outbound_bind_ip: context.outbound_bind_ip,
        }),
        context.pool_config,
        None,
    )))
}

#[cfg(test)]
mod tests {
    use super::*;
    use crate::config::{AnyTlsRelayConfig, CommonRelayConfig, ResolvedRelayFinalmaskConfig};
    use crate::telemetry::QuicMigrationTelemetryState;
    use ripdpi_relay_mux::RelayPoolConfig;

    fn anytls_config(password: Option<String>) -> ResolvedRelayRuntimeConfig {
        ResolvedRelayRuntimeConfig {
            common: CommonRelayConfig {
                enabled: true,
                profile_id: "default".to_string(),
                outbound_bind_ip: String::new(),
                socket_protection: crate::config::SocketProtection::Inactive,
                server: "relay.example".to_string(),
                server_port: 443,
                server_name: "relay.example".to_string(),
                local_socks_host: "127.0.0.1".to_string(),
                local_socks_port: 10_80,
                local_socks_auth: None,
                udp_enabled: true,
                tcp_fallback_enabled: true,
                quic_bind_low_port: false,
                quic_migrate_after_handshake: false,
                tls_fingerprint_profile: "chrome_stable".to_string(),
                finalmask: ResolvedRelayFinalmaskConfig::default(),
            },
            backend: RelayBackendConfig::AnyTls(AnyTlsRelayConfig {
                password,
                root_certificate_pem: None,
                certificate_pin_sha256: None,
            }),
        }
    }

    fn build_context() -> BuildContext {
        BuildContext {
            outbound_bind_ip: None,
            socket_protector: None,
            socket_protection: ripdpi_relay_tls_transports::SocketProtectionPolicy::Inactive,
            pool_config: RelayPoolConfig::default(),
            quic_migration: QuicMigrationTelemetryState::default(),
            masque_ech_config: None,
        }
    }

    #[test]
    fn build_rejects_missing_password() {
        let Err(error) = build(&anytls_config(None), &build_context()) else {
            panic!("missing password must be rejected");
        };
        assert_eq!(error.kind(), io::ErrorKind::InvalidInput);
        assert!(error.to_string().contains("AnyTLS password is required"), "unexpected error: {error}");
    }

    #[test]
    fn build_rejects_blank_password_instead_of_sending_an_empty_secret() {
        let Err(error) = build(&anytls_config(Some(String::new())), &build_context()) else {
            panic!("an empty password is a misconfiguration, not a credential");
        };
        assert_eq!(error.kind(), io::ErrorKind::InvalidInput);
        assert!(error.to_string().contains("AnyTLS password is required"), "unexpected error: {error}");
    }

    #[test]
    fn build_rejects_a_malformed_certificate_pin_and_accepts_a_valid_one() {
        let mut config = anytls_config(Some("pw".to_string()));
        let RelayBackendConfig::AnyTls(anytls) = &mut config.backend else { unreachable!() };
        anytls.certificate_pin_sha256 = Some("not-a-pin".to_string());
        let Err(error) = build(&config, &build_context()) else { panic!("a malformed pin must be rejected") };
        assert_eq!(error.kind(), io::ErrorKind::InvalidInput);
        assert!(error.to_string().contains("certificate pin"), "unexpected error: {error}");

        let RelayBackendConfig::AnyTls(anytls) = &mut config.backend else { unreachable!() };
        anytls.certificate_pin_sha256 = Some("ab".repeat(32));
        assert!(build(&config, &build_context()).is_ok());
    }
}
