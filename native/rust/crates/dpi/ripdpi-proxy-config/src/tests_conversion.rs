use super::*;

#[test]
fn ui_payload_rejects_urgent_offset_repeats_and_skip() {
    for kind in ["oob", "disoob"] {
        for marker in ["2:2", "2:3:1", "2:1:1", "2:1:-1"] {
            let mut ui = minimal_ui();
            ui.chains.tcp_steps = vec![tcp_step(kind, marker)];

            let error = runtime_config_from_payload(ui_payload(ui)).expect_err("unsupported urgent offset");

            assert!(error.to_string().contains("does not support offset repeats or skip"), "{kind} {marker}");
        }
        for marker in ["2", "2:1", "2:1:0"] {
            let mut ui = minimal_ui();
            ui.chains.tcp_steps = vec![tcp_step(kind, marker)];
            assert!(runtime_config_from_payload(ui_payload(ui)).is_ok(), "{kind} {marker}");
        }
    }
}

#[test]
fn ui_payload_preserves_tls_offset_repeats_and_skip() {
    let mut ui = minimal_ui();
    ui.chains.tcp_steps = vec![tcp_step("tlsrec", "host+2:3:1")];

    let config = runtime_config_from_payload(ui_payload(ui)).expect("TLS repeat offset");

    assert_eq!(config.groups[0].actions.tcp_chain[0].offset(), OffsetExpr::host(2).with_repeat_skip(3, 1));
}

#[test]
fn ui_payload_parses_hostfake_and_quic_profile() {
    let mut ui = minimal_ui();
    ui.chains.tcp_steps = vec![ProxyUiTcpChainStep {
        kind: "hostfake".to_string(),
        marker: "endhost+8".to_string(),
        midhost_marker: "midsld".to_string(),
        fake_host_template: "googlevideo.com".to_string(),
        fake_order: String::new(),
        fake_seq_mode: String::new(),
        tcp_flags_set: String::new(),
        tcp_flags_unset: String::new(),
        tcp_flags_orig_set: String::new(),
        tcp_flags_orig_unset: String::new(),
        overlap_size: 0,
        fake_mode: String::new(),
        fragment_count: 0,
        min_fragment_size: 0,
        max_fragment_size: 0,
        inter_segment_delay_ms: 0,
        activation_filter: None,
        ipv6_extension_profile: "none".to_string(),
        random_fake_host: false,
    }];
    ui.chains.udp_steps.push(udp_step("fake_burst", 3));
    ui.quic.fake_profile = "realistic_initial".to_string();
    ui.quic.fake_host = "Example.COM.".to_string();
    ui.fake_packets.tls_fingerprint_profile = "chrome_stable".to_string();

    let config = runtime_config_from_payload(ui_payload(ui)).expect("runtime config");

    assert_eq!(config.groups[0].actions.http_fake_profile, HttpFakeProfile::CompatDefault);
    assert_eq!(config.groups[0].actions.tls_fake_profile, TlsFakeProfile::CompatDefault);
    assert_eq!(config.groups[0].actions.udp_fake_profile, UdpFakeProfile::CompatDefault);
    assert_eq!(config.groups[0].actions.quic_fake_profile, QuicFakeProfile::RealisticInitial);
    assert_eq!(config.groups[0].actions.quic_fake_host.as_deref(), Some("example.com"));
    assert_eq!(config.groups[0].actions.tcp_chain.len(), 2);
    assert_eq!(config.groups[0].actions.tcp_chain[0].kind(), TcpChainStepKind::TlsRec);
    assert_eq!(config.groups[0].actions.tcp_chain[0].offset().base, OffsetBase::ExtLen);
    assert_eq!(config.groups[0].actions.tcp_chain[0].offset().proto, OffsetProto::TlsOnly);
    assert_eq!(config.groups[0].actions.tcp_chain[1].kind(), TcpChainStepKind::HostFake);
    assert_eq!(config.groups[0].actions.udp_chain[0].count, 3);
}

#[test]
fn ui_payload_without_preset_still_gets_fallback_groups() {
    let mut ui = minimal_ui();
    ui.hosts.mode = "blacklist".into();
    ui.hosts.entries = Some("example.test !sub.example.test !2001:db8::/32".into());
    ui.protocols.desync_udp = true;
    let config = runtime_config_from_payload(ui_payload(ui)).expect("runtime config");
    // Primary group + 3 fallback groups + CONNECT passthrough = at least 5
    assert!(
        config.groups.len() >= 5,
        "strategy_preset=None must still inject ripdpi_default fallback groups, got {} groups",
        config.groups.len(),
    );
    let labels: Vec<&str> = config.groups.iter().map(|g| g.policy.label.as_str()).collect();
    for group in config
        .groups
        .iter()
        .filter(|group| !group.actions.tcp_chain.is_empty() || group.matches.proto == ripdpi_packets::IS_UDP)
    {
        assert!(group.matches.filters.hosts_match("www.example.test"));
        assert!(!group.matches.filters.hosts_match("sub.example.test"));
        assert!(!group.matches.filters.ipset_match("2001:db8::1".parse().unwrap()));
    }
    assert!(labels.contains(&"tlsrec_disorder"), "missing tlsrec_disorder fallback: {labels:?}");
    assert!(labels.contains(&"disorder_host"), "missing disorder_host fallback: {labels:?}");
    assert!(labels.contains(&"split_host"), "missing split_host fallback: {labels:?}");
}

#[test]
fn ui_payload_preserves_explicit_tlsrec_before_hostfake() {
    let mut ui = minimal_ui();
    ui.chains.tcp_steps = vec![
        tcp_step("tlsrec", "extlen"),
        ProxyUiTcpChainStep {
            kind: "hostfake".to_string(),
            marker: "endhost+8".to_string(),
            midhost_marker: "midsld".to_string(),
            fake_host_template: "googlevideo.com".to_string(),
            fake_order: String::new(),
            fake_seq_mode: String::new(),
            tcp_flags_set: String::new(),
            tcp_flags_unset: String::new(),
            tcp_flags_orig_set: String::new(),
            tcp_flags_orig_unset: String::new(),
            overlap_size: 0,
            fake_mode: String::new(),
            fragment_count: 0,
            min_fragment_size: 0,
            max_fragment_size: 0,
            inter_segment_delay_ms: 0,
            activation_filter: None,
            ipv6_extension_profile: "none".to_string(),
            random_fake_host: false,
        },
    ];

    let config = runtime_config_from_payload(ui_payload(ui)).expect("runtime config");

    assert_eq!(config.groups[0].actions.tcp_chain.len(), 2);
    assert_eq!(config.groups[0].actions.tcp_chain[0].kind(), TcpChainStepKind::TlsRec);
    assert_eq!(config.groups[0].actions.tcp_chain[1].kind(), TcpChainStepKind::HostFake);
}

#[test]
fn ui_payload_parses_seqovl_step_and_fields() {
    let mut ui = minimal_ui();
    ui.chains.tcp_steps = vec![tcp_step("tlsrec", "extlen"), seqovl_step("auto(midsld)", 14, "rand")];

    let config = runtime_config_from_payload(ui_payload(ui)).expect("runtime config");
    let tcp_chain = &config.groups[0].actions.tcp_chain;

    assert_eq!(tcp_chain.len(), 2);
    assert_eq!(tcp_chain[0].kind(), TcpChainStepKind::TlsRec);
    assert_eq!(tcp_chain[1].kind(), TcpChainStepKind::SeqOverlap);
    assert_eq!(tcp_chain[1].offset(), OffsetExpr::adaptive(OffsetBase::AutoMidSld));
    let ripdpi_config::TcpStepPayload::SeqOverlap(payload) = tcp_chain[1].typed_payload() else {
        panic!("seqovl payload");
    };
    assert_eq!(payload.overlap_size, 14);
    assert_eq!(payload.fake_mode, ripdpi_config::SeqOverlapFakeMode::Rand);
}

#[test]
fn ui_payload_rejects_duplicate_seqovl_step() {
    let mut ui = minimal_ui();
    ui.chains.tcp_steps = vec![seqovl_step("host+1", 12, "profile"), seqovl_step("midsld", 16, "rand")];

    let err = runtime_config_from_payload(ui_payload(ui)).expect_err("duplicate seqovl");

    assert!(err.to_string().contains("seqovl must appear at most once per tcp chain"));
}

#[test]
fn ui_payload_rejects_send_steps_after_seqovl() {
    for kind in ["split", "disorder", "fake", "oob", "disoob", "syndata", "fakedsplit", "hostfake"] {
        let mut ui = minimal_ui();
        ui.chains.tcp_steps = vec![seqovl_step("2", 12, "profile"), tcp_step(kind, "4")];

        let error = runtime_config_from_payload(ui_payload(ui)).expect_err("send step after terminal seqovl");
        assert!(error.to_string().contains("seqovl must be the last tcp send step"), "{kind}: {error}");
    }
}

