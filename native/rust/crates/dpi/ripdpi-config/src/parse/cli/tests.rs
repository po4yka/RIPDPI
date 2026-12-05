use super::*;
use crate::{
    AutoTtlConfig, EntropyMode, NumericRange, OffsetBase, OffsetExpr, ParseResult, QuicFakeProfile, SeqOverlapFakeMode,
    TcpChainStepKind, UdpChainStep, UdpChainStepKind, WsizeConfig,
};
use crate::{parse_hosts_spec, parse_ipset_spec};
use ipnet::IpNet;
use ripdpi_packets::{
    HttpFakeProfile, MH_DMIX, MH_HMIX, MH_METHODEOL, MH_SPACE, MH_UNIXEOL, TlsFakeProfile, UdpFakeProfile,
};
use std::net::IpAddr;
use std::str::FromStr;

#[test]
fn parse_hosts_spec_normalizes_and_skips_invalid_tokens() {
    let hosts = parse_hosts_spec("Example.COM bad^host api-1.test").expect("parse hosts spec");
    assert_eq!(hosts, vec!["example.com", "api-1.test"]);
}

#[test]
fn parse_hosts_spec_trims_whitespace() {
    let hosts = parse_hosts_spec("  example.com  ").unwrap();
    assert_eq!(hosts, vec!["example.com"]);
}

#[test]
fn parse_host_filter_spec_extracts_geo_rules() {
    let filters = super::filters::parse_host_filter_spec("Example.COM geoip:RU geosite:YouTube bad^host")
        .expect("parse host filters");

    assert_eq!(filters.hosts, vec!["example.com"]);
    assert_eq!(filters.geoip_countries, vec!["ru"]);
    assert_eq!(filters.geosite_categories, vec!["youtube"]);
}

#[test]
fn parse_ipset_spec_defaults_and_rejects_oversized_prefixes() {
    let entries = parse_ipset_spec("192.0.2.1 2001:db8::1").expect("parse ipset spec");
    assert_eq!(
        entries,
        vec![
            IpNet::new(IpAddr::from_str("192.0.2.1").expect("ipv4 addr"), 32).unwrap(),
            IpNet::new(IpAddr::from_str("2001:db8::1").expect("ipv6 addr"), 128).unwrap(),
        ]
    );
    for value in ["192.0.2.1/33", "192.0.2.1/+24", "192.0.2.1/024", "192.0.2.1/", "01.2.3.4/24", "::1/064"] {
        assert!(parse_ipset_spec(value).is_err(), "{value}");
    }
    assert_eq!(parse_ipset_spec("192.0.2.129/24").unwrap()[0].addr().to_string(), "192.0.2.0");
    let zero = parse_ipset_spec("0.0.0.0/0 ::/0").unwrap();
    assert!(zero[0].contains(&"203.0.113.9".parse::<IpAddr>().unwrap()));
    assert!(!zero[0].contains(&"::1".parse::<IpAddr>().unwrap()));
    assert!(zero[1].contains(&"2001:db8::1".parse::<IpAddr>().unwrap()));
    assert!(parse_ipset_spec("2001:db8::1/129").is_err());
}

#[test]
fn host_scope_uses_the_closest_applicable_label_and_first_duplicate() {
    let filters = super::filters::parse_host_filter_spec(
        "Example.COM !branch.example.com ^Leaf.Branch.Example.Com !^one.example.com ^!two.example.com ^only.test only.test _svc.example.org",
    ).unwrap();
    for (host, expected) in [
        ("example.com", true),
        ("OTHER.Example.Com.", true),
        ("notexample.com", false),
        ("branch.example.com", false),
        ("x.branch.example.com", false),
        ("leaf.branch.example.com", true),
        ("x.leaf.branch.example.com", false),
        ("one.example.com", false),
        ("x.one.example.com", true),
        ("two.example.com", false),
        ("only.test", true),
        ("_svc.example.org", true),
        ("x.only.test", false),
        ("unknown.test", false),
    ] {
        assert_eq!(filters.hosts_match(host), expected, "{host}");
    }
}

#[test]
fn exclusion_networks_veto_even_a_more_specific_include() {
    let filters = super::filters::parse_host_filter_spec(
        "example.test 192.0.2.0/24 !192.0.2.0/25 192.0.2.42/32 2001:db8::/32 !2001:db8:1::/48",
    )
    .unwrap();
    for (ip, expected) in [
        ("192.0.2.42", false),
        ("192.0.2.128", true),
        ("192.0.3.1", false),
        ("2001:db8:1::5", false),
        ("2001:db8:2::5", true),
        ("::1", false),
    ] {
        assert_eq!(filters.ipset_match(ip.parse().unwrap()), expected, "{ip}");
    }
}

