use ripdpi_relay_tls_transports::{SocketProtectionPolicy, TlsChainHop};
use std::io;
use std::net::IpAddr;

use crate::backend::builder::BuildContext;
use crate::backend::builder::builders::common::{parse_pin, required_secret, salamander_key, vless_reality_config};
use crate::backend::{PooledRelayBackend, RelayBackend};
use crate::config::{ChainRelayConfig, RelayBackendConfig, ResolvedChainRelayHopConfig, ResolvedRelayRuntimeConfig};
use crate::protocols::{ChainHopConnector, ChainRelaySessionFactory};
use crate::telemetry::{ChainHopTelemetryState, QuicMigrationTelemetryState};

pub(crate) fn build(config: &ResolvedRelayRuntimeConfig, context: &BuildContext) -> io::Result<RelayBackend> {
    let RelayBackendConfig::ChainRelay(chain) = &config.backend else {
        return Err(io::Error::new(io::ErrorKind::InvalidInput, "expected chain relay config"));
    };

    let ordered = chain.ordered_hops();
    ChainRelayConfig::validate_hop_count(ordered.len())?;
    let last_index = ordered.len() - 1;

    // Fold the ordered hop list into one connector per hop. Only the entry hop
    // (index 0) may carry the outbound bind IP — the relay data plane's
    // protect-equivalent — and only it opens a real outbound socket; every later
    // hop tunnels through the prior hop and is built without a bind IP so it can
    // never silently open an unbound, TUN-routed socket. The exit hop (last
    // index) additionally rejects QUIC-only kinds, which cannot terminate a
    // chain because nothing can tunnel through them.
    let hops = ordered
        .iter()
        .enumerate()
        .map(|(index, hop)| {
            let position = HopPosition::new(index, last_index);
            chain_hop_connector(
                hop,
                position,
                context.outbound_bind_ip,
                context.socket_protection.clone(),
                context.quic_migration.clone(),
            )
        })
        .collect::<io::Result<Vec<_>>>()?;

    let telemetry = ChainHopTelemetryState::new(ordered.len());
    let backend = PooledRelayBackend::new(
        ChainRelaySessionFactory {
            hops,
            outbound_bind_ip: context.outbound_bind_ip,
            telemetry: telemetry.clone(),
            vless_session_limiter: ripdpi_vless::VlessRealityCarrierLimiter::default(),
        },
        context.pool_config,
        None,
    );

    Ok(RelayBackend::ChainRelay { backend, telemetry })
}

/// A hop's position within the ordered chain, used for role-specific validation
/// and diagnostics labels.
#[derive(Clone, Copy)]
struct HopPosition {
    index: usize,
    last_index: usize,
}

impl HopPosition {
    fn new(index: usize, last_index: usize) -> Self {
        Self { index, last_index }
    }

    fn is_entry(self) -> bool {
        self.index == 0
    }

    fn is_exit(self) -> bool {
        self.index == self.last_index
    }

    /// Human-readable label for error messages: `entry`, `exit`, or `hop N`.
    fn label(self) -> String {
        if self.is_entry() {
            "entry".to_string()
        } else if self.is_exit() {
            "exit".to_string()
        } else {
            format!("hop {}", self.index)
        }
    }
}

