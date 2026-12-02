use super::{CompatibilityReport, EXTENDED, STANDARD, inspect};

fn inspect_compatibility(text: &str, mode: &str, extended: bool) -> Option<CompatibilityReport> {
    inspect(text, mode, if extended { EXTENDED } else { STANDARD })
}

const PROFILE: &str = r#"
version: 1
strategies:
  - id: alpha
    match: {hosts: "@does-not-exist"}
    steps:
      - {type: lua, function: http_domcase, script_paths: [zapret-lib.lua, zapret-antidpi.lua]}
      - {type: lua, function: multisplit, script_paths: [zapret-lib.lua, zapret-antidpi.lua]}
      - {type: ipv6Ext}
      - {type: udplen, delta: 0}
      - {type: lua, function: http_domcase, script_paths: [custom.lua]}
  - id: beta
    steps:
      - {type: lua, function: tcpseg, script_paths: [zapret-lib.lua, zapret-antidpi.lua]}
      - {type: experimental}
      - {type: split}
"#;

#[test]
fn same_profile_on_sockets_and_on_packet_vpn() {
    for (mode, expected) in [
        ("proxy", ["payload", "orderedBytes", "packetRequired", "disabledStep", "customLua"]),
        ("vpn", ["payload", "orderedBytes", "packetRequired", "disabledStep", "customLua"]),
        ("vpnRoot", ["packetConditional", "packetConditional", "packetConditional", "disabledStep", "customLua"]),
    ] {
        let rows = inspect_compatibility(PROFILE, mode, true).unwrap().rows;
        assert_eq!(rows.len(), 8);
        assert_eq!(rows[..5].iter().map(|row| row.reason).collect::<Vec<_>>(), expected);
        assert_eq!(
            rows[5..].iter().map(|row| row.reason).collect::<Vec<_>>(),
            ["invalidParameters", "unknownStep", "noExecutor"]
        );
        assert_eq!((&*rows[0].strategy, rows[0].step, &*rows[0].name), ("alpha", 1, "http_domcase"));
        assert_eq!((&*rows[5].strategy, rows[5].step), ("beta", 1));
    }
    assert!(
        inspect_compatibility(PROFILE, "proxyRoot", true)
            .unwrap()
            .rows
            .iter()
            .all(|r| r.reason == "profileUnavailable")
    );
}

#[test]
fn reports_validation_and_runtime_format_limits_without_reading_files() {
    let toml = "version = 1\n[[strategies]]\nid = 'one'\n[[strategies.steps]]\ntype = 'fake'";
    assert_eq!(inspect_compatibility(toml, "vpnRoot", true).unwrap().rows[0].reason, "yamlRequired");
    for invalid in [
        PROFILE.replace("version: 1", "version: 2"),
        PROFILE.replace("@does-not-exist", "@../outside"),
        PROFILE.replace("delta: 0", "delta: -1"),
        PROFILE.replace("type: ipv6Ext", "type: ipv6Ext, ext_type: invalid"),
    ] {
        assert!(inspect_compatibility(&invalid, "vpn", true).is_none());
    }
    assert!(inspect_compatibility(PROFILE, "unsupported", true).is_none());
    assert!(inspect_compatibility(PROFILE, "vpnRoot", false).is_none());
    let redacted = PROFILE.replace("type: split", "type: '/private/argument'");
    assert_eq!(inspect_compatibility(&redacted, "vpn", true).unwrap().rows.last().unwrap().name, "…");
}

#[test]
fn a_rule_with_a_packet_only_step_is_omitted_in_standard_build() {
    let yaml = PROFILE.replace("type: ipv6Ext", "type: fakeRst");
    let standard = inspect_compatibility(&yaml, "vpn", false).unwrap();
    assert!(standard.rows[..5].iter().all(|r| r.reason == "ruleUnavailable"));
    let extended = inspect_compatibility(&yaml, "vpn", true).unwrap();
    assert_eq!(extended.rows[0].reason, "payload");
    let window = yaml.replace("type: experimental", "type: wsize");
    assert!(
        inspect_compatibility(&window, "vpnRoot", true).unwrap().rows.iter().all(|r| r.reason == "profileUnavailable")
    );
}

#[test]
fn custom_paths_and_ingress_precedence_are_reported_per_step() {
    let yaml = PROFILE.replace("custom.lua", "/legacy-private-dir/custom.lua");
    let rows = inspect_compatibility(&yaml, "proxy", true).unwrap().rows;
    assert_eq!(rows[4].reason, "customLua");
    let yaml = PROFILE.replace("type: experimental", "type: synack").replace("type: split", "type: synack_split");
    let rows = inspect_compatibility(&yaml, "vpnRoot", true).unwrap().rows;
    assert_eq!(rows[6].reason, "packetConditional");
    assert_eq!(rows[7].reason, "disabledStep");
}

#[test]
fn stock_function_absence_uses_real_edition_and_recipe() {
    let yaml = PROFILE
        .replace("type: ipv6Ext", "type: lua, function: fake, script_paths: [zapret-lib.lua, zapret-antidpi.lua]");
    let standard = inspect_compatibility(&yaml, "vpn", false).unwrap();
    assert!(standard.external_hosts);
    assert!(standard.rows[..5].iter().all(|r| r.reason == "ruleUnavailable"));
    assert_eq!(standard.rows[5].reason, "invalidParameters");
    assert_eq!(inspect_compatibility(&yaml, "vpn", true).unwrap().rows[0].reason, "payload");
    let missing = yaml.replace("function: fake,", "function: not_a_shipped_function,");
    assert!(
        inspect_compatibility(&missing, "vpn", true).unwrap().rows.iter().all(|r| r.reason == "profileUnavailable")
    );
    let lib = yaml.replace(
        "function: fake, script_paths: [zapret-lib.lua, zapret-antidpi.lua]",
        "function: fake, script_paths: [zapret-lib.lua]",
    );
    assert!(
        inspect_compatibility(&lib, "vpnRoot", true).unwrap().rows.iter().all(|r| r.reason == "profileUnavailable")
    );
}

#[test]
fn missing_lua_metadata_blocks_other_rules_in_both_editions() {
    let yaml = PROFILE.replace("function: http_domcase, script_paths: [custom.lua]", "function: http_domcase");
    for extended in [false, true] {
        let report = inspect_compatibility(&yaml, "vpn", extended).unwrap();
        assert!(report.rows.iter().all(|row| row.reason == "profileUnavailable"));
    }
}
