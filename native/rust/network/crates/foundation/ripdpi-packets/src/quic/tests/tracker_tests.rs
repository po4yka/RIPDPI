use std::time::{Duration, Instant};

use super::super::build::build_quic_initial_raw;
use super::*;

const HELLO: &[u8] = include_bytes!("../../../tests/fixtures/quic-initial/rfc-client-hello.bin");
const V1: &[u8] = include_bytes!("../../../tests/fixtures/quic-initial/coalesced-v1.bin");
const V2: &[u8] = include_bytes!("../../../tests/fixtures/quic-initial/coalesced-v2.bin");

fn part(offset: usize, bytes: &[u8], number: u32) -> Vec<u8> {
    build_quic_initial_raw(QUIC_V1_VERSION, b"dcid", b"scid", b"", make_crypto_frame(offset as u64, bytes), 128, number)
        .unwrap()
}

#[test]
fn observation_recognizes_no_sni_and_reordered_short_tails() {
    let mut tracker = QuicClientHelloTracker::default();
    let now = Instant::now();
    let no_sni = include_bytes!("../../../tests/fixtures/quic/compatible/v1-v2-no-sni-client.bin");
    assert!(tracker.observe(1, no_sni, now).unwrap().host().is_empty());

    for packet in [
        include_bytes!("../../../tests/fixtures/quic-initial/short-tail-v1.bin").as_slice(),
        include_bytes!("../../../tests/fixtures/quic-initial/short-tail-v2.bin").as_slice(),
    ] {
        let (head, tail) = packet.split_at(1105);
        assert!(tracker.observe(1, tail, now).is_none());
        assert!(tracker.observe(1, tail, now).is_none());
        assert_eq!(tracker.observe(1, head, now).unwrap().host(), b"example.com");
        assert_eq!(tracker.observe(1, packet, now).unwrap().host(), b"example.com");
    }
}

#[test]
fn flow_version_cids_and_token_separate_attempts() {
    let now = Instant::now();
    let mut tracker = QuicClientHelloTracker::default();
    assert!(tracker.observe(0, &V1[..600], now).is_none());
    assert!(tracker.observe(1, &V1[600..], now).is_none());
    assert!(tracker.observe(0, &V2[600..], now).is_none());
    assert_eq!(tracker.observe(0, &V1[600..], now).unwrap().version, QUIC_V1_VERSION);
    assert_eq!(tracker.observe(0, &V2[..600], now).unwrap().version, QUIC_V2_VERSION);

    let prefix = part(0, &HELLO[..80], 0);
    assert!(tracker.observe(3, &prefix, now).is_none());
    for (dcid, scid, token) in
        [(b"dcid", b"scid", b"retry".as_slice()), (b"dcid", b"diff", b""), (b"diff", b"scid", b"")]
    {
        let tail =
            build_quic_initial_raw(QUIC_V1_VERSION, dcid, scid, token, make_crypto_frame(80, &HELLO[80..]), 128, 1)
                .unwrap();
        assert!(tracker.observe(3, &tail, now).is_none());
    }
    assert_eq!(tracker.observe(3, &part(80, &HELLO[80..], 1), now).unwrap().host(), b"example.com");
}

#[test]
fn missing_byte_conflict_and_authentication_are_checked_before_recognition() {
    let mut tracker = QuicClientHelloTracker::default();
    let now = Instant::now();
    let prefix = part(0, &HELLO[..100], 0);
    let tail = part(101, &HELLO[101..], 1);
    assert!(tracker.observe(0, &prefix, now).is_none());
    assert!(tracker.observe(0, &tail, now).is_none());
    let fill = part(95, &HELLO[95..105], 2);
    let mut bad_tag = fill.clone();
    *bad_tag.last_mut().unwrap() ^= 1;
    assert!(tracker.observe(0, &bad_tag, now).is_none());
    assert_eq!(tracker.observe(0, &fill, now).unwrap().host(), b"example.com");

    assert!(tracker.observe(1, &prefix, now).is_none());
    let conflict = part(99, &[HELLO[99] ^ 1, HELLO[100]], 1);
    assert!(tracker.observe(1, &conflict, now).is_none());
    assert!(tracker.observe(1, &part(100, &HELLO[100..], 2), now).is_none());
    let malformed_coalesced = [&V1[..600], &bad_tag].concat();
    assert!(tracker.observe(2, &malformed_coalesced, now).is_none());
    assert!(tracker.observe(2, &V1[600..], now).is_none());
}

