mod execution;
mod failure_retry;
mod first_exchange;
mod freeze;
mod half_close;
mod pending_response;
mod platform;
mod session;
#[cfg(all(test, not(feature = "loom")))]
mod session_limit_tests;
mod stream_copy;

pub(in crate::runtime) use failure_retry::{FirstOutboundRead, RelayFlow, read_first_client_payload};

use ripdpi_ws_transport_port::ClientStream;
use std::io;
use std::net::{SocketAddr, TcpStream};

use ripdpi_session_limit::ExitIpSessionGuard;

use self::execution::{RelayResultContext, record_relay_result, relay_established_streams};
use self::failure_retry::{PreparedRelay, prepare_relay};
use super::state::RuntimeState;
use crate::runtime::state::model::types::RuntimeConnectionRoute;

#[inline(never)]
pub(super) fn relay(
    mut client: ClientStream,
    upstream: TcpStream,
    state: &RuntimeState,
    target: SocketAddr,
    route: RuntimeConnectionRoute,
    seed_request: Option<Vec<u8>>,
    flow: RelayFlow,
    cap_guard: Option<ExitIpSessionGuard>,
) -> io::Result<()> {
    let prepared = prepare_relay(&mut client, upstream, state, target, route, seed_request, flow, cap_guard)?;
    let _cap_guard = prepared.cap_guard;
    let PreparedRelay {
        upstream,
        cap_guard: _,
        route,
        session_state,
        success_host,
        success_payload,
        success_strategy_family,
    } = prepared;

    let _active_upstream = state.register_active_tcp_socket(&upstream)?;

    let relay_result =
        relay_established_streams(client, upstream, state, route.clone(), session_state, success_host.clone());
    let relay_timeouts = state.relay_timeouts(route.group_index)?;
    let primary_strategy_family = state.primary_tcp_strategy_family(route.group_index);
    record_relay_result(
        &relay_result,
        state,
        RelayResultContext {
            relay_timeouts,
            target,
            route: &route,
            success_host: success_host.as_deref(),
            success_payload: success_payload.as_deref(),
            success_strategy_family,
            primary_strategy_family,
        },
    )?;
    relay_result.map(|_| ())
}

#[cfg(all(test, not(feature = "loom")))]
mod tests {
    use std::time::{Duration, Instant};

    use ripdpi_proxy_runtime_adapter::desync_platform::{TcpExecutionReceipt, TcpTerminalReason};

    use super::failure_retry::retry_logic::classify_first_write_failure;
    use super::first_exchange::{first_response_timeout, timeout_count_limit};
    use super::*;
    use crate::runtime::state::model::config::{
        DETECT_CONNECT, DETECT_HTTP_LOCAT, DETECT_TLS_HANDSHAKE_FAILURE, DETECT_TORST, RuntimeConfig,
        first_response_settings,
    };
    use crate::runtime::state::model::failure::{RuntimeFailureAction, RuntimeFailureClass, RuntimeFailureStage};
    use crate::runtime::state::model::payload::{
        RUNTIME_DEFAULT_FAKE_TLS, RUNTIME_FIRST_TLS_CLIENT_HELLO_ASSEMBLY_TIMEOUT,
        RUNTIME_FIRST_TLS_CLIENT_HELLO_BYTES_LIMIT, RuntimeFirstResponseBoundaryTracker,
        RuntimeOutboundTlsClientHelloAssembler, RuntimeTlsRecordBoundaryTracker,
    };
    use crate::runtime::state::model::response::{
        RuntimeTriggerEvent, runtime_response_trigger_flag, runtime_response_trigger_supported,
    };

    mod rust_packet_seeds {
        include!(concat!(
            env!("CARGO_MANIFEST_DIR"),
            "/../../../network/crates/foundation/ripdpi-packets/tests/rust_packet_seeds.rs"
        ));
    }

    #[test]
    fn first_write_desync_capability_errors_classify_as_strategy_execution_failures() {
        let failure =
            classify_first_write_failure(&crate::runtime::state::model::desync::OutboundSendError::StrategyExecution {
                action: "set_ttl",
                strategy_family: "disorder",
                fallback: Some("split"),
                bytes_committed: 0,
                payload_commit_uncertain: false,
                source_errno: Some(libc::EINVAL),
                execution_receipt: test_strategy_execution_receipt("disorder", 0),
                source: io::Error::from_raw_os_error(libc::EINVAL),
            });

        assert_eq!(failure.class, RuntimeFailureClass::StrategyExecutionFailure);
        assert_eq!(failure.stage, RuntimeFailureStage::FirstWrite);
        assert_eq!(failure.action, RuntimeFailureAction::RetryWithMatchingGroup);
        assert!(failure.evidence.summary.contains("desync action=set_ttl"));
    }

