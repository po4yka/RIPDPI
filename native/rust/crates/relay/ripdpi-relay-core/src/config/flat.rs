pub(crate) use super::*;
/// The only relay native-config wire schema version this build accepts.
/// Mirrors the Kotlin `RelayNativeConfigSchemaVersion` constant.
pub const SUPPORTED_NATIVE_CONFIG_SCHEMA_VERSION: u32 = 10;

pub(crate) fn default_vless_flow() -> String {
    "xtls-rprx-vision".to_string()
}

pub(crate) fn default_xhttp_mode() -> String {
    "auto".to_string()
}

pub(crate) fn default_vless_transport() -> String {
    "reality_tcp".to_string()
}

fn default_cloudflare_tunnel_mode() -> String {
    "consume_existing".to_string()
}

fn default_masque_tcp_protocol() -> String {
    "http2".to_string()
}

fn default_tuic_congestion_control() -> String {
    "bbr".to_string()
}

fn default_mieru_protocol() -> String {
    "tcp".to_string()
}

fn default_mieru_multiplexing() -> String {
    "middle".to_string()
}

fn default_mieru_handshake() -> String {
    "standard".to_owned()
}
fn is_standard_mieru_handshake(value: &str) -> bool {
    value == "standard"
}

const fn default_mieru_mtu() -> i32 {
    1400
}

// serde invokes the skip predicate with `&field`, so the by-ref signature is
// required despite the copy being cheaper.
#[allow(clippy::trivially_copy_pass_by_ref)]
fn is_zero_i32(value: &i32) -> bool {
    *value == 0
}

fn default_ssh_auth_type() -> String {
    "password".to_string()
}

/// Rejects a `schemaVersion` envelope value this build does not support.
///
pub(crate) fn validate_schema_version(found: u32) -> Result<(), RelayConfigError> {
    if found == SUPPORTED_NATIVE_CONFIG_SCHEMA_VERSION {
        Ok(())
    } else {
        Err(RelayConfigError::UnsupportedSchemaVersion { found })
    }
}

pub(crate) fn validate_required_relay_identity(flat: &FlatResolvedRelayRuntimeConfig) -> Result<(), RelayConfigError> {
    // A half-set or oversized RFC 1929 pair must fail closed, never degrade the listener to NO-AUTH.
    let credential_len_valid = |value: &String| (1..=255).contains(&value.len());
    match (&flat.local_socks_username, &flat.local_socks_password) {
        (None, None) => {}
        (Some(username), Some(password)) if credential_len_valid(username) && credential_len_valid(password) => {}
        _ => return Err(RelayConfigError::InvalidLocalSocksCredentials),
    }
    if flat.kind == "chain_relay" && flat.chain_hops.is_empty() {
        if flat.chain_entry.is_none() {
            return Err(RelayConfigError::MissingResolvedChainHop { role: "entry" });
        }
        if flat.chain_exit.is_none() {
            return Err(RelayConfigError::MissingResolvedChainHop { role: "exit" });
        }
    }
    Ok(())
}