#[test]
fn repeated_cli_filters_keep_the_first_domain_scope_and_all_ip_exclusions() {
    let args =
        ["-H", ":^One.Test", "--hosts", ":one.test !bad.test", "-j", ":!192.0.2.1", "--ipset", ":!2001:db8::/32"]
            .map(str::to_owned);
    let ParseResult::Run(config) = parse_cli(&args, &StartupEnv::default()).unwrap() else { panic!("expected config") };
    let filters = &config.groups[0].matches.filters;
    assert!(filters.hosts_match("one.test"));
    assert!(!filters.hosts_match("x.one.test"));
    assert!(!filters.ipset_match("192.0.2.1".parse().unwrap()));
    assert!(!filters.ipset_match("2001:db8::1".parse().unwrap()));
    assert!(filters.ipset_match("192.0.2.2".parse().unwrap()));
    assert!(filters.ipset_match("2001:db9::1".parse().unwrap()));
    for bad in ["!", "^^host", "!bad?host", "!2001:db8::/129"] {
        assert!(super::filters::parse_host_filter_spec(&format!("ok.test {bad}")).is_err(), "{bad}");
    }
}

#[test]
fn parse_hosts_spec_rejects_only_invalid_tokens() {
    assert!(parse_hosts_spec("bad^host").is_err());
    assert!(super::filters::parse_host_filter_spec("bad^host").is_err());
    assert_eq!(parse_hosts_spec("  ").expect("empty host filter"), Vec::<String>::new());
}

#[test]
fn parse_cli_rejects_reversed_port_filter() {
    let args = vec!["--pf".to_string(), "443-80".to_string()];
    assert!(parse_cli(&args, &StartupEnv::default()).is_err());
}

#[test]
fn parse_cli_maps_activation_ranges_into_group_filter() {
    let args = vec![
        "--round".to_string(),
        "2-4".to_string(),
        "--payload-size-range".to_string(),
        "64-512".to_string(),
        "--stream-byte-range".to_string(),
        "0-2047".to_string(),
    ];

    let ParseResult::Run(config) = parse_cli(&args, &StartupEnv::default()).expect("parse cli") else {
        panic!("expected runnable config");
    };
    let group = &config.groups[0];
    let activation = group.activation_filter().expect("group activation filter");

    assert_eq!(group.matches.activation_filter.and_then(|filter| filter.round), Some(NumericRange::new(2, 4)));
    assert_eq!(activation.round, Some(NumericRange::new(2, 4)));
    assert_eq!(activation.payload_size, Some(NumericRange::new(64, 512)));
    assert_eq!(activation.stream_bytes, Some(NumericRange::new(0, 2047)));
}

#[test]
fn parse_cli_preserves_malformed_unicode_fake_data_as_fallback_bytes() {
    let args = vec!["--fake-data".to_string(), ":\\xAé".to_string()];
    let ParseResult::Run(config) = parse_cli(&args, &StartupEnv::default()).expect("parse fake data") else {
        panic!("expected runnable config");
    };

    assert_eq!(config.groups[0].actions.fake_data.as_deref(), Some(b"xA\xc3\xa9".as_slice()));
}

#[test]
fn parse_cli_reads_auto_ttl_and_fixed_ttl_fallback() {
    let args = vec!["--ttl".to_string(), "9".to_string(), "--auto-ttl".to_string(), "-1,3-12".to_string()];

    let ParseResult::Run(config) = parse_cli(&args, &StartupEnv::default()).expect("parse cli") else {
        panic!("expected runnable config");
    };
    let group = &config.groups[0];

    assert_eq!(group.actions.ttl, Some(9));
    assert_eq!(group.actions.auto_ttl, Some(AutoTtlConfig { delta: -1, min_ttl: 3, max_ttl: 12 }));
}

#[test]
fn parse_cli_rejects_ech_fake_offset_marker() {
    for value in ["echext", "echext+4"] {
        let args = vec!["--fake-offset".to_string(), value.to_string()];
        assert!(parse_cli(&args, &StartupEnv::default()).is_err(), "{value} should be rejected");
    }
}

#[test]
fn parse_cli_rejects_unsupported_split_repetition() {
    for flag in ["-s", "--split"] {
        for marker in ["1:3:5", "host+2:2", "host+2:1:1", "host+2:1:-1"] {
            let args = vec![flag.to_string(), marker.to_string()];
            assert!(parse_cli(&args, &StartupEnv::default()).is_err(), "{flag} {marker} should be rejected");
        }
    }
}

#[test]
fn parse_cli_preserves_single_split_and_tlsrec_repetition() {
    for marker in ["host+2", "host+2:1", "host+2:1:0"] {
        let args = vec!["--split".to_string(), marker.to_string()];
        assert!(parse_cli(&args, &StartupEnv::default()).is_ok(), "{marker} should be accepted");
    }
    let args = vec!["--tlsrec".to_string(), "1:3:5".to_string()];
    let ParseResult::Run(config) = parse_cli(&args, &StartupEnv::default()).expect("tlsrec repetitions") else {
        panic!("expected runnable config");
    };
    assert_eq!(config.groups[0].actions.tcp_chain[0].offset(), OffsetExpr::absolute(1).with_repeat_skip(3, 5));
}