fn chain_hop_connector(
    hop: &ResolvedChainRelayHopConfig,
    position: HopPosition,
    outbound_bind_ip: Option<IpAddr>,
    socket_protection: SocketProtectionPolicy,
    quic_migration: QuicMigrationTelemetryState,
) -> io::Result<ChainHopConnector> {
    let label = position.label();
    // Per-hop finalmask parses on the wire but no chain transport consumes it:
    // finalmask applies only to single-hop xhttp-capable kinds via their common
    // section. Accepting it here would silently drop the setting — fail closed.
    if !hop.finalmask.r#type.trim().is_empty() && hop.finalmask.r#type != "off" {
        return Err(io::Error::new(
            io::ErrorKind::InvalidInput,
            format!(
                "chain {label}: per-hop finalmask is not supported; configure finalmask on an xhttp-capable single-hop relay kind"
            ),
        ));
    }
    // Only the entry hop creates a real outbound socket, so only it may carry an
    // outbound bind IP. Hand `None` to every later hop's factory.
    let hop_bind_ip = if position.is_entry() { outbound_bind_ip } else { None };
    let hop_socket_protection = if position.is_entry() { socket_protection } else { SocketProtectionPolicy::Inactive };

    match hop.kind.as_str() {
        "vless_reality" => {
            resolved_hop_vless_reality_config(hop, &label, hop_socket_protection).map(ChainHopConnector::VlessReality)
        }
        "masque" => resolved_hop_masque_config(hop, &label, hop_socket_protection).map(ChainHopConnector::Masque),
        "trojan" => resolved_hop_trojan_config(hop, &label, hop_bind_ip, hop_socket_protection)
            .map(|config| ChainHopConnector::Tls(TlsChainHop::Trojan(config))),
        "anytls" => resolved_hop_anytls_config(hop, &label, hop_bind_ip, hop_socket_protection)
            .and_then(ripdpi_relay_tls_transports::AnyTlsChainHop::new)
            .map(|hop| ChainHopConnector::Tls(TlsChainHop::AnyTls(hop))),
        "shadowsocks" => resolved_hop_shadowsocks_factory(hop, &label, hop_bind_ip, hop_socket_protection)
            .map(|factory| ChainHopConnector::Tls(TlsChainHop::Shadowsocks(factory))),
        "shadowtls_v3" => resolved_hop_shadowtls_factory(hop, &label, hop_bind_ip, hop_socket_protection)
            .map(|factory| ChainHopConnector::Tls(TlsChainHop::ShadowTls(factory))),
        "hysteria2" => {
            reject_quic_non_entry(position, &label, "Hysteria2")?;
            resolved_hop_hysteria2_factory(hop, &label, hop_socket_protection, quic_migration)
                .map(ChainHopConnector::Hysteria2)
        }
        "tuic_v5" => {
            reject_quic_non_entry(position, &label, "TUIC")?;
            resolved_hop_tuic_factory(hop, &label, hop_bind_ip, hop_socket_protection, quic_migration)
                .map(ChainHopConnector::Tuic)
        }
        other => Err(io::Error::new(
            io::ErrorKind::InvalidInput,
            format!("chain {label}: resolved hop kind {other} is not supported by chain relay"),
        )),
    }
}

/// QUIC-only kinds can serve only as the entry hop: nothing can tunnel through
/// a QUIC datagram session, so they cannot be an intermediate or exit hop.
fn reject_quic_non_entry(position: HopPosition, label: &str, kind: &str) -> io::Result<()> {
    if position.is_entry() {
        return Ok(());
    }
    Err(io::Error::new(
        io::ErrorKind::InvalidInput,
        format!("chain {label}: {kind} can only be the entry hop of a chain"),
    ))
}

fn resolved_hop_vless_reality_config(
    hop: &ResolvedChainRelayHopConfig,
    label: &str,
    socket_protection: SocketProtectionPolicy,
) -> io::Result<ripdpi_vless::config::VlessRealityConfig> {
    if hop.kind != "vless_reality" {
        return Err(io::Error::new(
            io::ErrorKind::InvalidInput,
            format!("chain {label}: resolved hop kind {} is not supported by the fixed VLESS chain runtime", hop.kind),
        ));
    }
    if hop.vless_transport != "reality_tcp" {
        return Err(io::Error::new(
            io::ErrorKind::InvalidInput,
            format!(
                "chain {label}: resolved VLESS hop transport {} is not supported by chain relay",
                hop.vless_transport
            ),
        ));
    }
    let mut config = vless_reality_config(
        &hop.server,
        hop.server_port,
        hop.vless_uuid.as_deref().unwrap_or_default(),
        &hop.server_name,
        &hop.reality_public_key,
        &hop.reality_short_id,
        &hop.vless_flow,
        &hop.tls_fingerprint_profile,
    )
    .map_err(|error| io::Error::new(io::ErrorKind::InvalidInput, format!("chain {label}: {error}")))?;
    config.socket_protection = socket_protection;
    Ok(config)
}