/// Typed relay config error surfaced through the [`ResolvedRelayRuntimeConfig`]
/// deserialize path (wrapped in a `serde` error via `Error::custom`).
///
/// `relay-core` does not depend on `thiserror`, so `Display` / `Error` are
/// implemented by hand for this single-variant enum.
#[derive(Debug, Clone, PartialEq, Eq)]
pub(crate) enum RelayConfigError {
    UnsupportedSchemaVersion { found: u32 },
    MissingResolvedChainHop { role: &'static str },
    InvalidLocalSocksCredentials,
}

impl std::fmt::Display for RelayConfigError {
    fn fmt(&self, formatter: &mut std::fmt::Formatter<'_>) -> std::fmt::Result {
        match self {
            RelayConfigError::UnsupportedSchemaVersion { found } => write!(
                formatter,
                "unsupported native config schemaVersion {found}; this build supports \
                 {SUPPORTED_NATIVE_CONFIG_SCHEMA_VERSION}"
            ),
            RelayConfigError::MissingResolvedChainHop { role } => write!(
                formatter,
                "relay schemaVersion {SUPPORTED_NATIVE_CONFIG_SCHEMA_VERSION} requires resolved chain {role} config with explicit tlsFingerprintProfile"
            ),
            RelayConfigError::InvalidLocalSocksCredentials => formatter.write_str(
                "relay localSocksUsername and localSocksPassword must both be set, each 1..=255 bytes, or both be absent",
            ),
        }
    }
}

impl std::error::Error for RelayConfigError {}

// `deny_unknown_fields` is the wire-contract guard for the Kotlin boundary:
// a misspelled or renamed field must fail closed here instead of silently
// falling back to its default on both sides of the schema-version gate.
#[derive(Clone, Deserialize, Serialize)]
#[serde(rename_all = "camelCase", deny_unknown_fields)]
pub(crate) struct FlatResolvedRelayRuntimeConfig {
    pub schema_version: u32,
    pub enabled: bool,
    pub kind: String,
    pub profile_id: String,
    #[serde(default)]
    pub outbound_bind_ip: String,
    #[serde(default)]
    pub socket_protection: SocketProtection,
    pub server: String,
    pub server_port: i32,
    pub server_name: String,
    #[serde(default)]
    pub reality_public_key: String,
    #[serde(default)]
    pub reality_short_id: String,
    #[serde(default = "default_vless_flow")]
    pub vless_flow: String,
    #[serde(default = "default_vless_transport")]
    pub vless_transport: String,
    #[serde(default)]
    pub xhttp_path: String,
    #[serde(default)]
    pub xhttp_host: String,
    #[serde(default = "default_xhttp_mode")]
    pub xhttp_mode: String,
    #[serde(default, skip_serializing_if = "Option::is_none")]
    pub xhttp_max_connections: Option<usize>,
    #[serde(default)]
    pub vless_mux_protocol: String,
    #[serde(default)]
    pub vless_mux_max_concurrent_streams: u32,
    #[serde(default)]
    pub vless_mux_per_connection_kbps: u32,
    #[serde(default)]
    pub vless_mux_padding_max: u32,
    #[serde(default = "default_cloudflare_tunnel_mode")]
    pub cloudflare_tunnel_mode: String,
    #[serde(default)]
    pub cloudflare_publish_local_origin_url: String,
    #[serde(default)]
    pub cloudflare_credentials_ref: String,
    #[serde(default)]
    pub chain_entry: Option<ResolvedChainRelayHopConfig>,
    #[serde(default)]
    pub chain_entry_server: String,
    #[serde(default)]
    pub chain_entry_port: i32,
    #[serde(default)]
    pub chain_entry_server_name: String,
    #[serde(default)]
    pub chain_entry_public_key: String,
    #[serde(default)]
    pub chain_entry_short_id: String,
    #[serde(default)]
    pub chain_entry_profile_id: String,
    #[serde(default)]
    pub chain_exit: Option<ResolvedChainRelayHopConfig>,
    #[serde(default)]
    pub chain_exit_server: String,
    #[serde(default)]
    pub chain_exit_port: i32,
    #[serde(default)]
    pub chain_exit_server_name: String,
    #[serde(default)]
    pub chain_exit_public_key: String,
    #[serde(default)]
    pub chain_exit_short_id: String,
    #[serde(default)]
    pub chain_exit_profile_id: String,
    /// Ordered N-hop chain list (length 2..=4 once validated, when non-empty).
    ///
    /// Additive v7 wire field. A populated list is the authored source of
    /// truth for a 3- or 4-hop chain; the legacy `chain_entry*` / `chain_exit*`
    /// scalars above remain the derived hop[0] / hop[last] mirror for backward
    /// compatibility. A v6 payload (or any plain 2-hop chain) omits this field,
    /// leaving it empty so the conversion folds the entry/exit scalars into a
    /// 2-element list via `ChainRelayConfig::ordered_hops`.
    #[serde(default)]
    pub chain_hops: Vec<ResolvedChainRelayHopConfig>,
    #[serde(default)]
    pub masque_url: String,
    /// Optional pre-resolved MASQUE proxy socket address. Runtime-resolved
    /// state rather than user config: absent in every Kotlin-produced payload,
    /// carried so an in-process replay keeps its resolution pinned.
    #[serde(default, skip_serializing_if = "Option::is_none")]
    pub masque_proxy_socket_addr: Option<String>,
    #[serde(default = "default_masque_tcp_protocol")]
    pub masque_tcp_protocol: String,
    #[serde(default)]
    pub masque_use_http2_fallback: bool,
    #[serde(default)]
    pub masque_cloudflare_geohash_enabled: bool,
    #[serde(default)]
    pub tuic_zero_rtt: bool,
    #[serde(default = "default_tuic_congestion_control")]
    pub tuic_congestion_control: String,
    #[serde(default)]
    pub tuic_root_certificate_pem: Option<String>,
    #[serde(default, skip_serializing_if = "Vec::is_empty")]
    pub tuic_alpn: Vec<String>,
    #[serde(default)]
    pub shadow_tls_inner_profile_id: String,
    #[serde(default)]
    pub shadow_tls_inner: Option<ResolvedShadowTlsInnerRelayConfig>,
    #[serde(default)]
    pub trojan_root_certificate_pem: Option<String>,
    #[serde(default)]
    pub anytls_root_certificate_pem: Option<String>,
    /// AnyTLS leaf-certificate SHA-256 pin (64 lowercase hex); replaces chain and host name checks.
    #[serde(default)]
    pub anytls_certificate_pin_sha256: Option<String>,
    #[serde(default)]
    pub naive_path: String,
    #[serde(default)]
    pub tor_state_dir: String,
    #[serde(default)]
    pub tor_cache_dir: String,
    #[serde(default)]
    pub tor_bridge_lines: Vec<String>,
    #[serde(default)]
    pub tor_transports: Vec<TorPluggableTransportConfig>,
    pub local_socks_host: String,
    pub local_socks_port: i32,
    // Input only: no consumer reads a serialized relay config back, and the session secret must not leave.
    #[serde(default, skip_serializing)]
    pub local_socks_username: Option<String>,
    #[serde(default, skip_serializing)]
    pub local_socks_password: Option<String>,
    pub udp_enabled: bool,
    pub tcp_fallback_enabled: bool,
    #[serde(default)]
    pub quic_bind_low_port: bool,
    #[serde(default)]
    pub quic_migrate_after_handshake: bool,
    #[serde(default)]
    pub vless_uuid: Option<String>,
    #[serde(default)]
    pub chain_entry_uuid: Option<String>,
    #[serde(default)]
    pub chain_exit_uuid: Option<String>,
    #[serde(default)]
    pub hysteria_password: Option<String>,
    #[serde(default)]
    pub hysteria_salamander_key: Option<String>,
    #[serde(default)]
    pub hysteria_insecure: bool,
    /// Hysteria2 leaf-certificate SHA-256 pin (hex); Kotlin key `hysteriaPinSha256`.
    #[serde(default)]
    pub hysteria_pin_sha256: Option<String>,
    #[serde(default)]
    pub hysteria_port_hop_ports: Option<String>,
    #[serde(default)]
    pub hysteria_port_hop_interval_millis: Option<u64>,
    #[serde(default)]
    pub hysteria_port_hop_interval_max_millis: Option<u64>,
    #[serde(default)]
    pub hysteria_realm_id: Option<String>,
    #[serde(default)]
    pub hysteria_realm_server_url: Option<String>,
    #[serde(default)]
    pub hysteria_realm_token: Option<String>,
    #[serde(default)]
    pub hysteria_realm_stun_servers: Vec<String>,
    #[serde(default)]
    pub tuic_uuid: Option<String>,
    #[serde(default)]
    pub tuic_password: Option<String>,
    #[serde(default)]
    pub shadow_tls_password: Option<String>,
    #[serde(default)]
    pub trojan_password: Option<String>,
    #[serde(default)]
    pub anytls_password: Option<String>,
    #[serde(default)]
    pub shadowsocks_method: String,
    #[serde(default)]
    pub shadowsocks_password: Option<String>,
    #[serde(default)]
    pub snell_psk: Option<String>,
    #[serde(default)]
    pub snell_user_key: Option<String>,
    #[serde(default)]
    pub naive_username: Option<String>,
    #[serde(default)]
    pub naive_password: Option<String>,
    pub tls_fingerprint_profile: String,
    #[serde(default)]
    pub masque_auth_mode: Option<String>,
    #[serde(default)]
    pub masque_auth_token: Option<String>,
    #[serde(default)]
    pub masque_client_certificate_chain_pem: Option<String>,
    #[serde(default)]
    pub masque_client_private_key_pem: Option<String>,
    #[serde(default)]
    pub masque_cloudflare_geohash_header: Option<String>,
    #[serde(default)]
    pub masque_privacy_pass_provider_url: Option<String>,
    #[serde(default)]
    pub masque_privacy_pass_provider_auth_token: Option<String>,
    #[serde(default)]
    pub masque_root_certificate_pem: Option<String>,
    #[serde(default)]
    pub cloudflare_tunnel_token: Option<String>,
    #[serde(default)]
    pub cloudflare_tunnel_credentials_json: Option<String>,
    #[serde(default)]
    pub finalmask: ResolvedRelayFinalmaskConfig,
    #[serde(default)]
    pub mieru_username: Option<String>,
    #[serde(default)]
    pub mieru_password: Option<String>,
    #[serde(default = "default_mieru_protocol")]
    pub mieru_protocol: String,
    #[serde(default = "default_mieru_multiplexing")]
    pub mieru_multiplexing: String,
    #[serde(default = "default_mieru_mtu", skip_serializing_if = "is_zero_i32")]
    pub mieru_mtu: i32,
    #[serde(default = "default_mieru_handshake", skip_serializing_if = "is_standard_mieru_handshake")]
    pub mieru_handshake_mode: String,
    #[serde(default, skip_serializing_if = "Option::is_none")]
    pub mieru_traffic_pattern: Option<MieruTrafficPatternConfig>,
    #[serde(default)]
    pub ssh_host: String,
    #[serde(default)]
    pub ssh_port: i32,
    #[serde(default)]
    pub ssh_username: Option<String>,
    #[serde(default = "default_ssh_auth_type", skip_serializing_if = "String::is_empty")]
    pub ssh_auth_type: String,
    #[serde(default)]
    pub ssh_password: Option<String>,
    #[serde(default)]
    pub ssh_private_key: Option<String>,
    #[serde(default)]
    pub ssh_private_key_passphrase: Option<String>,
    #[serde(default)]
    pub ssh_host_key_fingerprint: Option<String>,
    #[serde(default)]
    pub ssh_strict_host_key: bool,
}

#[derive(Debug, Default, Clone, Copy, PartialEq, Eq, Deserialize, Serialize)]
#[serde(rename_all = "snake_case")]
pub enum SocketProtection {
    #[default]
    Inactive,
    VpnRequired,
}

impl SocketProtection {
    pub(crate) fn policy(
        self,
        protector: Option<std::sync::Arc<dyn ripdpi_relay_tls_transports::ProtectCallback>>,
    ) -> ripdpi_relay_tls_transports::SocketProtectionPolicy {
        match self {
            Self::Inactive => ripdpi_relay_tls_transports::SocketProtectionPolicy::Inactive,
            Self::VpnRequired => ripdpi_relay_tls_transports::SocketProtectionPolicy::VpnRequired(
                protector.unwrap_or_else(|| std::sync::Arc::new(ripdpi_relay_tls_transports::MissingProtector)),
            ),
        }
    }
}

#[cfg(test)]
mod tests {
    use serde_json::{Value, json};