#[test]
fn ui_payload_rejects_non_leading_seqovl_step() {
    let mut ui = minimal_ui();
    ui.chains.tcp_steps = vec![tcp_step("split", "host+1"), seqovl_step("midsld", 12, "profile")];

    let err = runtime_config_from_payload(ui_payload(ui)).expect_err("non-leading seqovl");

    assert!(err.to_string().contains("seqovl must be the first tcp send step"));
}

#[test]
fn ui_payload_rejects_syndata_after_another_send_step_or_twice() {
    for (steps, message) in [
        (vec![tcp_step("disorder", "1"), tcp_step("syndata", "5")], "syndata must be the first tcp send step"),
        (vec![tcp_step("syndata", "1"), tcp_step("syndata", "5")], "syndata must appear at most once per tcp chain"),
    ] {
        let mut ui = minimal_ui();
        ui.chains.tcp_steps = steps;

        let err = runtime_config_from_payload(ui_payload(ui)).expect_err("invalid syndata chain");

        assert!(err.to_string().contains(message), "{err}");
    }
}

#[test]
fn ui_payload_accepts_leading_syndata_with_or_without_tls_prelude() {
    for steps in [
        vec![tcp_step("syndata", "1"), tcp_step("disorder", "5")],
        vec![tcp_step("tlsrec", "extlen"), tcp_step("syndata", "1")],
    ] {
        let mut ui = minimal_ui();
        ui.chains.tcp_steps = steps;

        runtime_config_from_payload(ui_payload(ui)).expect("valid syndata chain");
    }
}

#[test]
fn ui_payload_drops_fakerst_without_root_mode() {
    let fake_rst_steps = |config: &ripdpi_config::RuntimeConfig| {
        let group = &config.groups[0];
        let rotation = group.actions.rotation_policy.iter().flat_map(|policy| &policy.candidates);
        group
            .actions
            .tcp_chain
            .iter()
            .chain(rotation.flat_map(|candidate| &candidate.tcp_chain))
            .filter(|step| step.kind() == TcpChainStepKind::FakeRst)
            .count()
    };
    let mut ui = minimal_ui();
    ui.chains.tcp_steps = vec![tcp_step("fakerst", "host+2"), tcp_step("split", "host+1")];
    ui.chains.tcp_rotation = Some(ProxyUiTcpRotationConfig {
        candidates: vec![ProxyUiTcpRotationCandidate { tcp_steps: vec![tcp_step("fakerst", "host+2")] }],
        ..ProxyUiTcpRotationConfig::default()
    });

    let config = runtime_config_from_payload(ui_payload(ui.clone())).expect("fakerst without root");
    assert_eq!(fake_rst_steps(&config), 0);
    assert_eq!(config.groups[0].actions.tcp_chain.len(), 1);

    #[cfg(feature = "privileged-packets")]
    {
        ui.root_mode = true;
        let config = runtime_config_from_payload(ui_payload(ui)).expect("fakerst with root");
        assert_eq!(fake_rst_steps(&config), 2);
    }
}

#[cfg(feature = "privileged-packets")]
#[test]
fn ui_payload_rejects_fakerst_that_unsets_rst_flag() {
    let mut ui = minimal_ui();
    ui.root_mode = true;
    let mut step = tcp_step("fakerst", "host+2");
    step.tcp_flags_unset = "rst".to_string();
    ui.chains.tcp_steps = vec![step.clone(), tcp_step("split", "host+1")];
    let err = runtime_config_from_payload(ui_payload(ui.clone())).expect_err("fakerst unset rst");
    assert!(err.to_string().contains("fakerst must not unset the rst flag"));

    step.tcp_flags_unset = "psh".to_string();
    ui.chains.tcp_steps = vec![step, tcp_step("split", "host+1")];
    runtime_config_from_payload(ui_payload(ui)).expect("fakerst unsetting another flag");
}

#[test]
fn ui_payload_rejects_tcp_state_predicates_on_group_activation_filter() {
    let mut ui = minimal_ui();
    ui.chains.group_activation_filter = Some(activation_filter_with_tcp_state());

    let err = runtime_config_from_payload(ui_payload(ui)).expect_err("group tcp-state predicates should be rejected");

    assert!(err.to_string().contains("chains.groupActivationFilter must not declare TCP-state predicates"));
}

#[test]
fn ui_payload_rejects_tcp_state_predicates_on_udp_steps() {
    let mut ui = minimal_ui();
    ui.chains.udp_steps = vec![ProxyUiUdpChainStep {
        activation_filter: Some(activation_filter_with_tcp_state()),
        ..udp_step("fake_burst", 1)
    }];

    let err = runtime_config_from_payload(ui_payload(ui)).expect_err("udp tcp-state predicates should be rejected");

    assert!(err.to_string().contains("chains.udpSteps.activationFilter must not declare TCP-state predicates"));
}

#[cfg(feature = "privileged-packets")]
#[test]
fn ui_payload_parses_multidisorder_terminal_run() {
    let mut ui = minimal_ui();
    ui.chains.tcp_steps =
        vec![tcp_step("tlsrec", "extlen"), tcp_step("multidisorder", "sniext"), tcp_step("multidisorder", "host")];

    let config = runtime_config_from_payload(ui_payload(ui)).expect("runtime config");
    let tcp_chain = &config.groups[0].actions.tcp_chain;

    assert_eq!(tcp_chain.len(), 3);
    assert_eq!(tcp_chain[0].kind(), TcpChainStepKind::TlsRec);
    assert_eq!(tcp_chain[1].kind(), TcpChainStepKind::MultiDisorder);
    assert_eq!(tcp_chain[2].kind(), TcpChainStepKind::MultiDisorder);
}

#[cfg(feature = "privileged-packets")]
#[test]
fn ui_payload_rejects_singleton_multidisorder_step() {
    let mut ui = minimal_ui();
    ui.chains.tcp_steps = vec![tcp_step("multidisorder", "host+1")];

    let err = runtime_config_from_payload(ui_payload(ui)).expect_err("singleton multidisorder");

    assert!(err.to_string().contains("multidisorder must declare at least two markers"));
}

#[cfg(feature = "privileged-packets")]
#[test]
fn ui_payload_rejects_conflicting_multidisorder_settings() {
    for (flags, unset, delay) in [("cwr", "", 0), ("", "psh", 0), ("", "", 40)] {
        let mut ui = minimal_ui();
        let mut later = tcp_step("multidisorder", "2");
        later.tcp_flags_orig_set = flags.to_string();
        later.tcp_flags_orig_unset = unset.to_string();
        later.inter_segment_delay_ms = delay;
        ui.chains.tcp_steps = vec![tcp_step("multidisorder", "0"), later];

        let error = runtime_config_from_payload(ui_payload(ui)).expect_err("conflicting grouped settings");

        assert!(error.to_string().contains("multidisorder markers must inherit the first marker settings"));
    }
}

#[cfg(feature = "privileged-packets")]
#[test]
fn ui_payload_accepts_inherited_or_equivalent_multidisorder_settings() {
    for (flags, unset, delay) in [("", "", 0), ("0", "0", 0), ("0x80", "psh", 17)] {
        let mut ui = minimal_ui();
        let mut first = tcp_step("multidisorder", "4");
        first.tcp_flags_orig_set = "cwr".to_string();
        first.tcp_flags_orig_unset = "psh".to_string();
        first.inter_segment_delay_ms = 17;
        let mut later = tcp_step("multidisorder", "2");
        later.tcp_flags_orig_set = flags.to_string();
        later.tcp_flags_orig_unset = unset.to_string();
        later.inter_segment_delay_ms = delay;
        ui.chains.tcp_steps = vec![first, later];

        runtime_config_from_payload(ui_payload(ui)).expect("inherited grouped settings");
    }
}

#[cfg(feature = "privileged-packets")]
#[test]
fn ui_payload_rejects_mixed_multidisorder_chain() {
    let mut ui = minimal_ui();
    ui.chains.tcp_steps = vec![tcp_step("multidisorder", "host+1"), tcp_step("split", "midsld")];

    let err = runtime_config_from_payload(ui_payload(ui)).expect_err("mixed multidisorder");

    assert!(err.to_string().contains("multidisorder must be the only tcp send step family"));
}

