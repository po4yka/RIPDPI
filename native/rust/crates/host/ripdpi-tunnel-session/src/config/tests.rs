use proptest::collection::vec;
use proptest::prelude::*;

use super::*;

fn lossy_string(max_len: usize) -> impl Strategy<Value = String> {
    vec(any::<u8>(), 0..max_len).prop_map(|bytes| String::from_utf8_lossy(&bytes).into_owned())
}

fn non_blank_string(max_len: usize) -> impl Strategy<Value = String> {
    lossy_string(max_len).prop_filter("string must not be blank", |value| !value.trim().is_empty())
}

fn ipv4_address() -> impl Strategy<Value = String> {
    (1u8..=223, any::<u8>(), any::<u8>(), 1u8..=254).prop_map(|(a, b, c, d)| format!("{a}.{b}.{c}.{d}"))
}

fn split_dns_policy_payload(bootstrap_pins: Vec<&str>) -> super::payload::SplitDnsPolicyPayload {
    super::payload::SplitDnsPolicyPayload {
        canonical_digest: "a".repeat(64),
        destination_routing_digest: "b".repeat(64),
        default_action: "tunneled".to_string(),
        rules: vec![super::payload::SplitDnsRulePayload {
            action: "block".to_string(),
            network: "both".to_string(),
            domains: vec![super::payload::SplitDnsDomainMatcherPayload {
                kind: "exact".to_string(),
                value: "blocked.example".to_string(),
            }],
            has_ip_ranges: false,
            has_ports: false,
        }],
        direct_resolver_candidates: vec!["192.0.2.53".to_string()],
        bootstrap_pins: bootstrap_pins.into_iter().map(str::to_string).collect(),
        geosite_db_path: None,
        coverage_reason: None,
    }
}

fn odoh_split_dns_payload() -> TunnelConfigPayload {
    let mut payload = sample_payload();
    payload.mapdns_address = Some("198.18.0.53".to_string());
    payload.encrypted_dns_protocol = Some("odoh".to_string());
    payload.encrypted_dns_odoh_proxy_url = Some("https://proxy.example/proxy".to_string());
    payload.encrypted_dns_odoh_proxy_operator_id = Some("proxy".to_string());
    payload.encrypted_dns_odoh_target_host = Some("target.example".to_string());
    payload.encrypted_dns_odoh_target_path = Some("/dns-query".to_string());
    payload.encrypted_dns_odoh_target_operator_id = Some("target".to_string());
    payload.encrypted_dns_odoh_config_source = Some("custom_bytes".to_string());
    payload.encrypted_dns_odoh_configs_hex = Some("0102".to_string());
    payload.encrypted_dns_odoh_configs_retrieved_at_secs = Some(1);
    payload.encrypted_dns_odoh_configs_ttl_secs = Some(60);
    payload.split_dns_policy = Some(split_dns_policy_payload(Vec::new()));
    payload
}