    #[test]
    fn first_write_desync_unsupported_actions_classify_as_strategy_execution_failures() {
        let failure =
            classify_first_write_failure(&crate::runtime::state::model::desync::OutboundSendError::StrategyExecution {
                action: "await_writable_split",
                strategy_family: "split",
                fallback: None,
                bytes_committed: 0,
                payload_commit_uncertain: false,
                source_errno: None,
                execution_receipt: test_strategy_execution_receipt("split", 0),
                source: io::Error::new(io::ErrorKind::Unsupported, "only supported on Linux/Android"),
            });

        assert_eq!(failure.class, RuntimeFailureClass::StrategyExecutionFailure);
        assert_eq!(failure.stage, RuntimeFailureStage::FirstWrite);
        assert_eq!(failure.action, RuntimeFailureAction::RetryWithMatchingGroup);
        assert!(failure.evidence.summary.contains("desync action=await_writable"));
    }

    #[test]
    fn first_write_desync_failures_preserve_fallback_metadata() {
        let failure =
            classify_first_write_failure(&crate::runtime::state::model::desync::OutboundSendError::StrategyExecution {
                action: "write_disorder",
                strategy_family: "disorder",
                fallback: Some("split"),
                bytes_committed: 0,
                payload_commit_uncertain: false,
                source_errno: Some(libc::EROFS),
                execution_receipt: test_strategy_execution_receipt("disorder", 0),
                source: io::Error::from_raw_os_error(libc::EROFS),
            });

        assert_eq!(failure.class, RuntimeFailureClass::StrategyExecutionFailure);
        assert!(failure.evidence.summary.contains("fallback=split"));
        assert!(failure.evidence.tags.iter().any(|tag| tag == "fallback=split"));
    }

    #[test]
    fn zero_byte_split_first_write_failures_retry_matching_group() {
        let failure =
            classify_first_write_failure(&crate::runtime::state::model::desync::OutboundSendError::StrategyExecution {
                action: "write_split",
                strategy_family: "split",
                fallback: None,
                bytes_committed: 0,
                payload_commit_uncertain: false,
                source_errno: Some(libc::EROFS),
                execution_receipt: test_strategy_execution_receipt("split", 0),
                source: io::Error::from_raw_os_error(libc::EROFS),
            });

        assert_eq!(failure.class, RuntimeFailureClass::StrategyExecutionFailure);
        assert_eq!(failure.action, RuntimeFailureAction::RetryWithMatchingGroup);
        assert!(failure.evidence.tags.iter().any(|tag| tag == "strategyFamily=split"));
        assert!(failure.evidence.tags.iter().any(|tag| tag == "bytesCommitted=0"));
    }

    #[test]
    fn partial_first_write_failures_do_not_retry_matching_group() {
        let failure =
            classify_first_write_failure(&crate::runtime::state::model::desync::OutboundSendError::StrategyExecution {
                action: "write_split",
                strategy_family: "split",
                fallback: None,
                bytes_committed: 3,
                payload_commit_uncertain: false,
                source_errno: Some(libc::EROFS),
                execution_receipt: test_strategy_execution_receipt("split", 3),
                source: io::Error::from_raw_os_error(libc::EROFS),
            });

        assert_eq!(failure.class, RuntimeFailureClass::StrategyExecutionFailure);
        assert_eq!(failure.action, RuntimeFailureAction::SurfaceOnly);
        assert!(failure.evidence.tags.iter().any(|tag| tag == "bytesCommitted=3"));
    }

    #[test]
    fn uncertain_fake_commit_disables_replay_without_changing_exact_bytes() {
        let error = crate::runtime::state::model::desync::OutboundSendError::StrategyExecution {
            action: "send_fake",
            strategy_family: "fake",
            fallback: None,
            bytes_committed: 0,
            payload_commit_uncertain: true,
            source_errno: Some(libc::EPERM),
            execution_receipt: test_strategy_execution_receipt("fake", 0),
            source: io::Error::from_raw_os_error(libc::EPERM),
        };
        let failure = classify_first_write_failure(&error);
        assert_eq!(failure.action, RuntimeFailureAction::SurfaceOnly);
        assert!(failure.evidence.tags.iter().any(|tag| tag == "bytesCommitted=0"));
        assert!(failure.evidence.tags.iter().any(|tag| tag == "payloadCommitUncertain=true"));
        assert_eq!(error.bytes_committed(), 0);
    }