#[cfg(feature = "privileged-packets")]
#[test]
fn ui_payload_parses_ipfrag_steps_and_udp_split_bytes() {
    let mut ui = minimal_ui();
    ui.chains.tcp_steps = vec![tcp_step("tlsrec", "extlen"), tcp_step("ipfrag2", "host+2")];
    ui.chains.udp_steps = vec![ProxyUiUdpChainStep {
        kind: "ipfrag2_udp".to_string(),
        count: 0,
        split_bytes: 8,
        activation_filter: None,
        ipv6_extension_profile: "none".to_string(),
    }];

    let config = runtime_config_from_payload(ui_payload(ui)).expect("runtime config");
    let group = &config.groups[0];

    assert_eq!(group.actions.tcp_chain.len(), 2);
    assert_eq!(group.actions.tcp_chain[0].kind(), TcpChainStepKind::TlsRec);
    assert_eq!(group.actions.tcp_chain[1].kind(), TcpChainStepKind::IpFrag2);
    assert_eq!(group.actions.tcp_chain[1].offset().base, OffsetBase::Host);
    assert_eq!(group.actions.tcp_chain[1].offset().delta, 2);
    assert_eq!(group.actions.udp_chain.len(), 1);
    assert_eq!(group.actions.udp_chain[0].kind, UdpChainStepKind::IpFrag2Udp);
    assert_eq!(group.actions.udp_chain[0].count, 0);
    assert_eq!(group.actions.udp_chain[0].split_bytes, 8);
}

#[test]
fn ui_payload_parses_tcp_rotation_policy_defaults() {
    let mut ui = minimal_ui();
    ui.chains.tcp_steps = vec![tcp_step("tlsrec", "extlen"), tcp_step("split", "host+2")];
    ui.chains.tcp_rotation = Some(ProxyUiTcpRotationConfig {
        candidates: vec![
            ProxyUiTcpRotationCandidate {
                tcp_steps: vec![
                    tcp_step("tlsrec", "extlen"),
                    ProxyUiTcpChainStep {
                        kind: "hostfake".to_string(),
                        marker: "endhost+8".to_string(),
                        midhost_marker: "midsld".to_string(),
                        fake_host_template: "googlevideo.com".to_string(),
                        fake_order: String::new(),
                        fake_seq_mode: String::new(),
                        tcp_flags_set: String::new(),
                        tcp_flags_unset: String::new(),
                        tcp_flags_orig_set: String::new(),
                        tcp_flags_orig_unset: String::new(),
                        overlap_size: 0,
                        fake_mode: String::new(),
                        fragment_count: 0,
                        min_fragment_size: 0,
                        max_fragment_size: 0,
                        inter_segment_delay_ms: 0,
                        activation_filter: None,
                        ipv6_extension_profile: "none".to_string(),
                        random_fake_host: false,
                    },
                    tcp_step("split", "midsld"),
                ],
            },
            ProxyUiTcpRotationCandidate { tcp_steps: vec![tcp_step("split", "host+2")] },
        ],
        ..ProxyUiTcpRotationConfig::default()
    });

    let config = runtime_config_from_payload(ui_payload(ui)).expect("runtime config");
    let rotation = config.groups[0].actions.rotation_policy.as_ref().expect("rotation policy");

    assert_eq!(rotation.fails, 3);
    assert_eq!(rotation.retrans, 3);
    assert_eq!(rotation.seq, 65_536);
    assert_eq!(rotation.rst, 1);
    assert_eq!(rotation.time_secs, 60);
    assert_eq!(rotation.candidates.len(), 2);
    assert_eq!(rotation.candidates[0].tcp_chain[0].kind(), TcpChainStepKind::TlsRec);
    assert_eq!(rotation.candidates[0].tcp_chain[1].kind(), TcpChainStepKind::HostFake);
    assert_eq!(rotation.candidates[0].tcp_chain[2].kind(), TcpChainStepKind::Split);
    assert_eq!(rotation.candidates[1].tcp_chain[0].kind(), TcpChainStepKind::Split);
}

#[test]
fn ui_payload_rejects_empty_tcp_rotation_candidates() {
    let mut ui = minimal_ui();
    ui.chains.tcp_rotation =
        Some(ProxyUiTcpRotationConfig { candidates: Vec::new(), ..ProxyUiTcpRotationConfig::default() });

    let err = runtime_config_from_payload(ui_payload(ui)).expect_err("empty rotation");

    assert!(err.to_string().contains("chains.tcpRotation must declare at least one candidate"));
}

#[test]
fn ui_payload_rejects_malformed_tcp_rotation_candidate_chain() {
    let mut ui = minimal_ui();
    ui.chains.tcp_rotation = Some(ProxyUiTcpRotationConfig {
        candidates: vec![ProxyUiTcpRotationCandidate {
            tcp_steps: vec![seqovl_step("host+1", 12, "profile"), seqovl_step("midsld", 16, "rand")],
        }],
        ..ProxyUiTcpRotationConfig::default()
    });

    let err = runtime_config_from_payload(ui_payload(ui)).expect_err("invalid rotation candidate");

    assert!(err.to_string().contains("seqovl must appear at most once per tcp chain"));
}

#[test]
fn ui_payload_treats_fake_approx_steps_as_fake_payload_consumers() {
    for kind in ["fakedsplit", "fakeddisorder"] {
        let mut ui = minimal_ui();
        ui.chains.tcp_steps = vec![tcp_step(kind, "host+1")];
        ui.fake_packets.fake_tls_use_original = true;
        ui.fake_packets.fake_tls_dup_session_id = true;
        ui.fake_packets.fake_offset_marker = "host+1".to_string();

        let config = runtime_config_from_payload(ui_payload(ui)).expect("runtime config");
        let group = &config.groups[0];

        let expected_mode = if kind == "fakedsplit" { DesyncMode::Fake } else { DesyncMode::Disorder };

        assert_eq!(group.actions.tcp_chain[0].kind().as_mode(), Some(expected_mode));
        assert_eq!(group.actions.fake_offset.map(|offset| offset.delta), Some(1));
        assert_ne!(group.actions.fake_mod & FM_ORIG, 0);
        assert_ne!(group.actions.fake_mod & FM_DUPSID, 0);
    }
}

#[test]
fn ui_payload_rejects_non_terminal_fake_approx_step() {
    let mut ui = minimal_ui();
    ui.chains.tcp_steps.push(tcp_step("fakedsplit", "host+1"));
    ui.chains.tcp_steps.push(tcp_step("split", "endhost"));

    let err = runtime_config_from_payload(ui_payload(ui)).expect_err("non-terminal fakedsplit");

    assert!(err.to_string().contains("fakedsplit"));
}

#[test]
fn ui_payload_parses_fake_payload_profiles() {
    let mut ui = minimal_ui();
    ui.fake_packets.http_fake_profile = "cloudflare_get".to_string();
    ui.fake_packets.tls_fake_profile = "google_chrome".to_string();
    ui.fake_packets.udp_fake_profile = "dns_query".to_string();

    let config = runtime_config_from_payload(ui_payload(ui)).expect("runtime config");

    assert_eq!(config.groups[0].actions.http_fake_profile, HttpFakeProfile::CloudflareGet);
    assert_eq!(config.groups[0].actions.tls_fake_profile, TlsFakeProfile::GoogleChrome);
    assert_eq!(config.groups[0].actions.udp_fake_profile, UdpFakeProfile::DnsQuery);
}

#[test]
fn ui_payload_maps_fake_tls_source_and_secondary_profile() {
    let mut ui = minimal_ui();
    ui.fake_packets.fake_tls_source = "captured_client_hello".to_string();
    ui.fake_packets.fake_tls_secondary_profile = "google_chrome".to_string();

    let config = runtime_config_from_payload(ui_payload(ui)).expect("runtime config");

    assert_eq!(config.groups[0].actions.fake_tls_source, FakePacketSource::CapturedClientHello);
    assert_eq!(
        config.groups[0].actions.fake_tls_secondary_profile,
        cfg!(feature = "privileged-packets").then_some(TlsFakeProfile::GoogleChrome)
    );
}

#[test]
fn ui_payload_maps_fake_tcp_timestamp_settings() {
    let mut ui = minimal_ui();
    ui.fake_packets.fake_tcp_timestamp_enabled = true;
    ui.fake_packets.fake_tcp_timestamp_delta_ticks = -77;

    let config = runtime_config_from_payload(ui_payload(ui)).expect("runtime config");

    assert_eq!(config.groups[0].actions.fake_tcp_timestamp_enabled, cfg!(feature = "privileged-packets"));
    assert_eq!(config.groups[0].actions.fake_tcp_timestamp_delta_ticks, -77);
}

#[test]
fn ui_payload_maps_ip_id_mode_seqgroup() {
    let mut ui = minimal_ui();
    ui.fake_packets.ip_id_mode = "seqgroup".to_string();

    let config = runtime_config_from_payload(ui_payload(ui)).expect("runtime config");

    assert_eq!(
        config.groups[0].actions.ip_id_mode,
        cfg!(feature = "privileged-packets").then_some(ripdpi_packets::IpIdMode::SeqGroup)
    );
}

#[test]
fn ui_payload_rejects_invalid_ip_id_mode() {
    let mut ui = minimal_ui();
    ui.fake_packets.ip_id_mode = "bogus".to_string();

    let err = runtime_config_from_payload(ui_payload(ui)).expect_err("invalid ip id mode");

    assert!(err.to_string().contains("fakePackets.ipIdMode"));
}

