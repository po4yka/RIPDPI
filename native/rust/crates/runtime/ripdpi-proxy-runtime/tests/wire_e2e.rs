// Wire-level E2E tests that verify DPI-evasion manipulations are visible
// at the packet/datagram level, not just at the socket option level.
//
// Layer 1: Application-level verification (cross-platform, no privileges)
// Layer 2: AF_PACKET raw capture (Linux + CAP_NET_RAW, gated by env var)
#![cfg(not(feature = "loom"))]

mod support;

use local_network_fixture::{FixtureConfig, FixtureStack};
#[cfg(target_os = "linux")]
use ripdpi_packets::IS_TCP;
use ripdpi_packets::{IS_UDP, parse_quic_initial};
#[cfg(target_os = "linux")]
use ripdpi_proxy_runtime_adapter::model::config::{OffsetExpr, TcpChainStep, TcpChainStepKind};
use ripdpi_proxy_runtime_adapter::model::config::{UdpChainStep, UdpChainStepKind};
use ripdpi_proxy_runtime_adapter::model::proxy_config::{
    ProxyUiConfig, ProxyUiUdpChainStep, parse_proxy_config_json, runtime_config_from_payload,
};
use std::sync::{Mutex, MutexGuard, OnceLock, PoisonError};
use std::time::Duration;

use support::proxy::{ephemeral_proxy_config, start_proxy};
use support::socks5::{socks_udp_associate, udp_proxy_client, udp_proxy_roundtrip_with_socket};
use support::wire::RecordingUdpServer;

#[allow(dead_code)]
#[path = "../../../../network/crates/foundation/ripdpi-packets/tests/rust_packet_seeds.rs"]
mod rust_packet_seeds;

static TEST_LOCK: OnceLock<Mutex<()>> = OnceLock::new();

const WIRE_TCP_ECHO_PORT: u16 = 47401;
const WIRE_UDP_ECHO_PORT: u16 = 47402;
const WIRE_TLS_ECHO_PORT: u16 = 47403;
const WIRE_DNS_UDP_PORT: u16 = 47453;
const WIRE_DNS_HTTP_PORT: u16 = 47454;
const WIRE_SOCKS5_PORT: u16 = 47480;
const WIRE_CONTROL_PORT: u16 = 47490;

fn test_guard() -> MutexGuard<'static, ()> {
    TEST_LOCK.get_or_init(|| Mutex::new(())).lock().unwrap_or_else(PoisonError::into_inner)
}

fn wire_e2e_enabled() -> bool {
    matches!(std::env::var("RIPDPI_RUN_WIRE_E2E").as_deref(), Ok("1"))
}

#[cfg(target_os = "linux")]
fn packet_capture_e2e_enabled() -> bool {
    wire_e2e_enabled() && matches!(std::env::var("RIPDPI_RUN_PACKET_CAPTURE_E2E").as_deref(), Ok("1"))
}

fn wire_fixture_config() -> FixtureConfig {
    FixtureConfig {
        tcp_echo_port: WIRE_TCP_ECHO_PORT,
        udp_echo_port: WIRE_UDP_ECHO_PORT,
        tls_echo_port: WIRE_TLS_ECHO_PORT,
        dns_udp_port: WIRE_DNS_UDP_PORT,
        dns_http_port: WIRE_DNS_HTTP_PORT,
        socks5_port: WIRE_SOCKS5_PORT,
        control_port: WIRE_CONTROL_PORT,
        ..FixtureConfig::default()
    }
}

fn udp_fake_burst_config() -> ripdpi_proxy_runtime_adapter::model::config::RuntimeConfig {
    let mut config =
        ephemeral_proxy_config(&["--ip", "127.0.0.1", "--udp-fake", "3", "--fake-quic-profile", "realistic_initial"]);
    config.groups[0].matches.proto = IS_UDP;
    config.groups[0].actions.ttl = Some(8);
    config
}

