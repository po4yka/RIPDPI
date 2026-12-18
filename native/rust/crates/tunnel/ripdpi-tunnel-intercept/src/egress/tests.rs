use std::io;
use std::net::{IpAddr, Ipv6Addr};

use ripdpi_packets::{QUIC_V1_VERSION, QUIC_V2_VERSION, build_realistic_quic_initial, parse_quic_initial_layout};

use super::*;

#[test]
fn udp_protocol_rules_do_not_inject_other_protocols_on_either_ip_family() {
    let payloads = udp_protocol_payloads();
    for protocol in ["quic", "dtls", "stun", "dht", "wireguard"] {
        let yaml = format!(
            "version: 1\nstrategies:\n  - id: udp-scoped\n    match:\n      proto: [{protocol}]\n      port: [443]\n    steps:\n      - type: udplen\n        delta: 4\n"
        );
        for ipv6 in [false, true] {
            let mut interceptor = TunEgressInterceptor::new(Some(&yaml), RecordingInjector::default()).unwrap();
            for (detected, payload, _) in &payloads {
                let packet = udp_packet(ipv6, 49152, 443, payload);
                let before = interceptor.injector.packets.len();
                assert!(!interceptor.handle_packet(&packet));
                assert_eq!(
                    interceptor.injector.packets.len() - before,
                    usize::from(*detected == protocol),
                    "rule={protocol} payload={detected} ipv6={ipv6}"
                );
                if *detected == protocol {
                    let injected = interceptor.injector.packets.last().unwrap();
                    assert_eq!(packet_destination(injected), packet_destination(&packet));
                    assert_eq!(packet_payload(injected), payload);
                    if protocol == "quic" {
                        let meta = PacketMeta::parse(&packet).unwrap();
                        let L7Protocol::Quic(quic) = dissect_packet(
                            meta,
                            payload,
                            &ripdpi_protocol_detect::classify_l7(payload, meta.src_port, meta.dst_port, true),
                        )
                        .proto
                        else {
                            panic!("missing QUIC dissection");
                        };
                        assert_eq!(quic.version, Some(u32::from_be_bytes(payload[1..5].try_into().unwrap())));
                    }
                }
                let wrong_port = udp_packet(ipv6, 49152, 500, payload);
                let before = interceptor.injector.packets.len();
                assert!(!interceptor.handle_packet(&wrong_port));
                assert_eq!(interceptor.injector.packets.len(), before);
            }
            for payload in [
                b"".as_slice(),
                &[0],
                b"abc",
                &[0xc0, 0, 0, 0],
                &[1, 0, 0, 0],
                &[0xaa; 64],
                &[22, 0xfe, 0xfd],
                &[0, 1, 0, 0, 0x21, 0x12, 0xa4, 0x42],
            ] {
                let before = interceptor.injector.packets.len();
                assert!(!interceptor.handle_packet(&udp_packet(ipv6, 49152, 443, payload)));
                assert_eq!(interceptor.injector.packets.len(), before);
            }
            let before = interceptor.injector.packets.len();
            assert!(!interceptor.handle_packet(&udp_packet(ipv6, 53, 443, &[0; 12])));
            assert_eq!(interceptor.injector.packets.len(), before);
        }
    }
}

#[test]
fn udp_empty_and_any_filters_keep_unknown_datagrams() {
    for matcher in ["", "    match:\n      proto: [any]\n"] {
        let yaml = format!(
            "version: 1\nstrategies:\n  - id: udp-any\n{matcher}    steps:\n      - type: udplen\n        delta: 4\n"
        );
        let mut interceptor = TunEgressInterceptor::new(Some(&yaml), RecordingInjector::default()).unwrap();
        for ipv6 in [false, true] {
            assert!(!interceptor.handle_packet(&udp_packet(ipv6, 49152, 443, b"abc")));
        }
        assert_eq!(interceptor.injector.packets.len(), 2);
    }
}

#[test]
fn tun_lua_receives_existing_udp_protocol_and_subtype() {
    let script =
        write_lua_script("lua-udp-protocol", "function candidate(d) return d.dis.proto .. '/' .. d.l7payload end");
    let yaml = format!(
        "version: 1\nstrategies:\n  - id: udp-context\n    steps:\n      - type: lua\n        function: candidate\n        script_paths: [{}]\n",
        script.display()
    );
    let mut interceptor =
        TunEgressInterceptor::new_with_base_dir(Some(&yaml), script.dir(), RecordingInjector::default()).unwrap();
    for ipv6 in [false, true] {
        for (protocol, payload, subtype) in udp_protocol_payloads() {
            let packet = udp_packet(ipv6, 49152, 443, &payload);
            assert!(interceptor.handle_packet(&packet), "{protocol}/{subtype}");
            let injected = interceptor.injector.packets.last().unwrap();
            assert_eq!(packet_payload(injected), format!("{protocol}/{subtype}").as_bytes());
        }
        for (src, dst) in [(49152, 53), (53, 49152)] {
            let query = [0x12, 0x34, 0x01, 0x00, 0, 1, 0, 0, 0, 0, 0, 0];
            assert!(interceptor.handle_packet(&udp_packet(ipv6, src, dst, &query)));
            assert_eq!(packet_payload(interceptor.injector.packets.last().unwrap()), b"dns/dns_query");
        }
        assert!(interceptor.handle_packet(&udp_packet(ipv6, 49152, 500, &[0; 12])));
        assert_eq!(packet_payload(interceptor.injector.packets.last().unwrap()), b"unknown/unknown");
    }
}

#[test]
fn tun_lua_observes_negotiation_stages_on_the_current_packet() {
    let script = write_lua_script("tun-negotiation", "function report(d) return d.l7payload end");
    let yaml = format!(
        "version: 1\nstrategies: [{{id: report, steps: [{{type: lua, function: report, script_paths: [{}]}}]}}]",
        script.display()
    );
    let mut tun =
        TunEgressInterceptor::new_with_base_dir(Some(&yaml), script.dir(), RecordingInjector::default()).unwrap();
    let mut discovery = [0; 74];
    discovery[1] = 1;
    discovery[3] = 70;
    let mut answer = discovery;
    answer[1] = 2;
    answer[8..17].copy_from_slice(b"127.0.0.1");
    answer[73] = 53;
    let mut utp = vec![0; 20];
    utp[0] = 1;
    utp.extend_from_slice(b"\x13BitTorrent protocol");
    utp.resize(88, 0);
    for (packet, stage) in [
        (ipv4_udp_packet(49152, 5000, &discovery), "discord_ip_discovery"),
        (ipv4_udp_packet(5000, 49152, &answer), "discord_ip_discovery_response"),
        (ipv4_udp_packet(49152, 5000, &utp), "utp_bt_handshake"),
        (ipv4_tcp_packet(49152, 5000, &utp[20..]), "bt_handshake"),
        (ipv4_tcp_packet(49152, 5222, b"<proceed xmlns='urn:ietf:params:xml:ns:xmpp-tls'/>"), "xmpp_proceed"),
        (ipv4_tcp_packet(49152, 5222, b"<message/>"), "unknown"),
    ] {
        assert!(tun.handle_packet(&packet), "{stage}");
        assert_eq!(packet_payload(tun.injector.packets.last().unwrap()), stage.as_bytes());
    }
}