#[test]
fn oversized_flights_stale_attempts_and_closed_flows_do_not_complete() {
    let now = Instant::now();
    let mut tracker = QuicClientHelloTracker::default();
    let bad_length = part(0, &[0x01, 1, 0, 0], 0);
    assert!(tracker.observe(0, &bad_length, now).is_none());
    assert!(tracker.observe(0, &part(65536, &[1], 0), now).is_none());

    assert!(tracker.observe(1, &V1[..600], now).is_none());
    assert!(tracker.observe(1, &V1[..600], now + Duration::from_secs(4)).is_none());
    assert!(tracker.observe(1, &V1[600..], now + Duration::from_secs(5)).is_none());

    let later = now + Duration::from_secs(10);
    for flow in 0..33 {
        assert!(tracker.observe(flow, &V1[..600], later).is_none());
    }
    tracker.retain_flows(|key| *key != 2);
    assert!(tracker.observe(0, &V1[600..], later).is_none());
    assert!(tracker.observe(2, &V1[600..], later).is_none());
    assert_eq!(tracker.observe(32, &V1[600..], later).unwrap().host(), b"example.com");
}

#[test]
fn one_byte_packet_number_rollover_is_authenticated() {
    let now = Instant::now();
    let mut tracker = QuicClientHelloTracker::default();
    let prefix = part(0, &HELLO[..240], 255);
    let pn256 = [
        0xc0, 0, 0, 0, 1, 4, 0x64, 0x63, 0x69, 0x64, 4, 0x73, 0x63, 0x69, 0x64, 0, 0x16, 0x4d, 0x21, 0xf6, 0xc8, 0x36,
        0xc7, 0x34, 0xec, 0x7b, 0xf9, 0xc0, 0xeb, 0x61, 0x9f, 0x38, 0x2d, 0xa3, 0xfb, 0xcf, 0x6b, 0x27, 0x0e,
    ];
    assert!(tracker.observe(0, &prefix, now).is_none());
    assert_eq!(tracker.observe(0, &pn256, now).unwrap().host(), b"example.com");
}

#[test]
fn complete_hello_rejects_invalid_tls_vectors_and_duplicate_hostnames() {
    let now = Instant::now();
    let mut tracker = QuicClientHelloTracker::default();
    for suites in [vec![], vec![0x13, 0, 0x13]] {
        let mut hello = HELLO.to_vec();
        hello[39..41].copy_from_slice(&(suites.len() as u16).to_be_bytes());
        hello.splice(41..45, suites);
        hello[3] = (hello.len() - 4) as u8;
        assert!(tracker.observe(0, &part(0, &hello, 0), now).is_none());
    }
    for offset in [4, 46] {
        let mut hello = HELLO.to_vec();
        hello[offset] ^= 1;
        assert!(tracker.observe(0, &part(0, &hello, 0), now).is_none());
    }
    let mut hello = HELLO.to_vec();
    hello[38] = 33;
    hello.splice(39..39, [0; 33]);
    hello[1..4].copy_from_slice(&[0, 1, 14]);
    assert!(tracker.observe(0, &part(0, &hello, 0), now).is_none());

    let mut hello = HELLO.to_vec();
    hello.splice(69..69, [0, 0, 1, b'x']);
    for offset in [3, 48, 52, 54] {
        hello[offset] += 4;
    }
    assert!(tracker.observe(0, &part(0, &hello, 0), now).is_none());
}