fn tunnel_payload_strategy() -> impl Strategy<Value = TunnelConfigPayload> {
    (
        (
            lossy_string(24),
            68u32..65_536,
            any::<bool>(),
            prop::option::of(ipv4_address()),
            prop::option::of(prop_oneof![Just("fd00::1".to_string()), Just("2001:db8::1".to_string())]),
            lossy_string(32),
            1u16..=u16::MAX,
            prop::option::of(lossy_string(12)),
            prop::option::of(ipv4_address()),
            prop::option::of(any::<bool>()),
            prop::option::of(lossy_string(16)),
            prop::option::of(lossy_string(16)),
        ),
        (
            prop::option::of(ipv4_address()),
            prop::option::of(1u16..=u16::MAX),
            prop::option::of(Just("172.16.0.0".to_string())),
            prop::option::of(Just("255.240.0.0".to_string())),
            prop::option::of(1u32..50_001),
            8_192u32..262_145,
            prop::option::of(1u32..262_145),
            prop::option::of(1u32..262_145),
            prop::option::of(1u32..1025),
            prop::option::of(1u32..100_001),
        ),
        (
            prop::option::of(1u32..300_001),
            prop::option::of(1u32..300_001),
            prop::option::of(1u32..300_001),
            prop_oneof![
                Just("trace".to_string()),
                Just("debug".to_string()),
                Just("info".to_string()),
                Just("warn".to_string()),
                Just("error".to_string()),
            ],
            prop::option::of(128u32..65_536),
        ),
    )
        .prop_map(
            |(
                (
                    tunnel_name,
                    tunnel_mtu,
                    multi_queue,
                    tunnel_ipv4,
                    tunnel_ipv6,
                    socks5_address,
                    socks5_port,
                    socks5_udp,
                    socks5_udp_address,
                    socks5_pipeline,
                    username,
                    password,
                ),
                (
                    mapdns_address,
                    mapdns_port,
                    mapdns_network,
                    mapdns_netmask,
                    mapdns_cache_size,
                    task_stack_size,
                    tcp_buffer_size,
                    udp_recv_buffer_size,
                    udp_copy_buffer_nums,
                    max_session_count,
                ),
                (connect_timeout_ms, tcp_read_write_timeout_ms, udp_read_write_timeout_ms, log_level, limit_nofile),
            )| TunnelConfigPayload {
                schema_version: crate::config::payload::TUNNEL_JNI_CONFIG_SCHEMA_VERSION,
                tunnel_name,
                tunnel_mtu,
                multi_queue,
                tunnel_ipv4,
                tunnel_ipv6,
                socks5_address: Some(socks5_address),
                socks5_port: Some(socks5_port),
                socks5_unix_path: None,
                socks5_udp,
                socks5_udp_address,
                socks5_pipeline,
                username,
                password,
                mapdns_address,
                mapdns_port,
                mapdns_network,
                mapdns_netmask,
                mapdns_cache_size,
                encrypted_dns_resolver_id: None,
                encrypted_dns_protocol: None,
                encrypted_dns_host: None,
                encrypted_dns_port: None,
                encrypted_dns_tls_server_name: None,
                encrypted_dns_doh_url: None,
                encrypted_dns_dnscrypt_provider_name: None,
                encrypted_dns_dnscrypt_public_key: None,
                encrypted_dns_odoh_proxy_url: None,
                encrypted_dns_odoh_proxy_operator_id: None,
                encrypted_dns_odoh_target_host: None,
                encrypted_dns_odoh_target_path: None,
                encrypted_dns_odoh_target_operator_id: None,
                encrypted_dns_odoh_config_source: None,
                encrypted_dns_odoh_configs_hex: None,
                encrypted_dns_odoh_configs_retrieved_at_secs: None,
                encrypted_dns_odoh_configs_ttl_secs: None,
                encrypted_dns_tls_roots_pem: None,
                encrypted_dns_bootstrap_ips: Vec::new(),
                dns_query_timeout_ms: None,
                resolver_fallback_active: None,
                resolver_fallback_reason: None,
                route_dns_through_socks5: None,
                split_dns_policy: None,
                strategy_chain_yaml: None,
                protect_path: None,
                #[cfg(feature = "privileged-packets")]
                root_helper_socket_path: None,
                lua_script_base_dir: None,
                lua_socket_owned: false,
                task_stack_size,
                tcp_buffer_size,
                udp_recv_buffer_size,
                udp_copy_buffer_nums,
                max_session_count,
                connect_timeout_ms,
                tcp_read_write_timeout_ms,
                udp_read_write_timeout_ms,
                log_level,
                limit_nofile,
                uid_policy_mode: None,
                uid_policy_uids: Vec::new(),
                uid_policy_allow_icmp: false,
                log_context: None,
                filter_injected_resets: None,
                webrtc_protection_enabled: false,
            },
        )
}

fn valid_tunnel_payload_strategy() -> impl Strategy<Value = TunnelConfigPayload> {
    (
        (
            non_blank_string(24),
            68u32..65_536,
            any::<bool>(),
            prop::option::of(ipv4_address()),
            prop::option::of(prop_oneof![Just("fd00::1".to_string()), Just("2001:db8::1".to_string())]),
            ipv4_address(),
            1u16..=u16::MAX,
            prop::option::of(non_blank_string(12)),
            prop::option::of(ipv4_address()),
            prop::option::of(any::<bool>()),
            prop::option::of(non_blank_string(16)),
            prop::option::of(non_blank_string(16)),
        ),
        (
            prop::option::of(ipv4_address()),
            prop::option::of(1u16..=u16::MAX),
            prop::option::of(Just("172.16.0.0".to_string())),
            prop::option::of(Just("255.240.0.0".to_string())),
            prop::option::of(1u32..50_001),
            8_192u32..262_145,
            prop::option::of(1u32..262_145),
            prop::option::of(1u32..262_145),
            prop::option::of(1u32..1025),
            prop::option::of(1u32..100_001),
        ),
        (
            prop::option::of(1u32..300_001),
            prop::option::of(1u32..300_001),
            prop::option::of(1u32..300_001),
            prop_oneof![
                Just("trace".to_string()),
                Just("debug".to_string()),
                Just("info".to_string()),
                Just("warn".to_string()),
                Just("error".to_string()),
            ],
            prop::option::of(128u32..65_536),
        ),
    )
        .prop_map(
            |(
                (
                    tunnel_name,
                    tunnel_mtu,
                    multi_queue,
                    tunnel_ipv4,
                    tunnel_ipv6,
                    socks5_address,
                    socks5_port,
                    socks5_udp,
                    socks5_udp_address,
                    socks5_pipeline,
                    username,
                    password,
                ),
                (
                    mapdns_address,
                    mapdns_port,
                    mapdns_network,
                    mapdns_netmask,
                    mapdns_cache_size,
                    task_stack_size,
                    tcp_buffer_size,
                    udp_recv_buffer_size,
                    udp_copy_buffer_nums,
                    max_session_count,
                ),
                (connect_timeout_ms, tcp_read_write_timeout_ms, udp_read_write_timeout_ms, log_level, limit_nofile),
            )| TunnelConfigPayload {
                schema_version: crate::config::payload::TUNNEL_JNI_CONFIG_SCHEMA_VERSION,
                tunnel_name,
                tunnel_mtu,
                multi_queue,
                tunnel_ipv4,
                tunnel_ipv6,
                socks5_address: Some(socks5_address),
                socks5_port: Some(socks5_port),
                socks5_unix_path: None,
                socks5_udp,
                socks5_udp_address,
                socks5_pipeline,
                username,
                password,
                mapdns_address,
                mapdns_port,
                mapdns_network,
                mapdns_netmask,
                mapdns_cache_size,
                encrypted_dns_resolver_id: None,
                encrypted_dns_protocol: None,
                encrypted_dns_host: None,
                encrypted_dns_port: None,
                encrypted_dns_tls_server_name: None,
                encrypted_dns_doh_url: None,
                encrypted_dns_dnscrypt_provider_name: None,
                encrypted_dns_dnscrypt_public_key: None,
                encrypted_dns_odoh_proxy_url: None,
                encrypted_dns_odoh_proxy_operator_id: None,
                encrypted_dns_odoh_target_host: None,
                encrypted_dns_odoh_target_path: None,
                encrypted_dns_odoh_target_operator_id: None,
                encrypted_dns_odoh_config_source: None,
                encrypted_dns_odoh_configs_hex: None,
                encrypted_dns_odoh_configs_retrieved_at_secs: None,
                encrypted_dns_odoh_configs_ttl_secs: None,
                encrypted_dns_tls_roots_pem: None,
                encrypted_dns_bootstrap_ips: Vec::new(),
                dns_query_timeout_ms: None,
                resolver_fallback_active: None,
                resolver_fallback_reason: None,
                route_dns_through_socks5: None,
                split_dns_policy: None,
                strategy_chain_yaml: None,
                protect_path: None,
                #[cfg(feature = "privileged-packets")]
                root_helper_socket_path: None,
                lua_script_base_dir: None,
                lua_socket_owned: false,
                task_stack_size,
                tcp_buffer_size,
                udp_recv_buffer_size,
                udp_copy_buffer_nums,
                max_session_count,
                connect_timeout_ms,
                tcp_read_write_timeout_ms,
                udp_read_write_timeout_ms,
                log_level,
                limit_nofile,
                uid_policy_mode: None,
                uid_policy_uids: Vec::new(),
                uid_policy_allow_icmp: false,
                log_context: None,
                filter_injected_resets: None,
                webrtc_protection_enabled: false,
            },
        )
        .prop_filter("credentials must be both present or both absent", |payload| {
            payload.username.is_some() == payload.password.is_some()
        })
}