    use crate::config::*;

    const DEBUG_SECRET: &str = "relay-debug-secret-sentinel";

    fn secret() -> String {
        DEBUG_SECRET.to_string()
    }

    fn assert_debug_redacts(value: &impl std::fmt::Debug) {
        let rendered = format!("{value:?}");
        assert!(rendered.contains(REDACTED_CREDENTIALS), "Debug output should make redaction explicit: {rendered}");
        assert!(!rendered.contains(DEBUG_SECRET), "Debug output leaked a relay credential: {rendered}");
    }

    fn relay_config_json_object() -> serde_json::Map<String, Value> {
        let mut value = json!({
            "schemaVersion": 10,
            "enabled": true,
            "kind": "hysteria2",
            "profileId": "default",
            "outboundBindIp": "",
            "server": "relay.example",
            "serverPort": 443,
            "serverName": "relay.example",
            "localSocksHost": "127.0.0.1",
            "localSocksPort": 1080,
            "udpEnabled": false,
            "tcpFallbackEnabled": true,
            "quicBindLowPort": false,
            "quicMigrateAfterHandshake": false,
            "tlsFingerprintProfile": "chrome_stable",
            "hysteriaPassword": "secret"
        });
        value.as_object_mut().expect("relay config object").clone()
    }

    #[test]
    fn vpn_required_uses_the_supplied_protector_and_fails_closed_without_one() {
        struct Accept;
        impl ripdpi_relay_tls_transports::ProtectCallback for Accept {
            fn protect(&self, _fd: std::os::fd::RawFd) -> std::io::Result<()> {
                Ok(())
            }
        }

        assert!(SocketProtection::Inactive.policy(None).protect(42).is_ok());
        assert!(SocketProtection::VpnRequired.policy(Some(std::sync::Arc::new(Accept))).protect(42).is_ok());
        let error = SocketProtection::VpnRequired.policy(None).protect(42).expect_err("no protector must fail closed");
        assert_eq!(error.kind(), std::io::ErrorKind::NotConnected);
    }

