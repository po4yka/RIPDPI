use golden_test_support::assert_text_golden;
use log::LevelFilter;
use std::sync::LazyLock;
use std::sync::Mutex;
use tracing_subscriber::prelude::*;

use super::*;
use crate::tracing_layer::MessageFieldFormatter;

static LOG_LEVEL_TEST_MUTEX: LazyLock<Mutex<()>> = LazyLock::new(|| Mutex::new(()));

#[test]
fn install_panic_hook_is_idempotent() {
    install_panic_hook();
    install_panic_hook();
}

#[test]
fn formatter_renders_plain_message_golden() {
    let mut formatter = MessageFieldFormatter::default();
    formatter.record_named_str("message", "proxy started");

    assert_text_golden(
        env!("CARGO_MANIFEST_DIR"),
        "tests/golden/plain_message.txt",
        &formatter.finish("fallback.target"),
    );
}

#[test]
fn formatter_renders_structured_fields_golden() {
    let mut formatter = MessageFieldFormatter::default();
    formatter.record_named_str("message", "route selected");
    formatter.record_named_str("target", "203.0.113.10:443");
    formatter.record_named_debug("group", &2);

    assert_text_golden(
        env!("CARGO_MANIFEST_DIR"),
        "tests/golden/structured_fields.txt",
        &formatter.finish("fallback.target"),
    );
}

#[test]
fn formatter_falls_back_to_target_when_message_is_absent() {
    let formatter = MessageFieldFormatter::default();
    assert_text_golden(
        env!("CARGO_MANIFEST_DIR"),
        "tests/golden/fallback_target.txt",
        &formatter.finish("ripdpi.native"),
    );
}

#[test]
fn formatter_preserves_debug_quotes_for_non_message_fields() {
    let mut formatter = MessageFieldFormatter::default();
    formatter.record_named_str("message", "tunnel error");
    formatter.record_named_debug("error", &"unexpected eof");

    assert_text_golden(
        env!("CARGO_MANIFEST_DIR"),
        "tests/golden/debug_quotes.txt",
        &formatter.finish("fallback.target"),
    );
}

#[test]
fn formatter_renders_structured_prefix_fields_before_message() {
    let mut formatter = MessageFieldFormatter::default();
    formatter.record_named_str("subsystem", "diagnostics");
    formatter.record_named_str("session", "diag-7");
    formatter.record_named_str("profile", "connectivity");
    formatter.record_named_str("path_mode", "RAW_PATH");
    formatter.record_named_str("source", "dns");
    formatter.record_named_str("message", "probe started");

    assert_eq!(
        formatter.finish("fallback.target"),
        "subsystem=diagnostics session=diag-7 profile=connectivity pathMode=RAW_PATH source=dns probe started",
    );
}

#[test]
fn formatter_uses_redacted_logcat_message_and_preserves_runtime_message() {
    let mut formatter = MessageFieldFormatter::default();
    formatter.record_named_str("message", "route selected host=private-destination.example");
    formatter.record_named_str("logcat_message", "route selected group=3");

    assert_eq!(formatter.message_or_target("proxy"), "route selected host=private-destination.example");
    assert_eq!(formatter.finish("proxy"), "route selected group=3");
}

#[test]
fn logcat_keeps_failed_relay_stage_context_without_network_identity() {
    let mut formatter = MessageFieldFormatter::default();
    formatter.record_named_str("kind", "relay_attempt_stage");
    formatter.record_named_str("message", "relay stage finished");
    formatter.record_named_str("runtime_id", "runtime-3");
    formatter.record_named_str("attempt_id", "42");
    formatter.record_named_str("stage", "connect");
    formatter.record_named_str("fingerprint_hash", "private-network-key");
    formatter.record_named_str("policy_signature", "private-policy");
    formatter.record_named_str("failure_stage", "connect");
    formatter.record_named_str("failure_class", "timeout");
    formatter.record_named_str("os_error_code", "110");

    assert_eq!(
        formatter.finish_logcat_event("relay").as_deref(),
        Some(
            "relay stage finished event=relay_attempt_stage runtimeId=runtime-3 attemptId=42 \
             stage=connect failureStage=connect failureClass=timeout osErrorCode=110"
        )
    );

    let mut success = MessageFieldFormatter::default();
    success.record_named_str("kind", "relay_attempt_stage");
    assert_eq!(success.finish_logcat_event("relay"), None);
}