    #[test]
    fn partial_transport_first_write_failures_do_not_retry_matching_group() {
        let error = crate::runtime::state::model::desync::OutboundSendError::transport(io::Error::new(
            io::ErrorKind::TimedOut,
            "partial write",
        ))
        .with_execution_receipt(*test_strategy_execution_receipt("split", 37));
        let failure = classify_first_write_failure(&error);
        assert_eq!(failure.action, RuntimeFailureAction::SurfaceOnly);
        assert!(failure.evidence.tags.iter().any(|tag| tag == "bytesCommitted=37"));
    }

    #[test]
    fn closed_first_write_errors_do_not_replay_without_reported_progress() {
        for error in [
            crate::runtime::state::model::desync::OutboundSendError::transport(io::Error::from(
                io::ErrorKind::BrokenPipe,
            )),
            crate::runtime::state::model::desync::OutboundSendError::StrategyExecution {
                action: "write_split",
                strategy_family: "split",
                fallback: None,
                bytes_committed: 0,
                payload_commit_uncertain: false,
                source_errno: None,
                execution_receipt: test_strategy_execution_receipt("split", 0),
                source: io::Error::from(io::ErrorKind::BrokenPipe),
            },
        ] {
            let failure = classify_first_write_failure(&error);
            assert_eq!(failure.action, RuntimeFailureAction::SurfaceOnly);
            assert!(!RuntimeState::first_write_failure_retries_syn_data_without_tfo(true, &failure, false));
        }
    }

    #[test]
    fn zero_progress_reset_first_write_keeps_syn_data_retry() {
        let error = crate::runtime::state::model::desync::OutboundSendError::transport(io::Error::from(
            io::ErrorKind::ConnectionReset,
        ));
        let failure = classify_first_write_failure(&error);
        assert_eq!(failure.action, RuntimeFailureAction::RetryWithMatchingGroup);
        assert!(RuntimeState::first_write_failure_retries_syn_data_without_tfo(true, &failure, false));
    }

    fn test_strategy_execution_receipt(
        strategy_family: &'static str,
        bytes_committed: usize,
    ) -> Box<TcpExecutionReceipt> {
        Box::new(TcpExecutionReceipt::failed_strategy_execution(
            Some(strategy_family),
            0,
            0,
            0,
            0,
            bytes_committed,
            TcpTerminalReason::StrategyExecution,
        ))
    }

    #[test]
    fn timeout_and_trigger_helpers_follow_runtime_configuration() {
        let mut config = RuntimeConfig::default();
        config.timeouts.partial_timeout_ms = 75;
        config.timeouts.timeout_ms = 900;
        let settings = first_response_settings(&config);
        let tls_tracker = RuntimeFirstResponseBoundaryTracker::for_request(RUNTIME_DEFAULT_FAKE_TLS, settings);
        assert_eq!(first_response_timeout(settings, &tls_tracker), Some(Duration::from_millis(75)));

        config.timeouts.partial_timeout_ms = 0;
        let settings = first_response_settings(&config);
        let inactive_tracker = RuntimeFirstResponseBoundaryTracker::for_request(RUNTIME_DEFAULT_FAKE_TLS, settings);
        assert_eq!(first_response_timeout(settings, &inactive_tracker), Some(Duration::from_millis(900)));

        config.timeouts.timeout_ms = 0;
        config.groups[0].matches.detect = DETECT_HTTP_LOCAT | DETECT_CONNECT;
        let settings = first_response_settings(&config);
        assert_eq!(first_response_timeout(settings, &inactive_tracker), Some(Duration::from_millis(250)));
        assert_eq!(timeout_count_limit(settings), 1);
        assert!(runtime_response_trigger_supported(&config, RuntimeTriggerEvent::Redirect));
        assert!(runtime_response_trigger_supported(&config, RuntimeTriggerEvent::Connect));
        assert!(!runtime_response_trigger_supported(&config, RuntimeTriggerEvent::Torst));
        assert_eq!(runtime_response_trigger_flag(RuntimeTriggerEvent::SslErr), DETECT_TLS_HANDSHAKE_FAILURE);
        assert_eq!(runtime_response_trigger_flag(RuntimeTriggerEvent::Torst), DETECT_TORST);

        config.groups[0].matches.detect = 0;
        let settings = first_response_settings(&config);
        assert_eq!(first_response_timeout(settings, &inactive_tracker), None);
    }