#[test]
fn parse_cli_accepts_ech_split_marker() {
    let args = vec!["--split".to_string(), "echext".to_string()];

    let ParseResult::Run(config) = parse_cli(&args, &StartupEnv::default()).expect("parse cli") else {
        panic!("expected runnable config");
    };

    assert_eq!(config.groups[0].actions.tcp_chain.len(), 1);
    assert_eq!(config.groups[0].actions.tcp_chain[0].kind(), TcpChainStepKind::Split);
    assert_eq!(config.groups[0].actions.tcp_chain[0].offset(), OffsetExpr::marker(OffsetBase::EchExt, 0));
}

#[test]
fn parse_cli_parses_seqovl_step_and_fields() {
    let args = vec![
        "--tlsrec".to_string(),
        "extlen".to_string(),
        "--seqovl".to_string(),
        "auto(midsld)".to_string(),
        "--seqovl-overlap".to_string(),
        "14".to_string(),
        "--seqovl-fake-mode".to_string(),
        "rand".to_string(),
    ];

    let ParseResult::Run(config) = parse_cli(&args, &StartupEnv::default()).expect("parse cli") else {
        panic!("expected runnable config");
    };
    let tcp_chain = &config.groups[0].actions.tcp_chain;

    assert_eq!(tcp_chain.len(), 2);
    assert_eq!(tcp_chain[0].kind(), TcpChainStepKind::TlsRec);
    assert_eq!(tcp_chain[1].kind(), TcpChainStepKind::SeqOverlap);
    assert_eq!(tcp_chain[1].offset(), OffsetExpr::adaptive(OffsetBase::AutoMidSld));
    let crate::TcpStepPayload::SeqOverlap(payload) = tcp_chain[1].typed_payload() else {
        panic!("seqovl payload");
    };
    assert_eq!(payload.overlap_size, 14);
    assert_eq!(payload.fake_mode, SeqOverlapFakeMode::Rand);
}

#[test]
fn parse_cli_keeps_seqovl_fields_in_either_option_order() {
    let args = ["--seqovl", "2", "--seqovl-fake-mode", "rand", "--seqovl-overlap", "14"].map(str::to_owned);

    let ParseResult::Run(config) = parse_cli(&args, &StartupEnv::default()).expect("parse cli") else {
        panic!("expected runnable config");
    };
    let crate::TcpStepPayload::SeqOverlap(payload) = config.groups[0].actions.tcp_chain[0].typed_payload() else {
        panic!("seqovl payload");
    };
    assert_eq!(payload.overlap_size, 14);
    assert_eq!(payload.fake_mode, SeqOverlapFakeMode::Rand);
}

#[test]
fn parse_cli_rejects_seqovl_fields_without_seqovl_step() {
    for option in ["--seqovl-overlap", "--seqovl-fake-mode"] {
        let value = if option == "--seqovl-overlap" { "14" } else { "rand" };
        let args = ["--split", "2", option, value].map(str::to_owned);
        let error = parse_cli(&args, &StartupEnv::default()).expect_err("seqovl field without seqovl step");
        assert_eq!(error.option, option);
        assert_eq!(error.value.as_deref(), Some("missing --seqovl"));
    }
}

#[test]
fn parse_cli_rejects_duplicate_seqovl_step() {
    let args = vec!["--seqovl".to_string(), "host+1".to_string(), "--seqovl".to_string(), "midsld".to_string()];
    let err = parse_cli(&args, &StartupEnv::default()).expect_err("duplicate seqovl");
    assert!(err.to_string().contains("seqovl already declared"));
}

#[test]
fn parse_cli_rejects_send_steps_after_seqovl() {
    for option in ["--split", "--disorder", "--fake", "--oob", "--disoob"] {
        let args = ["--seqovl", "2", option, "4"].map(str::to_owned);
        let error = parse_cli(&args, &StartupEnv::default()).expect_err("send step after terminal seqovl");
        assert!(error.to_string().contains("seqovl must be the last tcp send step"), "{option}: {error}");
    }
}

#[test]
fn parse_cli_rejects_non_leading_seqovl_step() {
    let args = vec!["--split".to_string(), "host+1".to_string(), "--seqovl".to_string(), "midsld".to_string()];
    let err = parse_cli(&args, &StartupEnv::default()).expect_err("non-leading seqovl");
    assert!(err.to_string().contains("seqovl must be the first tcp send step"));
}