fn resolved_hop_masque_config(
    hop: &ResolvedChainRelayHopConfig,
    label: &str,
    socket_protection: SocketProtectionPolicy,
) -> io::Result<ripdpi_masque::config::MasqueConfig> {
    if hop.masque_url.trim().is_empty() {
        return Err(io::Error::new(io::ErrorKind::InvalidInput, format!("chain {label}: MASQUE URL is required")));
    }
    let tcp_protocol = ripdpi_masque::config::MasqueTcpProtocol::from_wire(&hop.masque_tcp_protocol)
        .map_err(|error| io::Error::new(error.kind(), format!("chain {label}: {error}")))?;
    if tcp_protocol == ripdpi_masque::config::MasqueTcpProtocol::Http3 {
        return Err(io::Error::new(
            io::ErrorKind::Unsupported,
            format!("chain {label}: masque_h3_tcp_unsupported; select HTTP/2 classic CONNECT"),
        ));
    }
    Ok(ripdpi_masque::config::MasqueConfig {
        socket_protection,
        url: hop.masque_url.clone(),
        proxy_socket_addr: None,
        tcp_protocol,
        use_http2_fallback: hop.masque_use_http2_fallback,
        auth_mode: hop.masque_auth_mode.clone(),
        auth_token: hop.masque_auth_token.clone(),
        client_certificate_chain_pem: hop.masque_client_certificate_chain_pem.clone(),
        client_private_key_pem: hop.masque_client_private_key_pem.clone(),
        cloudflare_geohash_header: hop.masque_cloudflare_geohash_header.clone(),
        privacy_pass_provider_url: hop.masque_privacy_pass_provider_url.clone(),
        privacy_pass_provider_auth_token: hop.masque_privacy_pass_provider_auth_token.clone(),
        tls_fingerprint_profile: hop.tls_fingerprint_profile.clone(),
        root_certificate_pem: super::masque::trimmed_root_certificate_pem(hop.masque_root_certificate_pem.as_deref()),
        quic_bind_low_port: false,
        quic_migrate_after_handshake: false,
        ech_config: None,
    })
}

fn resolved_hop_trojan_config(
    hop: &ResolvedChainRelayHopConfig,
    label: &str,
    outbound_bind_ip: Option<IpAddr>,
    socket_protection: SocketProtectionPolicy,
) -> io::Result<ripdpi_relay_tls_transports::TrojanClientConfig> {
    let server_port = u16::try_from(hop.server_port).map_err(|_| {
        io::Error::new(io::ErrorKind::InvalidInput, format!("chain {label}: Trojan server port must fit u16"))
    })?;
    let password = required_secret(hop.trojan_password.as_deref(), "Trojan password")
        .map_err(|error| io::Error::new(error.kind(), format!("chain {label}: {error}")))?
        .to_string();
    Ok(ripdpi_relay_tls_transports::TrojanClientConfig {
        server_host: hop.server.clone(),
        server_port,
        server_name: hop.server_name.clone(),
        password,
        tls_fingerprint_profile: hop.tls_fingerprint_profile.clone(),
        root_certificate_pem: hop.trojan_root_certificate_pem.clone(),
        socket_protection,
        outbound_bind_ip,
    })
}