fn udp_quic_chain_config() -> ripdpi_proxy_runtime_adapter::model::config::RuntimeConfig {
    let mut config = ephemeral_proxy_config(&["--ip", "127.0.0.1"]);
    config.groups[0].matches.proto = IS_UDP;
    config.groups[0].actions.ttl = Some(8);
    config.groups[0].actions.quic_fake_version = 0x1a2b_3c4d;
    config.groups[0].actions.udp_chain = vec![
        UdpChainStep {
            kind: UdpChainStepKind::DummyPrepend,
            count: 1,
            split_bytes: 0,
            activation_filter: None,
            ip_frag_disorder: false,
            ipv6_hop_by_hop: false,
            ipv6_dest_opt: false,
            ipv6_dest_opt2: false,
            ipv6_frag_next_override: None,
        },
        UdpChainStep {
            kind: UdpChainStepKind::QuicSniSplit,
            count: 1,
            split_bytes: 0,
            activation_filter: None,
            ip_frag_disorder: false,
            ipv6_hop_by_hop: false,
            ipv6_dest_opt: false,
            ipv6_dest_opt2: false,
            ipv6_frag_next_override: None,
        },
        UdpChainStep {
            kind: UdpChainStepKind::QuicFakeVersion,
            count: 1,
            split_bytes: 0,
            activation_filter: None,
            ip_frag_disorder: false,
            ipv6_hop_by_hop: false,
            ipv6_dest_opt: false,
            ipv6_dest_opt2: false,
            ipv6_frag_next_override: None,
        },
    ];
    config
}

#[cfg(target_os = "linux")]
fn tcp_multidisorder_config(
    first_offset: i64,
    second_offset: i64,
) -> ripdpi_proxy_runtime_adapter::model::config::RuntimeConfig {
    let mut config = ephemeral_proxy_config(&["--ip", "127.0.0.1"]);
    config.groups[0].matches.proto = IS_TCP;
    config.groups[0].actions.tcp_chain = vec![
        TcpChainStep::new(TcpChainStepKind::MultiDisorder, OffsetExpr::absolute(first_offset)),
        TcpChainStep::new(TcpChainStepKind::MultiDisorder, OffsetExpr::absolute(second_offset)),
    ];
    config.network.delay_conn = true;
    config
}

// ── Layer 1: Application-level verification ──

#[test]
fn udp_fake_burst_delivers_expected_datagram_count() {
    if !wire_e2e_enabled() {
        eprintln!("skipping: RIPDPI_RUN_WIRE_E2E!=1");
        return;
    }
    let _guard = test_guard();
    let fixture = FixtureStack::start(wire_fixture_config()).expect("start fixture");

    let config = udp_fake_burst_config();
    let proxy = start_proxy(config, None);
    let (_control, relay) = socks_udp_associate(proxy.port);
    let udp = udp_proxy_client();

    let quic_payload = rust_packet_seeds::quic_initial_with_host(0x0000_0001, "wire.example.test");
    let echoed = udp_proxy_roundtrip_with_socket(&udp, relay, fixture.manifest().udp_echo_port, &quic_payload);
    assert_eq!(echoed, quic_payload, "real payload should echo back intact");

    // Allow time for all echo events to be recorded
    std::thread::sleep(Duration::from_millis(200));
    drop(proxy);

    let events = fixture.events().snapshot();
    let udp_echo_events: Vec<_> =
        events.iter().filter(|e| e.service == "udp_echo" && e.protocol == "udp" && e.detail == "echo").collect();

    // 3 fake datagrams + 1 real = at least 4 echo events
    assert!(
        udp_echo_events.len() >= 4,
        "expected >= 4 UDP echo events (3 fake + 1 real), got {}",
        udp_echo_events.len()
    );
}

#[test]
fn udp_fake_burst_packets_have_quic_long_header() {
    if !wire_e2e_enabled() {
        eprintln!("skipping: RIPDPI_RUN_WIRE_E2E!=1");
        return;
    }
    let _guard = test_guard();
    let recording = RecordingUdpServer::start(WIRE_UDP_ECHO_PORT).expect("start recording server");

    let config = udp_fake_burst_config();
    let proxy = start_proxy(config, None);
    let (_control, relay) = socks_udp_associate(proxy.port);
    let udp = udp_proxy_client();

    let real_payload = rust_packet_seeds::quic_initial_with_host(0x0000_0001, "wire.example.test");
    let echoed = udp_proxy_roundtrip_with_socket(&udp, relay, recording.port(), &real_payload);
    assert_eq!(echoed, real_payload, "real payload should echo back");

    std::thread::sleep(Duration::from_millis(200));
    drop(proxy);

    let packets = recording.snapshot();
    assert!(packets.len() >= 4, "expected >= 4 packets (3 fake + 1 real), got {}", packets.len());

    // With realistic_initial profile, fake packets should have the QUIC long-header bit
    let fakes = &packets[..packets.len() - 1];
    for (i, pkt) in fakes.iter().enumerate() {
        assert!(
            pkt.len() >= 5 && (pkt[0] & 0x80) != 0,
            "fake packet {i}: expected QUIC long header bit, first byte: 0x{:02x}, len: {}",
            pkt.first().copied().unwrap_or(0),
            pkt.len()
        );
    }

    // The last packet should be the real QUIC Initial (proxy sends fakes first)
    assert_eq!(packets.last().unwrap(), &real_payload, "last packet should be the real QUIC Initial");
}