#[test]
fn parse_cli_reads_quic_fake_profile_and_host() {
    let args = vec![
        "--udp-fake".to_string(),
        "2".to_string(),
        "--fake-quic-profile".to_string(),
        "realistic_initial".to_string(),
        "--fake-quic-host".to_string(),
        "Video.Example.TEST.".to_string(),
    ];

    let ParseResult::Run(config) = parse_cli(&args, &StartupEnv::default()).expect("parse cli") else {
        panic!("expected runnable config");
    };
    let group = &config.groups[0];

    assert_eq!(group.actions.quic_fake_profile, QuicFakeProfile::RealisticInitial);
    assert_eq!(group.actions.quic_fake_host.as_deref(), Some("video.example.test"));
    assert_eq!(
        group.actions.udp_chain,
        vec![UdpChainStep {
            kind: UdpChainStepKind::FakeBurst,
            count: 2,
            split_bytes: 0,
            activation_filter: None,
            ip_frag_disorder: false,
            ipv6_hop_by_hop: false,
            ipv6_dest_opt: false,
            ipv6_dest_opt2: false,
            ipv6_frag_next_override: None
        }]
    );
}

#[test]
fn parse_cli_reads_fake_payload_profiles() {
    let args = vec![
        "--fake-http-profile".to_string(),
        "cloudflare_get".to_string(),
        "--fake-tls-profile".to_string(),
        "google_chrome".to_string(),
        "--udp-fake".to_string(),
        "1".to_string(),
        "--fake-udp-profile".to_string(),
        "dns_query".to_string(),
    ];

    let ParseResult::Run(config) = parse_cli(&args, &StartupEnv::default()).expect("parse cli") else {
        panic!("expected runnable config");
    };
    let group = &config.groups[0];

    assert_eq!(group.actions.http_fake_profile, HttpFakeProfile::CloudflareGet);
    assert_eq!(group.actions.tls_fake_profile, TlsFakeProfile::GoogleChrome);
    assert_eq!(group.actions.udp_fake_profile, UdpFakeProfile::DnsQuery);
}

#[test]
fn parse_cli_limits_udp_fake_count() {
    let parse = |count: &str| parse_cli(&["--udp-fake".to_string(), count.to_string()], &StartupEnv::default());

    let ParseResult::Run(config) = parse("64").expect("64 is accepted") else {
        panic!("expected runnable config");
    };
    assert_eq!(config.groups[0].actions.udp_chain[0].count, 64);
    assert!(parse("65").is_err());
}

#[test]
fn parse_cli_reads_extended_http_parser_evasions() {
    let args = vec!["--mod-http".to_string(), "h,d,r,m,u".to_string()];

    let ParseResult::Run(config) = parse_cli(&args, &StartupEnv::default()).expect("parse cli") else {
        panic!("expected runnable config");
    };
    let group = &config.groups[0];

    assert_eq!(group.actions.mod_http, MH_HMIX | MH_DMIX | MH_SPACE | MH_METHODEOL | MH_UNIXEOL);
}

#[test]
fn parse_cli_rejects_unknown_extended_http_parser_evasion_letter() {
    let args = vec!["--mod-http".to_string(), "h,u,x".to_string()];
    let err = parse_cli(&args, &StartupEnv::default()).expect_err("unknown modifier should fail");
    assert!(err.to_string().contains("--mod-http"));
}

#[test]
fn parse_cli_uses_shadowsocks_startup_port_and_protect_path() {
    let startup =
        StartupEnv { ss_local_port: Some("15432".to_string()), ss_plugin_options: None, protect_path_present: true };

    let ParseResult::Run(config) = parse_cli(&[], &startup).expect("parse cli") else {
        panic!("expected runnable config");
    };

    assert_eq!(config.network.listen.listen_port, 15432);
    assert!(config.network.shadowsocks);
    assert_eq!(config.process.protect_path.as_deref(), Some("protect_path"));
}

#[test]
fn parse_cli_explicitly_selects_plaintext_shadowsocks_input() {
    for mixed in [false, true] {
        let mut args = vec!["--shadowsocks-plain".to_string()];
        if mixed {
            args.push("--mixed".to_string());
        }
        let ParseResult::Run(config) = parse_cli(&args, &StartupEnv::default()).expect("explicit plaintext input")
        else {
            panic!("expected runnable config");
        };
        assert!(config.network.shadowsocks);
        assert_eq!(config.network.mixed, mixed);
        assert!(config.network.listen.listen_ip.is_loopback());
        assert_eq!(config.network.listen.auth_token, None);
    }
}

#[test]
fn parse_cli_reads_geo_database_paths() {
    let args = vec![
        "--geoip-db".to_string(),
        "/tmp/geoip.db".to_string(),
        "--geosite-db".to_string(),
        "/tmp/geosite.db".to_string(),
    ];

    let ParseResult::Run(config) = parse_cli(&args, &StartupEnv::default()).expect("parse cli") else {
        panic!("expected run config");
    };

    assert_eq!(config.process.geoip_db_path.as_deref(), Some("/tmp/geoip.db"));
    assert_eq!(config.process.geosite_db_path.as_deref(), Some("/tmp/geosite.db"));
}