    #[test]
    fn payload_without_schema_version_is_rejected() {
        let mut object = relay_config_json_object();
        object.remove("schemaVersion");

        let err = serde_json::from_value::<ResolvedRelayRuntimeConfig>(Value::Object(object))
            .expect_err("payload without schemaVersion should be rejected");

        assert!(err.to_string().contains("schemaVersion"), "error should name schemaVersion: {err}");
    }

    #[test]
    fn retired_schema_versions_are_rejected() {
        for version in [6, 7, 8, 9] {
            let mut object = relay_config_json_object();
            object.insert("schemaVersion".to_string(), json!(version));

            let err = serde_json::from_value::<ResolvedRelayRuntimeConfig>(Value::Object(object))
                .expect_err("retired schema version should be rejected");

            assert!(err.to_string().contains(&format!("schemaVersion {version}")));
        }
    }

    #[test]
    fn kotlin_local_socks_credentials_reach_the_listener_config_but_are_never_serialized() {
        let mut object = relay_config_json_object();
        object.insert("localSocksUsername".to_string(), json!("session-user"));
        object.insert("localSocksPassword".to_string(), json!(DEBUG_SECRET));

        let config: ResolvedRelayRuntimeConfig =
            serde_json::from_value(Value::Object(object)).expect("payload with listener credentials");

        let auth = config.common.local_socks_auth.as_ref().expect("listener credentials");
        assert_eq!("session-user", auth.username);
        assert_eq!(DEBUG_SECRET, auth.password);
        assert_debug_redacts(&config.common);
        let serialized = serde_json::to_value(&config).expect("serialize");
        assert!(serialized.get("localSocksUsername").is_none());
        assert!(serialized.get("localSocksPassword").is_none());
        assert!(!serialized.to_string().contains(DEBUG_SECRET));
    }

    #[test]
    fn payload_without_local_socks_credentials_keeps_no_auth_and_omits_the_fields() {
        let config: ResolvedRelayRuntimeConfig =
            serde_json::from_value(Value::Object(relay_config_json_object())).expect("payload without credentials");

        assert!(config.common.local_socks_auth.is_none());
        let round_trip = serde_json::to_value(&config).expect("serialize");
        assert!(round_trip.get("localSocksUsername").is_none());
        assert!(round_trip.get("localSocksPassword").is_none());
    }