#[test]
fn udp_quic_chain_steps_emit_dummy_split_and_fake_version_packets() {
    if !wire_e2e_enabled() {
        eprintln!("skipping: RIPDPI_RUN_WIRE_E2E!=1");
        return;
    }
    let _guard = test_guard();
    for version in [0x0000_0001, 0x6b33_43cf] {
        let recording = RecordingUdpServer::start(0).expect("start recording server");

        let config = udp_quic_chain_config();
        let proxy = start_proxy(config, None);
        let (_control, relay) = socks_udp_associate(proxy.port);
        let udp = udp_proxy_client();

        let real_payload = rust_packet_seeds::quic_initial_with_host(version, "wire.example.test");
        let echoed = udp_proxy_roundtrip_with_socket(&udp, relay, recording.port(), &real_payload);
        assert_eq!(echoed, real_payload, "real payload should echo back");

        std::thread::sleep(Duration::from_millis(200));
        drop(proxy);

        let packets = recording.snapshot();
        assert_eq!(packets.len(), 4, "expected three prelude packets and the original");

        assert_ne!(packets[0][0] & 0x80, 0, "dummy prepend must carry a QUIC long header");
        let dummy = parse_quic_initial(&packets[0]).expect("parse dummy QUIC Initial");
        assert_eq!(dummy.version, version);
        assert_eq!(dummy.host(), b"www.wikipedia.org");
        assert_ne!(packets[0], real_payload);

        let split = parse_quic_initial(&packets[1]).expect("parse split SNI prelude");
        assert_eq!(split.host(), b"wire.example.test");

        assert_eq!(&packets[2][1..5], &0x1a2b_3c4du32.to_be_bytes());
        assert_eq!(packets.last().unwrap(), &real_payload, "last packet should be the real QUIC Initial");
    }
}

#[test]
fn ui_quic_fake_version_preserves_custom_and_default_versions_on_wire() {
    if !wire_e2e_enabled() {
        eprintln!("skipping: RIPDPI_RUN_WIRE_E2E!=1");
        return;
    }
    let _guard = test_guard();
    for version in [0x0000_0001, 0x6b33_43cf] {
        for (fake_version, expected) in [(None, 0x1a2a_3a4au32), (Some(0xdead_beef), 0xdead_beef)] {
            let recording = RecordingUdpServer::start(0).expect("start recording server");
            let mut ui = ProxyUiConfig::default();
            ui.protocols.desync_udp = true;
            ui.fake_packets.quic_fake_version = fake_version;
            ui.chains.udp_steps = vec![ProxyUiUdpChainStep {
                kind: "quic_fake_version".to_string(),
                count: 2,
                split_bytes: 0,
                activation_filter: None,
                ipv6_extension_profile: "none".to_string(),
            }];
            let mut json = serde_json::to_value(ui).expect("serialize UI config");
            json["kind"] = "ui".into();
            json["schemaVersion"] = 2.into();
            let payload = parse_proxy_config_json(&json.to_string()).expect("parse native config JSON");
            let mut config = runtime_config_from_payload(payload).expect("convert native config");
            config.network.listen.listen_port = 0;
            let proxy = start_proxy(config, None);
            let (_control, relay) = socks_udp_associate(proxy.port);
            let udp = udp_proxy_client();
            let real_payload = rust_packet_seeds::quic_initial_with_host(version, "wire.example.test");

            let echoed = udp_proxy_roundtrip_with_socket(&udp, relay, recording.port(), &real_payload);
            assert_eq!(echoed, real_payload, "real payload must echo intact");
            std::thread::sleep(Duration::from_millis(200));
            drop(proxy);

            let packets = recording.snapshot();
            assert_eq!(packets.len(), 3, "two decoys and one real datagram");
            assert_eq!(packets[0], packets[1], "repeated decoys must preserve their bytes");
            assert!(packets[0].len() >= 1200, "version decoy must preserve the Initial minimum size");
            assert_eq!(&packets[0][1..5], &expected.to_be_bytes(), "input {version:08x}, override {fake_version:?}");
            assert_eq!(packets[2], real_payload, "last datagram must be the unchanged original");
        }
    }
}