fn resolved_hop_anytls_config(
    hop: &ResolvedChainRelayHopConfig,
    label: &str,
    outbound_bind_ip: Option<IpAddr>,
    socket_protection: SocketProtectionPolicy,
) -> io::Result<ripdpi_relay_tls_transports::AnyTlsClientConfig> {
    let server_port = u16::try_from(hop.server_port).map_err(|_| {
        io::Error::new(io::ErrorKind::InvalidInput, format!("chain {label}: AnyTLS server port must fit u16"))
    })?;
    let password = required_secret(hop.anytls_password.as_deref(), "AnyTLS password")
        .map_err(|error| io::Error::new(error.kind(), format!("chain {label}: {error}")))?
        .to_string();
    Ok(ripdpi_relay_tls_transports::AnyTlsClientConfig {
        server_host: hop.server.clone(),
        server_port,
        server_name: hop.server_name.clone(),
        password,
        tls_fingerprint_profile: hop.tls_fingerprint_profile.clone(),
        root_certificate_pem: hop.anytls_root_certificate_pem.clone(),
        certificate_pin_sha256: parse_pin(
            hop.anytls_certificate_pin_sha256.as_deref(),
            &format!("chain {label}: AnyTLS"),
        )?,
        client_name: "ripdpi-anytls/0.1.0".to_string(),
        socket_protection,
        outbound_bind_ip,
    })
}

fn resolved_hop_shadowsocks_factory(
    hop: &ResolvedChainRelayHopConfig,
    label: &str,
    outbound_bind_ip: Option<IpAddr>,
    socket_protection: SocketProtectionPolicy,
) -> io::Result<ripdpi_relay_tls_transports::ShadowsocksSessionFactory> {
    let server_port = u16::try_from(hop.server_port).map_err(|_| {
        io::Error::new(io::ErrorKind::InvalidInput, format!("chain {label}: Shadowsocks server port must fit u16"))
    })?;
    let method = hop.shadowsocks_method.clone().ok_or_else(|| {
        io::Error::new(io::ErrorKind::InvalidInput, format!("chain {label}: Shadowsocks method is required"))
    })?;
    let password = hop.shadowsocks_password.clone().ok_or_else(|| {
        io::Error::new(io::ErrorKind::InvalidInput, format!("chain {label}: Shadowsocks password is required"))
    })?;
    ripdpi_relay_tls_transports::ShadowsocksSessionFactory::new(
        hop.server.clone(),
        server_port,
        method,
        password,
        outbound_bind_ip,
        socket_protection,
    )
    .map_err(|error| io::Error::new(error.kind(), format!("chain {label}: {error}")))
}

fn resolved_hop_shadowtls_factory(
    hop: &ResolvedChainRelayHopConfig,
    label: &str,
    outbound_bind_ip: Option<IpAddr>,
    socket_protection: SocketProtectionPolicy,
) -> io::Result<ripdpi_relay_tls_transports::ShadowTlsSessionFactory> {
    let inner = hop.shadow_tls_inner.as_ref().ok_or_else(|| {
        io::Error::new(io::ErrorKind::InvalidInput, format!("chain {label}: ShadowTLS inner relay config is required"))
    })?;
    let password = super::shadowtls::validate_inner_relay(inner)
        .and_then(|()| required_secret(hop.shadow_tls_password.as_deref(), "ShadowTLS password"))
        .map_err(|error| io::Error::new(error.kind(), format!("chain {label}: {error}")))?
        .to_string();
    Ok(ripdpi_relay_tls_transports::ShadowTlsSessionFactory {
        client_config: ripdpi_relay_tls_transports::ShadowTlsClientConfig {
            password,
            server_name: hop.server_name.clone(),
            inner_profile_id: hop.shadow_tls_inner_profile_id.clone(),
            socket_protection,
            outbound_bind_ip,
        },
        outer_server: hop.server.clone(),
        outer_server_port: hop.server_port,
        inner: ripdpi_relay_tls_transports::ShadowTlsInnerConfig {
            kind: inner.kind.clone(),
            server: inner.server.clone(),
            server_port: inner.server_port,
            server_name: inner.server_name.clone(),
            reality_public_key: inner.reality_public_key.clone(),
            reality_short_id: inner.reality_short_id.clone(),
            vless_flow: inner.vless_flow.clone(),
            vless_transport: inner.vless_transport.clone(),
            xhttp_mode: inner.xhttp_mode.clone(),
            vless_uuid: inner.vless_uuid.clone(),
            tls_fingerprint_profile: inner.tls_fingerprint_profile.clone(),
        },
    })
}