#[test]
fn builds_config_from_json_payload() {
    let mut payload = sample_payload();
    payload.mapdns_address = Some("198.18.0.53".to_string());
    payload.webrtc_protection_enabled = true;
    payload.encrypted_dns_tls_roots_pem =
        Some("-----BEGIN CERTIFICATE-----\nfixture\n-----END CERTIFICATE-----".to_string());

    let config = config_from_payload(payload).expect("config");
    assert_eq!(config.socks5.address, "127.0.0.1");
    assert_eq!(config.misc.task_stack_size, 81_920);
    assert!(config.misc.webrtc_protection_enabled);
    assert_eq!(
        config.mapdns.and_then(|mapdns| mapdns.encrypted_dns_tls_roots_pem),
        Some("-----BEGIN CERTIFICATE-----\nfixture\n-----END CERTIFICATE-----".to_string()),
    );
}

#[test]
fn maps_relay_dns_route_flag_to_mapdns_config() {
    let mut payload = sample_payload();
    payload.mapdns_address = Some("198.18.0.53".to_string());
    payload.route_dns_through_socks5 = Some(true);

    let config = config_from_payload(payload).expect("config");

    assert!(config.mapdns.expect("mapdns").route_dns_through_socks5);
}

#[test]
fn maps_odoh_payload_fields_to_mapdns_config() {
    let mut payload = sample_payload();
    payload.mapdns_address = Some("198.18.0.53".to_string());
    payload.encrypted_dns_protocol = Some("odoh".to_string());
    payload.encrypted_dns_odoh_proxy_url = Some("https://proxy.example.test/proxy".to_string());
    payload.encrypted_dns_odoh_proxy_operator_id = Some("ProxyNet".to_string());
    payload.encrypted_dns_odoh_target_host = Some("target.example.test".to_string());
    payload.encrypted_dns_odoh_target_path = Some("/dns-query".to_string());
    payload.encrypted_dns_odoh_target_operator_id = Some("TargetNet".to_string());
    payload.encrypted_dns_odoh_config_source = Some("custom_bytes".to_string());
    payload.encrypted_dns_odoh_configs_hex = Some("00aa".to_string());
    payload.encrypted_dns_odoh_configs_retrieved_at_secs = Some(1_700_000_000);
    payload.encrypted_dns_odoh_configs_ttl_secs = Some(86_400);

    let config = config_from_payload(payload).expect("config");
    let mapdns = config.mapdns.expect("mapdns");

    assert_eq!(mapdns.encrypted_dns_protocol.as_deref(), Some("odoh"));
    assert_eq!(mapdns.encrypted_dns_odoh_proxy_url.as_deref(), Some("https://proxy.example.test/proxy"));
    assert_eq!(mapdns.encrypted_dns_odoh_proxy_operator_id.as_deref(), Some("ProxyNet"));
    assert_eq!(mapdns.encrypted_dns_odoh_target_host.as_deref(), Some("target.example.test"));
    assert_eq!(mapdns.encrypted_dns_odoh_target_path.as_deref(), Some("/dns-query"));
    assert_eq!(mapdns.encrypted_dns_odoh_target_operator_id.as_deref(), Some("TargetNet"));
    assert_eq!(mapdns.encrypted_dns_odoh_config_source.as_deref(), Some("custom_bytes"));
    assert_eq!(mapdns.encrypted_dns_odoh_configs_hex.as_deref(), Some("00aa"));
    assert_eq!(mapdns.encrypted_dns_odoh_configs_retrieved_at_secs, Some(1_700_000_000));
    assert_eq!(mapdns.encrypted_dns_odoh_configs_ttl_secs, Some(86_400));
}