#[test]
fn dns_profile_matches_only_classified_payloads_on_both_transports() {
    let script = write_lua_script("dns-match", "function report(d) return d.l7payload end");
    let yaml = format!(
        "version: 1\nstrategies: [{{id: dns, match: {{proto: [dns]}}, steps: [{{type: lua, function: report, script_paths: [{}]}}]}}]",
        script.display()
    );
    let mut interceptor =
        TunEgressInterceptor::new_with_base_dir(Some(&yaml), script.dir(), RecordingInjector::default()).unwrap();
    let query = b"\x00\x01\x01\x00\x00\x01\x00\x00\x00\x00\x00\x00\x01a\x00\x00\x01\x00\x01";
    let mut response = *query;
    response[2] = 0x81;
    for (body, subtype) in [(query.as_slice(), b"dns_query".as_slice()), (&response, b"dns_response")] {
        for ipv6 in [false, true] {
            assert!(interceptor.handle_packet(&udp_packet(ipv6, 5353, 5353, body)));
            assert_eq!(packet_payload(interceptor.injector.packets.last().unwrap()), subtype);
            assert!(!interceptor.handle_packet(&udp_packet(ipv6, 49152, 53, &[0; 12])));
            assert!(!interceptor.handle_packet(&udp_packet(ipv6, 49152, 443, body)));
        }
        let framed = [&[0, 19][..], body].concat();
        assert!(!interceptor.handle_packet(&tcp_stream_packet_to(53, 1, true, b"")));
        assert!(!interceptor.handle_packet(&tcp_stream_packet_to(53, 2, false, b"")));
        assert!(!interceptor.handle_packet(&tcp_stream_packet_to(53, 2, false, &framed[..8])));
        assert!(interceptor.handle_packet(&tcp_stream_packet_to(53, 2, false, &framed)));
        assert_eq!(packet_payload(interceptor.injector.packets.last().unwrap()), subtype);
        assert!(!interceptor.handle_packet(&tcp_stream_packet_to(443, 2, false, &framed)));
    }
}

#[test]
fn tun_lua_gets_known_transport_and_shared_tcp_class() {
    let script = write_lua_script(
        "lua-transport-class",
        "function candidate(d) local t = d.dis.udp and ('udp:' .. d.dis.udp.uh_sport .. ':' .. d.dis.udp.uh_dport) or (d.dis.tcp and 'tcp' or 'none'); return t .. '/' .. d.dis.proto .. '/' .. tostring(d.dis.tcp == nil) end",
    );
    let yaml = format!(
        "version: 1\nstrategies:\n  - id: transport\n    steps:\n      - type: lua\n        function: candidate\n        script_paths: [{}]\n",
        script.display()
    );
    let mut interceptor =
        TunEgressInterceptor::new_with_base_dir(Some(&yaml), script.dir(), RecordingInjector::default()).unwrap();
    assert!(interceptor.handle_packet(&ipv4_udp_packet(49152, 3478, &[0xAA; 20])));
    assert_eq!(packet_payload(interceptor.injector.packets.last().unwrap()), b"udp:49152:3478/unknown/true");
    let hello = [0x16, 0x03, 0x01, 0x00, 0x20, 0x01, 0x00, 0x00, 0x1c];
    assert!(interceptor.handle_packet(&tcp_stream_packet(1, false, &hello)));
    assert_eq!(packet_payload(interceptor.injector.packets.last().unwrap()), b"tcp/tls/false");
}

fn udp_protocol_payloads() -> Vec<(&'static str, Vec<u8>, &'static str)> {
    let mut payloads = vec![
        ("quic", build_realistic_quic_initial(QUIC_V1_VERSION, Some("example.org")).unwrap(), "quic_initial"),
        ("quic", build_realistic_quic_initial(QUIC_V2_VERSION, Some("example.org")).unwrap(), "quic_initial"),
        ("stun", vec![0, 1, 0, 0, 0x21, 0x12, 0xa4, 0x42, 1, 2, 3, 4, 5, 6, 7, 8, 9, 10, 11, 12], "stun"),
        ("dht", b"d1:y1:qe".to_vec(), "dht"),
    ];
    for (kind, length, subtype) in [
        (1, 148, "wireguard_initiation"),
        (2, 92, "wireguard_response"),
        (3, 64, "wireguard_cookie"),
        (4, 32, "wireguard_keepalive"),
        (4, 64, "wireguard_data"),
    ] {
        let mut payload = vec![0; length];
        payload[0] = kind;
        payloads.push(("wireguard", payload, subtype));
    }
    for (kind, subtype) in [(1, "dtls_client_hello"), (2, "dtls_server_hello"), (11, "unknown")] {
        let mut payload = vec![0; 26];
        payload[..3].copy_from_slice(&[22, 0xfe, 0xfd]);
        payload[12] = 13;
        payload[13] = kind;
        payload[16] = 42;
        payload[24] = 1;
        payloads.push(("dtls", payload, subtype));
    }
    payloads
}

fn udp_packet(ipv6: bool, src: u16, dst: u16, payload: &[u8]) -> Vec<u8> {
    if !ipv6 {
        return ipv4_udp_packet(src, dst, payload);
    }
    let mut packet = Vec::new();
    etherparse::PacketBuilder::ipv6(Ipv6Addr::LOCALHOST.octets(), Ipv6Addr::LOCALHOST.octets(), 64)
        .udp(src, dst)
        .write(&mut packet, payload)
        .unwrap();
    packet
}

#[test]
fn udplen_rule_injects_modified_udp_packet_and_forwards_original() {
    let payload = build_realistic_quic_initial(QUIC_V1_VERSION, Some("example.org")).expect("QUIC initial");
    let packet = ipv4_udp_packet(443, 443, &payload);
    let yaml = r#"
version: 1
strategies:
  - id: quic-udp
    match:
      proto: [quic]
      port: [443]
    steps:
      - type: udplen
        delta: 4
"#;
    let mut interceptor = TunEgressInterceptor::new(Some(yaml), RecordingInjector::default()).unwrap();

    assert!(!interceptor.handle_packet(&packet));

    let injected = &interceptor.injector.packets[0];
    let udp_len_offset = IPV4_MIN_HEADER_LEN + 4;
    assert_eq!(
        u16::from_be_bytes([injected[udp_len_offset], injected[udp_len_offset + 1]]),
        (payload.len() + 12) as u16
    );
    assert_eq!(&injected[2..4], &packet[2..4], "IP total length must stay unchanged");
}

#[test]
fn tun_destination_profile_uses_the_packet_destination_and_observed_host() {
    let packet = tcp_stream_packet(101, false, b"GET / HTTP/1.1\r\nHost: ok.private.example.test\r\n\r\n");
    let opaque = tcp_stream_packet(101, false, b"opaque");
    for (entries, use_http, matches) in [
        ("'example.test', '!private.example.test', '^ok.private.example.test', '93.184.216.0/24'", true, true),
        ("'example.test', '!private.example.test', '93.184.216.0/24'", true, false),
        ("'^private.example.test'", true, false),
        ("'example.test', '!93.184.216.34/32'", true, false),
        ("'example.test'", false, false),
        ("'93.184.216.0/24'", false, true),
        ("'10.0.0.0/8'", false, false),
    ] {
        let yaml = format!(
            "version: 1\nstrategies:\n  - id: destination\n    match: {{hosts: [{entries}]}}\n    steps: [{{type: fake, ttl: 5}}]\n"
        );
        let mut interceptor = TunEgressInterceptor::new(Some(&yaml), RecordingInjector::default()).unwrap();
        interceptor.handle_packet(&tcp_stream_packet(100, true, b""));
        let before = interceptor.injector.packets.len();
        interceptor.handle_packet(if use_http { &packet } else { &opaque });
        assert_eq!(interceptor.injector.packets.len() - before, usize::from(matches), "{entries}");
    }
}

#[test]
fn host_rule_only_injects_for_matching_host() {
    let yaml = r#"
version: 1
strategies:
  - id: host-scoped
    match:
      proto: [http]
      port: [80]
      hosts: [example.com]
    steps:
      - type: fake
        ttl: 5
"#;
    let mut interceptor = TunEgressInterceptor::new(Some(yaml), RecordingInjector::default()).unwrap();
    let other = tcp_stream_packet(101, false, b"GET / HTTP/1.1\r\nHost: notexample.com\r\n\r\n");
    let matching = tcp_stream_packet(301, false, b"GET / HTTP/1.1\r\nHost: sub.example.com\r\n\r\n");
    let unknown = tcp_stream_packet(201, false, b"raw tcp payload");

    assert!(!interceptor.handle_packet(&tcp_stream_packet(100, true, b"")));
    assert!(!interceptor.handle_packet(&other));
    assert!(!interceptor.handle_packet(&tcp_stream_packet(200, true, b"")));
    assert!(!interceptor.handle_packet(&unknown));
    assert!(interceptor.injector.packets.is_empty());
    assert!(!interceptor.handle_packet(&tcp_stream_packet(300, true, b"")));
    assert!(!interceptor.handle_packet(&matching));
    assert_eq!(interceptor.injector.packets.len(), 1);

    let tls_rule = yaml.replace("proto: [http]", "proto: [tls]");
    let mut tls_interceptor = TunEgressInterceptor::new(Some(&tls_rule), RecordingInjector::default()).unwrap();
    assert!(!tls_interceptor.handle_packet(&matching));
    assert!(tls_interceptor.injector.packets.is_empty());
}