fn resolved_hop_hysteria2_factory(
    hop: &ResolvedChainRelayHopConfig,
    label: &str,
    socket_protection: SocketProtectionPolicy,
    quic_migration: QuicMigrationTelemetryState,
) -> io::Result<crate::protocols::Hysteria2SessionFactory> {
    let password = hop.hysteria_password.as_ref().filter(|value| !value.trim().is_empty()).ok_or_else(|| {
        io::Error::new(io::ErrorKind::InvalidInput, format!("chain {label}: Hysteria2 password is required"))
    })?;
    let mut config =
        ripdpi_hysteria2::Config::from_parts(password.clone(), &hop.server, hop.server_port, hop.server_name.clone())
            .map_err(|error| io::Error::new(io::ErrorKind::InvalidInput, format!("chain {label}: {error}")))?;
    config.port_hopping = ripdpi_hysteria2::PortHoppingConfig::from_wire(
        hop.hysteria_port_hop_ports.as_deref(),
        hop.hysteria_port_hop_interval_millis,
        hop.hysteria_port_hop_interval_max_millis,
    )
    .map_err(|error| io::Error::new(io::ErrorKind::InvalidInput, error))?;
    config.insecure = hop.hysteria_insecure;
    config.pin_sha256 = hop
        .hysteria_pin_sha256
        .as_deref()
        .map(ripdpi_hysteria2::parse_certificate_pin_sha256)
        .transpose()
        .map_err(|error| io::Error::new(io::ErrorKind::InvalidInput, error))?;
    config.salamander_key = salamander_key(hop.hysteria_salamander_key.as_deref())
        .map_err(|error| io::Error::new(error.kind(), format!("chain {label}: {error}")))?;
    config.quic_bind_low_port = false;
    config.quic_migrate_after_handshake = false;
    config.socket_protection = socket_protection;
    Ok(crate::protocols::Hysteria2SessionFactory { config, migration: quic_migration })
}

fn resolved_hop_tuic_factory(
    hop: &ResolvedChainRelayHopConfig,
    label: &str,
    outbound_bind_ip: Option<IpAddr>,
    socket_protection: SocketProtectionPolicy,
    quic_migration: QuicMigrationTelemetryState,
) -> io::Result<crate::protocols::TuicSessionFactory> {
    if hop.tuic_zero_rtt {
        return Err(io::Error::new(io::ErrorKind::Unsupported, format!("chain {label}: TUIC 0-RTT is not supported")));
    }
    let server_port = u16::try_from(hop.server_port).map_err(|_| {
        io::Error::new(io::ErrorKind::InvalidInput, format!("chain {label}: TUIC server port must fit u16"))
    })?;
    let uuid = required_secret(hop.tuic_uuid.as_deref(), "TUIC UUID")
        .map_err(|error| io::Error::new(error.kind(), format!("chain {label}: {error}")))?
        .to_string();
    let password = required_secret(hop.tuic_password.as_deref(), "TUIC password")
        .map_err(|error| io::Error::new(error.kind(), format!("chain {label}: {error}")))?
        .to_string();
    Ok(crate::protocols::TuicSessionFactory {
        config: ripdpi_tuic::Config {
            server: hop.server.clone(),
            server_port: i32::from(server_port),
            server_name: hop.server_name.clone(),
            uuid,
            password,
            zero_rtt: hop.tuic_zero_rtt,
            congestion_control: hop.tuic_congestion_control.clone(),
            udp_enabled: false,
            quic_bind_low_port: false,
            quic_migrate_after_handshake: false,
            socket_protection,
            outbound_bind_ip,
            keepalive_interval_ms: 0,
            root_certificate_pem: hop
                .tuic_root_certificate_pem
                .as_deref()
                .map(str::trim)
                .filter(|pem| !pem.is_empty())
                .map(str::to_owned),
            alpn: hop.tuic_alpn.clone(),
        },
        migration: quic_migration,
    })
}