#[test]
fn ui_payload_applies_edition_fake_order_and_flags() {
    let mut ui = minimal_ui();
    let mut step = tcp_step("fakedsplit", "host+1");
    step.fake_order = "2".to_string();
    step.fake_seq_mode = "sequential".to_string();
    step.tcp_flags_set = "psh".to_string();
    ui.chains.tcp_steps = vec![tcp_step("tlsrec", "extlen"), step];

    let config = runtime_config_from_payload(ui_payload(ui)).expect("runtime config");
    let parsed = &config.groups[0].actions.tcp_chain[1];

    assert_eq!(parsed.kind(), TcpChainStepKind::FakeSplit);
    #[cfg(feature = "privileged-packets")]
    {
        assert_eq!(parsed.fake_ordering().order, FakeOrder::RealFakeRealFake);
        assert_eq!(parsed.fake_ordering().seq_mode, FakeSeqMode::Sequential);
        assert_eq!(parsed.fake_flag_overrides().set, Some(0x08));
    }
    #[cfg(not(feature = "privileged-packets"))]
    {
        assert_eq!(parsed.fake_ordering().order, FakeOrder::BeforeEach);
        assert_eq!(parsed.fake_ordering().seq_mode, FakeSeqMode::Duplicate);
        assert_eq!(parsed.fake_flag_overrides().set, None);
    }
}

#[test]
fn ui_payload_rejects_fake_order_on_unsupported_step_kind() {
    let mut ui = minimal_ui();
    let mut step = tcp_step("split", "host+1");
    step.fake_order = "1".to_string();
    ui.chains.tcp_steps = vec![step];

    let err = runtime_config_from_payload(ui_payload(ui)).expect_err("unsupported fake ordering");

    assert!(err.to_string().contains("must not declare fake ordering fields"));
}

#[test]
fn ui_payload_rejects_invalid_hostfake_template() {
    for template in ["cdn/ex.example", "*.example.com", "пример.рф", "١.example", "K.example"] {
        let mut ui = minimal_ui();
        let mut step = tcp_step("hostfake", "endhost");
        step.fake_host_template = template.to_string();
        ui.chains.tcp_steps = vec![step];

        let error = runtime_config_from_payload(ui_payload(ui)).expect_err("invalid hostfake template");

        assert!(error.to_string().contains("fakeHostTemplate"), "{template}: {error}");
    }
}

#[cfg(feature = "privileged-packets")]
#[test]
fn ui_payload_rejects_hostfake_non_default_order_without_midhost() {
    let mut ui = minimal_ui();
    let mut step = tcp_step("hostfake", "endhost+8");
    step.fake_order = "1".to_string();
    ui.chains.tcp_steps = vec![tcp_step("tlsrec", "extlen"), step];

    let err = runtime_config_from_payload(ui_payload(ui)).expect_err("hostfake altorder without midhost");

    assert!(err.to_string().contains("hostfake fakeOrder requires midhostMarker"));
}

#[test]
fn ui_payload_maps_extended_http_parser_evasions_into_mod_http() {
    let mut ui = minimal_ui();
    ui.parser_evasions.host_mixed_case = true;
    ui.parser_evasions.domain_mixed_case = true;
    ui.parser_evasions.host_remove_spaces = true;
    ui.parser_evasions.http_method_eol = true;
    ui.parser_evasions.http_unix_eol = true;
    ui.parser_evasions.http_host_extra_space = true;
    ui.parser_evasions.http_host_tab = true;

    let config = runtime_config_from_payload(ui_payload(ui)).expect("runtime config");

    assert_eq!(
        config.groups[0].actions.mod_http,
        MH_HMIX | MH_DMIX | MH_SPACE | MH_METHODEOL | MH_UNIXEOL | MH_HOSTEXTRASPACE | MH_HOSTTAB
    );
}

#[cfg(feature = "privileged-packets")]
#[test]
fn ui_payload_rejects_unknown_ipv6_extension_profile() {
    let mut ui = minimal_ui();
    ui.chains.tcp_steps = vec![ProxyUiTcpChainStep {
        kind: "ipfrag2".to_string(),
        marker: "host+2".to_string(),
        midhost_marker: String::new(),
        fake_host_template: String::new(),
        fake_order: String::new(),
        fake_seq_mode: String::new(),
        tcp_flags_set: String::new(),
        tcp_flags_unset: String::new(),
        tcp_flags_orig_set: String::new(),
        tcp_flags_orig_unset: String::new(),
        overlap_size: 0,
        fake_mode: String::new(),
        fragment_count: 0,
        min_fragment_size: 0,
        max_fragment_size: 0,
        inter_segment_delay_ms: 0,
        activation_filter: None,
        ipv6_extension_profile: "bogus".to_string(),
        random_fake_host: false,
    }];

    let err = runtime_config_from_payload(ui_payload(ui)).expect_err("invalid ipv6 extension profile");

    assert!(err.to_string().contains("Unsupported ipv6ExtensionProfile"));
}

#[test]
fn ui_payload_rejects_udp_ipv6_profiles_without_ipfrag2() {
    for kind in [
        "fake_burst",
        "dummy_prepend",
        "quic_sni_split",
        "quic_fake_version",
        "quic_crypto_split",
        "quic_padding_ladder",
        "quic_cid_churn",
        "quic_packet_number_gap",
        "quic_version_negotiation_decoy",
        "quic_multi_initial_realistic",
    ] {
        for profile in ["hopByHop", "hopByHop2", "destOpt", "hopByHopDestOpt"] {
            let mut ui = minimal_ui();
            let mut step = udp_step(kind, 1);
            step.ipv6_extension_profile = profile.to_string();
            ui.chains.udp_steps = vec![step];

            let error = runtime_config_from_payload(ui_payload(ui)).expect_err("IPv6 profile without ipfrag2_udp");

            assert!(
                error.to_string().contains("ipv6ExtensionProfile is only supported for kind=ipfrag2_udp"),
                "{kind}: {profile}: {error}"
            );
        }
        for profile in ["none", "", "  none  "] {
            let mut ui = minimal_ui();
            let mut step = udp_step(kind, 1);
            step.ipv6_extension_profile = profile.to_string();
            ui.chains.udp_steps = vec![step];
            assert!(runtime_config_from_payload(ui_payload(ui)).is_ok(), "{kind}: {profile}");
        }
    }
}

#[cfg(feature = "privileged-packets")]
#[test]
fn ui_payload_preserves_udp_ipfrag2_ipv6_profiles() {
    for (profile, expected) in [
        ("none", (false, false, false)),
        ("", (false, false, false)),
        ("hopByHop", (true, false, false)),
        ("hopByHop2", (true, false, true)),
        ("destOpt", (false, true, false)),
        ("hopByHopDestOpt", (true, true, false)),
    ] {
        let mut ui = minimal_ui();
        let mut step = udp_step("ipfrag2_udp", 0);
        step.split_bytes = 8;
        step.ipv6_extension_profile = profile.to_string();
        ui.chains.udp_steps = vec![step];

        let config = runtime_config_from_payload(ui_payload(ui)).expect("supported IPv6 profile");
        let step = config.groups[0].actions.udp_chain[0];

        assert_eq!((step.ipv6_hop_by_hop, step.ipv6_dest_opt, step.ipv6_dest_opt2), expected, "{profile}");
    }
}

#[test]
fn legacy_flat_ui_json_is_rejected() {
    let err = parse_proxy_config_json(
        &serde_json::json!({
            "kind": "ui",
            "ip": "127.0.0.1",
            "port": 1080,
            "desyncMethod": "disorder",
        })
        .to_string(),
    )
    .expect_err("legacy flat ui config should be rejected");

    assert!(err.to_string().contains("Legacy flat UI config JSON is not supported"));
}

#[test]
fn grouped_ui_json_requires_at_least_one_nested_section() {
    let err = parse_proxy_config_json(&serde_json::json!({ "kind": "ui" }).to_string())
        .expect_err("ui payload without grouped sections should be rejected");

    assert!(err.to_string().contains("at least one nested section"));
}

// --- schemaVersion envelope tests ---

/// Serializes `ui_payload(minimal_ui())` to a current-version JSON object.
fn ui_payload_json_object() -> serde_json::Map<String, serde_json::Value> {
    let mut payload = serde_json::to_value(ui_payload(minimal_ui())).expect("serialize ui payload");
    let object = payload.as_object_mut().expect("ui payload object");
    object.clone()
}

#[test]
fn payload_without_schema_version_is_rejected() {
    let mut object = ui_payload_json_object();
    object.remove("schemaVersion");

    let err = parse_proxy_config_json(&serde_json::Value::Object(object).to_string())
        .expect_err("payload without schemaVersion should be rejected");

    assert!(err.to_string().contains("schemaVersion"), "error should name schemaVersion: {err}");
}