#[test]
fn quic_host_rule_only_injects_for_matching_sni() {
    let yaml = r#"
version: 1
strategies:
  - id: quic-host-scoped
    match:
      proto: [quic]
      port: [443]
      hosts: [example.com]
    steps:
      - type: udplen
        delta: 4
"#;
    let mut interceptor = TunEgressInterceptor::new(Some(yaml), RecordingInjector::default()).unwrap();
    let other = build_realistic_quic_initial(QUIC_V1_VERSION, Some("other.example.test")).expect("QUIC initial");
    let matching = build_realistic_quic_initial(QUIC_V1_VERSION, Some("video.example.com")).expect("QUIC initial");

    assert!(!interceptor.handle_packet(&ipv4_udp_packet(49152, 443, &other)));
    assert!(interceptor.injector.packets.is_empty());
    assert!(!interceptor.handle_packet(&ipv4_udp_packet(49152, 443, &matching)));
    assert_eq!(interceptor.injector.packets.len(), 1);
}

#[test]
fn fake_rule_injects_low_ttl_tcp_copy_and_forwards_original() {
    let packet = ipv4_tcp_packet(49152, 443, b"GET / HTTP/1.1\r\nHost: example.org\r\n\r\n");
    let yaml = r#"
version: 1
strategies:
  - id: fake-tcp
    match:
      proto: [tls]
      port: [443]
    steps:
      - type: fake
        ttl: 5
"#;
    let mut interceptor = TunEgressInterceptor::new(Some(yaml), RecordingInjector::default()).unwrap();

    assert!(!interceptor.handle_packet(&packet));

    let injected = &interceptor.injector.packets[0];
    assert_eq!(injected[8], 5);
    assert_eq!(packet[8], 64, "original packet must remain untouched for normal TUN forwarding");
    assert_ne!(&injected[10..12], &packet[10..12], "IPv4 checksum should be refreshed after TTL change");
}

#[test]
fn ipv6_ext_rule_injects_modified_tcp_packet_and_forwards_original() {
    let packet = ipv6_tcp_packet();
    let yaml = r#"
version: 1
strategies:
  - id: ipv6-ext
    match:
      proto: [tls]
      port: [443]
    steps:
      - type: ipv6Ext
        ext_type: destopts
"#;
    let mut interceptor = TunEgressInterceptor::new(Some(yaml), RecordingInjector::default()).unwrap();

    assert!(!interceptor.handle_packet(&packet));

    let injected = &interceptor.injector.packets[0];
    assert_eq!(injected[6], 60);
    assert_eq!(u16::from_be_bytes([injected[4], injected[5]]), 28);
    assert_eq!(packet_destination(injected), Some(SocketAddr::new(IpAddr::V6(Ipv6Addr::LOCALHOST), 443)));
}

#[test]
fn failed_injection_forwards_original_normally() {
    let packet = ipv4_udp_packet(443, 443, b"abc");
    let yaml = r#"
version: 1
strategies:
  - id: quic-udp
    steps:
      - type: udplen
"#;
    let mut interceptor = TunEgressInterceptor::new(Some(yaml), FailingInjector).unwrap();

    assert!(!interceptor.handle_packet(&packet));
}

#[test]
fn lua_rawsend_injects_packet_and_consumes_original_by_default() {
    let payload = build_realistic_quic_initial(QUIC_V1_VERSION, Some("example.org")).expect("QUIC initial");
    let packet = ipv4_udp_packet(443, 443, &payload);
    let script = write_lua_script(
        "lua-egress-consume",
        r#"
function candidate(desync)
    desync.rawsend("lua-raw")
    return VERDICT_MODIFY
end
"#,
    );
    let yaml = format!(
        r#"
version: 1
strategies:
  - id: lua-egress
    match:
      proto: [quic]
      port: [443]
    steps:
      - type: lua
        function: candidate
        script_paths:
          - "{}"
"#,
        script.display()
    );
    let mut interceptor =
        TunEgressInterceptor::new_with_base_dir(Some(&yaml), script.dir(), RecordingInjector::default()).unwrap();

    assert!(interceptor.handle_packet(&packet));
    assert_eq!(packet_payload(&interceptor.injector.packets[0]), b"lua-raw");
    assert!(packet_destination(&interceptor.injector.packets[0]).is_some());
}

#[test]
fn lua_keeps_admitted_state_and_latches_new_flow_bypass_at_capacity() {
    let script = write_lua_script(
        "lua-egress-active-capacity",
        r#"
function candidate(desync)
    desync.conn.count = (desync.conn.count or 0) + 1
    desync.rawsend(tostring(desync.conn.count))
    return VERDICT_MODIFY
end
"#,
    );
    let yaml = format!(
        "version: 1\nstrategies:\n  - id: lua-egress\n    steps:\n      - type: lua\n        function: candidate\n        script_paths:\n          - \"{}\"\n",
        script.display()
    );
    let mut interceptor =
        TunEgressInterceptor::new_with_base_dir(Some(&yaml), script.dir(), RecordingInjector::default()).unwrap();

    for port in 10_000..11_024 {
        assert!(interceptor.handle_packet(&ipv4_tcp_packet(port, 443, b"abc")));
    }
    assert_eq!(interceptor.injector.packets.len(), 1024);
    for port in 11_024..14_097 {
        assert!(!interceptor.handle_packet(&ipv4_tcp_packet(port, 443, b"abc")));
    }
    assert_eq!(interceptor.injector.packets.len(), 1024, "bypassed flows emit no replacement");

    assert!(interceptor.handle_packet(&ipv4_tcp_packet(10_000, 443, b"abc")));
    assert_eq!(packet_payload(interceptor.injector.packets.last().expect("kept flow packet")), b"2");

    let src = SocketAddr::new([10, 0, 0, 2].into(), 10_001);
    let dst = SocketAddr::new([93, 184, 216, 34].into(), 443);
    interceptor.close_flow(TCP_PROTO, src, dst);
    assert!(!interceptor.handle_packet(&ipv4_tcp_packet(11_024, 443, b"abc")));
    assert!(!interceptor.handle_packet(&ipv4_tcp_packet(10_001, 443, b"abc")));
    assert_eq!(interceptor.injector.packets.len(), 1025, "closing a slot must not activate a bypassed flow");
    assert!(interceptor.handle_packet(&ipv4_tcp_packet(10_000, 443, b"abc")));
    assert_eq!(packet_payload(interceptor.injector.packets.last().expect("live flow packet")), b"3");
}

#[test]
fn lua_udp_source_close_releases_all_destinations_and_idle_orphans() {
    let script = write_lua_script(
        "lua-egress-udp-source-close",
        r#"
function candidate(desync)
    desync.conn.count = (desync.conn.count or 0) + 1
    desync.rawsend(tostring(desync.conn.count))
    return VERDICT_MODIFY
end
"#,
    );
    let yaml = format!(
        "version: 1\nstrategies:\n  - id: lua-egress\n    steps:\n      - type: lua\n        function: candidate\n        script_paths:\n          - \"{}\"\n",
        script.display()
    );
    let mut interceptor =
        TunEgressInterceptor::new_with_base_dir(Some(&yaml), script.dir(), RecordingInjector::default()).unwrap();
    let source = SocketAddr::new([10, 0, 0, 2].into(), 20_000);
    for port in 10_000..10_070 {
        assert!(interceptor.handle_packet(&ipv4_udp_packet(20_000, port, b"abc")));
        interceptor.mark_udp_associated(source, SocketAddr::new([93, 184, 216, 34].into(), port));
    }
    interceptor.expire_idle_udp_flows(Duration::ZERO, &|src| src == source);
    assert!(interceptor.handle_packet(&ipv4_udp_packet(20_000, 10_000, b"abc")));
    assert_eq!(packet_payload(interceptor.injector.packets.last().expect("active source packet")), b"2");
    assert!(interceptor.handle_packet(&ipv4_udp_packet(20_000, 11_000, b"abc")));
    assert!(interceptor.handle_packet(&ipv4_udp_packet(20_001, 443, b"abc")));
    interceptor.close_udp_source(source);
    assert!(interceptor.handle_packet(&ipv4_udp_packet(20_000, 10_000, b"abc")));
    assert_eq!(packet_payload(interceptor.injector.packets.last().expect("closed source packet")), b"1");
    assert!(interceptor.handle_packet(&ipv4_udp_packet(20_000, 11_000, b"abc")));
    assert_eq!(packet_payload(interceptor.injector.packets.last().expect("consumed flow packet")), b"2");
    assert!(interceptor.handle_packet(&ipv4_udp_packet(20_001, 443, b"abc")));
    assert_eq!(packet_payload(interceptor.injector.packets.last().expect("unrelated source packet")), b"2");

    interceptor.expire_idle_udp_flows(Duration::ZERO, &|_| false);
    assert!(interceptor.handle_packet(&ipv4_udp_packet(20_001, 443, b"abc")));
    assert_eq!(packet_payload(interceptor.injector.packets.last().expect("expired source packet")), b"1");
}