    #[test]
    fn half_set_or_empty_local_socks_credentials_are_rejected() {
        for (username, password) in
            [(json!("user"), Value::Null), (Value::Null, json!("pass")), (json!(""), json!("pass"))]
        {
            let mut object = relay_config_json_object();
            object.insert("localSocksUsername".to_string(), username);
            object.insert("localSocksPassword".to_string(), password);

            let err = serde_json::from_value::<ResolvedRelayRuntimeConfig>(Value::Object(object))
                .expect_err("invalid listener credentials must fail closed");

            assert!(err.to_string().contains("localSocksUsername"), "unexpected error: {err}");
        }
    }

    #[test]
    fn kotlin_hysteria_pin_reaches_the_hysteria2_backend_config() {
        let pin = "ab".repeat(32);
        let mut object = relay_config_json_object();
        object.insert("hysteriaInsecure".to_string(), json!(true));
        object.insert("hysteriaPinSha256".to_string(), json!(pin));

        let config: ResolvedRelayRuntimeConfig =
            serde_json::from_value(Value::Object(object)).expect("payload with hysteria pin");

        let RelayBackendConfig::Hysteria2(hysteria) = &config.backend else {
            panic!("expected Hysteria2 config");
        };
        assert!(hysteria.insecure);
        assert_eq!(Some(pin.as_str()), hysteria.pin_sha256.as_deref());
        let round_trip = serde_json::to_value(&config).expect("serialize");
        assert_eq!(json!(pin), round_trip["hysteriaPinSha256"]);
    }

    #[test]
    fn kotlin_hopping_fields_round_trip_through_backend_config() {
        let mut object = relay_config_json_object();
        object.insert("hysteriaPortHopPorts".to_string(), json!("20000-21000,22000"));
        object.insert("hysteriaPortHopIntervalMillis".to_string(), json!(5000));
        object.insert("hysteriaPortHopIntervalMaxMillis".to_string(), json!(15000));
        let config: ResolvedRelayRuntimeConfig = serde_json::from_value(Value::Object(object)).expect("hopping wire");
        let RelayBackendConfig::Hysteria2(hysteria) = &config.backend else { panic!("Hysteria config") };
        assert_eq!(hysteria.port_hop_ports.as_deref(), Some("20000-21000,22000"));
        assert_eq!(hysteria.port_hop_interval_millis, Some(5000));
        assert_eq!(hysteria.port_hop_interval_max_millis, Some(15000));
        let value = serde_json::to_value(config).expect("serialize");
        assert_eq!(value["hysteriaPortHopPorts"], json!("20000-21000,22000"));
        assert_eq!(value["hysteriaPortHopIntervalMillis"], json!(5000));
        assert_eq!(value["hysteriaPortHopIntervalMaxMillis"], json!(15000));
    }

    #[test]
    fn payload_with_current_schema_version_deserializes() {
        let config: ResolvedRelayRuntimeConfig =
            serde_json::from_value(Value::Object(relay_config_json_object())).expect("current payload");

        assert_eq!("hysteria2", config.kind_id());
    }

    #[test]
    fn payload_without_top_level_tls_fingerprint_is_rejected() {
        let mut object = relay_config_json_object();
        object.remove("tlsFingerprintProfile");

        let err = serde_json::from_value::<ResolvedRelayRuntimeConfig>(Value::Object(object))
            .expect_err("payload without tlsFingerprintProfile should be rejected");

        assert!(err.to_string().contains("tlsFingerprintProfile"), "unexpected error: {err}");
    }

    #[test]
    fn payload_without_shadowtls_inner_tls_fingerprint_is_rejected() {
        let mut object = relay_config_json_object();
        object.insert("kind".to_string(), json!("shadowtls_v3"));
        object.insert(
            "shadowTlsInner".to_string(),
            json!({
                "kind": "vless_reality",
                "profileId": "inner",
                "server": "inner.example",
                "serverPort": 443,
                "serverName": "inner.example",
                "realityPublicKey": "public",
                "realityShortId": "short",
                "vlessUuid": "00000000-0000-0000-0000-000000000001"
            }),
        );

        let err = serde_json::from_value::<ResolvedRelayRuntimeConfig>(Value::Object(object))
            .expect_err("ShadowTLS inner payload without tlsFingerprintProfile should be rejected");

        assert!(err.to_string().contains("tlsFingerprintProfile"), "unexpected error: {err}");
    }

    #[test]
    fn scalar_only_chain_payload_is_rejected() {
        let mut object = relay_config_json_object();
        object.insert("kind".to_string(), json!("chain_relay"));
        object.insert("chainEntryServer".to_string(), json!("entry.example"));
        object.insert("chainExitServer".to_string(), json!("exit.example"));

        let err = serde_json::from_value::<ResolvedRelayRuntimeConfig>(Value::Object(object))
            .expect_err("scalar-only chain payload should be rejected");

        assert!(err.to_string().contains("resolved chain entry config"));
        assert!(err.to_string().contains("tlsFingerprintProfile"));
    }