#[cfg(test)]
mod credential_tests {
    use super::*;
    use crate::config::ResolvedChainRelayHopConfig;

    fn hop(kind: &str) -> ResolvedChainRelayHopConfig {
        ResolvedChainRelayHopConfig { kind: kind.to_string(), ..ResolvedChainRelayHopConfig::default() }
    }

    #[test]
    fn chain_hysteria_json_preserves_policy_and_tls_into_factory() {
        let wire = serde_json::json!({
            "kind": "hysteria2", "server": "peer.example", "serverPort": 443,
            "serverName": "peer.example", "tlsFingerprintProfile": "chrome_stable",
            "hysteriaPassword": "fixture-auth", "hysteriaSalamanderKey": "fixture-obfs",
            "hysteriaInsecure": true, "hysteriaPinSha256": "ab".repeat(32),
            "hysteriaPortHopPorts": "443,5000-5002", "hysteriaPortHopIntervalMillis": 5000,
            "hysteriaPortHopIntervalMaxMillis": 5500
        });
        let hop: ResolvedChainRelayHopConfig = serde_json::from_value(wire).expect("chain wire");
        let factory = resolved_hop_hysteria2_factory(
            &hop,
            "entry",
            SocketProtectionPolicy::Inactive,
            QuicMigrationTelemetryState::default(),
        )
        .expect("chain factory");
        let policy = factory.config.port_hopping.as_ref().expect("hopping policy");
        assert_eq!(policy.ports(), &[443, 5000, 5001, 5002]);
        assert!(policy.window().is_randomized());
        assert!(factory.config.insecure);
        assert_eq!(factory.config.pin_sha256, Some([0xab; 32]));
        assert_eq!(factory.config.salamander_key.as_deref(), Some("fixture-obfs"));
        let mut short_key = hop.clone();
        short_key.hysteria_salamander_key = Some("abc".to_owned());
        assert!(
            resolved_hop_hysteria2_factory(
                &short_key,
                "entry",
                SocketProtectionPolicy::Inactive,
                QuicMigrationTelemetryState::default()
            )
            .is_err()
        );
        let mut invalid = hop;
        invalid.hysteria_port_hop_interval_max_millis = Some(4999);
        assert!(
            resolved_hop_hysteria2_factory(
                &invalid,
                "entry",
                SocketProtectionPolicy::Inactive,
                QuicMigrationTelemetryState::default()
            )
            .is_err()
        );
    }

    #[test]
    fn chain_masque_json_root_certificate_reaches_config() {
        let wire = serde_json::json!({
            "kind": "masque", "server": "peer.example", "serverPort": 443, "tlsFingerprintProfile": "chrome_stable",
            "masqueUrl": "https://peer.example/.well-known/masque/tcp/",
            "masqueRootCertificatePem": " pem-body "
        });
        let hop: ResolvedChainRelayHopConfig = serde_json::from_value(wire).expect("chain wire");
        let config = resolved_hop_masque_config(&hop, "entry", SocketProtectionPolicy::Inactive).expect("masque hop");
        assert_eq!(config.root_certificate_pem.as_deref(), Some("pem-body"));
    }

    #[test]
    fn chain_tuic_json_root_certificate_reaches_factory() {
        let wire = serde_json::json!({
            "kind": "tuic_v5", "server": "peer.example", "serverPort": 443,
            "serverName": "peer.example", "tlsFingerprintProfile": "chrome_stable", "tuicUuid": "00000000-0000-0000-0000-000000000000",
            "tuicPassword": "fixture-pass", "tuicRootCertificatePem": "pem-body", "tuicAlpn": ["tuic"]
        });
        let hop: ResolvedChainRelayHopConfig = serde_json::from_value(wire).expect("chain wire");
        let factory = resolved_hop_tuic_factory(
            &hop,
            "entry",
            None,
            SocketProtectionPolicy::Inactive,
            QuicMigrationTelemetryState::default(),
        )
        .expect("chain factory");
        assert_eq!(factory.config.root_certificate_pem.as_deref(), Some("pem-body"));
        assert_eq!(factory.config.alpn, ["tuic"]);
    }