#[test]
fn lua_consumed_tcp_fin_releases_state() {
    let script = write_lua_script(
        "lua-egress-tcp-fin",
        "function candidate(desync) desync.conn.count = (desync.conn.count or 0) + 1; desync.rawsend(tostring(desync.conn.count)); return VERDICT_MODIFY end",
    );
    let yaml = format!(
        "version: 1\nstrategies:\n  - id: lua-egress\n    steps:\n      - type: lua\n        function: candidate\n        script_paths:\n          - \"{}\"\n",
        script.display()
    );
    let mut interceptor =
        TunEgressInterceptor::new_with_base_dir(Some(&yaml), script.dir(), RecordingInjector::default()).unwrap();
    let packet = ipv4_tcp_packet(20_000, 443, b"abc");
    assert!(interceptor.handle_packet(&packet));
    let mut fin = ipv4_tcp_packet(20_000, 443, b"");
    fin[33] = 0x11;
    let checksum = etherparse::TcpHeaderSlice::from_slice(&fin[20..])
        .unwrap()
        .calc_checksum_ipv4_raw([10, 0, 0, 2], [93, 184, 216, 34], &[])
        .unwrap();
    fin[36..38].copy_from_slice(&checksum.to_be_bytes());
    assert!(interceptor.handle_packet(&fin));
    assert!(interceptor.handle_packet(&packet));
    assert_eq!(packet_payload(interceptor.injector.packets.last().expect("reused flow packet")), b"1");
}

#[test]
fn lua_tun_failure_uses_configured_drop_policy() {
    let script = write_lua_script("lua-egress-on-fail", "function candidate(desync) return {} end");
    let yaml = format!(
        "version: 1\nstrategies:\n  - id: lua-egress\n    on_fail: drop\n    steps:\n      - type: lua\n        function: candidate\n        script_paths:\n          - \"{}\"\n",
        script.display()
    );
    let mut interceptor =
        TunEgressInterceptor::new_with_base_dir(Some(&yaml), script.dir(), RecordingInjector::default()).unwrap();
    assert!(interceptor.handle_packet(&ipv4_tcp_packet(20_000, 443, b"abc")));
    assert!(interceptor.injector.packets.is_empty());
}

#[test]
fn lua_rawsend_can_forward_original() {
    let packet = ipv4_udp_packet(443, 443, b"abc");
    let script = write_lua_script(
        "lua-egress-forward",
        r#"
function candidate(desync)
    desync.rawsend("lua-sidecar")
    return VERDICT_MODIFY
end
"#,
    );
    let yaml = format!(
        r#"
version: 1
strategies:
  - id: lua-egress
    steps:
      - type: lua
        function: candidate
        script_paths:
          - "{}"
        forward_original: true
"#,
        script.display()
    );
    let mut interceptor =
        TunEgressInterceptor::new_with_base_dir(Some(&yaml), script.dir(), RecordingInjector::default()).unwrap();

    assert!(!interceptor.handle_packet(&packet));
    assert_eq!(packet_payload(&interceptor.injector.packets[0]), b"lua-sidecar");
    assert!(packet_destination(&interceptor.injector.packets[0]).is_some());
}

#[test]
fn lua_rawsend_then_drop_injects_packet_and_consumes_original() {
    let payload = build_realistic_quic_initial(QUIC_V1_VERSION, Some("example.org")).expect("QUIC initial");
    let packet = ipv4_udp_packet(443, 443, &payload);
    let script = write_lua_script(
        "lua-egress-drop",
        r#"
function candidate(desync)
    desync.rawsend("lua-drop-raw")
    return VERDICT_DROP
end
"#,
    );
    let yaml = format!(
        r#"
version: 1
strategies:
  - id: lua-egress
    match:
      proto: [quic]
      port: [443]
    steps:
      - type: lua
        function: candidate
        script_paths:
          - "{}"
"#,
        script.display()
    );
    let mut interceptor =
        TunEgressInterceptor::new_with_base_dir(Some(&yaml), script.dir(), RecordingInjector::default()).unwrap();

    assert!(interceptor.handle_packet(&packet));
    assert_eq!(interceptor.injector.packets.len(), 1);
    assert_eq!(packet_payload(&interceptor.injector.packets[0]), b"lua-drop-raw");
    assert!(packet_destination(&interceptor.injector.packets[0]).is_some());
}

#[test]
fn lua_context_exposes_http_markers_to_tun_strategy() {
    let payload = b"GET / HTTP/1.1\r\nHost: example.com\r\n\r\n";
    let packet = tcp_stream_packet(101, false, payload);
    let script = write_lua_script(
        "lua-egress-http-markers",
        r#"
function candidate(desync)
    if desync.detect("http")
        and desync.dis.hostname == "example.com"
        and desync.pos("host")
        and desync.pos("endhost") then
        desync.set_ttl(9)
        desync.rawsend(desync.payload)
        return VERDICT_MODIFY
    end
    return VERDICT_PASS
end
"#,
    );
    let yaml = format!(
        r#"
version: 1
strategies:
  - id: lua-egress
    match:
      proto: [http]
      port: [80]
    steps:
      - type: lua
        function: candidate
        script_paths:
          - "{}"
"#,
        script.display()
    );
    let mut interceptor =
        TunEgressInterceptor::new_with_base_dir(Some(&yaml), script.dir(), RecordingInjector::default()).unwrap();

    assert!(!interceptor.handle_packet(&tcp_stream_packet(100, true, b"")));
    assert!(interceptor.handle_packet(&packet));
    assert_eq!(interceptor.injector.packets[0][8], 9);
    assert_eq!(packet_payload(&interceptor.injector.packets[0]), payload);
    assert!(packet_destination(&interceptor.injector.packets[0]).is_some());
}

#[test]
fn quic_markers_are_raw_udp_payload_offsets() {
    let payload =
        build_realistic_quic_initial(QUIC_V1_VERSION, Some("video.example.test")).expect("build QUIC initial");
    let layout = parse_quic_initial_layout(&payload).expect("parse QUIC layout");
    let packet = ipv4_udp_packet(49152, 443, &payload);
    let meta = PacketMeta::parse(&packet).expect("packet metadata");

    let dissect = dissect_packet(meta, meta.payload(&packet), &L7Protocol::Quic(QuicDissect { version: None }));

    let host = *dissect.markers.get(&MarkerName::Host).expect("host marker");
    let host_end = *dissect.markers.get(&MarkerName::HostEnd).expect("host end marker");
    let sni_ext = *dissect.markers.get(&MarkerName::SniExt).expect("sni extension marker");
    assert_eq!(host, expected_quic_marker_start(&layout, layout.info.tls_info.host_start));
    assert_eq!(host_end, expected_quic_marker_end(&layout, layout.info.tls_info.host_end));
    assert_eq!(sni_ext, expected_quic_marker_start(&layout, layout.info.tls_info.sni_ext_start));
    assert_ne!(host, layout.info.tls_info.host_start, "QUIC markers must not use reassembled TLS offsets");
    assert!(host < payload.len());
    assert!(host_end <= payload.len());
    assert!(sni_ext < payload.len());
}