    #[test]
    fn payload_with_future_schema_version_is_rejected() {
        let mut object = relay_config_json_object();
        object.insert("schemaVersion".to_string(), json!(11));

        let err = serde_json::from_value::<ResolvedRelayRuntimeConfig>(Value::Object(object))
            .expect_err("payload with schemaVersion 11 should be rejected");

        assert!(
            err.to_string().contains("unsupported native config schemaVersion 11"),
            "error should name the found version, got: {err}"
        );
    }

    #[test]
    fn tuic_root_certificate_pem_reaches_backend_config() {
        let mut object = relay_config_json_object();
        object.insert("kind".to_string(), json!("tuic_v5"));
        object.insert("tuicRootCertificatePem".to_string(), json!("pem-body"));
        object.insert("tuicAlpn".to_string(), json!(["tuic"]));
        let config: ResolvedRelayRuntimeConfig =
            serde_json::from_value(Value::Object(object)).expect("TUIC payload should deserialize");
        let RelayBackendConfig::TuicV5(tuic) = &config.backend else {
            panic!("expected TUIC backend");
        };
        assert_eq!(tuic.root_certificate_pem.as_deref(), Some("pem-body"));
        assert_eq!(tuic.alpn, ["tuic"]);
        let value = serde_json::to_value(config).expect("serialize");
        assert_eq!(value["tuicRootCertificatePem"], json!("pem-body"));
        assert_eq!(value["tuicAlpn"], json!(["tuic"]));
    }

    #[test]
    fn sparse_kotlin_payload_uses_wire_compatible_defaults() {
        let mut object = relay_config_json_object();
        for key in [
            "outboundBindIp",
            "vlessTransport",
            "cloudflareTunnelMode",
            "tuicCongestionControl",
            "quicBindLowPort",
            "quicMigrateAfterHandshake",
            "mieruProtocol",
            "mieruMultiplexing",
            "mieruMtu",
            "sshAuthType",
        ] {
            object.remove(key);
        }

        let config: ResolvedRelayRuntimeConfig =
            serde_json::from_value(Value::Object(object.clone())).expect("sparse Kotlin payload should deserialize");
        let value = serde_json::to_value(config).expect("serialize migrated config");

        assert_eq!(value["outboundBindIp"], json!(""));
        assert_eq!(value["quicBindLowPort"], json!(false));
        assert_eq!(value["quicMigrateAfterHandshake"], json!(false));

        let round_trip_kind = |kind: &str| {
            let mut payload = object.clone();
            payload.insert("kind".to_string(), json!(kind));
            let config: ResolvedRelayRuntimeConfig =
                serde_json::from_value(Value::Object(payload)).expect("kind-specific sparse payload");
            serde_json::to_value(config).expect("serialize kind-specific config")
        };
        assert_eq!(round_trip_kind("vless")["vlessTransport"], json!("reality_tcp"));
        assert_eq!(round_trip_kind("cloudflare_tunnel")["cloudflareTunnelMode"], json!("consume_existing"));
        assert_eq!(round_trip_kind("tuic_v5")["tuicCongestionControl"], json!("bbr"));
        let mieru = round_trip_kind("mieru");
        assert_eq!(mieru["mieruProtocol"], json!("tcp"));
        assert_eq!(mieru["mieruMultiplexing"], json!("middle"));
        assert_eq!(mieru["mieruMtu"], json!(1400));
        assert_eq!(round_trip_kind("ssh")["sshAuthType"], json!("password"));
    }

    fn advanced_mieru_payload() -> Value {
        let mut object = relay_config_json_object();
        object.insert("kind".into(), json!("mieru"));
        object.insert("mieruHandshakeMode".into(), json!("no_wait"));
        object.insert("mieruTrafficPattern".into(), json!({
            "seed": 42, "unlockAll": false,
            "tcpFragment": {"enable": true, "maxSleepMs": 1},
            "nonce": {"type": 3, "applyToAllUDPPacket": false, "minLen": 6, "maxLen": 12, "customHexStrings": ["00010203"]},
            "padding": {"maxMiddlePaddingLen": 3, "maxEndPaddingLen": 4},
            "lowEntropy": {"mode": 4, "maskRotation": 48}
        }));
        Value::Object(object)
    }

    #[test]
    fn advanced_mieru_fields_survive_actual_native_decoder() {
        let original = advanced_mieru_payload();
        let config: ResolvedRelayRuntimeConfig =
            serde_json::from_value(original.clone()).expect("advanced native config");
        let RelayBackendConfig::Mieru(ref mieru) = config.backend else {
            panic!("Mieru backend");
        };
        let native = mieru.traffic_pattern.as_ref().expect("advanced pattern").to_native().expect("native settings");
        assert_eq!(mieru.handshake_mode, "no_wait");
        assert!(native.fragment);
        assert_eq!(native.nonce_prefixes, [vec![0, 1, 2, 3]]);
        assert_eq!(native.low_entropy_mode, 4);
        assert_eq!(native.low_entropy_rotation, 48);
        let encoded = serde_json::to_value(config).expect("encode native settings");
        assert_eq!(encoded["mieruTrafficPattern"], original["mieruTrafficPattern"]);
    }