#[test]
fn parse_cli_prefers_ss_plugin_options_over_explicit_args() {
    let startup = StartupEnv {
        ss_local_port: None,
        ss_plugin_options: Some("--port 2442 --debug 3".to_string()),
        protect_path_present: false,
    };
    let args = vec!["--port".to_string(), "1080".to_string()];

    let ParseResult::Run(config) = parse_cli(&args, &startup).expect("parse cli") else {
        panic!("expected runnable config");
    };

    assert_eq!(config.network.listen.listen_port, 2442);
    assert_eq!(config.process.debug, 3);
}

#[test]
fn cli_parses_quic_sni_split() {
    let args = vec!["--quic-sni-split".to_string()];

    let ParseResult::Run(config) = parse_cli(&args, &StartupEnv::default()).expect("parse cli") else {
        panic!("expected runnable config");
    };
    let group = &config.groups[0];

    assert_eq!(group.actions.udp_chain.len(), 1);
    assert_eq!(group.actions.udp_chain[0].kind, UdpChainStepKind::QuicSniSplit);
    assert_eq!(group.actions.udp_chain[0].count, 1);
}

#[test]
fn cli_parses_quic_low_port() {
    let args = vec!["--quic-low-port".to_string()];

    let ParseResult::Run(config) = parse_cli(&args, &StartupEnv::default()).expect("parse cli") else {
        panic!("expected runnable config");
    };

    assert!(config.groups[0].actions.quic_bind_low_port);
}

#[test]
fn cli_parses_quic_dummy_prepend() {
    let args = vec!["--quic-dummy-prepend".to_string()];

    let ParseResult::Run(config) = parse_cli(&args, &StartupEnv::default()).expect("parse cli") else {
        panic!("expected runnable config");
    };
    let group = &config.groups[0];

    assert_eq!(group.actions.udp_chain.len(), 1);
    assert_eq!(group.actions.udp_chain[0].kind, UdpChainStepKind::DummyPrepend);
    assert_eq!(group.actions.udp_chain[0].count, 1);
}

#[test]
fn cli_parses_quic_fake_version() {
    let args = vec!["--quic-fake-version".to_string(), "0x1a2a3a4a".to_string()];

    let ParseResult::Run(config) = parse_cli(&args, &StartupEnv::default()).expect("parse cli") else {
        panic!("expected runnable config");
    };
    let group = &config.groups[0];

    assert_eq!(group.actions.quic_fake_version, 0x1a2a_3a4a);
    assert_eq!(group.actions.udp_chain.len(), 1);
    assert_eq!(group.actions.udp_chain[0].kind, UdpChainStepKind::QuicFakeVersion);
}

#[test]
fn cli_parses_quic_migrate() {
    let args = vec!["--quic-migrate".to_string()];

    let ParseResult::Run(config) = parse_cli(&args, &StartupEnv::default()).expect("parse cli") else {
        panic!("expected runnable config");
    };

    assert!(config.groups[0].actions.quic_migrate_after_handshake);
}

#[test]
fn cli_parses_window_clamp_flag() {
    let args: Vec<String> = ["--window-clamp", "2"].iter().map(ToString::to_string).collect();
    let startup = StartupEnv::default();
    let result = parse_cli(&args, &startup).expect("parse");
    match result {
        ParseResult::Run(config) => {
            assert_eq!(config.groups[0].actions.window_clamp, Some(2));
        }
        _ => panic!("expected Run"),
    }
}

#[test]
fn cli_parses_strip_timestamps_flag() {
    let args: Vec<String> = ["--strip-timestamps"].iter().map(ToString::to_string).collect();
    let startup = StartupEnv::default();
    let result = parse_cli(&args, &startup).expect("parse");
    match result {
        ParseResult::Run(config) => {
            assert!(config.groups[0].actions.strip_timestamps);
        }
        _ => panic!("expected Run"),
    }
}

#[test]
fn cli_parses_wsize_window_only() {
    let args: Vec<String> = ["--wsize", "4096"].iter().map(ToString::to_string).collect();
    let startup = StartupEnv::default();
    let result = parse_cli(&args, &startup).expect("parse");
    match result {
        ParseResult::Run(config) => {
            assert_eq!(config.groups[0].actions.wsize, Some(WsizeConfig { window: 4096, scale: None }));
        }
        _ => panic!("expected Run"),
    }
}

#[test]
fn cli_parses_wsize_with_scale() {
    let args: Vec<String> = ["--wsize", "4096:2"].iter().map(ToString::to_string).collect();
    let startup = StartupEnv::default();
    let result = parse_cli(&args, &startup).expect("parse");
    match result {
        ParseResult::Run(config) => {
            assert_eq!(config.groups[0].actions.wsize, Some(WsizeConfig { window: 4096, scale: Some(2) }));
        }
        _ => panic!("expected Run"),
    }
}

#[test]
fn cli_rejects_wsize_invalid_scale() {
    let args: Vec<String> = ["--wsize", "4096:15"].iter().map(ToString::to_string).collect();
    let startup = StartupEnv::default();
    assert!(parse_cli(&args, &startup).is_err());
}