#[test]
fn split_quic_client_hello_selects_host_only_on_the_completing_flow() {
    let flight = include_bytes!(concat!(
        env!("CARGO_MANIFEST_DIR"),
        "/../../../network/crates/foundation/ripdpi-packets/tests/fixtures/quic-initial/coalesced-v2.bin"
    ));
    let datagram = |part: &[u8]| {
        let mut packet = part.to_vec();
        packet.resize(1200, 0x40);
        packet
    };
    let mut handshake_prefix = vec![0xf0];
    handshake_prefix.extend_from_slice(&flight[1..19]);
    handshake_prefix.push(20);
    handshake_prefix.extend_from_slice(&[0; 20]);
    let first = datagram(&[handshake_prefix.as_slice(), &flight[..600]].concat());
    let last = datagram(&flight[600..]);
    let yaml = "version: 1\nstrategies: [{id: scoped, match: {proto: [quic], hosts: [example.com]}, steps: [{type: udplen, delta: 4}]}]";
    for ipv6 in [false, true] {
        let mut interceptor = TunEgressInterceptor::new(Some(yaml), RecordingInjector::default()).unwrap();
        interceptor.handle_packet(&udp_packet(ipv6, 49152, 443, &last));
        interceptor.handle_packet(&udp_packet(ipv6, 49153, 443, &first));
        assert!(interceptor.injector.packets.is_empty());
        interceptor.handle_packet(&udp_packet(ipv6, 49152, 443, &first));
        assert_eq!(interceptor.injector.packets.len(), 1);
    }
}

#[test]
fn coalesced_quic_markers_point_into_the_second_initial_packet() {
    for payload in [
        include_bytes!(concat!(
            env!("CARGO_MANIFEST_DIR"),
            "/../../../network/crates/foundation/ripdpi-packets/tests/fixtures/quic-initial/coalesced-v1.bin"
        ))
        .as_slice(),
        include_bytes!(concat!(
            env!("CARGO_MANIFEST_DIR"),
            "/../../../network/crates/foundation/ripdpi-packets/tests/fixtures/quic-initial/coalesced-v2.bin"
        ))
        .as_slice(),
    ] {
        let packet = ipv4_udp_packet(49152, 443, payload);
        let meta = PacketMeta::parse(&packet).expect("packet metadata");
        let dissect = dissect_packet(meta, meta.payload(&packet), &L7Protocol::Quic(QuicDissect { version: None }));
        assert_eq!(dissect.markers.get(&MarkerName::Host), Some(&638));
        assert_eq!(dissect.markers.get(&MarkerName::HostEnd), Some(&649));
        assert_eq!(dissect.markers.get(&MarkerName::SniExt), Some(&633));
        assert_eq!(dissect.markers.get(&MarkerName::ExtLen), Some(&76));
        assert_eq!(
            packet_host(
                Transport::Udp,
                payload,
                false,
                QuicClientHelloTracker::default().observe((), payload, Instant::now()).as_ref()
            ),
            Some((ProtocolName::Quic, "example.com".to_string()))
        );
    }
}

#[test]
fn lua_quic_split_uses_raw_udp_payload_marker_offset() {
    let payload =
        build_realistic_quic_initial(QUIC_V1_VERSION, Some("video.example.test")).expect("build QUIC initial");
    let layout = parse_quic_initial_layout(&payload).expect("parse QUIC layout");
    let expected_host = expected_quic_marker_start(&layout, layout.info.tls_info.host_start);
    let packet = ipv4_udp_packet(49152, 443, &payload);
    let script = write_lua_script(
        "lua-egress-quic-markers",
        r#"
function candidate(desync)
    local host = desync.pos("host")
    local endhost = desync.pos("endhost")
    local sni_ext = desync.pos("sni_ext")
    if host and endhost and sni_ext then
        desync.split(host, false)
        return VERDICT_MODIFY
    end
    return VERDICT_PASS
end
"#,
    );
    let yaml = format!(
        r#"
version: 1
strategies:
  - id: lua-egress-quic-markers
    match:
      proto: [quic]
      port: [443]
    steps:
      - type: lua
        function: candidate
        script_paths:
          - "{}"
"#,
        script.display()
    );
    let mut interceptor =
        TunEgressInterceptor::new_with_base_dir(Some(&yaml), script.dir(), RecordingInjector::default()).unwrap();

    assert!(interceptor.handle_packet(&packet));
    assert_eq!(packet_payload(&interceptor.injector.packets[0]), &payload[..expected_host]);
    assert_eq!(packet_payload(&interceptor.injector.packets[1]), &payload[expected_host..]);
    assert_ne!(expected_host, layout.info.tls_info.host_start, "test must catch client-hello coordinate reuse");
}

#[test]
fn lua_udplen_action_injects_a_decoy_and_keeps_the_original() {
    let payload = build_realistic_quic_initial(QUIC_V1_VERSION, Some("example.org")).expect("QUIC initial");
    let packet = ipv4_udp_packet(443, 443, &payload);
    let script = write_lua_script(
        "lua-egress-udplen",
        r#"
function candidate(desync)
    desync.udplen(4)
    return VERDICT_MODIFY
end
"#,
    );
    let yaml = format!(
        r#"
version: 1
strategies:
  - id: lua-egress
    match:
      proto: [quic]
      port: [443]
    steps:
      - type: lua
        function: candidate
        script_paths:
          - "{}"
"#,
        script.display()
    );
    let mut interceptor =
        TunEgressInterceptor::new_with_base_dir(Some(&yaml), script.dir(), RecordingInjector::default()).unwrap();

    // The decoy's UDP length exceeds its bytes, so receivers discard it: it can never stand in for
    // the app's datagram, which must still reach the flow.
    assert!(!interceptor.handle_packet(&packet));

    let injected = &interceptor.injector.packets[0];
    let udp_len_offset = IPV4_MIN_HEADER_LEN + 4;
    assert_eq!(
        u16::from_be_bytes([injected[udp_len_offset], injected[udp_len_offset + 1]]),
        (payload.len() + 12) as u16
    );
    assert!(packet_destination(injected).is_some());
}

#[test]
fn lua_split_action_injects_valid_payload_packets_before_consuming_original() {
    let packet = ipv4_tcp_packet(49152, 443, b"abcdef");
    let script = write_lua_script(
        "lua-egress-split",
        r#"
function candidate(desync)
    desync.split(2, false)
    return VERDICT_MODIFY
end
"#,
    );
    let yaml = format!(
        r#"
version: 1
strategies:
  - id: lua-egress
    steps:
      - type: lua
        function: candidate
        script_paths:
          - "{}"
"#,
        script.display()
    );
    let mut interceptor =
        TunEgressInterceptor::new_with_base_dir(Some(&yaml), script.dir(), RecordingInjector::default()).unwrap();

    assert!(interceptor.handle_packet(&packet));
    assert_eq!(packet_payload(&interceptor.injector.packets[0]), b"ab");
    assert_eq!(packet_payload(&interceptor.injector.packets[1]), b"cdef");
    assert!(packet_destination(&interceptor.injector.packets[0]).is_some());
    assert!(packet_destination(&interceptor.injector.packets[1]).is_some());
}

#[test]
fn lua_replacement_drop_failure_forwards_original() {
    let packet = ipv4_tcp_packet(49152, 443, b"abcdef");
    let script = write_lua_script(
        "lua-egress-split-failure",
        r#"
function candidate(desync)
    desync.split(2, false)
    return VERDICT_DROP
end
"#,
    );
    let yaml = format!(
        r#"
version: 1
strategies:
  - id: lua-egress
    steps:
      - type: lua
        function: candidate
        script_paths:
          - "{}"
"#,
        script.display()
    );
    let mut interceptor =
        TunEgressInterceptor::new_with_base_dir(Some(&yaml), script.dir(), FailsSecondInjector(0)).unwrap();

    assert!(!interceptor.handle_packet(&packet));
}