    #[test]
    fn advanced_mieru_rejects_unknown_nested_fields_and_invalid_bounds() {
        for (field, value) in [("unknown", json!(1)), ("maxSleepMs", json!(101))] {
            let mut payload = advanced_mieru_payload();
            payload["mieruTrafficPattern"]["tcpFragment"][field] = value;
            assert!(serde_json::from_value::<ResolvedRelayRuntimeConfig>(payload).is_err());
        }
        for (field, value) in [("mode", 5), ("maskRotation", 17)] {
            let mut payload = advanced_mieru_payload();
            payload["mieruTrafficPattern"]["lowEntropy"][field] = json!(value);
            assert!(serde_json::from_value::<ResolvedRelayRuntimeConfig>(payload).is_err());
        }
        let mut invalid_range = advanced_mieru_payload();
        invalid_range["mieruTrafficPattern"]["nonce"]["minLen"] = json!(12);
        invalid_range["mieruTrafficPattern"]["nonce"]["maxLen"] = json!(0);
        assert!(serde_json::from_value::<ResolvedRelayRuntimeConfig>(invalid_range).is_err());
        let mut payload = advanced_mieru_payload();
        payload["mieruTrafficPattern"]["nonce"]["customHexStrings"] = json!(["zz"]);
        assert!(serde_json::from_value::<ResolvedRelayRuntimeConfig>(payload).is_err());
    }

    #[test]
    fn payload_below_current_schema_version_is_rejected() {
        let mut object = relay_config_json_object();
        object.insert("schemaVersion".to_string(), json!(5));

        let err = serde_json::from_value::<ResolvedRelayRuntimeConfig>(Value::Object(object))
            .expect_err("payload with schemaVersion 5 should be rejected");

        assert!(err.to_string().contains("unsupported native config schemaVersion 5"));
    }

    #[test]
    fn shadowtls_inner_vless_flow_round_trips() {
        let mut object = relay_config_json_object();
        object.insert("kind".to_string(), json!("shadowtls_v3"));
        object.insert(
            "shadowTlsInner".to_string(),
            json!({
                "kind": "vless_reality",
                "profileId": "inner",
                "server": "inner.example",
                "serverPort": 443,
                "serverName": "inner.example",
                "realityPublicKey": "QUFBQUFBQUFBQUFBQUFBQUFBQUFBQUFBQUFBQUFBQUE=",
                "realityShortId": "",
                "vlessFlow": "xtls-rprx-vision-udp443",
                "vlessUuid": "00000000-0000-0000-0000-000000000001",
                "tlsFingerprintProfile": "firefox_stable"
            }),
        );

        let config: ResolvedRelayRuntimeConfig =
            serde_json::from_value(Value::Object(object)).expect("ShadowTLS inner config");
        let value = serde_json::to_value(config).expect("serialize ShadowTLS config");

        assert_eq!(value["shadowTlsInner"]["vlessFlow"], json!("xtls-rprx-vision-udp443"));
        assert_eq!(value["shadowTlsInner"]["vlessTransport"], json!("reality_tcp"));
        assert_eq!(value["shadowTlsInner"]["tlsFingerprintProfile"], json!("firefox_stable"));
    }