#[test]
fn payload_with_explicit_schema_version_two_parses() {
    let mut object = ui_payload_json_object();
    object.insert("schemaVersion".to_string(), serde_json::json!(2));

    let parsed = parse_proxy_config_json(&serde_json::Value::Object(object).to_string())
        .expect("payload with schemaVersion 2 should parse");

    assert_eq!(parsed.schema_version(), 2);
}

#[test]
fn payload_with_old_schema_version_is_rejected() {
    let mut object = ui_payload_json_object();
    object.insert("schemaVersion".to_string(), serde_json::json!(1));

    let err = parse_proxy_config_json(&serde_json::Value::Object(object).to_string())
        .expect_err("payload with schemaVersion 1 should be rejected");

    assert_eq!(err, ProxyConfigError::UnsupportedSchemaVersion { found: 1 });
    assert!(
        err.to_string().contains("unsupported native config schemaVersion 1"),
        "error should name the found version, got: {err}"
    );
}

#[test]
fn payload_with_future_schema_version_is_rejected() {
    let mut object = ui_payload_json_object();
    object.insert("schemaVersion".to_string(), serde_json::json!(3));

    let err = parse_proxy_config_json(&serde_json::Value::Object(object).to_string())
        .expect_err("payload with schemaVersion 3 should be rejected");

    assert_eq!(err, ProxyConfigError::UnsupportedSchemaVersion { found: 3 });
}

#[test]
fn runtime_config_envelope_rejects_unsupported_schema_version() {
    // A payload constructed outside `parse_proxy_config_json` is still validated
    // at the conversion entry point.
    let payload = ProxyConfigPayload::CommandLine {
        args: vec!["ripdpi".to_string(), "--split".to_string(), "host+1".to_string()],
        host_autolearn_store_path: None,
        destination_routing: ProxyUiDestinationRoutingConfig::default(),
        geoip_db_path: None,
        geosite_db_path: None,
        runtime_context: None,
        log_context: None,
        session_overrides: None,
        schema_version: 3,
    };

    let err = runtime_config_envelope_from_payload(payload).expect_err("schemaVersion 3 should be rejected");

    assert_eq!(err, ProxyConfigError::UnsupportedSchemaVersion { found: 3 });
}

#[test]
fn command_line_payload_requires_runnable_config() {
    let err = runtime_config_from_payload(ProxyConfigPayload::CommandLine {
        args: vec!["ripdpi".to_string(), "--help".to_string()],
        host_autolearn_store_path: None,
        destination_routing: ProxyUiDestinationRoutingConfig::default(),
        geoip_db_path: None,
        geosite_db_path: None,
        runtime_context: None,
        log_context: None,
        session_overrides: None,
        schema_version: 2,
    })
    .expect_err("help should not produce runnable config");

    assert!(err.to_string().contains("runnable"));
}

#[test]
fn command_line_lan_listener_requires_auth_after_session_overrides() {
    let payload = |auth_token: Option<&str>| ProxyConfigPayload::CommandLine {
        args: vec!["--ip".to_string(), "0.0.0.0".to_string()],
        host_autolearn_store_path: None,
        destination_routing: ProxyUiDestinationRoutingConfig::default(),
        geoip_db_path: None,
        geosite_db_path: None,
        runtime_context: None,
        log_context: None,
        session_overrides: auth_token.map(|token| ProxySessionOverrides {
            listen_port_override: None,
            auth_token: Some(token.to_string()),
            listen_unix_path: None,
        }),
        schema_version: 2,
    };
    assert!(runtime_config_envelope_from_payload(payload(None)).is_err());
    let allowed = runtime_config_envelope_from_payload(payload(Some("secret"))).expect("authenticated LAN listener");
    assert_eq!(allowed.config.network.listen.auth_token.as_deref(), Some("secret"));
}

#[test]
fn command_line_session_overrides_apply_ephemeral_port_and_auth_token() {
    let envelope = runtime_config_envelope_from_payload(ProxyConfigPayload::CommandLine {
        args: vec!["ripdpi".to_string(), "--port".to_string(), "1081".to_string()],
        host_autolearn_store_path: None,
        destination_routing: ProxyUiDestinationRoutingConfig::default(),
        geoip_db_path: None,
        geosite_db_path: None,
        runtime_context: None,
        log_context: None,
        session_overrides: Some(ProxySessionOverrides {
            listen_port_override: Some(0),
            auth_token: Some("alpha-123".to_string()),
            listen_unix_path: None,
        }),
        schema_version: 2,
    })
    .expect("runtime config envelope");

    assert_eq!(envelope.config.network.listen.listen_port, 0);
    assert_eq!(envelope.config.network.listen.auth_token.as_deref(), Some("alpha-123"));
}

#[test]
fn kotlin_ui_json_session_overrides_apply_ephemeral_port_and_auth_token() {
    let mut payload = serde_json::to_value(minimal_ui()).expect("serialize minimal ui");
    let object = payload.as_object_mut().expect("minimal ui object");
    object.insert("kind".to_string(), serde_json::json!("ui"));
    object.insert("schemaVersion".to_string(), serde_json::json!(2));
    object.insert("strategyPreset".to_string(), serde_json::json!("ripdpi_default"));
    object.insert(
        "runtimeContext".to_string(),
        serde_json::json!({
            "protectPath": "/tmp/protect.sock",
        }),
    );
    object.insert(
        "logContext".to_string(),
        serde_json::json!({
            "runtimeId": "runtime-1",
            "mode": "VPN",
        }),
    );
    object.insert(
        "sessionOverrides".to_string(),
        serde_json::json!({
            "listenPortOverride": 0,
            "authToken": "alpha-123",
        }),
    );

    let parsed = parse_proxy_config_json(&payload.to_string()).expect("parse kotlin ui json");
    let envelope = runtime_config_envelope_from_payload(parsed).expect("runtime config envelope");

    assert_eq!(envelope.config.network.listen.listen_port, 0);
    assert_eq!(envelope.config.network.listen.auth_token.as_deref(), Some("alpha-123"));
    assert_eq!(envelope.config.process.protect_path.as_deref(), Some("/tmp/protect.sock"));
    assert_eq!(envelope.runtime_context.and_then(|context| context.protect_path).as_deref(), Some("/tmp/protect.sock"),);
    assert_eq!(envelope.log_context.and_then(|context| context.runtime_id).as_deref(), Some("runtime-1"),);
}

#[test]
fn invalid_session_override_listen_port_is_rejected() {
    let err = runtime_config_envelope_from_payload(ProxyConfigPayload::CommandLine {
        args: vec!["ripdpi".to_string(), "--port".to_string(), "1081".to_string()],
        host_autolearn_store_path: None,
        destination_routing: ProxyUiDestinationRoutingConfig::default(),
        geoip_db_path: None,
        geosite_db_path: None,
        runtime_context: None,
        log_context: None,
        session_overrides: Some(ProxySessionOverrides {
            listen_port_override: Some(-1),
            auth_token: Some("alpha-123".to_string()),
            listen_unix_path: None,
        }),
        schema_version: 2,
    })
    .expect_err("invalid listen port override");

    assert!(err.to_string().contains("listenPortOverride"));
}

fn unix_path_overrides(
    listen_port_override: Option<i32>,
    auth_token: Option<&str>,
    listen_unix_path: &str,
) -> Result<RuntimeConfigEnvelope, ProxyConfigError> {
    runtime_config_envelope_from_payload(ProxyConfigPayload::CommandLine {
        args: vec!["ripdpi".to_string()],
        host_autolearn_store_path: None,
        destination_routing: ProxyUiDestinationRoutingConfig::default(),
        geoip_db_path: None,
        geosite_db_path: None,
        runtime_context: None,
        log_context: None,
        session_overrides: Some(ProxySessionOverrides {
            listen_port_override,
            auth_token: auth_token.map(str::to_string),
            listen_unix_path: Some(listen_unix_path.to_string()),
        }),
        schema_version: 2,
    })
}

#[test]
fn session_overrides_without_a_unix_path_serialize_as_before() {
    let overrides = ProxySessionOverrides {
        listen_port_override: Some(0),
        auth_token: Some("alpha-123".to_string()),
        listen_unix_path: None,
    };

    assert_eq!(
        serde_json::to_string(&overrides).expect("serialize overrides"),
        r#"{"listenPortOverride":0,"authToken":"alpha-123"}"#
    );
}

#[test]
fn session_override_listen_unix_path_sets_the_unix_listener() {
    let envelope = unix_path_overrides(None, Some("alpha-123"), "/data/files/px-0123").expect("unix listen path");

    assert_eq!(envelope.config.network.listen.unix_path.as_deref(), Some(std::path::Path::new("/data/files/px-0123")));
    assert_eq!(envelope.config.network.listen.auth_token.as_deref(), Some("alpha-123"));
}