    #[test]
    fn tls_record_tracker_handles_partial_records_and_limits() {
        let mut config = RuntimeConfig::default();
        config.timeouts.partial_timeout_ms = 50;

        let settings = first_response_settings(&config);
        let mut tracker = RuntimeTlsRecordBoundaryTracker::for_first_response(RUNTIME_DEFAULT_FAKE_TLS, settings);
        assert!(tracker.active());
        tracker.observe(&[0x16, 0x03, 0x03, 0x00, 0x05, 0xaa]);
        assert!(tracker.waiting_for_tls_record());
        tracker.observe(&[0xbb, 0xcc, 0xdd, 0xee]);
        assert!(!tracker.waiting_for_tls_record());

        let mut limited_config = RuntimeConfig::default();
        limited_config.timeouts.partial_timeout_ms = 50;
        limited_config.timeouts.timeout_bytes_limit = 3;
        let limited_settings = first_response_settings(&limited_config);
        let mut limited =
            RuntimeTlsRecordBoundaryTracker::for_first_response(RUNTIME_DEFAULT_FAKE_TLS, limited_settings);
        limited.observe(&[0x16, 0x03, 0x03, 0x00]);
        assert!(!limited.active());

        let mut invalid = RuntimeTlsRecordBoundaryTracker::for_first_response(RUNTIME_DEFAULT_FAKE_TLS, settings);
        invalid.observe(&[0x13, 0x03, 0x03, 0x00, 0x01, 0x00]);
        assert!(!invalid.active());
    }

    #[test]
    fn tls_record_tracker_uses_default_limit_when_timeout_bytes_limit_is_zero() {
        let mut config = RuntimeConfig::default();
        config.timeouts.partial_timeout_ms = 50;
        config.timeouts.timeout_bytes_limit = 0;

        let mut tracker = RuntimeTlsRecordBoundaryTracker::for_first_response(
            RUNTIME_DEFAULT_FAKE_TLS,
            first_response_settings(&config),
        );
        tracker.observe(&[0x16, 0x03, 0x03, 0xff, 0xff]);
        tracker.observe(&vec![0xaa; RUNTIME_FIRST_TLS_CLIENT_HELLO_BYTES_LIMIT - 5]);
        assert!(tracker.active());
        tracker.observe(&[0xbb]);

        assert!(!tracker.active());
    }

    #[test]
    fn tls_record_tracker_uses_default_limit_when_timeout_bytes_limit_is_negative() {
        let mut config = RuntimeConfig::default();
        config.timeouts.partial_timeout_ms = 50;
        config.timeouts.timeout_bytes_limit = -1;

        let mut tracker = RuntimeTlsRecordBoundaryTracker::for_first_response(
            RUNTIME_DEFAULT_FAKE_TLS,
            first_response_settings(&config),
        );
        tracker.observe(&[0x16, 0x03, 0x03, 0xff, 0xff]);
        tracker.observe(&vec![0xaa; RUNTIME_FIRST_TLS_CLIENT_HELLO_BYTES_LIMIT - 5]);
        assert!(tracker.active());
        tracker.observe(&[0xbb]);

        assert!(!tracker.active());
    }

    // -- Characterization: TLS record tracker state transitions --

    #[test]
    fn tls_record_tracker_inactive_without_partial_timeout() {
        let mut config = RuntimeConfig::default();
        config.timeouts.partial_timeout_ms = 0;
        let tracker = RuntimeTlsRecordBoundaryTracker::for_first_response(
            RUNTIME_DEFAULT_FAKE_TLS,
            first_response_settings(&config),
        );
        assert!(!tracker.active());
        assert!(!tracker.waiting_for_tls_record());
    }

    #[test]
    fn tls_record_tracker_inactive_for_non_tls_request() {
        let mut config = RuntimeConfig::default();
        config.timeouts.partial_timeout_ms = 50;
        let non_tls = b"GET / HTTP/1.1\r\n";
        let tracker = RuntimeTlsRecordBoundaryTracker::for_first_response(non_tls, first_response_settings(&config));
        assert!(!tracker.active());
    }