// ── Layer 2: AF_PACKET capture (Linux + CAP_NET_RAW) ──

#[cfg(target_os = "linux")]
mod af_packet_tests {
    use super::*;
    use support::socks5::socks_connect_ip_round_trip_with_retry;
    use support::wire::capture::LoopbackCapture;
    use support::wire::{
        effective_windows_respect_clamp, tcp_options_contain_kind, tcp_receive_windows_after_initial_edge,
    };

    #[test]
    fn af_packet_tcp_window_clamp_produces_small_window() {
        if !packet_capture_e2e_enabled() {
            eprintln!("skipping: RIPDPI_RUN_PACKET_CAPTURE_E2E!=1");
            return;
        }
        let _guard = test_guard();
        let fixture = FixtureStack::start(wire_fixture_config()).expect("start fixture");

        let observe = |clamp| {
            use std::io::{Read, Write};

            let capture = LoopbackCapture::start(fixture.manifest().tcp_echo_port).expect("start loopback capture");
            let args: &[&str] =
                if clamp { &["--ip", "127.0.0.1", "--window-clamp", "8192"] } else { &["--ip", "127.0.0.1"] };
            let proxy = start_proxy(ephemeral_proxy_config(args), None);
            let mut stream = support::socks5::socks_connect(proxy.port, fixture.manifest().tcp_echo_port);
            let payload: Vec<u8> = (0..4096).map(|index| (index % 251) as u8).collect();
            let mut body = vec![0; payload.len()];
            // Drain each echo to bound both directions, and exceed the largest unscaled SYN window.
            for _ in 0..32 {
                stream.write_all(&payload).expect("write window probe chunk");
                stream.read_exact(&mut body).expect("read window probe chunk");
                assert_eq!(body, payload, "window request must preserve the echoed bytes");
            }
            std::thread::sleep(Duration::from_millis(100));
            let packets = capture.snapshot();
            let observation = tcp_receive_windows_after_initial_edge(&packets, fixture.manifest().tcp_echo_port)
                .expect("capture must contain this upstream TCP handshake and window fields");
            assert!(!observation.1.is_empty(), "missing positive established windows after the initial edge");
            drop(stream);
            drop(proxy);
            observation
        };
        let (_, control_windows) = observe(false);
        let (scale, clamped_windows) = observe(true);
        assert!(
            effective_windows_respect_clamp(&control_windows, &clamped_windows, 8192, scale),
            "expected all positive effective windows near clamp 8192 below control {control_windows:?}; scale={scale}, windows={clamped_windows:?}"
        );
    }

    #[test]
    fn af_packet_tcp_strip_timestamps_preserves_outbound_options() {
        if !packet_capture_e2e_enabled() {
            eprintln!("skipping: RIPDPI_RUN_PACKET_CAPTURE_E2E!=1");
            return;
        }
        let _guard = test_guard();
        let fixture = FixtureStack::start(wire_fixture_config()).expect("start fixture");
        let outbound_timestamps = |args: &[&str]| {
            let capture = LoopbackCapture::start(fixture.manifest().tcp_echo_port).expect("start loopback capture");
            let proxy = start_proxy(ephemeral_proxy_config(args), None);
            let body =
                socks_connect_ip_round_trip_with_retry(proxy.port, fixture.manifest().tcp_echo_port, b"ts wire test");
            assert_eq!(body, b"ts wire test");
            std::thread::sleep(Duration::from_millis(100));
            drop(proxy);

            let packets = capture.packets_to_port(fixture.manifest().tcp_echo_port);
            assert!(!packets.is_empty(), "should have captured TCP packets");
            packets
                .iter()
                .any(|packet| packet.tcp_options.as_ref().is_some_and(|opts| tcp_options_contain_kind(opts, 8)))
        };
        let baseline = outbound_timestamps(&["--ip", "127.0.0.1"]);
        let filtered = outbound_timestamps(&["--ip", "127.0.0.1", "--strip-timestamps"]);
        assert_eq!(filtered, baseline, "a receive filter must preserve outgoing Timestamp negotiation");
    }