#[test]
fn invalid_session_override_listen_unix_path_is_rejected() {
    let too_long = format!("/{}", "a".repeat(107));
    let longest_fit = format!("/{}", "a".repeat(106));
    let cases = [
        ("empty path", unix_path_overrides(None, Some("alpha-123"), "")),
        ("relative path", unix_path_overrides(None, Some("alpha-123"), "files/px-0123")),
        ("path too long", unix_path_overrides(None, Some("alpha-123"), &too_long)),
        ("port override", unix_path_overrides(Some(0), Some("alpha-123"), "/data/files/px-0123")),
        ("missing token", unix_path_overrides(None, None, "/data/files/px-0123")),
    ];
    for (name, result) in cases {
        let err = result.expect_err(name);
        assert!(err.to_string().contains("listenUnixPath"), "{name}: {err}");
    }
    unix_path_overrides(None, Some("alpha-123"), &longest_fit).expect("107 bytes fit sun_path with its NUL");
}

#[test]
fn runtime_context_sanitizes_direct_path_capabilities() {
    let envelope = runtime_config_envelope_from_payload(ProxyConfigPayload::CommandLine {
        args: vec!["ripdpi".to_string(), "--split".to_string(), "host+1".to_string()],
        host_autolearn_store_path: None,
        destination_routing: ProxyUiDestinationRoutingConfig::default(),
        geoip_db_path: None,
        geosite_db_path: None,
        runtime_context: Some(ProxyRuntimeContext {
            encrypted_dns: None,
            protect_path: None,
            strategy_chain_yaml: None,
            lua_script_base_dir: None,
            preferred_edges: std::collections::BTreeMap::default(),
            direct_path_capabilities: vec![
                ProxyDirectPathCapability {
                    authority: " Example.org:443. ".to_string(),
                    quic_usable: Some(false),
                    udp_usable: Some(false),
                    fallback_required: Some(true),
                    repeated_handshake_failure_class: Some(" tcp_reset ".to_string()),
                    transport_policy_version: -1,
                    ip_set_digest: " 203.0.113.10,203.0.113.11 ".to_string(),
                    dns_classification: Some(" ech_capable ".to_string()),
                    quic_mode: " soft_disable ".to_string(),
                    preferred_stack: " h2 ".to_string(),
                    dns_mode: " doh_primary ".to_string(),
                    tcp_family: " rec_pre_sni ".to_string(),
                    outcome: " no_direct_solution ".to_string(),
                    transport_class: Some(" sni_tls_suspect ".to_string()),
                    reason_code: Some(" tcp_post_client_hello_failure ".to_string()),
                    cooldown_until: Some(-1),
                    updated_at: -10,
                },
                ProxyDirectPathCapability {
                    authority: "   ".to_string(),
                    quic_usable: None,
                    udp_usable: None,
                    fallback_required: None,
                    repeated_handshake_failure_class: None,
                    transport_policy_version: 0,
                    ip_set_digest: String::new(),
                    dns_classification: None,
                    quic_mode: "ALLOW".to_string(),
                    preferred_stack: "H3".to_string(),
                    dns_mode: "SYSTEM".to_string(),
                    tcp_family: "NONE".to_string(),
                    outcome: "TRANSPARENT_OK".to_string(),
                    transport_class: None,
                    reason_code: None,
                    cooldown_until: None,
                    updated_at: 0,
                },
            ],
            morph_policy: Some(ProxyMorphPolicy {
                id: " balanced ".to_string(),
                first_flight_size_min: -10,
                first_flight_size_max: 700,
                padding_envelope_min: -1,
                padding_envelope_max: 80,
                entropy_target_permil: -50,
                tcp_burst_cadence_ms: vec![0, -5, 12],
                tls_burst_cadence_ms: vec![8, -2],
                quic_burst_profile: " Compat_Burst ".to_string(),
                fake_packet_shape_profile: " Compat_Default ".to_string(),
            }),
            connection_concurrency: None,
        }),
        log_context: None,
        session_overrides: None,
        schema_version: 2,
    })
    .expect("runtime config envelope");

    let mut runtime_context = envelope.runtime_context.expect("runtime context");
    let capability = runtime_context.direct_path_capabilities.pop().expect("capability");
    let morph_policy = runtime_context.morph_policy.expect("morph policy");

    assert_eq!(capability.authority, "example.org:443");
    assert_eq!(capability.quic_usable, Some(false));
    assert_eq!(capability.udp_usable, Some(false));
    assert_eq!(capability.fallback_required, Some(true));
    assert_eq!(capability.repeated_handshake_failure_class.as_deref(), Some("tcp_reset"));
    assert_eq!(capability.transport_policy_version, 0);
    assert_eq!(capability.ip_set_digest, "203.0.113.10,203.0.113.11");
    assert_eq!(capability.dns_classification.as_deref(), Some("ECH_CAPABLE"));
    assert_eq!(capability.quic_mode, "SOFT_DISABLE");
    assert_eq!(capability.preferred_stack, "H2");
    assert_eq!(capability.dns_mode, "DOH_PRIMARY");
    assert_eq!(capability.tcp_family, "REC_PRE_SNI");
    assert_eq!(capability.outcome, "NO_DIRECT_SOLUTION");
    assert_eq!(capability.transport_class.as_deref(), Some("SNI_TLS_SUSPECT"));
    assert_eq!(capability.reason_code.as_deref(), Some("TCP_POST_CLIENT_HELLO_FAILURE"));
    assert_eq!(capability.cooldown_until, None);
    assert_eq!(capability.updated_at, 0);
    assert_eq!(morph_policy.id, "balanced");
    assert_eq!(morph_policy.first_flight_size_min, 0);
    assert_eq!(morph_policy.first_flight_size_max, 700);
    assert_eq!(morph_policy.padding_envelope_min, 0);
    assert_eq!(morph_policy.padding_envelope_max, 80);
    assert_eq!(morph_policy.entropy_target_permil, 0);
    assert_eq!(morph_policy.tcp_burst_cadence_ms, vec![0, 0, 12]);
    assert_eq!(morph_policy.tls_burst_cadence_ms, vec![8, 0]);
    assert_eq!(morph_policy.quic_burst_profile, "compat_burst");
    assert_eq!(morph_policy.fake_packet_shape_profile, "compat_default");
}

#[test]
fn invalid_quic_fake_profile_is_rejected() {
    let mut ui = minimal_ui();
    ui.quic.fake_profile = "bogus".to_string();

    let err = runtime_config_from_payload(ui_payload(ui)).expect_err("invalid quic profile");

    assert!(err.to_string().contains("quicFakeProfile"));
}

#[test]
fn invalid_http_fake_profile_is_rejected() {
    let mut ui = minimal_ui();
    ui.fake_packets.http_fake_profile = "bogus".to_string();

    let err = runtime_config_from_payload(ui_payload(ui)).expect_err("invalid http profile");

    assert!(err.to_string().contains("httpFakeProfile"));
}

#[test]
fn adaptive_hostfake_marker_is_rejected() {
    let mut ui = minimal_ui();
    ui.chains.tcp_steps.push(tcp_step("hostfake", "auto(host)"));

    let err = runtime_config_from_payload(ui_payload(ui)).expect_err("adaptive hostfake marker");

    assert!(err.to_string().contains("hostfake"));
}

#[test]
fn adaptive_hostfake_midhost_marker_is_rejected() {
    let mut ui = minimal_ui();
    ui.chains.tcp_steps.push(ProxyUiTcpChainStep {
        kind: "hostfake".to_string(),
        marker: "endhost+8".to_string(),
        midhost_marker: "auto(midsld)".to_string(),
        fake_host_template: String::new(),
        fake_order: String::new(),
        fake_seq_mode: String::new(),
        tcp_flags_set: String::new(),
        tcp_flags_unset: String::new(),
        tcp_flags_orig_set: String::new(),
        tcp_flags_orig_unset: String::new(),
        overlap_size: 0,
        fake_mode: String::new(),
        fragment_count: 0,
        min_fragment_size: 0,
        max_fragment_size: 0,
        inter_segment_delay_ms: 0,
        activation_filter: None,
        ipv6_extension_profile: "none".to_string(),
        random_fake_host: false,
    });

    let err = runtime_config_from_payload(ui_payload(ui)).expect_err("adaptive hostfake midhost");

    assert!(err.to_string().contains("midhostMarker"));
}

#[test]
fn adaptive_fake_offset_marker_is_rejected() {
    let mut ui = minimal_ui();
    ui.chains.tcp_steps = vec![tcp_step("fake", "host+1")];
    ui.fake_packets.fake_offset_marker = "auto(host)".to_string();

    let err = runtime_config_from_payload(ui_payload(ui)).expect_err("adaptive fake offset");

    assert!(err.to_string().contains("fakeOffsetMarker"));
}

#[test]
fn empty_fake_offset_marker_uses_compat_default_offset() {
    let mut ui = minimal_ui();
    ui.chains.tcp_steps = vec![tcp_step("fake", "host+1")];
    ui.fake_packets.fake_offset_marker.clear();

    let config = runtime_config_from_payload(ui_payload(ui)).expect("fake offset fallback");

    assert_eq!(config.groups[0].actions.fake_offset, Some(OffsetExpr::absolute(0)));
}