#[test]
fn lua_stops_after_failed_injection() {
    let packet = ipv4_tcp_packet(49152, 443, b"abcdef");
    let script = write_lua_script(
        "lua-egress-stop-after-failure",
        r#"
function candidate(desync)
    desync.rawsend("one")
    desync.rawsend("two")
    desync.rawsend("three")
    return VERDICT_MODIFY
end
"#,
    );
    let yaml = format!(
        r#"
version: 1
strategies:
  - id: lua-egress
    steps:
      - type: lua
        function: candidate
        script_paths:
          - "{}"
"#,
        script.display()
    );
    let mut interceptor =
        TunEgressInterceptor::new_with_base_dir(Some(&yaml), script.dir(), FailsSecondInjector(0)).unwrap();

    assert!(!interceptor.handle_packet(&packet));
    assert_eq!(interceptor.injector.0, 2);
}

#[test]
fn socket_lua_owner_keeps_other_tun_rules() {
    let yaml = r#"
version: 1
strategies:
  - id: owner-test
    steps:
      - type: lua
        function: candidate
        script_paths: [missing.lua]
      - type: fake
        ttl: 5
"#;
    let mut interceptor = TunEgressInterceptor::new_with_lua_owner(
        Some(yaml),
        std::path::Path::new("."),
        true,
        RecordingInjector::default(),
    )
    .unwrap();
    let packet = ipv4_tcp_packet(49152, 443, b"abcdef");
    assert!(!interceptor.handle_packet(&packet));
    assert_eq!(interceptor.rules.len(), 1, "only Lua must move to the socket owner");
    assert_eq!(interceptor.injector.packets.len(), 1);
}

struct FailsSecondInjector(usize);

impl TunPacketInjector for FailsSecondInjector {
    fn inject_packet(&mut self, _packet: &[u8]) -> io::Result<()> {
        self.0 += 1;
        if self.0 == 2 { Err(io::Error::other("boom")) } else { Ok(()) }
    }
}

#[derive(Default)]
struct RecordingInjector {
    packets: Vec<Vec<u8>>,
}

impl TunPacketInjector for RecordingInjector {
    fn inject_packet(&mut self, packet: &[u8]) -> io::Result<()> {
        self.packets.push(packet.to_vec());
        Ok(())
    }
}

struct FailingInjector;

impl TunPacketInjector for FailingInjector {
    fn inject_packet(&mut self, _packet: &[u8]) -> io::Result<()> {
        Err(io::Error::other("boom"))
    }
}

/// A Lua script written into a per-test jail directory. The embedded
/// [`Display`] form is the **relative** filename, so YAML `script_paths`
/// stay inside the jail the egress interceptor is built with (see
/// [`TunEgressInterceptor::new_with_base_dir`]). The temp directory is
/// removed on drop.
struct LuaScriptFixture {
    dir: std::path::PathBuf,
    filename: String,
}

impl LuaScriptFixture {
    fn dir(&self) -> &Path {
        &self.dir
    }

    /// The relative `script_paths` entry to embed in YAML — a bare
    /// filename inside [`dir`](Self::dir), kept relative so the jail
    /// resolves it inside the base directory.
    fn display(&self) -> &str {
        &self.filename
    }
}

impl Drop for LuaScriptFixture {
    fn drop(&mut self) {
        let _ = std::fs::remove_dir_all(&self.dir);
    }
}

fn write_lua_script(name: &str, contents: &str) -> LuaScriptFixture {
    let dir = std::env::temp_dir().join(format!("{name}-{}-{:?}", std::process::id(), std::thread::current().id()));
    std::fs::create_dir_all(&dir).expect("create Lua script dir");
    let filename = "candidate.lua".to_owned();
    std::fs::write(dir.join(&filename), contents).expect("write Lua script");
    LuaScriptFixture { dir, filename }
}

fn expected_quic_marker_start(layout: &QuicInitialLayout, crypto_offset: usize) -> usize {
    layout
        .crypto_frames
        .iter()
        .find_map(|frame| {
            let frame_end = frame.crypto_offset + frame.data_len;
            if crypto_offset < frame.crypto_offset || crypto_offset >= frame_end {
                return None;
            }
            Some(layout.ciphertext_payload_offset + frame.data_offset + crypto_offset - frame.crypto_offset)
        })
        .expect("QUIC marker start must map into a CRYPTO frame")
}

fn expected_quic_marker_end(layout: &QuicInitialLayout, crypto_offset: usize) -> usize {
    expected_quic_marker_start(layout, crypto_offset - 1) + 1
}

fn packet_payload(packet: &[u8]) -> &[u8] {
    // Decoys can deliberately change UDP Length without changing the packet bytes.
    match etherparse::LaxSlicedPacket::from_ip(packet).unwrap().transport.unwrap() {
        etherparse::TransportSlice::Tcp(tcp) => tcp.payload(),
        etherparse::TransportSlice::Udp(udp) => udp.payload(),
        _ => panic!("expected transport payload"),
    }
}

fn ipv4_udp_packet(src_port: u16, dst_port: u16, payload: &[u8]) -> Vec<u8> {
    let mut packet = Vec::new();
    etherparse::PacketBuilder::ipv4([10, 0, 0, 2], [93, 184, 216, 34], 64)
        .udp(src_port, dst_port)
        .write(&mut packet, payload)
        .unwrap();
    packet
}

fn ipv4_tcp_packet(src_port: u16, dst_port: u16, payload: &[u8]) -> Vec<u8> {
    let mut packet = Vec::new();
    etherparse::PacketBuilder::ipv4([10, 0, 0, 2], [93, 184, 216, 34], 64)
        .tcp(src_port, dst_port, 0, 65535)
        .psh()
        .ack(0)
        .write(&mut packet, payload)
        .unwrap();
    packet
}

fn ipv6_tcp_packet() -> Vec<u8> {
    let mut packet = Vec::new();
    etherparse::PacketBuilder::ipv6(Ipv6Addr::LOCALHOST.octets(), Ipv6Addr::LOCALHOST.octets(), 64)
        .tcp(49152, 443, 0, 65535)
        .psh()
        .ack(0)
        .write(&mut packet, &[])
        .unwrap();
    packet
}

#[test]
fn upstream_lua_split_matches_complete_option_packets() {
    use super::upstream_vectors::*;
    let script =
        write_lua_script("upstream-vector-split", "function candidate(d) d.split(2,false); return VERDICT_MODIFY end");
    let yaml = format!(
        "version: 1\nstrategies:\n  - id: upstream-split\n    steps:\n      - type: lua\n        function: candidate\n        script_paths: [{}]\n",
        script.display()
    );
    for (original, first, second) in [
        (IPV4_TCP, IPV4_TCP_FIRST, IPV4_TCP_SECOND),
        (IPV6_TCP, IPV6_TCP_FIRST, IPV6_TCP_SECOND),
        (IPV6_HOP_TCP, IPV6_HOP_TCP_FIRST, IPV6_HOP_TCP_SECOND),
    ] {
        let packet = decode(original);
        let mut interceptor =
            TunEgressInterceptor::new_with_base_dir(Some(&yaml), script.dir(), RecordingInjector::default()).unwrap();
        assert!(interceptor.handle_packet(&packet));
        assert_eq!(interceptor.injector.packets, vec![decode(first), decode(second)]);
        assert_eq!(packet, decode(original));
    }
}

#[test]
fn upstream_lua_rewrite_matches_complete_tcp_and_udp_packets() {
    use super::upstream_vectors::*;
    let script = write_lua_script("upstream-vector-modify", r"function candidate(d) return '\0new\255' end");
    let yaml = format!(
        "version: 1\nstrategies:\n  - id: upstream-modify\n    steps:\n      - type: lua\n        function: candidate\n        script_paths: [{}]\n",
        script.display()
    );
    for (original, expected) in [
        (IPV4_TCP, IPV4_TCP_REWRITE),
        (IPV6_TCP, IPV6_TCP_REWRITE),
        (IPV6_HOP_TCP, IPV6_HOP_TCP_REWRITE),
        (IPV4_UDP, IPV4_UDP_REWRITE),
        (IPV6_HOP_UDP, IPV6_HOP_UDP_REWRITE),
    ] {
        let mut interceptor =
            TunEgressInterceptor::new_with_base_dir(Some(&yaml), script.dir(), RecordingInjector::default()).unwrap();
        assert!(interceptor.handle_packet(&decode(original)));
        assert_eq!(interceptor.injector.packets, vec![decode(expected)]);
    }
    let mut interceptor =
        TunEgressInterceptor::new_with_base_dir(Some(&yaml), script.dir(), RecordingInjector::default()).unwrap();
    assert!(!interceptor.handle_packet(&decode(IPV6_AH_UDP)));
    assert!(interceptor.injector.packets.is_empty());
}