#[test]
fn cli_rejects_wsize_invalid_value() {
    let args: Vec<String> = ["--wsize", "abc"].iter().map(ToString::to_string).collect();
    let startup = StartupEnv::default();
    assert!(parse_cli(&args, &startup).is_err());
}

#[test]
fn cli_rejects_invalid_socket_window_values() {
    for (option, value) in [
        ("--window-clamp", "0"),
        ("--window-clamp", "2147483648"),
        ("--window-clamp", "4294967295"),
        ("--wsize", "0"),
        ("--wsize", "2147483648"),
        ("--wsize", "131072:14"),
        ("--wsize", "262144:14"),
    ] {
        let args = [option.to_owned(), value.to_owned()];
        assert!(parse_cli(&args, &StartupEnv::default()).is_err(), "{option} {value}");
    }
}

#[test]
fn cli_accepts_socket_window_boundaries() {
    for value in ["1", "1152", "65535", "65536", "2147483647", "131071:14"] {
        let args = ["--wsize".to_owned(), value.to_owned()];
        assert!(parse_cli(&args, &StartupEnv::default()).is_ok(), "--wsize {value}");
    }
    let args = ["--window-clamp".to_owned(), "2147483647".to_owned()];
    assert!(parse_cli(&args, &StartupEnv::default()).is_ok());
}

#[test]
fn cli_parses_strategy_evolution() {
    let args: Vec<String> =
        ["--strategy-evolution", "--evolution-epsilon", "0.2"].iter().map(ToString::to_string).collect();
    let startup = StartupEnv::default();
    let result = parse_cli(&args, &startup).expect("parse");
    match result {
        ParseResult::Run(config) => {
            assert!(config.adaptive.strategy_evolution);
            assert_eq!(config.adaptive.evolution_epsilon_permil, 200);
            // Defaults survive a partial-flag run.
            assert_eq!(config.adaptive.evolution_experiment_ttl_ms, 30_000);
            assert_eq!(config.adaptive.evolution_decay_half_life_ms, 3_600_000);
            assert_eq!(config.adaptive.evolution_cooldown_after_failures, 3);
            assert_eq!(config.adaptive.evolution_cooldown_ms, 300_000);
        }
        _ => panic!("expected Run"),
    }
}

#[test]
fn cli_parses_evolution_time_knobs() {
    let args: Vec<String> = [
        "--strategy-evolution",
        "--evolution-experiment-ttl-ms",
        "45000",
        "--evolution-decay-half-life-ms",
        "1800000",
        "--evolution-cooldown-after-failures",
        "5",
        "--evolution-cooldown-ms",
        "120000",
    ]
    .iter()
    .map(ToString::to_string)
    .collect();
    let startup = StartupEnv::default();
    let result = parse_cli(&args, &startup).expect("parse");
    match result {
        ParseResult::Run(config) => {
            assert!(config.adaptive.strategy_evolution);
            assert_eq!(config.adaptive.evolution_experiment_ttl_ms, 45_000);
            assert_eq!(config.adaptive.evolution_decay_half_life_ms, 1_800_000);
            assert_eq!(config.adaptive.evolution_cooldown_after_failures, 5);
            assert_eq!(config.adaptive.evolution_cooldown_ms, 120_000);
        }
        _ => panic!("expected Run"),
    }
}

#[test]
fn cli_rejects_invalid_evolution_time_knob_values() {
    for bad in ["abc", "-1", "1.5"] {
        let args: Vec<String> = ["--evolution-experiment-ttl-ms", bad].iter().map(ToString::to_string).collect();
        let startup = StartupEnv::default();
        assert!(parse_cli(&args, &startup).is_err(), "should reject {bad}");
    }
}

#[test]
fn cli_parses_entropy_target() {
    let args: Vec<String> =
        ["--entropy-target", "3.4", "--entropy-max-pad", "128"].iter().map(ToString::to_string).collect();
    let startup = StartupEnv::default();
    let result = parse_cli(&args, &startup).expect("parse");
    match result {
        ParseResult::Run(config) => {
            assert_eq!(config.groups[0].actions.entropy_padding_target_permil, Some(3400));
            assert_eq!(config.groups[0].actions.entropy_padding_max, 128);
        }
        _ => panic!("expected Run"),
    }
}

#[test]
fn cli_parses_entropy_mode_shannon() {
    let args: Vec<String> =
        ["--entropy-mode", "shannon", "--shannon-target", "7.92"].iter().map(ToString::to_string).collect();
    let startup = StartupEnv::default();
    let result = parse_cli(&args, &startup).expect("parse");
    match result {
        ParseResult::Run(config) => {
            assert_eq!(config.groups[0].actions.entropy_mode, EntropyMode::Shannon);
            assert_eq!(config.groups[0].actions.shannon_entropy_target_permil, Some(7920));
        }
        _ => panic!("expected Run"),
    }
}