#[cfg(feature = "privileged-packets")]
#[test]
fn ui_payload_rejects_ipfrag2_mixed_with_other_send_steps() {
    let chains = [
        vec![tcp_step("tlsrec", "extlen"), tcp_step("ipfrag2", "host+2"), tcp_step("split", "endhost")],
        vec![tcp_step("split", "host+2"), tcp_step("ipfrag2", "endhost")],
        vec![tcp_step("disorder", "host+2"), tcp_step("ipfrag2", "endhost")],
        vec![tcp_step("ipfrag2", "host+2"), tcp_step("ipfrag2", "endhost")],
        vec![tcp_step("tlsrec", "extlen"), tcp_step("split", "host+2"), tcp_step("ipfrag2", "endhost")],
    ];
    for chain in chains {
        let mut ui = minimal_ui();
        ui.chains.tcp_steps = chain;

        let err = runtime_config_from_payload(ui_payload(ui)).expect_err("ipfrag2 mixed with another send step");

        assert!(err.to_string().contains("ipfrag2 must be the only tcp send step"));
    }
}

#[cfg(feature = "privileged-packets")]
#[test]
fn ui_payload_rejects_ipfrag2_udp_with_count() {
    let mut ui = minimal_ui();
    ui.chains.udp_steps = vec![ProxyUiUdpChainStep {
        kind: "ipfrag2_udp".to_string(),
        count: 1,
        split_bytes: 8,
        activation_filter: None,
        ipv6_extension_profile: "none".to_string(),
    }];

    let err = runtime_config_from_payload(ui_payload(ui)).expect_err("ipfrag2_udp count");

    assert!(err.to_string().contains("must not declare count"));
}

#[cfg(feature = "privileged-packets")]
#[test]
fn ui_payload_rejects_ipfrag2_udp_without_positive_split_bytes() {
    let mut ui = minimal_ui();
    ui.chains.udp_steps = vec![ProxyUiUdpChainStep {
        kind: "ipfrag2_udp".to_string(),
        count: 0,
        split_bytes: 0,
        activation_filter: None,
        ipv6_extension_profile: "none".to_string(),
    }];

    let err = runtime_config_from_payload(ui_payload(ui)).expect_err("ipfrag2_udp splitBytes");

    assert!(err.to_string().contains("must declare positive splitBytes"));
}

#[test]
fn ui_payload_rejects_split_bytes_for_non_ipfrag_udp_steps() {
    let mut ui = minimal_ui();
    ui.chains.udp_steps = vec![ProxyUiUdpChainStep {
        kind: "fake_burst".to_string(),
        count: 2,
        split_bytes: 8,
        activation_filter: None,
        ipv6_extension_profile: "none".to_string(),
    }];

    let err = runtime_config_from_payload(ui_payload(ui)).expect_err("fake_burst splitBytes");

    assert!(err.to_string().contains("splitBytes is only supported"));
}

#[test]
fn ui_payload_limits_fake_burst_count() {
    let mut ui = minimal_ui();
    ui.chains.udp_steps = vec![udp_step("fake_burst", 64)];
    runtime_config_from_payload(ui_payload(ui)).expect("64 is accepted");

    let mut ui = minimal_ui();
    ui.chains.udp_steps = vec![udp_step("fake_burst", 65)];
    let err = runtime_config_from_payload(ui_payload(ui)).expect_err("65 is rejected");

    assert!(err.to_string().contains("fake_burst count must be at most 64"));
}

#[test]
fn ui_payload_limits_quic_padding_ladder_count() {
    let mut ui = minimal_ui();
    ui.chains.udp_steps = vec![udp_step("quic_padding_ladder", 31)];
    runtime_config_from_payload(ui_payload(ui)).expect("31 is accepted");

    let mut ui = minimal_ui();
    ui.chains.udp_steps = vec![udp_step("quic_padding_ladder", 32)];
    let err = runtime_config_from_payload(ui_payload(ui)).expect_err("32 is rejected");

    assert!(err.to_string().contains("quic_padding_ladder count must be at most 31"));
}

#[test]
fn ui_payload_limits_quic_crypto_split_counts() {
    for count in [0, 1, 64] {
        let mut ui = minimal_ui();
        ui.chains.udp_steps = vec![udp_step("quic_crypto_split", count)];
        runtime_config_from_payload(ui_payload(ui)).expect("bounded CRYPTO split count");
    }
    for count in [65, i32::MAX] {
        let mut ui = minimal_ui();
        ui.chains.udp_steps = vec![udp_step("quic_crypto_split", count)];
        let err = runtime_config_from_payload(ui_payload(ui)).expect_err("excess CRYPTO split count");
        assert!(err.to_string().contains("quic_crypto_split"));
    }
    let mut ui = minimal_ui();
    ui.chains.udp_steps = vec![udp_step("quic_crypto_split", 32), udp_step("quic_crypto_split", 32)];
    runtime_config_from_payload(ui_payload(ui)).expect("64 combined CRYPTO split packets");
    let mut ui = minimal_ui();
    ui.chains.udp_steps = vec![udp_step("quic_crypto_split", 32), udp_step("quic_crypto_split", 33)];
    let err = runtime_config_from_payload(ui_payload(ui)).expect_err("excess combined CRYPTO split count");
    assert!(err.to_string().contains("quic_crypto_split"));
}

#[test]
fn ui_payload_limits_quic_packet_number_gap_count() {
    for count in [0, 64] {
        let mut ui = minimal_ui();
        ui.chains.udp_steps = vec![udp_step("quic_packet_number_gap", count)];
        runtime_config_from_payload(ui_payload(ui)).expect("bounded gap count is accepted");
    }
    for count in [65, i32::MAX] {
        let mut ui = minimal_ui();
        ui.chains.udp_steps = vec![udp_step("quic_packet_number_gap", count)];
        let err = runtime_config_from_payload(ui_payload(ui)).expect_err("excessive gap count is rejected");
        assert!(err.to_string().contains("quic_packet_number_gap count must be at most 64"));
    }
}

#[test]
fn ui_payload_limits_total_quic_packet_number_gap_count() {
    for (second_count, accepted) in [(32, true), (33, false)] {
        let mut ui = minimal_ui();
        ui.chains.udp_steps =
            vec![udp_step("quic_packet_number_gap", 32), udp_step("quic_packet_number_gap", second_count)];
        let result = runtime_config_from_payload(ui_payload(ui));
        if accepted {
            result.expect("64 gap packets across the chain are accepted");
        } else {
            let err = result.expect_err("more than 64 gap packets across the chain are rejected");
            assert!(err.to_string().contains("quic_packet_number_gap total count must be at most 64"));
        }
    }
}

#[cfg(feature = "privileged-packets")]
#[test]
fn ui_payload_rejects_mixed_ipfrag2_udp_chain() {
    let mut ui = minimal_ui();
    ui.chains.udp_steps = vec![
        ProxyUiUdpChainStep {
            kind: "ipfrag2_udp".to_string(),
            count: 0,
            split_bytes: 8,
            activation_filter: None,
            ipv6_extension_profile: "none".to_string(),
        },
        udp_step("fake_burst", 1),
    ];

    let err = runtime_config_from_payload(ui_payload(ui)).expect_err("mixed ipfrag2_udp chain");

    assert!(err.to_string().contains("ipfrag2_udp must be the only udp chain step"));
}

#[test]
fn ech_fake_offset_marker_is_rejected() {
    for marker in ["echext", "echext+4"] {
        let mut ui = minimal_ui();
        ui.chains.tcp_steps = vec![tcp_step("fake", "host+1")];
        ui.fake_packets.fake_offset_marker = marker.to_string();

        let err = runtime_config_from_payload(ui_payload(ui)).expect_err("ech fake offset");

        assert!(err.to_string().contains("fakeOffsetMarker"), "{marker} should reference fakeOffsetMarker");
    }
}

#[test]
fn ui_payload_preserves_udp_fake_ttl() {
    let mut ui = minimal_ui();
    ui.fake_packets.fake_ttl = 1;

    let config = runtime_config_from_payload(ui_payload(ui)).expect("fixed UDP fake TTL config");
    let udp_group = config.groups.iter().find(|group| group.matches.proto == IS_UDP).expect("UDP group");

    assert_eq!(udp_group.actions.ttl, Some(1));
    assert_eq!(udp_group.actions.auto_ttl, None);
}