#[test]
fn maps_synack_runtime_fields_to_misc_config() {
    let chain_yaml = "version: 1\nchains:\n  - id: vpn-synack\n    steps:\n      - type: synack\n";
    let mut payload = sample_payload();
    payload.strategy_chain_yaml = Some(chain_yaml.to_string());
    payload.protect_path = Some("/tmp/ripdpi-protect.sock".to_string());
    #[cfg(feature = "privileged-packets")]
    {
        payload.root_helper_socket_path = Some("/tmp/ripdpi-root-helper.sock".to_string());
    }
    payload.lua_script_base_dir = Some("/data/user/0/com.poyka.ripdpi/files/lua".to_string());
    payload.lua_socket_owned = true;

    let config = config_from_payload(payload).expect("config");

    assert_eq!(config.misc.strategy_chain_yaml.as_deref(), Some(chain_yaml));
    assert_eq!(config.misc.protect_path.as_deref(), Some("/tmp/ripdpi-protect.sock"),);
    #[cfg(feature = "privileged-packets")]
    assert_eq!(config.misc.root_helper_socket_path.as_deref(), Some("/tmp/ripdpi-root-helper.sock"));
    assert_eq!(config.misc.lua_script_base_dir.as_deref(), Some("/data/user/0/com.poyka.ripdpi/files/lua"));
    assert!(config.misc.lua_socket_owned);
}

#[test]
fn drops_blank_synack_runtime_fields() {
    let mut payload = sample_payload();
    payload.strategy_chain_yaml = Some(" \n\t ".to_string());
    payload.protect_path = Some("  ".to_string());
    #[cfg(feature = "privileged-packets")]
    {
        payload.root_helper_socket_path = Some("  ".to_string());
    }
    payload.lua_script_base_dir = Some("  ".to_string());

    let config = config_from_payload(payload).expect("config");

    assert_eq!(config.misc.strategy_chain_yaml, None);
    assert_eq!(config.misc.protect_path, None);
    #[cfg(feature = "privileged-packets")]
    assert_eq!(config.misc.root_helper_socket_path, None);
    assert_eq!(config.misc.lua_script_base_dir, None);
}

#[test]
fn preserves_ipv4_and_ipv6_tunnel_addresses() {
    let mut payload = sample_payload();
    payload.tunnel_ipv4 = Some("10.10.10.10/32".to_string());
    payload.tunnel_ipv6 = Some("fd00::1/128".to_string());

    let config = config_from_payload(payload).expect("config");

    assert_eq!(config.tunnel.ipv4.as_deref(), Some("10.10.10.10/32"));
    assert_eq!(config.tunnel.ipv6.as_deref(), Some("fd00::1/128"));
}

#[test]
fn absent_socks5_address_defaults_to_loopback() {
    let mut payload = sample_payload();
    payload.socks5_address = None;

    let config = config_from_payload(payload).expect("config");

    assert_eq!(config.socks5.address, "127.0.0.1");
}

#[test]
fn rejects_blank_socks5_address() {
    let mut payload = sample_payload();
    payload.socks5_address = Some("   ".to_string());

    let err = config_from_payload(payload).expect_err("blank address");

    assert_eq!(err, "socks5Address must not be blank");
}

fn unix_payload(unix_path: &str) -> TunnelConfigPayload {
    let mut payload = sample_payload();
    payload.socks5_address = None;
    payload.socks5_port = None;
    payload.socks5_unix_path = Some(unix_path.to_string());
    payload
}

#[test]
fn unix_upstream_maps_to_the_socks5_config_without_an_address() {
    let config = config_from_payload(unix_payload("/data/px-0123")).expect("unix upstream");

    assert_eq!(config.socks5.unix_path.as_deref(), Some("/data/px-0123"));
    assert_eq!((config.socks5.address.as_str(), config.socks5.port), ("", 0));
}