    #[test]
    fn chain_trojan_hop_rejects_missing_password() {
        let Err(error) = resolved_hop_trojan_config(&hop("trojan"), "entry", None, SocketProtectionPolicy::Inactive)
        else {
            panic!("missing Trojan hop password must be rejected");
        };
        assert_eq!(error.kind(), io::ErrorKind::InvalidInput);
        assert!(
            error.to_string().contains("chain entry") && error.to_string().contains("Trojan password is required"),
            "unexpected error: {error}"
        );
    }

    #[test]
    fn chain_anytls_hop_rejects_blank_password() {
        let mut anytls = hop("anytls");
        anytls.anytls_password = Some("   ".to_string());
        let Err(error) = resolved_hop_anytls_config(&anytls, "hop 1", None, SocketProtectionPolicy::Inactive) else {
            panic!("a blank AnyTLS hop password is a misconfiguration, not a credential");
        };
        assert_eq!(error.kind(), io::ErrorKind::InvalidInput);
        assert!(error.to_string().contains("AnyTLS password is required"), "unexpected error: {error}");
    }

    #[test]
    fn chain_shadowtls_hop_rejects_missing_password() {
        let mut inner = hop("shadowtls_v3");
        inner.shadow_tls_inner = Some(crate::config::ResolvedShadowTlsInnerRelayConfig {
            kind: "vless_reality".to_string(),
            profile_id: "inner-vless".to_string(),
            server: "inner.example".to_string(),
            server_port: 443,
            server_name: "inner.example".to_string(),
            reality_public_key: String::new(),
            reality_short_id: String::new(),
            vless_flow: "xtls-rprx-vision".to_string(),
            vless_transport: "reality_tcp".to_string(),
            xhttp_mode: "auto".to_string(),
            vless_uuid: Some("00000000-0000-0000-0000-000000000000".to_string()),
            tls_fingerprint_profile: "chrome_stable".to_string(),
        });
        let Err(error) = resolved_hop_shadowtls_factory(&inner, "exit", None, SocketProtectionPolicy::Inactive) else {
            panic!("missing ShadowTLS hop password must be rejected");
        };
        assert_eq!(error.kind(), io::ErrorKind::InvalidInput);
        assert!(error.to_string().contains("ShadowTLS password is required"), "unexpected error: {error}");
    }

    #[test]
    fn chain_shadowtls_hop_rejects_unsupported_inner_relay() {
        for (kind, transport) in [("vless_reality", "grpc"), ("trojan", "reality_tcp")] {
            let mut inner = hop("shadowtls_v3");
            inner.shadow_tls_password = Some("secret".to_string());
            inner.shadow_tls_inner = Some(crate::config::ResolvedShadowTlsInnerRelayConfig {
                kind: kind.to_string(),
                profile_id: "inner-vless".to_string(),
                server: "inner.example".to_string(),
                server_port: 443,
                server_name: "inner.example".to_string(),
                reality_public_key: String::new(),
                reality_short_id: String::new(),
                vless_flow: "xtls-rprx-vision".to_string(),
                vless_transport: transport.to_string(),
                xhttp_mode: "auto".to_string(),
                vless_uuid: Some("00000000-0000-0000-0000-000000000000".to_string()),
                tls_fingerprint_profile: "chrome_stable".to_string(),
            });
            let Err(error) = resolved_hop_shadowtls_factory(&inner, "exit", None, SocketProtectionPolicy::Inactive)
            else {
                panic!("unsupported ShadowTLS inner relay ({kind}/{transport}) must be rejected");
            };
            assert_eq!(error.kind(), io::ErrorKind::Unsupported);
            assert!(error.to_string().starts_with("chain exit: "), "unexpected error: {error}");
        }
    }

