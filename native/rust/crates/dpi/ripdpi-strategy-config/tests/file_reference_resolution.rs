use std::fs;

use ripdpi_strategy_config::{StrategyConfigError, parse_yaml_str};

#[test]
fn host_file_reference_is_loaded_relative_to_base_dir() {
    let base = std::env::temp_dir().join(format!("ripdpi-strategy-config-{}", std::process::id()));
    fs::create_dir_all(&base).expect("create temp dir");
    fs::write(base.join("hostlist.txt"), "example.com\n# comment\nexample.net\n").expect("write hosts");
    let yaml = "version: 1\nstrategies:\n  - id: file\n    match:\n      hosts: \"@hostlist.txt\"\n    steps:\n      - type: split\n";

    let parsed = parse_yaml_str(yaml, &base).expect("parse yaml");
    assert_eq!(parsed.strategies[0].matcher.filters.hosts, ["example.com", "example.net"]);
    let _ = fs::remove_dir_all(base);
}

#[test]
fn yaml_file_and_toml_inline_use_the_same_destination_rules() {
    let base = std::env::temp_dir().join(format!("ripdpi-host-profile-{}", std::process::id()));
    fs::create_dir_all(&base).unwrap();
    let rules = [
        "example.test",
        "!blocked.example.test",
        "^Only.Blocked.Example.Test.",
        "^!exact.example.test",
        "!^other.example.test",
        "192.0.2.0/24",
        "!192.0.2.16/28",
        "192.0.2.17/32",
    ];
    fs::write(base.join("rules.txt"), rules.join("\n")).unwrap();
    let yaml = "version: 1\nstrategies: [{id: test, match: {hosts: '@rules.txt'}, steps: []}]";
    let toml = format!("version = 1\n[[strategies]]\nid = 'test'\nsteps = []\n[strategies.match]\nhosts = {rules:?}");
    for config in [parse_yaml_str(yaml, &base).unwrap(), ripdpi_strategy_config::parse_toml_str(&toml, &base).unwrap()]
    {
        let matcher = &config.strategies[0].matcher;
        let allowed = Some("192.0.2.10".parse().unwrap());
        for (host, matches) in [
            ("example.test", true),
            ("other.test", false),
            ("blocked.example.test", false),
            ("child.blocked.example.test", false),
            ("only.blocked.example.test", true),
            ("sub.only.blocked.example.test", false),
            ("exact.example.test", false),
            ("sub.exact.example.test", true),
            ("other.example.test", false),
            ("sub.other.example.test", true),
        ] {
            assert_eq!(matcher.matches_destination(Some(host), allowed), matches, "{host}");
        }
        assert!(!matcher.matches_destination(None, allowed));
        assert!(!matcher.matches_destination(Some("example.test"), Some("192.0.2.17".parse().unwrap())));
    }
    fs::remove_dir_all(base).unwrap();
}

#[test]
fn host_file_reference_rejects_parent_dir_escape() {
    let base = std::env::temp_dir().join(format!("ripdpi-strategy-config-escape-{}", std::process::id()));
    fs::create_dir_all(&base).expect("create temp dir");
    // `..` traversal must be rejected before any file is read, even if a file
    // happens to exist at the resolved location.
    let yaml = "version: 1\nstrategies:\n  - id: file\n    match:\n      hosts: \"@../escape.txt\"\n    steps:\n      - type: split\n";

    let error = parse_yaml_str(yaml, &base).expect_err("parent-dir escape must be rejected");
    assert!(matches!(error, StrategyConfigError::HostListPathEscape { .. }), "expected path-escape error: {error:?}");
    let _ = fs::remove_dir_all(base);
}

#[test]
fn host_file_reference_rejects_absolute_path() {
    let base = std::env::temp_dir().join(format!("ripdpi-strategy-config-abs-{}", std::process::id()));
    fs::create_dir_all(&base).expect("create temp dir");
    let abs = if cfg!(windows) { "@C:/etc/passwd" } else { "@/etc/passwd" };
    let yaml = format!(
        "version: 1\nstrategies:\n  - id: file\n    match:\n      hosts: \"{abs}\"\n    steps:\n      - type: split\n"
    );

    let error = parse_yaml_str(&yaml, &base).expect_err("absolute path must be rejected");
    assert!(matches!(error, StrategyConfigError::HostListPathEscape { .. }), "expected path-escape error: {error:?}");
    let _ = fs::remove_dir_all(base);
}