#[test]
fn large_client_hello_needs_three_full_udp_datagrams() {
    let mut hello = HELLO.to_vec();
    let extensions_len = u16::from_be_bytes([hello[47], hello[48]]);
    hello.extend_from_slice(&[0, 21, 0x0b, 0xb8]);
    hello.resize(hello.len() + 3000, 0);
    hello[47..49].copy_from_slice(&(extensions_len + 3004).to_be_bytes());
    let length = (hello.len() - 4) as u32;
    hello[1..4].copy_from_slice(&length.to_be_bytes()[1..]);
    let now = Instant::now();
    for version in [QUIC_V1_VERSION, QUIC_V2_VERSION] {
        let mut tracker = QuicClientHelloTracker::default();
        for (i, chunk) in hello.chunks(1100).enumerate() {
            let payload = make_crypto_frame((i * 1100) as u64, chunk);
            let packet = build_quic_initial_raw(version, b"dcid", b"scid", b"", payload, 1200, i as u32).unwrap();
            assert_eq!(packet.len(), 1200);
            assert!(parse_quic_initial(&packet).is_none());
            let result = tracker.observe(0, &packet, now);
            if i == 2 {
                assert_eq!(result.unwrap().host(), b"example.com");
            } else {
                assert!(result.is_none());
            }
        }
    }
}

#[test]
fn client_keeps_original_initial_keys_after_adopting_the_server_cid() {
    let changed = [
        0xce, 0, 0, 0, 1, 4, 0x65, 0x64, 0x67, 0x65, 4, 0x73, 0x63, 0x69, 0x64, 0, 0x16, 0x35, 0x70, 0x29, 3, 0x2f,
        0x25, 0x13, 0xcd, 0x8b, 0x57, 0x23, 0x8d, 0x2c, 0x71, 0xd4, 0xd8, 0xa4, 0x4a, 0x11, 0xfa, 0xfa, 0x61,
    ];
    let no_cid = [
        0xc8, 0, 0, 0, 1, 0, 4, 0x73, 0x63, 0x69, 0x64, 0, 0x16, 2, 0x70, 0x29, 3, 0x2f, 0x25, 0xa6, 0xe4, 0x52, 0x73,
        0x88, 0xd5, 8, 0x54, 0xa3, 0x3d, 0x39, 0xb9, 0x34, 0x93, 0xe6, 0x31,
    ];
    let prefix = part(0, &HELLO[..240], 0);
    let different_keys =
        build_quic_initial_raw(QUIC_V1_VERSION, b"edge", b"scid", b"", make_crypto_frame(240, &HELLO[240..]), 128, 1)
            .unwrap();
    let now = Instant::now();
    for tail in [changed.as_slice(), &no_cid] {
        let mut tracker = QuicClientHelloTracker::default();
        assert!(tracker.observe(0, &prefix, now).is_none());
        assert!(tracker.observe(0, &different_keys, now).is_none());
        assert_eq!(tracker.observe(0, tail, now).unwrap().host(), b"example.com");
    }
}

#[test]
fn coalesced_opaque_prefix_does_not_hide_a_later_initial() {
    for (packet, opaque_type) in [(V1, 0xd0), (V1, 0xe0), (V2, 0xf0), (V2, 0xe0)] {
        let now = Instant::now();
        let mut tracker = QuicClientHelloTracker::default();
        let mut opaque = vec![opaque_type];
        opaque.extend_from_slice(&packet[1..19]);
        opaque.push(20);
        opaque.extend_from_slice(&[0; 20]);
        let data = [opaque.as_slice(), &packet[..600]].concat();
        assert!(tracker.observe(0, &data, now).is_none());
        assert_eq!(tracker.observe(0, &packet[600..], now).unwrap().host(), b"example.com");
    }
}