    #[test]
    fn chain_tuic_hop_rejects_missing_uuid_and_password() {
        let missing_uuid = resolved_hop_tuic_factory(
            &hop("tuic_v5"),
            "entry",
            None,
            SocketProtectionPolicy::Inactive,
            QuicMigrationTelemetryState::default(),
        );
        let Err(missing_uuid) = missing_uuid else {
            panic!("missing TUIC hop UUID must be rejected");
        };
        assert!(missing_uuid.to_string().contains("TUIC UUID is required"), "expected missing TUIC UUID error");

        let mut no_password = hop("tuic_v5");
        no_password.tuic_uuid = Some("00000000-0000-0000-0000-000000000000".to_string());
        let missing_password = resolved_hop_tuic_factory(
            &no_password,
            "entry",
            None,
            SocketProtectionPolicy::Inactive,
            QuicMigrationTelemetryState::default(),
        );
        let Err(missing_password) = missing_password else {
            panic!("missing TUIC hop password must be rejected");
        };
        assert!(
            missing_password.to_string().contains("TUIC password is required"),
            "expected missing TUIC password error"
        );
    }

    #[test]
    fn chain_tuic_hop_rejects_unsupported_zero_rtt() {
        let mut hop = hop("tuic_v5");
        hop.server_port = 443;
        hop.tuic_uuid = Some("00000000-0000-0000-0000-000000000000".to_string());
        hop.tuic_password = Some("secret".to_string());
        hop.tuic_zero_rtt = true;
        let Err(error) = resolved_hop_tuic_factory(
            &hop,
            "entry",
            None,
            SocketProtectionPolicy::Inactive,
            QuicMigrationTelemetryState::default(),
        ) else {
            panic!("unsupported early data must not build a usable hop");
        };
        assert_eq!(error.kind(), io::ErrorKind::Unsupported);
        assert!(error.to_string().contains("chain entry") && error.to_string().contains("TUIC 0-RTT"));
    }

    #[test]
    fn chain_hop_rejects_per_hop_finalmask_instead_of_dropping_it() {
        let mut hop = hop("trojan");
        hop.finalmask.r#type = "noise".to_string();
        let Err(error) = chain_hop_connector(
            &hop,
            HopPosition::new(0, 0),
            None,
            SocketProtectionPolicy::Inactive,
            QuicMigrationTelemetryState::default(),
        ) else {
            panic!("per-hop finalmask is dead config and must fail closed");
        };
        assert_eq!(io::ErrorKind::InvalidInput, error.kind());
        assert!(error.to_string().contains("per-hop finalmask"), "unexpected error: {error}");
    }

    #[test]
    fn chain_hop_proxy_target_brackets_an_ipv6_server() {
        let hops = [
            ResolvedChainRelayHopConfig { trojan_password: Some("secret".to_string()), ..hop("trojan") },
            ResolvedChainRelayHopConfig {
                shadowsocks_method: Some("aes-256-gcm".to_string()),
                shadowsocks_password: Some("secret".to_string()),
                ..hop("shadowsocks")
            },
            ResolvedChainRelayHopConfig {
                server_name: "exit.example".to_string(),
                reality_public_key: local_network_fixture::reality_fixture_public_key(),
                vless_flow: "none".to_string(),
                vless_uuid: Some("11111111-1111-1111-1111-111111111111".to_string()),
                ..hop("vless_reality")
            },
        ];
        for hop in hops {
            let hop = ResolvedChainRelayHopConfig { server: "2001:db8::1".to_string(), server_port: 443, ..hop };
            let connector = chain_hop_connector(
                &hop,
                HopPosition::new(1, 1),
                None,
                SocketProtectionPolicy::Inactive,
                QuicMigrationTelemetryState::default(),
            )
            .unwrap_or_else(|error| panic!("{} hop builds: {error}", hop.kind));

            assert_eq!(connector.proxy_target().expect("proxy target"), "[2001:db8::1]:443", "{}", hop.kind);
        }
    }
}