#[test]
fn ui_payload_maps_adaptive_fake_ttl_and_fallback() {
    let mut ui = minimal_ui();
    ui.fake_packets.fake_ttl = 11;
    ui.fake_packets.adaptive_fake_ttl_enabled = true;
    ui.fake_packets.adaptive_fake_ttl_delta = -1;
    ui.fake_packets.adaptive_fake_ttl_min = 3;
    ui.fake_packets.adaptive_fake_ttl_max = 12;
    ui.fake_packets.adaptive_fake_ttl_fallback = 9;

    let config = runtime_config_from_payload(ui_payload(ui)).expect("adaptive fake ttl config");
    let group = &config.groups[0];

    assert_eq!(group.actions.auto_ttl, Some(AutoTtlConfig { delta: -1, min_ttl: 3, max_ttl: 12 }),);
    assert_eq!(group.actions.ttl, Some(9));
    let udp_group = config.groups.iter().find(|group| group.matches.proto == IS_UDP).expect("UDP group");
    assert_eq!(udp_group.actions.auto_ttl, None);
    assert_eq!(udp_group.actions.ttl, Some(11));
}

#[test]
fn ui_payload_rejects_invalid_adaptive_fake_ttl_window() {
    let mut ui = minimal_ui();
    ui.fake_packets.adaptive_fake_ttl_enabled = true;
    ui.fake_packets.adaptive_fake_ttl_min = 12;
    ui.fake_packets.adaptive_fake_ttl_max = 3;

    let err = runtime_config_from_payload(ui_payload(ui)).expect_err("invalid adaptive ttl window");

    assert!(err.to_string().contains("adaptive fake TTL window"));
}

#[test]
fn active_awg_dns_snapshot_reaches_runtime_without_rewriting_destination_policy() {
    let mut ui = minimal_ui();
    ui.warp.enabled = true;
    ui.warp.route_mode = "rules".into();
    ui.warp.route_hosts = "__ripdpi_awg_all_traffic__".into();
    ui.warp.awg_dns_servers = vec!["10.77.0.1".into(), "fd77::1".into()];
    ui.warp.local_socks_port = 10809;
    ui.destination_routing = destination_policy_with_digest(vec![ProxyUiDestinationRoutingRule {
        action: ProxyUiDestinationRoutingAction::Direct,
        network: ProxyUiDestinationRoutingNetwork::Both,
        domains: Vec::new(),
        ip_ranges: vec![ProxyUiDestinationIpMatcher {
            kind: ProxyUiDestinationIpMatcherKind::Cidr,
            value: "10.0.0.0/8".into(),
        }],
        destination_ports: Vec::new(),
    }]);
    let digest = ui.destination_routing.canonical_digest.clone();
    let json = serde_json::to_string(&ui_payload(ui)).unwrap();
    let payload = parse_proxy_config_json(&json).expect("valid active AWG envelope");
    let config = runtime_config_from_payload(payload).expect("valid AWG runtime");
    assert_eq!(
        config.awg_dns_servers,
        vec!["10.77.0.1".parse::<std::net::IpAddr>().unwrap(), "fd77::1".parse().unwrap()]
    );
    assert_eq!(config.destination_routing.canonical_digest, digest);
    assert_eq!(config.destination_routing.rules.len(), 1);
    assert!(
        config
            .groups
            .iter()
            .all(|group| group.policy.ext_socks.as_ref().unwrap().addr == "127.0.0.1:10809".parse().unwrap())
    );
}

#[test]
fn ui_payload_rejects_unsupported_split_repetition() {
    for marker in ["1:3:5", "host+2:2", "host+2:1:1", "host+2:1:-1"] {
        let mut ui = minimal_ui();
        ui.chains.tcp_steps = vec![tcp_step("split", marker)];
        assert!(runtime_config_from_payload(ui_payload(ui)).is_err(), "{marker} should be rejected");
    }
}

#[test]
fn ui_payload_preserves_single_split_and_tlsrec_repetition() {
    for marker in ["host+2", "host+2:1", "host+2:1:0"] {
        let mut ui = minimal_ui();
        ui.chains.tcp_steps = vec![tcp_step("split", marker)];
        assert!(runtime_config_from_payload(ui_payload(ui)).is_ok(), "{marker} should be accepted");
    }
    let mut ui = minimal_ui();
    ui.chains.tcp_steps = vec![tcp_step("tlsrec", "1:3:5")];
    let config = runtime_config_from_payload(ui_payload(ui)).expect("tlsrec repetitions");
    assert_eq!(
        config.groups[0].actions.tcp_chain[0].offset(),
        ripdpi_config::OffsetExpr::absolute(1).with_repeat_skip(3, 5)
    );
}

#[test]
fn ui_payload_limits_dummy_prepend_counts() {
    for counts in [vec![0], vec![64], vec![32, 32]] {
        let mut ui = minimal_ui();
        ui.chains.udp_steps = counts.into_iter().map(|count| udp_step("dummy_prepend", count)).collect();
        runtime_config_from_payload(ui_payload(ui)).expect("bounded dummy count accepted");
    }
    for counts in [vec![65], vec![32, 33]] {
        let mut ui = minimal_ui();
        ui.chains.udp_steps = counts.into_iter().map(|count| udp_step("dummy_prepend", count)).collect();
        let err = runtime_config_from_payload(ui_payload(ui)).expect_err("excessive dummy count rejected");
        assert!(err.to_string().contains("dummy_prepend"));
        assert!(err.to_string().contains("64"));
    }
}

#[test]
fn ui_payload_bounds_quic_version_decoy_counts_and_combined_repeats() {
    for count in [-1, 65, i32::MAX] {
        let mut ui = minimal_ui();
        ui.chains.udp_steps = vec![udp_step("quic_version_negotiation_decoy", count)];
        assert!(runtime_config_from_payload(ui_payload(ui)).is_err(), "count {count}");
    }
    for counts in [vec![0], vec![64], vec![32, 32]] {
        let mut ui = minimal_ui();
        ui.chains.udp_steps =
            counts.into_iter().map(|count| udp_step("quic_version_negotiation_decoy", count)).collect();
        runtime_config_from_payload(ui_payload(ui)).expect("bounded decoy repeats");
    }
    let mut ui = minimal_ui();
    ui.chains.udp_steps =
        vec![udp_step("quic_version_negotiation_decoy", 32), udp_step("quic_version_negotiation_decoy", 33)];
    assert!(runtime_config_from_payload(ui_payload(ui)).is_err());
}

#[path = "tests_conversion/quic_sni_budget.rs"]
mod quic_sni_budget;

#[cfg(not(feature = "privileged-packets"))]
#[test]
fn legacy_packet_profiles_keep_socket_steps_and_plain_fallback() {
    let mut ui = minimal_ui();
    ui.chains.tcp_steps = vec![tcp_step("tlsrec", "extlen"), tcp_step("multidisorder", "host+1")];
    let mut split = tcp_step("split", "host+3");
    split.tcp_flags_orig_set = "psh".to_owned();
    ui.chains.tcp_rotation = Some(ProxyUiTcpRotationConfig {
        candidates: vec![ProxyUiTcpRotationCandidate { tcp_steps: vec![tcp_step("ipfrag2", "host+2"), split] }],
        ..ProxyUiTcpRotationConfig::default()
    });
    ui.chains.udp_steps = vec![
        ProxyUiUdpChainStep {
            kind: "ipfrag2_udp".to_owned(),
            count: 0,
            split_bytes: 8,
            activation_filter: None,
            ipv6_extension_profile: "none".to_owned(),
        },
        ProxyUiUdpChainStep {
            kind: "fake_burst".to_owned(),
            count: 1,
            split_bytes: 0,
            activation_filter: None,
            ipv6_extension_profile: "none".to_owned(),
        },
    ];

    let config = runtime_config_from_payload(ui_payload(ui)).expect("convert saved profile");
    let actions = &config.groups[0].actions;
    assert!(actions.tcp_chain.is_empty(), "use plain TCP when no send step remains");
    let rotation = actions.rotation_policy.as_ref().expect("keep the remaining rotation");
    assert_eq!(rotation.candidates[0].tcp_chain.len(), 1);
    assert_eq!(rotation.candidates[0].tcp_chain[0].kind(), TcpChainStepKind::Split);
    assert_eq!(rotation.candidates[0].tcp_chain[0].offset().delta, 3);
    assert_eq!(rotation.candidates[0].tcp_chain[0].original_flag_overrides().set, None);
    assert_eq!(actions.udp_chain.len(), 1);
    assert_eq!(actions.udp_chain[0].kind, UdpChainStepKind::FakeBurst);
}

#[test]
fn legacy_packet_profiles_cli_keeps_split_and_applies_edition_policy() {
    let args = ["ripdpi", "--md5sig", "--split", "2"].map(String::from).to_vec();
    let config = runtime_config_from_command_line(args).expect("convert saved proxy arguments");
    let actions = &config.groups[0].actions;
    assert_eq!(actions.md5sig, cfg!(feature = "privileged-packets"));
    assert_eq!(actions.tcp_chain.len(), 1);
    assert_eq!(actions.tcp_chain[0].kind(), TcpChainStepKind::Split);
    assert_eq!(actions.tcp_chain[0].offset().delta, 2);
}
