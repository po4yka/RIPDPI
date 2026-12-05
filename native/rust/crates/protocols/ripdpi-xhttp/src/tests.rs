use crate::config::XhttpProtocolMode;
use crate::relay::{
    HEADER_PADDING_MAX, HEADER_PADDING_MIN, random_padding_value, referer_padding, stream_one_path, stream_up_path,
};
use crate::{XhttpTlsConfig, XmuxConfig};

const BORING_ECH_CONFIG_LIST: &[u8] = &[
    0x00, 0x3e, 0xfe, 0x0d, 0x00, 0x3a, 0x00, 0x00, 0x20, 0x00, 0x20, 0xbb, 0x2f, 0x29, 0xe3, 0xe3, 0x05, 0x7e, 0x04,
    0x19, 0xd5, 0x2f, 0xc5, 0xf4, 0x41, 0x18, 0x77, 0x6f, 0x8d, 0xb6, 0x1c, 0xea, 0x4f, 0xdf, 0x76, 0x07, 0x9b, 0x93,
    0x60, 0x6c, 0x5a, 0x62, 0x48, 0x00, 0x08, 0x00, 0x01, 0x00, 0x01, 0x00, 0x01, 0x00, 0x03, 0x00, 0x07, 0x65, 0x63,
    0x68, 0x2e, 0x63, 0x6f, 0x6d, 0x00, 0x00,
];

#[test]
fn tls_config_normalizes_path_host_and_xmux_defaults() {
    let config = XhttpTlsConfig::from_strings(
        "edge.example",
        443,
        "edge.example",
        "550e8400-e29b-41d4-a716-446655440000",
        "api/v1/stream/",
        "origin.example",
        "chrome_stable",
    )
    .expect("config");

    assert_eq!("/api/v1/stream/", config.path);
    assert_eq!(Some("origin.example".to_owned()), config.host);
    assert_eq!(XmuxConfig::default(), config.xmux);
}

#[test]
fn stream_up_path_appends_session_id() {
    assert_eq!("/api/v1/stream/session123", stream_up_path("/api/v1/stream", "session123"));
    assert_eq!("/session123", stream_up_path("/", "session123"));
}

#[test]
fn referer_padding_uses_expected_range() {
    let referer = referer_padding("cdn.example", "/api/v1/stream");
    let (_, padding) = referer.split_once("x_padding=").expect("padding");
    assert!((HEADER_PADDING_MIN..=HEADER_PADDING_MAX).contains(&padding.len()));
    assert!(
        padding.chars().all(|character| character.is_ascii_hexdigit() && !character.is_ascii_lowercase()),
        "padding must be uppercase hex (random anti-fingerprint): {padding}"
    );
}

#[test]
fn random_padding_value_uses_expected_range() {
    let value = random_padding_value();
    assert!((HEADER_PADDING_MIN..=HEADER_PADDING_MAX).contains(&value.len()));
    assert!(
        value.chars().all(|character| character.is_ascii_hexdigit() && !character.is_ascii_lowercase()),
        "padding must be uppercase hex (random anti-fingerprint): {value}"
    );
}

/// Two successive paddings must not be identical: literal `"X".repeat(n)` was
/// the old behaviour and is exactly what DPI heuristics flag.
#[test]
fn random_padding_value_varies_between_calls() {
    let a = random_padding_value();
    let b = random_padding_value();
    // Same length is allowed (both are in [100, 1000]); same content is not.
    assert_ne!(a, b, "two random paddings must not be byte-identical: a={a} b={b}");
}

/// Stream-one mode does not embed a session id in the URL — xray-core's
/// `dialer.go` stream-one branch sets `sessionId = ""` and writes the request
/// to `GetNormalizedPath()`, which ends in `/` with the default path
/// placement. The server's hub only serves paths with that `/`-terminated
/// prefix, so `/api/v1/stream` would get a 404.
#[test]
fn stream_one_path_returns_base_path_without_session_segment() {
    assert_eq!("/api/v1/stream/", stream_one_path("/api/v1/stream"));
    assert_eq!("/", stream_one_path("/"));
    assert_eq!("/leading/", stream_one_path("leading/"));
}

#[test]
fn stream_one_and_stream_up_paths_differ_only_by_session_segment() {
    let session = "deadbeef";
    let one = stream_one_path("/api/v1/stream");
    let up = stream_up_path("/api/v1/stream", session);
    assert_eq!(up, format!("{one}{session}"));
}

/// xray-core keeps a configured `?query` out of the path, so its hub's
/// `/xh/` prefix check still matches.
#[test]
fn configured_path_query_follows_the_session_segment() {
    assert_eq!("/xh/sid?ed=2048", stream_up_path("/xh?ed=2048", "sid"));
    assert_eq!("/xh/sid?ed=2048", stream_up_path("/xh/?ed=2048", "sid"));
    assert_eq!("/sid?ed=2048", stream_up_path("?ed=2048", "sid"));
    assert_eq!("/xh/?ed=2048", stream_one_path("/xh?ed=2048"));
    assert_eq!("/xh/", stream_one_path("/xh?"));
    let referer = referer_padding("cdn.example", "/xh/sid?ed=2048");
    assert!(referer.starts_with("https://cdn.example/xh/sid?x_padding="), "{referer}");
}