#[test]
fn rejects_unix_path_together_with_address_or_port_and_neither_form() {
    let mut with_address = unix_payload("/data/px-0123");
    with_address.socks5_address = Some("127.0.0.1".to_string());
    let mut with_port = unix_payload("/data/px-0123");
    with_port.socks5_port = Some(1080);
    let mut neither = sample_payload();
    neither.socks5_address = None;
    neither.socks5_port = None;
    let long = unix_payload(&format!("/{}", "a".repeat(107)));

    for (payload, field) in [
        (with_address, "socks5.unix-path"),
        (with_port, "socks5.unix-path"),
        (unix_payload("relative"), "socks5.unix-path"),
        (long, "socks5.unix-path"),
        (neither, "socks5Port"),
    ] {
        let err = config_from_payload(payload).expect_err("invalid upstream");
        assert!(err.contains(field), "{err}");
    }
}

#[test]
fn rejects_blank_tunnel_name() {
    let mut payload = sample_payload();
    payload.tunnel_name = "   ".to_string();

    let err = config_from_payload(payload).expect_err("blank tunnel name");

    assert_eq!(err, "tunnelName must not be blank");
}

#[test]
fn rejects_invalid_tunnel_json_payload() {
    let err = parse_tunnel_config_json("{").expect_err("invalid json");

    assert!(err.contains("Invalid tunnel config JSON"));
}