#[test]
fn cli_parses_entropy_mode_combined() {
    let args: Vec<String> = ["--entropy-mode", "combined"].iter().map(ToString::to_string).collect();
    let startup = StartupEnv::default();
    let result = parse_cli(&args, &startup).expect("parse");
    match result {
        ParseResult::Run(config) => {
            assert_eq!(config.groups[0].actions.entropy_mode, EntropyMode::Combined);
        }
        _ => panic!("expected Run"),
    }
}

#[test]
fn cli_parses_entropy_mode_auto_as_combined() {
    let args: Vec<String> = ["--entropy-mode", "auto"].iter().map(ToString::to_string).collect();
    let startup = StartupEnv::default();
    let result = parse_cli(&args, &startup).expect("parse");
    match result {
        ParseResult::Run(config) => {
            assert_eq!(config.groups[0].actions.entropy_mode, EntropyMode::Combined);
        }
        _ => panic!("expected Run"),
    }
}

#[test]
fn cli_parses_entropy_mode_popcount() {
    let args: Vec<String> = ["--entropy-mode", "popcount"].iter().map(ToString::to_string).collect();
    let startup = StartupEnv::default();
    let result = parse_cli(&args, &startup).expect("parse");
    match result {
        ParseResult::Run(config) => {
            assert_eq!(config.groups[0].actions.entropy_mode, EntropyMode::Popcount);
        }
        _ => panic!("expected Run"),
    }
}

#[test]
fn cli_rejects_invalid_entropy_mode() {
    let args: Vec<String> = ["--entropy-mode", "invalid"].iter().map(ToString::to_string).collect();
    let startup = StartupEnv::default();
    assert!(parse_cli(&args, &startup).is_err());
}

#[test]
fn cli_rejects_shannon_target_out_of_range() {
    // Above 8.0
    let args: Vec<String> = ["--shannon-target", "9.0"].iter().map(ToString::to_string).collect();
    let startup = StartupEnv::default();
    assert!(parse_cli(&args, &startup).is_err());

    // Negative
    let args: Vec<String> = ["--shannon-target", "-1.0"].iter().map(ToString::to_string).collect();
    assert!(parse_cli(&args, &startup).is_err());
}

#[test]
fn cli_accepts_shannon_target_boundary_values() {
    // 0.0 is valid (extreme but allowed)
    let args: Vec<String> = ["--shannon-target", "0.0"].iter().map(ToString::to_string).collect();
    let startup = StartupEnv::default();
    let result = parse_cli(&args, &startup).expect("parse");
    match result {
        ParseResult::Run(config) => {
            assert_eq!(config.groups[0].actions.shannon_entropy_target_permil, Some(0));
        }
        _ => panic!("expected Run"),
    }

    // 8.0 is valid
    let args: Vec<String> = ["--shannon-target", "8.0"].iter().map(ToString::to_string).collect();
    let result = parse_cli(&args, &startup).expect("parse");
    match result {
        ParseResult::Run(config) => {
            assert_eq!(config.groups[0].actions.shannon_entropy_target_permil, Some(8000));
        }
        _ => panic!("expected Run"),
    }
}

#[test]
fn cli_rejects_non_numeric_shannon_target() {
    let args: Vec<String> = ["--shannon-target", "abc"].iter().map(ToString::to_string).collect();
    let startup = StartupEnv::default();
    assert!(parse_cli(&args, &startup).is_err());
}

#[test]
fn cli_entropy_mode_default_is_disabled() {
    // No entropy flags: mode should remain Disabled
    let args: Vec<String> = ["-p", "1080"].iter().map(ToString::to_string).collect();
    let startup = StartupEnv::default();
    let result = parse_cli(&args, &startup).expect("parse");
    match result {
        ParseResult::Run(config) => {
            assert_eq!(config.groups[0].actions.entropy_mode, EntropyMode::Disabled);
            assert_eq!(config.groups[0].actions.shannon_entropy_target_permil, None);
        }
        _ => panic!("expected Run"),
    }
}

// --- ParseResult variants ---

#[test]
fn parse_cli_help_flag() {
    let args = vec!["--help".to_string()];
    let result = parse_cli(&args, &StartupEnv::default()).expect("parse cli");
    assert_eq!(result, ParseResult::Help);
}

#[test]
fn parse_cli_version_flag() {
    let args = vec!["--version".to_string()];
    let result = parse_cli(&args, &StartupEnv::default()).expect("parse cli");
    assert_eq!(result, ParseResult::Version);
}

// --- New coverage gap tests ---

#[test]
fn parse_cli_empty_args_defaults() {
    let ParseResult::Run(config) = parse_cli(&[], &StartupEnv::default()).expect("parse cli") else {
        panic!("expected runnable config");
    };
    assert_eq!(config.network.listen.listen_port, 1080);
    // Empty args: parser adds a second group when all are "limited"
    assert_eq!(config.groups.len(), 2);
    assert!(!config.groups[0].is_actionable());
}