#[test]
fn packet_up_post_paths_follow_xray_path_rules() {
    // xray-core GetNormalizedPath adds the trailing slash, appendToPath adds the
    // session then the seq, and GetNormalizedQuery keeps the query after them.
    for (base, expected) in [
        ("/xh", "/xh/sid/0"),
        ("/xh/", "/xh/sid/0"),
        ("xh", "/xh/sid/0"),
        ("/xh?ed=2048", "/xh/sid/0?ed=2048"),
        ("/xh/?ed=2048", "/xh/sid/0?ed=2048"),
    ] {
        assert_eq!(expected, stream_up_path(&stream_up_path(base, "sid"), "0"), "{base}");
    }
}

#[test]
fn protocol_mode_parses_xray_identifiers() {
    for is_reality in [false, true] {
        assert_eq!(XhttpProtocolMode::parse("stream-up", is_reality).unwrap(), XhttpProtocolMode::StreamUp);
        assert_eq!(XhttpProtocolMode::parse("  stream-up  ", is_reality).unwrap(), XhttpProtocolMode::StreamUp);
        assert_eq!(XhttpProtocolMode::parse("stream-one", is_reality).unwrap(), XhttpProtocolMode::StreamOne);
        assert_eq!(XhttpProtocolMode::parse("packet-up", is_reality).unwrap(), XhttpProtocolMode::PacketUp);
    }
}

#[test]
fn protocol_mode_resolves_auto_in_security_context() {
    for mode in ["", "auto", "  auto  "] {
        assert_eq!(XhttpProtocolMode::parse(mode, true).unwrap(), XhttpProtocolMode::StreamOne);
        assert_eq!(XhttpProtocolMode::parse(mode, false).unwrap(), XhttpProtocolMode::PacketUp);
    }
}

#[test]
fn protocol_mode_parse_rejects_unknown_modes() {
    // Reject unsupported selectors without echoing supplied values; stream-down names a GET leg, not a mode.
    for is_reality in [false, true] {
        for unsupported in ["stream-down", "packet_up", "garbage"] {
            let Err(err) = XhttpProtocolMode::parse(unsupported, is_reality) else {
                panic!("{unsupported:?} must be rejected");
            };
            assert!(!err.to_string().contains(unsupported), "error must redact the offending value: {err}");
            assert!(!format!("{err:?}").contains(unsupported), "Debug must redact the offending value");
        }
    }
}

#[test]
fn xhttp_tls_config_defaults_to_stream_up() {
    let cfg = XhttpTlsConfig::from_strings(
        "edge.example",
        443,
        "edge.example",
        "550e8400-e29b-41d4-a716-446655440000",
        "/api",
        "origin.example",
        "chrome_stable",
    )
    .expect("config");
    assert_eq!(XhttpProtocolMode::StreamUp, cfg.protocol_mode);
}

/// Vision is not defined over xHTTP: Xray answers a Vision request on an
/// xHTTP inbound with "not able to use the flow" or "XTLS only supports TLS
/// and REALITY directly". A caller that sets no flow (the Cloudflare Tunnel
/// builder) must send empty addons.
#[test]
fn xhttp_tls_config_defaults_to_empty_addons() {
    let cfg = XhttpTlsConfig::from_strings(
        "edge.example",
        443,
        "edge.example",
        "550e8400-e29b-41d4-a716-446655440000",
        "/api",
        "origin.example",
        "chrome_stable",
    )
    .expect("config");
    assert_eq!(cfg.flow.as_addons_bytes(), b"");
}

#[test]
fn with_protocol_mode_threads_choice_through() {
    let cfg = XhttpTlsConfig::from_strings(
        "edge.example",
        443,
        "edge.example",
        "550e8400-e29b-41d4-a716-446655440000",
        "/api",
        "",
        "chrome_stable",
    )
    .expect("config")
    .with_protocol_mode(XhttpProtocolMode::StreamOne);
    assert_eq!(XhttpProtocolMode::StreamOne, cfg.protocol_mode);
}

#[test]
fn xhttp_tls_auto_resolves_to_packet_up() {
    for mode in ["", "auto", "  auto  "] {
        let config = XhttpTlsConfig::from_strings(
            "edge.example",
            443,
            "edge.example",
            "550e8400-e29b-41d4-a716-446655440000",
            "/api",
            "",
            "chrome_stable",
        )
        .expect("TLS config");
        let config = config.with_protocol_mode_str(mode).expect("TLS auto");
        assert_eq!(XhttpProtocolMode::PacketUp, config.protocol_mode, "TLS auto must become packet-up");
    }
}

#[test]
fn with_protocol_mode_str_parses_xray_identifier() {
    let cfg = XhttpTlsConfig::from_strings(
        "edge.example",
        443,
        "edge.example",
        "550e8400-e29b-41d4-a716-446655440000",
        "/api",
        "",
        "chrome_stable",
    )
    .expect("config")
    .with_protocol_mode_str("stream-one")
    .expect("stream-one accepted");
    assert_eq!(XhttpProtocolMode::StreamOne, cfg.protocol_mode);
}

#[test]
fn xhttp_tls_config_accepts_ech_and_boring_backend_can_apply_it() {
    let ech = ripdpi_tls_profiles::OutboundEchConfig::new("ech.com", BORING_ECH_CONFIG_LIST.to_vec()).expect("ech");
    let cfg = XhttpTlsConfig::from_strings(
        "edge.example",
        443,
        "edge.example",
        "550e8400-e29b-41d4-a716-446655440000",
        "/api",
        "",
        "chrome_stable",
    )
    .expect("config")
    .with_ech_config(ech);

    let connector = ripdpi_tls_profiles::build_connector(&cfg.tls_fingerprint_profile, true).expect("connector");
    let mut ssl = connector.configure().expect("connect config");
    if let Some(ech) = &cfg.ech_config {
        ech.configure_boring(&mut ssl).expect("ECH applied");
    }
}