#[test]
fn tunnel_json_requires_current_schema_version() {
    let missing = parse_tunnel_config_json(r#"{"socks5Port":1080}"#).expect_err("missing schemaVersion");
    assert_eq!(missing, "Missing tunnel config schemaVersion; expected 4");

    for version in [2, 3, 5] {
        let json = format!(r#"{{"socks5Port":1080,"schemaVersion":{version}}}"#);
        let error = parse_tunnel_config_json(&json).expect_err("unsupported schemaVersion");
        assert_eq!(error, format!("Unsupported tunnel config schemaVersion: {version}; expected 4"));
    }

    let current = parse_tunnel_config_json(r#"{"socks5Port":1080,"schemaVersion":4}"#);
    assert!(current.is_ok(), "current schemaVersion should parse: {current:?}");
}

#[test]
fn tunnel_json_rejects_duplicate_schema_and_behavior_fields() {
    for (json, field) in [
        (r#"{"schemaVersion":2,"schemaVersion":4,"socks5Port":1080}"#, "schemaVersion"),
        (r#"{"schemaVersion":4,"socks5Port":1080,"socks5Port":1081}"#, "socks5Port"),
        (r#"{"schemaVersion":4,"socks5Port":1080,"uidPolicyMode":"allow","uidPolicyMode":"deny"}"#, "uidPolicyMode"),
    ] {
        let error = parse_tunnel_config_json(json).expect_err("duplicate field");
        assert!(
            error.starts_with("Invalid tunnel config JSON:") && error.contains(&format!("duplicate field `{field}`")),
            "unexpected duplicate-field error: {error}"
        );
    }
}

#[test]
fn tunnel_payload_validation_rejects_non_current_schema_version() {
    let mut payload = sample_payload();
    payload.schema_version = 2;

    let error = config_from_payload(payload).expect_err("unsupported schemaVersion");

    assert_eq!(error, "Unsupported tunnel config schemaVersion: 2; expected 4");
}

#[test]
fn split_dns_policy_maps_ordered_v3_wire_payload_into_runtime_config() {
    let payload = parse_tunnel_config_json(
        r#"{
            "schemaVersion":4,
            "socks5Address":"127.0.0.1","socks5Port":1080,
            "mapdnsAddress":"198.18.0.53",
            "encryptedDnsProtocol":"dot",
            "encryptedDnsHost":"dns.example",
            "encryptedDnsPort":853,
            "encryptedDnsBootstrapIps":["94.140.14.14"],
            "splitDnsPolicy":{
                "canonicalDigest":"aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa",
                "destinationRoutingDigest":"bbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbb",
                "defaultAction":"tunneled",
                "rules":[
                    {"action":"direct","network":"both","domains":[
                        {"kind":"exact","value":"api.example"},
                        {"kind":"suffix","value":"example"}
                    ],"hasIpRanges":false,"hasPorts":false},
                    {"action":"block","network":"udp","domains":[
                        {"kind":"geosite","value":"private"}
                    ],"hasIpRanges":true,"hasPorts":true}
                ],
                "directResolverCandidates":["192.0.2.53","2001:db8::53"],
                "bootstrapPins":["94.140.14.14"],
                "geositeDbPath":"/data/user/0/com.example/files/geo/geosite.db",
                "coverageReason":"fixture_reason"
            }
        }"#,
    )
    .expect("v3 split DNS payload");

    let config = config_from_payload(payload).expect("validated split DNS config");
    let policy = config.split_dns_policy.expect("split DNS policy");
    assert_eq!(policy.canonical_digest, "a".repeat(64));
    assert_eq!(policy.destination_routing_digest, "b".repeat(64));
    assert_eq!(policy.direct_resolver_candidates.len(), 2);
    assert_eq!(policy.bootstrap_pins.len(), 1);
    assert_eq!(policy.geosite_db_path.as_deref(), Some("/data/user/0/com.example/files/geo/geosite.db"));
    assert_eq!(policy.coverage_reason.as_deref(), Some("fixture_reason"));
    assert_eq!(policy.rules.len(), 2);
    assert_eq!(policy.rules[0].domains[0].value, "api.example");
    assert_eq!(policy.rules[0].domains[1].value, "example");
    assert!(!policy.rules[0].has_ip_ranges);
    assert!(!policy.rules[0].has_ports);
    assert!(policy.rules[1].has_ip_ranges);
    assert!(policy.rules[1].has_ports);
}

#[test]
fn split_dns_policy_requires_active_encrypted_mapdns() {
    let mut no_mapdns = sample_payload();
    no_mapdns.split_dns_policy = Some(split_dns_policy_payload(Vec::new()));
    assert_eq!(config_from_payload(no_mapdns).expect_err("MapDNS required"), "splitDnsPolicy requires MapDNS");

    let mut no_encrypted_resolver = sample_payload();
    no_encrypted_resolver.mapdns_address = Some("198.18.0.53".to_string());
    no_encrypted_resolver.split_dns_policy = Some(split_dns_policy_payload(Vec::new()));
    assert_eq!(
        config_from_payload(no_encrypted_resolver).expect_err("encrypted resolver required"),
        "splitDnsPolicy requires an encrypted DNS resolver",
    );

    let mut no_encrypted_endpoint = sample_payload();
    no_encrypted_endpoint.mapdns_address = Some("198.18.0.53".to_string());
    no_encrypted_endpoint.encrypted_dns_protocol = Some("dot".to_string());
    no_encrypted_endpoint.split_dns_policy = Some(split_dns_policy_payload(Vec::new()));
    assert_eq!(
        config_from_payload(no_encrypted_endpoint).expect_err("encrypted endpoint required"),
        "splitDnsPolicy requires a complete encrypted DNS endpoint",
    );
}

#[test]
fn split_dns_policy_bootstrap_pins_are_bound_to_encrypted_resolver() {
    for (configured, pins) in [
        (vec!["94.140.14.14"], Vec::new()),
        (vec!["94.140.14.14"], vec!["1.1.1.1"]),
        (vec!["94.140.14.14", "1.1.1.1"], vec!["1.1.1.1", "94.140.14.14"]),
    ] {
        let mut payload = sample_payload();
        payload.mapdns_address = Some("198.18.0.53".to_string());
        payload.encrypted_dns_protocol = Some("dot".to_string());
        payload.encrypted_dns_host = Some("dns.example".to_string());
        payload.encrypted_dns_port = Some(853);
        payload.encrypted_dns_bootstrap_ips = configured.into_iter().map(str::to_string).collect();
        payload.split_dns_policy = Some(split_dns_policy_payload(pins));

        assert_eq!(
            config_from_payload(payload).expect_err("bootstrap pins must match"),
            "splitDnsPolicy bootstrapPins must exactly match encryptedDnsBootstrapIps",
        );
    }
}

#[test]
fn split_dns_policy_rejects_incomplete_odoh_endpoint_before_handle_allocation() {
    let mut missing_proxy_operator = odoh_split_dns_payload();
    missing_proxy_operator.encrypted_dns_odoh_proxy_operator_id = None;
    assert_eq!(
        config_from_payload(missing_proxy_operator).expect_err("proxy operator required"),
        "splitDnsPolicy requires a complete encrypted DNS endpoint",
    );

    let mut missing_target_operator = odoh_split_dns_payload();
    missing_target_operator.encrypted_dns_odoh_target_operator_id = None;
    assert_eq!(
        config_from_payload(missing_target_operator).expect_err("target operator required"),
        "splitDnsPolicy requires a complete encrypted DNS endpoint",
    );

    let mut invalid_config = odoh_split_dns_payload();
    invalid_config.encrypted_dns_odoh_config_source = Some("remote".to_string());
    assert_eq!(
        config_from_payload(invalid_config).expect_err("config source must be executable"),
        "splitDnsPolicy requires a complete encrypted DNS endpoint",
    );

    let mut invalid_times = odoh_split_dns_payload();
    invalid_times.encrypted_dns_odoh_configs_retrieved_at_secs = Some(0);
    invalid_times.encrypted_dns_odoh_configs_ttl_secs = Some(0);
    assert_eq!(
        config_from_payload(invalid_times).expect_err("positive config lifetime required"),
        "splitDnsPolicy requires a complete encrypted DNS endpoint",
    );

    let mut invalid_hex = odoh_split_dns_payload();
    invalid_hex.encrypted_dns_odoh_configs_hex = Some("not-hex".to_string());
    assert_eq!(
        config_from_payload(invalid_hex).expect_err("wire config hex required"),
        "splitDnsPolicy requires a complete encrypted DNS endpoint",
    );
}

#[test]
fn rejects_zero_socks5_port() {
    let mut payload = sample_payload();
    payload.socks5_port = None;
    let err = config_from_payload(payload).expect_err("zero port");
    assert_eq!(err, "socks5Port must be non-zero");
}

#[test]
fn rejects_mtu_below_minimum() {
    let mut payload = sample_payload();
    payload.tunnel_mtu = 67;
    let err = config_from_payload(payload).expect_err("low mtu");
    assert!(err.contains("tunnelMtu must be between"));
}

#[test]
fn rejects_mtu_above_maximum() {
    let mut payload = sample_payload();
    payload.tunnel_mtu = 65536;
    let err = config_from_payload(payload).expect_err("high mtu");
    assert!(err.contains("tunnelMtu must be between"));
}

#[test]
fn rejects_task_stack_size_below_minimum() {
    let mut payload = sample_payload();
    payload.task_stack_size = 4_096;
    let err = config_from_payload(payload).expect_err("low stack");
    assert!(err.contains("taskStackSize must be between"));
}

#[test]
fn rejects_zero_connect_timeout() {
    let mut payload = sample_payload();
    payload.connect_timeout_ms = Some(0);
    let err = config_from_payload(payload).expect_err("zero timeout");
    assert!(err.contains("connectTimeoutMs must be between"));
}

#[test]
fn rejects_excessive_limit_nofile() {
    let mut payload = sample_payload();
    payload.limit_nofile = Some(2_000_000);
    let err = config_from_payload(payload).expect_err("high nofile");
    assert!(err.contains("limitNofile must be between"));
}

#[test]
fn accepts_boundary_mtu_values() {
    let mut payload = sample_payload();
    payload.tunnel_mtu = 68;
    assert!(config_from_payload(payload).is_ok());

    let mut payload = sample_payload();
    payload.tunnel_mtu = 65535;
    assert!(config_from_payload(payload).is_ok());
}

#[test]
fn accepts_kotlin_defaulted_tunnel_fields_when_omitted() {
    let payload = parse_tunnel_config_json(
        r#"{
              "schemaVersion": 4,
              "socks5Address":"127.0.0.1","socks5Port": 1080,
              "mapdnsAddress": "198.18.0.53",
              "mapdnsPort": 53,
              "mapdnsNetwork": "198.18.0.0",
              "mapdnsNetmask": "255.254.0.0",
              "encryptedDnsResolverId": "cloudflare",
              "encryptedDnsProtocol": "doh",
              "encryptedDnsHost": "cloudflare-dns.com",
              "encryptedDnsPort": 443,
              "encryptedDnsTlsServerName": "cloudflare-dns.com",
              "encryptedDnsBootstrapIps": ["1.1.1.1", "1.0.0.1"],
              "encryptedDnsDohUrl": "https://cloudflare-dns.com/dns-query"
            }"#,
    )
    .expect("payload");

    let config = config_from_payload(payload).expect("config");

    assert_eq!(config.tunnel.name, "tun0");
    assert_eq!(config.tunnel.mtu, 1500);
    assert!(!config.tunnel.multi_queue);
    assert_eq!(config.socks5.address, "127.0.0.1");
    assert_eq!(config.socks5.udp.as_deref(), Some("udp"));
    assert_eq!(config.misc.task_stack_size, 81_920);
    assert_eq!(config.misc.log_level, "warn");
    assert!(!config.misc.uid_policy_allow_icmp);
}

#[test]
fn parses_explicit_uid_policy_icmp_opt_in() {
    let payload = parse_tunnel_config_json(
        r#"{"schemaVersion":4,"socks5Address":"127.0.0.1","socks5Port":1080,"uidPolicyAllowIcmp":true}"#,
    )
    .expect("payload");

    let config = config_from_payload(payload).expect("config");

    assert!(config.misc.uid_policy_allow_icmp);
}

proptest! {
    #[test]
    fn fuzz_tunnel_json_parser_never_panics(input in vec(any::<u8>(), 0..512)) {
        let payload = String::from_utf8_lossy(&input).into_owned();
        let _ = parse_tunnel_config_json(&payload);
    }

    #[test]
    fn fuzz_tunnel_payload_mapping_never_panics(payload in tunnel_payload_strategy()) {
        let _ = config_from_payload(payload);
    }

    #[test]
    fn valid_tunnel_payloads_preserve_core_fields(payload in valid_tunnel_payload_strategy()) {
        let expected_name = payload.tunnel_name.clone();
        let expected_mtu = payload.tunnel_mtu;
        let expected_multi_queue = payload.multi_queue;
        let expected_address = payload.socks5_address.clone().unwrap_or_default();
        let expected_port = payload.socks5_port.unwrap_or_default();
        let expected_pipeline = payload.socks5_pipeline;
        let expected_stack_size = payload.task_stack_size;
        let expected_log_level = payload.log_level.clone();

        let config = config_from_payload(payload).expect("valid tunnel payload");

        assert_eq!(config.tunnel.name, expected_name);
        assert_eq!(config.tunnel.mtu, expected_mtu);
        assert_eq!(config.tunnel.multi_queue, expected_multi_queue);
        assert_eq!(config.socks5.address, expected_address);
        assert_eq!(config.socks5.port, expected_port);
        assert_eq!(config.socks5.pipeline, expected_pipeline);
        assert_eq!(config.misc.task_stack_size, expected_stack_size);
        assert_eq!(config.misc.log_level, expected_log_level);
    }
}

#[test]
#[ignore = "startup latency smoke"]
fn startup_latency_smoke() {
    use std::time::{Duration, Instant};

    let start = Instant::now();
    let _ = config_from_payload(sample_payload()).expect("config");
    assert!(start.elapsed() < Duration::from_millis(50), "tunnel config startup path regressed");
}

#[test]
fn tunnel_config_field_manifest_matches_contract_fixture() {
    use golden_test_support::extract_field_paths;
    use repo_test_support::assert_contract_fixture;

    let payload_json = r#"{
        "schemaVersion": 4,
        "tunnelName": "tun0",
        "tunnelMtu": 1500,
        "multiQueue": false,
        "tunnelIpv4": "10.0.0.2",
        "tunnelIpv6": "fd00::2",
        "socks5Address": "127.0.0.1",
        "socks5Port": 1080,
        "socks5UnixPath": "/data/user/0/app/files/px-0123",
        "socks5Udp": "udp-relay",
        "socks5UdpAddress": "127.0.0.2",
        "socks5Pipeline": true,
        "username": "user",
        "password": "secret",
        "mapdnsAddress": "10.0.0.53",
        "mapdnsPort": 5353,
        "mapdnsNetwork": "10.0.0.0",
        "mapdnsNetmask": "255.255.255.0",
        "mapdnsCacheSize": 4096,
        "encryptedDnsResolverId": "cloudflare",
        "encryptedDnsProtocol": "doh",
        "encryptedDnsHost": "cloudflare-dns.com",
        "encryptedDnsPort": 443,
        "encryptedDnsTlsServerName": "cloudflare-dns.com",
        "encryptedDnsDohUrl": "https://cloudflare-dns.com/dns-query",
        "encryptedDnsDnscryptProviderName": "provider",
        "encryptedDnsDnscryptPublicKey": "key",
        "encryptedDnsOdohProxyUrl": "https://proxy.example.test/proxy",
        "encryptedDnsOdohProxyOperatorId": "ProxyNet",
        "encryptedDnsOdohTargetHost": "target.example.test",
        "encryptedDnsOdohTargetPath": "/dns-query",
        "encryptedDnsOdohTargetOperatorId": "TargetNet",
        "encryptedDnsOdohConfigSource": "custom_bytes",
        "encryptedDnsOdohConfigsHex": "00aa",
        "encryptedDnsOdohConfigsRetrievedAtSecs": 1700000000,
        "encryptedDnsOdohConfigsTtlSecs": 86400,
        "encryptedDnsTlsRootsPem": "-----BEGIN CERTIFICATE-----\nfixture\n-----END CERTIFICATE-----",
        "encryptedDnsBootstrapIps": ["1.0.0.1"],
        "dnsQueryTimeoutMs": 4000,
        "resolverFallbackActive": true,
        "resolverFallbackReason": "timeout",
        "routeDnsThroughSocks5": true,
        "splitDnsPolicy": {
            "canonicalDigest": "aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa",
            "destinationRoutingDigest": "bbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbb",
            "defaultAction": "tunneled",
            "rules": [{
                "action": "direct",
                "network": "both",
                "domains": [{"kind": "suffix", "value": "example.test"}],
                "hasIpRanges": false,
                "hasPorts": false
            }],
            "directResolverCandidates": ["192.0.2.53"],
            "bootstrapPins": ["94.140.14.14"],
            "geositeDbPath": "/data/user/0/com.poyka.ripdpi/files/geo/geosite.db",
            "coverageReason": "route_policy_unavailable"
        },
        "strategyChainYaml": "version: 1\nchains:\n  - id: vpn-synack",
        "protectPath": "/data/user/0/com.poyka.ripdpi/files/protect_path",
        "rootHelperSocketPath": "/data/user/0/com.poyka.ripdpi/files/root_helper.sock",
        "luaScriptBaseDir": "/data/user/0/com.poyka.ripdpi/files/lua",
        "luaSocketOwned": true,
        "taskStackSize": 81920,
        "tcpBufferSize": 32768,
        "udpRecvBufferSize": 16384,
        "udpCopyBufferNums": 8,
        "maxSessionCount": 2048,
        "connectTimeoutMs": 3000,
        "tcpReadWriteTimeoutMs": 6000,
        "udpReadWriteTimeoutMs": 7000,
        "logLevel": "info",
        "limitNofile": 4096,
        "uidPolicyMode": "allowlist",
        "uidPolicyUids": [10123, 10124],
        "uidPolicyAllowIcmp": true,
        "filterInjectedResets": true,
        "webrtcProtectionEnabled": true,
        "logContext": {
            "runtimeId": "rt-1",
            "mode": "auto",
            "policySignature": "sig",
            "fingerprintHash": "hash",
            "diagnosticsSessionId": "diag-1"
        }
    }"#;

    let payload: serde_json::Value = serde_json::from_str(payload_json).expect("parse JSON");
    let _: TunnelConfigPayload = serde_json::from_value(payload.clone()).expect("deserialize tunnel config");

    let paths = extract_field_paths(&payload);
    let manifest = serde_json::to_string_pretty(&paths).expect("serialize field paths");
    assert_contract_fixture("tunnel_config_fields.json", &manifest);
}