    #[test]
    fn tls_record_tracker_multi_record_observation() {
        let mut config = RuntimeConfig::default();
        config.timeouts.partial_timeout_ms = 50;
        let mut tracker = RuntimeTlsRecordBoundaryTracker::for_first_response(
            RUNTIME_DEFAULT_FAKE_TLS,
            first_response_settings(&config),
        );
        assert!(tracker.active());

        // First record: content type 0x16 (handshake), size 3
        tracker.observe(&[0x16, 0x03, 0x03, 0x00, 0x03]);
        assert!(tracker.waiting_for_tls_record());
        tracker.observe(&[0xaa, 0xbb, 0xcc]);
        assert!(!tracker.waiting_for_tls_record());

        // Second record: content type 0x14 (change cipher spec), size 1
        tracker.observe(&[0x14, 0x03, 0x03, 0x00, 0x01, 0xff]);
        assert!(!tracker.waiting_for_tls_record());
        assert!(tracker.active());
    }

    #[test]
    fn outbound_tls_client_hello_assembler_buffers_partial_client_hello_until_complete() {
        let mut assembler = RuntimeOutboundTlsClientHelloAssembler::new();
        let start = Instant::now();

        assert!(assembler.push(&[0x16, 0x03, 0x03, 0x00], start).is_none());
        assert!(assembler.is_buffering());
        let payload = assembler
            .push(&[0x05, 0x01, 0x00, 0x00, 0x00, 0x00], start + Duration::from_millis(10))
            .expect("completed tls record");

        assert_eq!(payload, vec![0x16, 0x03, 0x03, 0x00, 0x05, 0x01, 0x00, 0x00, 0x00, 0x00]);
        assert!(!assembler.is_buffering());
    }

    #[test]
    fn outbound_tls_client_hello_assembler_reassembles_multi_record_client_hello() {
        let client_hello = rust_packet_seeds::tls_client_hello();
        let record_header = &client_hello[..3];
        let handshake = &client_hello[5..];
        let split = 96usize.min(handshake.len().saturating_sub(1));
        let first = &handshake[..split];
        let second = &handshake[split..];
        let mut multi_record = Vec::with_capacity(client_hello.len() + 5);
        multi_record.extend_from_slice(record_header);
        multi_record.extend_from_slice(&(first.len() as u16).to_be_bytes());
        multi_record.extend_from_slice(first);
        multi_record.extend_from_slice(record_header);
        multi_record.extend_from_slice(&(second.len() as u16).to_be_bytes());
        multi_record.extend_from_slice(second);

        let mut assembler = RuntimeOutboundTlsClientHelloAssembler::new();
        let start = Instant::now();
        let boundary = split + 5;

        assert!(assembler.push(&multi_record[..boundary], start).is_none());
        assert!(assembler.is_buffering());
        let payload = assembler
            .push(&multi_record[boundary..], start + Duration::from_millis(10))
            .expect("completed multi-record client hello");

        assert_eq!(payload, multi_record);
        assert!(!assembler.is_buffering());
    }

    #[test]
    fn outbound_tls_client_hello_assembler_falls_back_for_invalid_header() {
        let mut assembler = RuntimeOutboundTlsClientHelloAssembler::new();
        let payload =
            assembler.push(&[0x16, 0x00, 0x00, 0x00, 0x01, 0xff], Instant::now()).expect("invalid header should flush");

        assert_eq!(payload, vec![0x16, 0x00, 0x00, 0x00, 0x01, 0xff]);
        assert!(!assembler.is_buffering());
    }

    #[test]
    fn outbound_tls_client_hello_assembler_keeps_non_tls_flows_on_fast_path() {
        let payload = b"GET / HTTP/1.1\r\nHost: example.org\r\n\r\n";
        let mut assembler = RuntimeOutboundTlsClientHelloAssembler::new();

        let flushed = assembler.push(payload, Instant::now()).expect("non-tls flows should flush immediately");

        assert_eq!(flushed, payload);
        assert!(!assembler.is_buffering());
    }

    #[test]
    fn outbound_tls_client_hello_assembler_flushes_partial_record_after_timeout() {
        let mut assembler = RuntimeOutboundTlsClientHelloAssembler::new();
        let start = Instant::now();

        assert!(assembler.push(&[0x16, 0x03], start).is_none());
        assert!(assembler.is_buffering());
        assert!(assembler.flush_on_timeout(start + Duration::from_millis(50)).is_none());

        let payload = assembler
            .flush_on_timeout(start + RUNTIME_FIRST_TLS_CLIENT_HELLO_ASSEMBLY_TIMEOUT + Duration::from_millis(1))
            .expect("partial tls record should flush on timeout");
        assert_eq!(payload, vec![0x16, 0x03]);
        assert!(!assembler.is_buffering());
    }
}
