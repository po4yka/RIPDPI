use std::net::SocketAddr;

use ripdpi_config::{DETECT_RECONN, DesyncGroup, FilterSet};
use serde_json::json;

use super::*;
use crate::runtime_policy::RuntimePolicy;
use crate::runtime_policy::test_support::config_with_groups;

fn target(host: Option<&str>, ip: Option<&str>, protocol: &str) -> ProfileLookupTarget {
    serde_json::from_value(json!({"host":host,"ip":ip,"port":443,"protocol":protocol})).unwrap()
}

#[test]
fn explains_the_same_first_group_as_live_http_selection() {
    let mut detect_only = DesyncGroup::new(0);
    detect_only.matches.detect = DETECT_RECONN;
    let mut group = DesyncGroup::new(1);
    group.matches.filters =
        FilterSet::from_profile_entries("example.test !private.example.test ^one.private.example.test").unwrap();
    let config = config_with_groups(vec![detect_only, group, DesyncGroup::new(2)]);
    let dest: SocketAddr = "[2001:db8::1]:443".parse().unwrap();
    let ip = dest.ip().to_string();
    let mut policy = RuntimePolicy::load(&config);
    for (host, index, reason, rule, exclusion) in [
        ("example.test", 1, "domain", Some("example.test"), None),
        ("WWW.Example.Test.", 1, "domain", Some("example.test"), None),
        ("private.example.test", 2, "default", None, Some("!private.example.test")),
        ("one.private.example.test", 1, "exactHost", Some("^one.private.example.test"), None),
        ("child.one.private.example.test", 2, "default", None, Some("!private.example.test")),
        ("badexample.test", 2, "default", None, None),
    ] {
        let lookup = preview_profile(&config, &target(Some(host), Some(&ip), "http"), None).unwrap();
        let request = format!("GET / HTTP/1.1\r\nHost: {host}\r\n\r\n");
        let live = policy
            .select_initial(dest, Some(request.as_bytes()), None, false, TransportProtocol::Tcp, &config)
            .unwrap();
        assert_eq!(lookup.group_index, Some(index), "{host}");
        assert_eq!(live.group_index, index, "{host}");
        assert_eq!(lookup.reason, reason);
        assert_eq!(lookup.rule.as_deref(), rule);
        assert_eq!(lookup.excluded_rule.as_deref(), exclusion);
        assert_eq!(lookup.excluded_group_index, exclusion.map(|_| 1));
    }
}

#[test]
fn missing_ip_only_blocks_an_otherwise_eligible_group() {
    let mut group = DesyncGroup::new(0);
    group.matches.filters = FilterSet::from_profile_entries("example.test 192.0.2.0/24 !192.0.2.5/32").unwrap();
    group.matches.proto = IS_HTTPS;
    group.matches.port_filter = Some((443, 8443));
    let config = config_with_groups(vec![group]);
    for (host, addr, protocol, port, reason) in [
        ("example.test", None, "tls", 443, "ipRequired"),
        ("other.test", None, "tls", 443, "noMatch"),
        ("example.test", None, "http", 443, "noMatch"),
        ("example.test", None, "tls", 8444, "noMatch"),
        ("example.test", Some("2001:db8::1"), "tls", 443, "noMatch"),
        ("example.test", Some("192.0.2.4"), "tls", 8443, "domain"),
        ("example.test", Some("192.0.2.5"), "tls", 443, "excludedSubnet"),
    ] {
        let mut query = target(Some(host), addr, protocol);
        query.port = port;
        let result = preview_profile(&config, &query, None).unwrap();
        assert_eq!(result.reason, reason);
        assert_eq!(result.group_index, (reason == "domain").then_some(0));
        if reason == "excludedSubnet" {
            assert_eq!(result.rule.as_deref(), Some("!192.0.2.5/32"));
        }
    }
}

#[test]
fn unavailable_geo_is_inconclusive_only_when_a_matching_address_could_select_the_group() {
    let mut group = DesyncGroup::new(0);
    group.matches.filters.geosite_categories.push("work".into());
    group.matches.filters.ipset.push("2001:db8::/32".parse().unwrap());
    let config = config_with_groups(vec![group, DesyncGroup::new(1)]);
    let lookup = |ip| preview_profile(&config, &target(Some("test.example"), Some(ip), "http"), None).unwrap();
    assert_eq!(lookup("2001:db8::1").reason, "geoUnavailable");
    assert_eq!(lookup("2001:db8::1").group_index, None);
    assert_eq!(lookup("192.0.2.1").group_index, Some(1));
}

#[test]
fn udp_subnets_and_quic_sni_use_the_selected_transport() {
    let mut udp = DesyncGroup::new(0);
    udp.matches.proto = IS_UDP;
    udp.matches.filters = FilterSet::from_profile_entries("^example.test").unwrap();
    let mut net = DesyncGroup::new(1);
    net.matches.filters = FilterSet::from_profile_entries("2001:db8::/32").unwrap();
    let mut config = config_with_groups(vec![udp, net]);
    config.quic.initial_mode = QuicInitialMode::Route;
    config.quic.support_v1 = true;
    let check = |config: &RuntimeConfig, proto| {
        preview_profile(config, &target(Some("example.test"), Some("2001:db8::2"), proto), None).unwrap()
    };
    assert_eq!(check(&config, "quic").group_index, Some(0));
    assert_eq!(check(&config, "udp").rule.as_deref(), Some("2001:db8::/32"));
    assert_eq!(check(&config, "tcp").reason, "subnet");
    config.quic.initial_mode = QuicInitialMode::Disabled;
    assert_eq!(check(&config, "quic").group_index, Some(1));
}

#[test]
fn refuses_invalid_inputs_without_resolution() {
    let config = config_with_groups(vec![DesyncGroup::new(0)]);
    for host in [None, Some(""), Some("https://example.test"), Some("host..test"), Some("[::1]")] {
        assert!(preview_profile(&config, &target(host, None, "tls"), None).is_err());
    }
    let mut query = target(None, Some("127.0.0.1"), "tls");
    query.port = 0;
    assert!(preview_profile(&config, &query, None).is_err());
}

#[test]
fn opaque_tcp_only_uses_the_host_hint_for_the_provisional_group() {
    let mut tls = DesyncGroup::new(0);
    tls.matches.proto = IS_HTTPS;
    tls.matches.filters = FilterSet::from_profile_entries("192.0.2.0/24").unwrap();
    let mut host = DesyncGroup::new(1);
    host.matches.filters = FilterSet::from_profile_entries("^example.test").unwrap();
    let config = config_with_groups(vec![tls, host, DesyncGroup::new(2)]);
    let dest: SocketAddr = "192.0.2.1:443".parse().unwrap();
    let mut policy = RuntimePolicy::load(&config);
    let host = Some("example.test");
    let route = policy.select_initial(dest, None, host, true, TransportProtocol::Tcp, &config).unwrap();
    assert_eq!(route.group_index, 0);
    let opaque = b"opaque bytes";
    assert!(!crate::delayed_tcp_route_matches(&config, route.group_index, dest, opaque, host, None));
    let live =
        policy.select_next(&config, &route, dest, Some(opaque), host, TransportProtocol::Tcp, 0, true, None).unwrap();
    assert_eq!(live.group_index, 2);

    let preview = |ip| preview_profile(&config, &target(host, ip, "tcp"), None).unwrap();
    assert_eq!(preview(Some("192.0.2.1")).group_index, Some(2));
    assert_eq!(preview(Some("192.0.3.1")).group_index, Some(1));
    assert_eq!(preview(None).reason, "ipRequired");
}