    #[test]
    fn af_packet_tcp_multidisorder_sends_payload_segments_in_reverse_sequence_order() {
        if !packet_capture_e2e_enabled() {
            eprintln!("skipping: RIPDPI_RUN_PACKET_CAPTURE_E2E!=1");
            return;
        }
        let _guard = test_guard();
        let fixture = FixtureStack::start(wire_fixture_config()).expect("start fixture");
        let capture = LoopbackCapture::start(fixture.manifest().tcp_echo_port).expect("start loopback capture");
        let payload = b"multidisorder wire payload";

        let proxy = start_proxy(tcp_multidisorder_config(5, 14), None);
        let body = socks_connect_ip_round_trip_with_retry(proxy.port, fixture.manifest().tcp_echo_port, payload);
        assert_eq!(body, payload);

        std::thread::sleep(Duration::from_millis(200));
        drop(proxy);

        let tcp_packets = capture.packets_to_port(fixture.manifest().tcp_echo_port);
        let data_segments: Vec<_> = tcp_packets.iter().filter(|packet| !packet.payload.is_empty()).collect();
        assert!(data_segments.len() >= 3, "expected at least 3 outbound payload segments, got {}", data_segments.len());

        let first_three = &data_segments[..3];
        assert_eq!(
            first_three.iter().map(|packet| packet.payload.as_slice()).collect::<Vec<_>>(),
            vec![&payload[14..], &payload[5..14], &payload[..5]]
        );

        let sequence_numbers = first_three
            .iter()
            .map(|packet| packet.tcp_sequence_number.expect("tcp sequence number"))
            .collect::<Vec<_>>();
        assert!(
            sequence_numbers[0] > sequence_numbers[1] && sequence_numbers[1] > sequence_numbers[2],
            "expected descending TCP sequence numbers for reverse send order, got {sequence_numbers:?}"
        );

        let reassembled =
            first_three.iter().rev().flat_map(|packet| packet.payload.iter().copied()).collect::<Vec<_>>();
        assert_eq!(reassembled, payload);
    }

    #[test]
    fn af_packet_udp_fake_burst_ttl_differs_from_real() {
        if !packet_capture_e2e_enabled() {
            eprintln!("skipping: RIPDPI_RUN_PACKET_CAPTURE_E2E!=1");
            return;
        }
        let _guard = test_guard();
        let fixture = FixtureStack::start(wire_fixture_config()).expect("start fixture");

        let capture = LoopbackCapture::start(fixture.manifest().udp_echo_port).expect("start loopback capture");

        let config = udp_fake_burst_config();
        let proxy = start_proxy(config, None);
        let (_control, relay) = socks_udp_associate(proxy.port);
        let udp = udp_proxy_client();

        let quic_payload = rust_packet_seeds::quic_initial_with_host(0x0000_0001, "ttl.example.test");
        let echoed = udp_proxy_roundtrip_with_socket(&udp, relay, fixture.manifest().udp_echo_port, &quic_payload);
        assert_eq!(echoed, quic_payload);

        std::thread::sleep(Duration::from_millis(200));
        drop(proxy);

        let udp_packets = capture.packets_to_port(fixture.manifest().udp_echo_port);
        assert!(udp_packets.len() >= 4, "expected >= 4 UDP packets (3 fake + 1 real), got {}", udp_packets.len());

        // Fakes are sent first with TTL=8, real packet follows with default TTL
        for (i, pkt) in udp_packets.iter().take(3).enumerate() {
            assert_eq!(pkt.ttl, 8, "fake packet {i} should have TTL=8, got {}", pkt.ttl);
        }

        let real_pkt = udp_packets.last().unwrap();
        assert!(real_pkt.ttl > 8, "real packet should have default TTL > 8, got {}", real_pkt.ttl);
    }
}