#[test]
fn upstream_fake_ttl_matches_complete_packets_and_forwards_original() {
    use super::upstream_vectors::*;
    let yaml = "version: 1\nstrategies:\n  - id: upstream-fake\n    steps:\n      - type: fake\n        ttl: 3\n";
    for (original, expected) in [(IPV4_TCP, IPV4_TCP_LOW_TTL), (IPV6_TCP, IPV6_TCP_LOW_TTL)] {
        let packet = decode(original);
        let mut interceptor = TunEgressInterceptor::new(Some(yaml), RecordingInjector::default()).unwrap();
        assert!(!interceptor.handle_packet(&packet));
        assert_eq!(interceptor.injector.packets, vec![decode(expected)]);
        assert_eq!(packet, decode(original));
    }
}

/// A Lua egress interceptor that runs `body` as the strategy function.
fn lua_interceptor(name: &str, body: &str) -> (LuaScriptFixture, TunEgressInterceptor<RecordingInjector>) {
    let script = write_lua_script(name, &format!("function candidate(desync)\n{body}\nend"));
    let yaml = format!(
        "version: 1\nstrategies:\n  - id: lua-egress\n    steps:\n      - type: lua\n        function: candidate\n        script_paths: [{}]\n",
        script.display()
    );
    let interceptor =
        TunEgressInterceptor::new_with_base_dir(Some(&yaml), script.dir(), RecordingInjector::default()).unwrap();
    (script, interceptor)
}

/// An app payload whose bytes from offset 2 form a complete IPv4/UDP packet to another host.
fn payload_with_embedded_foreign_packet() -> (Vec<u8>, Vec<u8>) {
    let mut foreign = ipv4_udp_packet(5353, 53, b"spoofed");
    foreign[16..20].copy_from_slice(&[8, 8, 8, 8]);
    recompute_ipv4_header_checksum(&mut foreign[..IPV4_MIN_HEADER_LEN]);
    assert!(transport_endpoint(&foreign).is_some(), "fixture must parse as a packet");
    let mut payload = b"xx".to_vec();
    payload.extend_from_slice(&foreign);
    (payload, foreign)
}

#[test]
fn lua_split_never_injects_an_app_payload_slice_as_a_raw_packet() {
    let (payload, foreign) = payload_with_embedded_foreign_packet();
    let packet = ipv4_tcp_packet(49152, 443, &payload);
    let (_script, mut interceptor) =
        lua_interceptor("lua-egress-split-spoof", "desync.split(2, false)\nreturn VERDICT_MODIFY");

    assert!(interceptor.handle_packet(&packet));

    let second = &interceptor.injector.packets[1];
    assert_ne!(second, &foreign, "a payload slice must not be sent as a raw packet");
    assert_eq!(packet_payload(second), foreign.as_slice());
    assert_eq!(packet_destination(second), packet_destination(&packet));
}

#[test]
fn lua_rawsend_wraps_bytes_that_are_not_a_packet_of_the_current_flow() {
    let (payload, foreign) = payload_with_embedded_foreign_packet();
    let packet = ipv4_tcp_packet(49152, 443, &payload);
    let (_script, mut interceptor) =
        lua_interceptor("lua-egress-rawsend-spoof", "desync.rawsend(desync.payload:sub(3))\nreturn VERDICT_MODIFY");

    assert!(interceptor.handle_packet(&packet));

    let injected = &interceptor.injector.packets[0];
    assert_ne!(injected, &foreign, "a foreign packet from Lua output must not be sent verbatim");
    assert_eq!(packet_payload(injected), foreign.as_slice());
    assert_eq!(packet_destination(injected), packet_destination(&packet));
}

#[test]
fn lua_rawsend_injects_a_complete_packet_of_the_current_flow_verbatim() {
    for udp_decoy in [false, true] {
        let own = if udp_decoy {
            let mut decoy = ipv4_udp_packet(49152, 443, b"own-flow");
            // The strategy deliberately makes UDP Length exceed the complete IP payload.
            decoy[24..26].copy_from_slice(&1000u16.to_be_bytes());
            decoy
        } else {
            ipv4_tcp_packet(49152, 443, b"own-flow")
        };
        let mut payload = b"xx".to_vec();
        payload.extend_from_slice(&own);
        let packet =
            if udp_decoy { ipv4_udp_packet(49152, 443, &payload) } else { ipv4_tcp_packet(49152, 443, &payload) };
        let (_script, mut interceptor) =
            lua_interceptor("lua-egress-rawsend-own", "desync.rawsend(desync.payload:sub(3))\nreturn VERDICT_MODIFY");

        assert!(interceptor.handle_packet(&packet));
        assert_eq!(interceptor.injector.packets, vec![own]);
    }
}

#[test]
fn malformed_input_cannot_execute_a_tun_strategy() {
    use super::upstream_vectors::*;
    let yaml = "version: 1\nstrategies:\n  - id: reject-invalid\n    steps:\n      - type: udplen\n        delta: 4\n";
    for input in [IPV4_UDP, IPV6_HOP_UDP] {
        let mut packet = decode(input);
        *packet.last_mut().unwrap() ^= 1;
        let mut interceptor = TunEgressInterceptor::new(Some(yaml), RecordingInjector::default()).unwrap();
        assert!(!interceptor.handle_packet(&packet));
        assert!(interceptor.injector.packets.is_empty());
    }
}

#[test]
fn tun_http_detection_requires_complete_first_data_after_syn() {
    let script = write_lua_script(
        "first-http-head",
        "function candidate(d) if d.detect('http') then return 'changed' end return VERDICT_PASS end",
    );
    let yaml = format!(
        "version: 1\nstrategies:\n  - id: first-http\n    match:\n      proto: [http]\n    steps:\n      - type: lua\n        function: candidate\n        script_paths: [{}]\n",
        script.display()
    );
    let mut interceptor =
        TunEgressInterceptor::new_with_base_dir(Some(&yaml), script.dir(), RecordingInjector::default()).unwrap();
    let http = b"GET / HTTP/1.1\r\nHost: example.com\r\n\r\n";
    let packet = tcp_stream_packet(101, false, http);
    assert!(!interceptor.handle_packet(&packet));
    assert!(interceptor.injector.packets.is_empty());
    assert!(!interceptor.handle_packet(&tcp_stream_packet(100, true, b"")));
    assert!(interceptor.handle_packet(&packet));
    assert_eq!(packet_payload(interceptor.injector.packets.last().unwrap()), b"changed");
    assert!(interceptor.handle_packet(&packet));
    assert_eq!(interceptor.injector.packets.len(), 2);
    let body = tcp_stream_packet(101 + http.len() as u32, false, http);
    assert!(!interceptor.handle_packet(&body));
    assert!(!interceptor.handle_packet(&packet));
    assert_eq!(interceptor.injector.packets.len(), 2);
    let meta = PacketMeta::parse(&packet).unwrap();
    interceptor.close_flow(6, meta.src_addr(), meta.dst_addr());
    assert!(!interceptor.handle_packet(&packet));
    assert_eq!(interceptor.injector.packets.len(), 2);

    assert!(!interceptor.handle_packet(&tcp_stream_packet(100, true, b"")));
    let h2 = b"PRI * HTTP/2.0\r\n\r\nSM\r\n\r\n";
    assert!(!interceptor.handle_packet(&tcp_stream_packet(101, false, h2)));
    assert!(!interceptor.handle_packet(&tcp_stream_packet(101 + h2.len() as u32, false, http)));
    assert_eq!(interceptor.injector.packets.len(), 2);

    assert!(!interceptor.handle_packet(&tcp_stream_packet(100, true, b"")));
    assert!(!interceptor.handle_packet(&tcp_stream_packet(101, false, b"GET / HTTP/1.1\r\nHost: example.com\r\n")));
    assert!(!interceptor.handle_packet(&packet));
    assert_eq!(interceptor.injector.packets.len(), 2);
}