    #[test]
    fn public_config_debug_redacts_credentials() {
        assert_debug_redacts(&AnyTlsRelayConfig {
            password: Some(secret()),
            root_certificate_pem: Some(secret()),
            certificate_pin_sha256: None,
        });
        assert_debug_redacts(&Hysteria2RelayConfig {
            password: Some(secret()),
            salamander_key: Some(secret()),
            insecure: false,
            pin_sha256: None,
            ..Hysteria2RelayConfig::default()
        });
        assert_debug_redacts(&TuicRelayConfig {
            uuid: Some(secret()),
            password: Some(secret()),
            zero_rtt: false,
            congestion_control: "bbr".to_string(),
            root_certificate_pem: Some(secret()),
            alpn: Vec::new(),
        });
        assert_debug_redacts(&VlessRelayConfig {
            uuid: Some(secret()),
            xhttp_path: secret(),
            xhttp_host: secret(),
            ..VlessRelayConfig::default()
        });
        assert_debug_redacts(&VlessRealityRelayConfig {
            reality_public_key: secret(),
            reality_short_id: secret(),
            xhttp_path: secret(),
            xhttp_host: secret(),
            uuid: Some(secret()),
            ..VlessRealityRelayConfig::default()
        });
        assert_debug_redacts(&MieruRelayConfig {
            username: Some(secret()),
            password: Some(secret()),
            ..MieruRelayConfig::default()
        });
        assert_debug_redacts(&SshRelayConfig {
            username: Some(secret()),
            password: Some(secret()),
            private_key: Some(secret()),
            private_key_passphrase: Some(secret()),
            host_key_fingerprint: Some(secret()),
            ..SshRelayConfig::default()
        });
        assert_debug_redacts(&CloudflareTunnelRelayConfig {
            uuid: Some(secret()),
            xhttp_path: secret(),
            xhttp_host: secret(),
            publish_local_origin_url: secret(),
            credentials_ref: secret(),
            tunnel_token: Some(secret()),
            tunnel_credentials_json: Some(secret()),
            ..CloudflareTunnelRelayConfig::default()
        });
        assert_debug_redacts(&MasqueRelayConfig {
            url: secret(),
            auth_token: Some(secret()),
            client_certificate_chain_pem: Some(secret()),
            client_private_key_pem: Some(secret()),
            cloudflare_geohash_header: Some(secret()),
            privacy_pass_provider_url: Some(secret()),
            privacy_pass_provider_auth_token: Some(secret()),
            root_certificate_pem: Some(secret()),
            ..MasqueRelayConfig::default()
        });

        let inner = ResolvedShadowTlsInnerRelayConfig {
            kind: "vless_reality".to_string(),
            profile_id: "inner".to_string(),
            server: "inner.example".to_string(),
            server_port: 443,
            server_name: "inner.example".to_string(),
            reality_public_key: secret(),
            reality_short_id: secret(),
            vless_flow: "xtls-rprx-vision".to_string(),
            vless_transport: "reality_tcp".to_string(),
            xhttp_mode: "auto".to_string(),
            vless_uuid: Some(secret()),
            tls_fingerprint_profile: "chrome_stable".to_string(),
        };
        assert_debug_redacts(&inner);
        assert_debug_redacts(&ShadowTlsRelayConfig {
            password: Some(secret()),
            inner_profile_id: "inner".to_string(),
            inner: Some(inner.clone()),
        });
        assert_debug_redacts(&TrojanRelayConfig { password: Some(secret()), root_certificate_pem: Some(secret()) });
        assert_debug_redacts(&ShadowsocksRelayConfig {
            method: "2022-blake3-aes-256-gcm".to_string(),
            password: Some(secret()),
        });
        assert_debug_redacts(&SnellRelayConfig { psk: Some(secret()), user_key: Some(secret()) });
        assert_debug_redacts(&NaiveProxyRelayConfig {
            path: secret(),
            username: Some(secret()),
            password: Some(secret()),
        });

        let transport = TorPluggableTransportConfig {
            protocols: vec!["obfs4".to_string()],
            binary_path: "/tmp/obfs4proxy".to_string(),
            arguments: vec![secret()],
            run_on_startup: true,
        };
        assert_debug_redacts(&transport);
        assert_debug_redacts(&TorRelayConfig {
            bridge_lines: vec![secret()],
            transports: vec![transport],
            ..TorRelayConfig::default()
        });

        let hop = ResolvedChainRelayHopConfig {
            reality_public_key: secret(),
            reality_short_id: secret(),
            xhttp_path: secret(),
            xhttp_host: secret(),
            cloudflare_publish_local_origin_url: secret(),
            cloudflare_credentials_ref: secret(),
            masque_url: secret(),
            tuic_root_certificate_pem: Some(secret()),
            tuic_alpn: Vec::new(),
            trojan_root_certificate_pem: Some(secret()),
            anytls_root_certificate_pem: Some(secret()),
            anytls_certificate_pin_sha256: None,
            naive_path: secret(),
            vless_uuid: Some(secret()),
            hysteria_password: Some(secret()),
            hysteria_salamander_key: Some(secret()),
            anytls_password: Some(secret()),
            tuic_uuid: Some(secret()),
            tuic_password: Some(secret()),
            shadow_tls_password: Some(secret()),
            trojan_password: Some(secret()),
            shadowsocks_password: Some(secret()),
            naive_username: Some(secret()),
            naive_password: Some(secret()),
            masque_auth_token: Some(secret()),
            masque_client_certificate_chain_pem: Some(secret()),
            masque_client_private_key_pem: Some(secret()),
            masque_cloudflare_geohash_header: Some(secret()),
            masque_privacy_pass_provider_url: Some(secret()),
            masque_privacy_pass_provider_auth_token: Some(secret()),
            masque_root_certificate_pem: Some(secret()),
            cloudflare_tunnel_token: Some(secret()),
            cloudflare_tunnel_credentials_json: Some(secret()),
            shadow_tls_inner: Some(inner),
            ..ResolvedChainRelayHopConfig::default()
        };
        assert_debug_redacts(&hop);
        assert_debug_redacts(&ChainRelayConfig {
            hops: vec![hop.clone(), hop],
            entry_uuid: Some(secret()),
            exit_uuid: Some(secret()),
            ..ChainRelayConfig::default()
        });

        let mut object = relay_config_json_object();
        object.insert("hysteriaPassword".to_string(), json!(DEBUG_SECRET));
        let runtime: ResolvedRelayRuntimeConfig =
            serde_json::from_value(Value::Object(object)).expect("current runtime config");
        assert_debug_redacts(&runtime);
    }
}