#[test]
fn parse_cli_port_flag() {
    let args = vec!["-p".to_string(), "9090".to_string()];
    let ParseResult::Run(config) = parse_cli(&args, &StartupEnv::default()).expect("parse cli") else {
        panic!("expected runnable config");
    };
    assert_eq!(config.network.listen.listen_port, 9090);
}

#[test]
fn parse_cli_debug_flag() {
    let args = vec!["--debug".to_string(), "2".to_string()];
    let ParseResult::Run(config) = parse_cli(&args, &StartupEnv::default()).expect("parse cli") else {
        panic!("expected runnable config");
    };
    assert_eq!(config.process.debug, 2);
}

#[test]
fn parse_cli_multiple_desync_modes() {
    let args = vec!["--split".to_string(), "host+1".to_string(), "--fake".to_string(), "midsld".to_string()];
    let ParseResult::Run(config) = parse_cli(&args, &StartupEnv::default()).expect("parse cli") else {
        panic!("expected runnable config");
    };
    assert_eq!(config.groups[0].actions.tcp_chain.len(), 2);
    assert_eq!(config.groups[0].actions.tcp_chain[0].kind(), TcpChainStepKind::Split);
    assert_eq!(config.groups[0].actions.tcp_chain[1].kind(), TcpChainStepKind::Fake);
}

#[test]
fn parse_cli_host_autolearn_flags() {
    let args = vec![
        "--host-autolearn".to_string(),
        "--host-autolearn-penalty-ttl".to_string(),
        "3600".to_string(),
        "--host-autolearn-max-hosts".to_string(),
        "256".to_string(),
    ];
    let ParseResult::Run(config) = parse_cli(&args, &StartupEnv::default()).expect("parse cli") else {
        panic!("expected runnable config");
    };
    assert!(config.host_autolearn.enabled);
    assert_eq!(config.host_autolearn.penalty_ttl_secs, 3600);
    assert_eq!(config.host_autolearn.max_hosts, 256);
    // store_path should have default when enabled
    assert!(config.host_autolearn.store_path.is_some());
}

#[test]
fn parse_cli_oob_data_flag() {
    // oob-data uses data_from_str, so hex escape syntax is \x42
    let args = vec!["--oob".to_string(), "host+1".to_string(), "--oob-data".to_string(), "\\x42".to_string()];
    let ParseResult::Run(config) = parse_cli(&args, &StartupEnv::default()).expect("parse cli") else {
        panic!("expected runnable config");
    };
    assert_eq!(config.groups[0].actions.oob_data, Some(0x42));
}

#[test]
fn parse_cli_rejects_urgent_offset_repeats_and_skip() {
    for option in ["--oob", "-o", "--disoob", "-q"] {
        for offset in ["2:2", "2:3:1", "2:1:1", "2:1:-1"] {
            let args = vec![option.to_string(), offset.to_string()];

            let error = parse_cli(&args, &StartupEnv::default()).expect_err("unsupported urgent offset");

            assert_eq!(error.option, option);
            assert_eq!(error.value.as_deref(), Some("offset cannot repeat or skip"), "{option} {offset}");
        }
        for offset in ["2", "2:1", "2:1:0"] {
            let args = vec![option.to_string(), offset.to_string()];
            assert!(parse_cli(&args, &StartupEnv::default()).is_ok(), "{option} {offset}");
        }
    }
}

#[test]
fn parse_cli_preserves_tls_offset_repeats_and_skip() {
    let args = vec!["--tlsrec".to_string(), "host+2:3:1".to_string()];
    let ParseResult::Run(config) = parse_cli(&args, &StartupEnv::default()).expect("TLS repeat offset") else {
        panic!("expected runnable config");
    };

    assert_eq!(config.groups[0].actions.tcp_chain[0].offset(), OffsetExpr::host(2).with_repeat_skip(3, 1));
}

mod quic_sni_budget;

#[test]
fn warns_only_for_explicit_groups_hidden_in_initial_static_order() {
    for (command, expected) in [
        ("-H :^a.test -A none -A none -H :^b.test", vec![2, 3]),
        ("-H :^a.test -A none -H :^b.test -A none", vec![]),
        ("-A none", vec![1, 2]),
        ("-A r -A none", vec![1, 3]),
        ("-A r", vec![]),
        ("-V 443 -A none", vec![]),
        ("-j :2001:db8::/32 -A none", vec![]),
        ("-K h -A none", vec![]),
        ("-L s -A none", vec![]),
        ("-A none --unknown", vec![]),
        ("--comment -A", vec![]),
        ("-A none --fake-data Cargo.toml", vec![]),
    ] {
        let args = command.split_ascii_whitespace().map(str::to_owned).collect::<Vec<_>>();
        assert_eq!(shadowed_cli_groups(&args), expected, "{command}");
    }
}