fn tcp_stream_packet(sequence: u32, syn: bool, payload: &[u8]) -> Vec<u8> {
    tcp_stream_packet_to(80, sequence, syn, payload)
}

fn tcp_stream_packet_to(port: u16, sequence: u32, syn: bool, payload: &[u8]) -> Vec<u8> {
    let mut packet = Vec::new();
    let builder =
        etherparse::PacketBuilder::ipv4([10, 0, 0, 2], [93, 184, 216, 34], 64).tcp(49152, port, sequence, 65535);
    if syn {
        builder.syn().write(&mut packet, payload).unwrap();
    } else {
        builder.ack(0).psh().write(&mut packet, payload).unwrap();
    }
    packet
}

#[test]
fn http_authority_metadata_preserves_raw_host_markers() {
    let payload = b"GET http://real.example/path HTTP/1.1\r\nHost: decoy.example\r\n\r\n";
    let packet = tcp_stream_packet(101, false, payload);
    let meta = PacketMeta::parse(&packet).unwrap();
    let dissect = dissect_packet(meta, payload, &classify_tcp(meta, payload, true));
    assert!(
        matches!(dissect.proto, L7Protocol::Http(HttpDissect { host: Some(ref host), .. }) if host == "real.example")
    );
    assert_eq!(packet_host(Transport::Tcp, payload, true, None), Some((ProtocolName::Http, "real.example".into())));
    let start = dissect.markers[&MarkerName::Host];
    let end = dissect.markers[&MarkerName::HostEnd];
    assert_eq!(&payload[start..end], b"decoy.example");
}

#[test]
fn invalid_ipv6_extension_type_does_not_create_a_direct_action() {
    let yaml = "version: 1\nstrategies:\n  - id: ipv6\n    steps:\n      - type: ipv6_ext\n";
    let config = ripdpi_strategy_config::parse_yaml_str(yaml, ".").expect("default config");
    let mut step = config.strategies[0].steps[0].clone();
    step.ext_type = Some("definitely_invalid".to_owned());
    assert!(EgressAction::from_step(&step).is_none());
}

#[test]
fn production_constructor_handles_window_steps_by_edition() {
    for kind in ["wsize", "wssize"] {
        for lua_socket_owned in [false, true] {
            let yaml = format!("version: 1\nstrategies:\n  - id: window\n    steps:\n      - type: {kind}\n");
            let result = TunEgressInterceptor::new_with_lua_owner(
                Some(&yaml),
                Path::new("."),
                lua_socket_owned,
                RecordingInjector::default(),
            );
            if cfg!(feature = "privileged-packets") {
                let Err(error) = result else { panic!("{kind} must fail production admission") };
                assert_eq!(error.kind(), io::ErrorKind::Unsupported);
                assert!(error.to_string().contains(kind));
            } else {
                assert!(result.unwrap().rules.is_empty());
            }
        }
    }
    assert!(
        TunEgressInterceptor::new_with_lua_owner(None, Path::new("."), false, RecordingInjector::default()).is_ok()
    );
}

#[cfg(not(feature = "privileged-packets"))]
#[test]
fn socket_owned_lua_does_not_block_compatible_tun_rules() {
    let yaml = "version: 1\nstrategies:\n  - id: old\n    steps:\n      - type: lua\n        function: rst\n        script_paths: [zapret-lib.lua, zapret-antidpi.lua]\n  - id: old-packet\n    steps:\n      - type: wsize\n      - type: udplen\n  - id: current\n    steps:\n      - type: udplen\n";
    let interceptor =
        TunEgressInterceptor::new_with_lua_owner(Some(yaml), Path::new("."), true, RecordingInjector::default())
            .unwrap();
    assert_eq!(interceptor.rules.len(), 1);
}

#[test]
fn lua_activation_errors_reject_the_entire_configuration() {
    let script = write_lua_script("lua-activation-error", "function candidate(");
    for policy in ["next_strategy", "fallback_plain", "drop"] {
        let yaml = format!(
            "version: 1\nstrategies:\n  - id: lua\n    on_fail: {policy}\n    steps:\n      - type: lua\n        function: candidate\n        script_paths: [{}]\n",
            script.display()
        );
        let result = TunEgressInterceptor::new_with_base_dir(Some(&yaml), script.dir(), RecordingInjector::default());
        assert!(matches!(result, Err(error) if error.kind() == io::ErrorKind::InvalidInput));
    }
    std::fs::write(script.dir().join(script.display()), "function other() end").unwrap();
    for path in [script.display().to_owned(), "missing.lua".into(), "../outside.lua".into()] {
        let yaml = format!(
            "version: 1\nstrategies:\n  - id: lua\n    steps:\n      - type: lua\n        function: candidate\n        script_paths: [{path}]\n"
        );
        assert!(
            TunEgressInterceptor::new_with_base_dir(Some(&yaml), script.dir(), RecordingInjector::default()).is_err()
        );
    }
    assert!(TunEgressInterceptor::new(Some("invalid: ["), RecordingInjector::default()).is_err());
}

#[path = "packet_modify_tests.rs"]
mod packet_modify_tests;

#[test]
fn zero_udplen_never_injects_or_consumes_the_original() {
    let packet = ipv4_udp_packet(31000, 443, b"hello");
    let original = packet.clone();
    let yaml = "version: 1\nstrategies:\n  - id: zero\n    steps:\n      - type: udplen\n        delta: 0\n";
    let mut direct = TunEgressInterceptor::new(Some(yaml), RecordingInjector::default()).unwrap();
    assert!(!direct.handle_packet(&packet));
    assert!(direct.injector.packets.is_empty());
    for body in ["return desync.udplen(0)", "desync.udplen(0)\nreturn VERDICT_MODIFY"] {
        let (_script, mut lua) = lua_interceptor("lua-udplen-zero", body);
        assert!(!lua.handle_packet(&packet));
        assert!(lua.injector.packets.is_empty());
    }
    assert_eq!(packet, original);
}

#[test]
fn udplen_ipv6_options_inject_decoys_and_keep_the_original() {
    use super::upstream_vectors::{IPV6_HOP_UDP, decode};
    let yaml = "version: 1\nstrategies:\n  - id: options\n    steps:\n      - type: udplen\n        delta: 4\n";
    for next in [0, 60] {
        let mut packet = decode(IPV6_HOP_UDP);
        packet[6] = next;
        let original = packet.clone();
        let mut interceptor = TunEgressInterceptor::new(Some(yaml), RecordingInjector::default()).unwrap();
        assert!(!interceptor.handle_packet(&packet));
        assert_eq!(interceptor.injector.packets.len(), 1);
        let decoy = &interceptor.injector.packets[0];
        assert_eq!(&decoy[..52], &packet[..52]);
        assert_eq!(&decoy[52..54], &19u16.to_be_bytes());
        // The pinned upstream packet with four zero payload bytes has this checksum.
        assert_eq!(&decoy[54..56], &0x513du16.to_be_bytes());
        assert_eq!(&decoy[56..], b"abcdefg");
        assert_eq!(packet, original);
    }
}

#[test]
fn zero_udplen_does_not_suppress_later_actions_or_explicit_drop() {
    let packet = ipv4_udp_packet(31000, 443, b"hello");
    let (_script, mut chain) =
        lua_interceptor("lua-udplen-zero-chain", "desync.udplen(0)\ndesync.udplen(4)\nreturn VERDICT_MODIFY");
    assert!(!chain.handle_packet(&packet));
    assert_eq!(chain.injector.packets.len(), 1);
    assert_eq!(&chain.injector.packets[0][24..26], &17u16.to_be_bytes());
    let (_script, mut drop) = lua_interceptor("lua-udplen-zero-drop", "desync.udplen(0)\nreturn VERDICT_DROP");
    assert!(drop.handle_packet(&packet));
    assert!(drop.injector.packets.is_empty());
}