#[test]
fn event_ring_layer_routes_and_drains_correlation_fields() {
    let buffers = EventRingBuffers::new(RingConfig {
        proxy_capacity: 8,
        relay_capacity: 8,
        warp_capacity: 8,
        tunnel_capacity: 8,
        diagnostics_capacity: 8,
    });
    let subscriber = tracing_subscriber::registry().with(EventRingLayer::new(buffers.clone()));

    tracing::subscriber::with_default(subscriber, || {
        tracing::warn!(
            ring = "diagnostics",
            subsystem = "diagnostics",
            session = "diag-42",
            profile = "connectivity",
            path_mode = "RAW_PATH",
            source = "dns",
            runtime_id = "vpn-runtime-1",
            mode = "VPN",
            policy_signature = "policy-123",
            fingerprint_hash = "fingerprint-abc",
            diagnostics_session_id = "diag-42",
            "probe failed target=example.org"
        );
    });

    let events = buffers.drain_diagnostics();
    assert_eq!(events.len(), 1);
    assert!(buffers.drain_diagnostics().is_empty(), "drain must empty the ring");
    assert_eq!(
        events[0],
        NativeEventRecord {
            source: "dns".to_string(),
            level: "warn".to_string(),
            message: "probe failed target=example.org".to_string(),
            created_at: events[0].created_at,
            kind: None,
            runtime_id: Some("vpn-runtime-1".to_string()),
            mode: Some("vpn".to_string()),
            policy_signature: Some("policy-123".to_string()),
            fingerprint_hash: Some("fingerprint-abc".to_string()),
            diagnostics_session_id: Some("diag-42".to_string()),
            subsystem: Some("diagnostics".to_string()),
            attempt_id: None,
            attempt_sequence: None,
            stage: None,
            outcome: None,
            duration_ms: None,
            failure_stage: None,
            failure_class: None,
            io_error_kind: None,
            os_error_code: None,
            peer_close_phase: None,
            carrier_disposition: None,
        },
    );
}

#[test]
fn event_ring_layer_respects_capacity_per_ring() {
    let buffers = EventRingBuffers::new(RingConfig {
        proxy_capacity: 2,
        relay_capacity: 2,
        warp_capacity: 2,
        tunnel_capacity: 2,
        diagnostics_capacity: 2,
    });
    let subscriber = tracing_subscriber::registry().with(EventRingLayer::new(buffers.clone()));

    tracing::subscriber::with_default(subscriber, || {
        tracing::info!(ring = "proxy", source = "proxy", "one");
        tracing::info!(ring = "proxy", source = "proxy", "two");
        tracing::info!(ring = "proxy", source = "proxy", "three");
    });

    let messages: Vec<String> = buffers.drain_proxy().into_iter().map(|event| event.message).collect();
    assert_eq!(messages, vec!["two".to_string(), "three".to_string()]);
}

#[test]
fn android_log_level_parser_supports_expected_values() {
    assert_eq!(log_level_from_str("trace"), Some(LevelFilter::Trace));
    assert_eq!(log_level_from_str("debug"), Some(LevelFilter::Debug));
    assert_eq!(log_level_from_str("info"), Some(LevelFilter::Info));
    assert_eq!(log_level_from_str("warning"), Some(LevelFilter::Warn));
    assert_eq!(log_level_from_str("error"), Some(LevelFilter::Error));
    assert_eq!(log_level_from_str("off"), Some(LevelFilter::Off));
    assert_eq!(log_level_from_str("nope"), None);
}

#[test]
fn scoped_log_levels_keep_the_most_verbose_active_request() {
    let _serial = LOG_LEVEL_TEST_MUTEX.lock().expect("lock ripdpi-native-log log level tests");
    clear_log_scope_level("ripdpi-native-log:test:a");
    clear_log_scope_level("ripdpi-native-log:test:b");
    log::set_max_level(default_log_level());

    set_log_scope_level("ripdpi-native-log:test:a", LevelFilter::Warn);
    assert_eq!(log::max_level(), LevelFilter::Warn);

    set_log_scope_level("ripdpi-native-log:test:b", LevelFilter::Trace);
    assert_eq!(log::max_level(), LevelFilter::Trace);

    clear_log_scope_level("ripdpi-native-log:test:b");
    assert_eq!(log::max_level(), LevelFilter::Warn);

    clear_log_scope_level("ripdpi-native-log:test:a");
    assert_eq!(log::max_level(), default_log_level());
}

#[test]
fn third_party_debug_and_trace_never_reach_logcat() {
    use crate::logging::allows_log_target;
    use log::Level;
    for target in ["rustls::client::hs", "quinn_proto::connection", "h2::codec", "hyper_util::client"] {
        assert!(!allows_log_target(target, Level::Debug), "{target} DEBUG");
        assert!(!allows_log_target(target, Level::Trace), "{target} TRACE");
        assert!(allows_log_target(target, Level::Info), "{target} INFO");
        assert!(allows_log_target(target, Level::Warn), "{target} WARN");
    }
    assert!(allows_log_target("ripdpi_relay_core::runtime::events", Level::Debug));
    assert!(allows_log_target("android_support::tracing_layer", Level::Trace));
}
