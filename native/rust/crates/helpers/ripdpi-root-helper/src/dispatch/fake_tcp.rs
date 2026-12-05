use std::net::TcpStream;
use std::os::fd::{AsRawFd, OwnedFd};

use ripdpi_privileged_ops as platform;
use ripdpi_privileged_ops::TcpPayloadSegment;
use ripdpi_root_helper_protocol::{
    FakeRstParams, FakeTcpParams, FlaggedTcpPayloadParams, HelperResponse, MultiDisorderParams,
    OrderedTcpSegmentsParams, SeqOvlParams,
};
use tracing::{debug, error};

use super::fragment_error::fragment_error_response;

pub(super) fn handle_send_fake_rst(stream: TcpStream, params: FakeRstParams) -> (HelperResponse, Option<OwnedFd>) {
    debug!(fd = stream.as_raw_fd(), ttl = params.default_ttl, "send_fake_rst");
    match platform::send_fake_rst(
        &stream,
        params.default_ttl,
        None,
        platform::TcpFlagOverrides { set: params.tcp_flags_set, unset: params.tcp_flags_unset },
        params.ipv4_identification,
    ) {
        Ok(()) => {
            // No reply fd: the adopted `stream` drops here, closing the
            // socket exactly once. Dispatch keeps sole fd responsibility,
            // so the caller never double-closes a `None`-reply descriptor.
            (HelperResponse::success(serde_json::Value::Null), None)
        }
        Err(e) => {
            // Drop `stream` to close the socket exactly once on the error path.
            error!(%e, "send_fake_rst failed");
            (fragment_error_response(e), None)
        }
    }
}

pub(super) fn handle_send_fake_tcp(stream: TcpStream, params: FakeTcpParams) -> (HelperResponse, Option<OwnedFd>) {
    debug!(fd = stream.as_raw_fd(), len = params.original_prefix.len(), "send_fake_tcp");
    let options = platform::FakeTcpOptions {
        original_ttl: params.original_ttl,
        secondary_fake_prefix: params.secondary_fake_prefix.as_deref(),
        timestamp_delta_ticks: params.timestamp_delta_ticks,
        protect_path: None,
        fake_flags: platform::TcpFlagOverrides { set: params.tcp_flags_set, unset: params.tcp_flags_unset },
        orig_flags: platform::TcpFlagOverrides { set: params.tcp_flags_orig_set, unset: params.tcp_flags_orig_unset },
        require_raw_path: params.require_raw_path,
        force_raw_original: params.force_raw_original,
        ipv4_identifications: params.ipv4_identifications,
    };
    match platform::send_fake_tcp(
        &stream,
        &params.original_prefix,
        &params.fake_prefix,
        params.ttl,
        params.md5sig,
        params.default_ttl,
        options,
        (params.wait_enabled, super::wait_bounds::bounded_wait_poll(params.wait_poll_ms)),
    ) {
        Ok(()) => (HelperResponse::success(serde_json::Value::Null), Some(OwnedFd::from(stream))),
        Err(e) => {
            // Drop `stream` to close the socket exactly once on the error path.
            error!(%e, "send_fake_tcp failed");
            (fake_tcp_error_response(e), None)
        }
    }
}

fn fake_tcp_error_response(error: std::io::Error) -> HelperResponse {
    let mut response = HelperResponse::error(error.to_string());
    if let Some(progress) = error.get_ref().and_then(|source| source.downcast_ref::<platform::TcpSendProgressError>()) {
        response.error = Some(progress.source.to_string());
        response.data = serde_json::json!({ "bytes_committed": progress.bytes_committed });
    }
    response
}

pub(super) fn handle_send_flagged_tcp_payload(
    stream: TcpStream,
    params: FlaggedTcpPayloadParams,
) -> (HelperResponse, Option<OwnedFd>) {
    debug!(fd = stream.as_raw_fd(), len = params.payload.len(), "send_flagged_tcp_payload");
    match platform::send_flagged_tcp_payload(
        &stream,
        &params.payload,
        params.default_ttl,
        None,
        params.md5sig,
        platform::TcpFlagOverrides { set: params.tcp_flags_set, unset: params.tcp_flags_unset },
        params.ipv4_identification,
    ) {
        Ok(()) => (HelperResponse::success(serde_json::Value::Null), Some(OwnedFd::from(stream))),
        Err(e) => {
            // Drop `stream` to close the socket exactly once on the error path.
            error!(%e, "send_flagged_tcp_payload failed");
            (HelperResponse::error(e.to_string()), None)
        }
    }
}

pub(super) fn handle_send_seqovl_tcp(stream: TcpStream, params: SeqOvlParams) -> (HelperResponse, Option<OwnedFd>) {
    debug!(fd = stream.as_raw_fd(), "send_seqovl_tcp");
    match platform::send_seqovl_tcp(
        &stream,
        &params.real_chunk,
        &params.fake_prefix,
        params.default_ttl,
        None,
        params.md5sig,
        platform::TcpFlagOverrides { set: params.tcp_flags_set, unset: params.tcp_flags_unset },
        params.ipv4_identification,
    ) {
        Ok(()) => (HelperResponse::success(serde_json::Value::Null), Some(OwnedFd::from(stream))),
        Err(e) => {
            // Drop `stream` to close the socket exactly once on the error path.
            error!(%e, "send_seqovl_tcp failed");
            (HelperResponse::seqovl_error(&e), None)
        }
    }
}

pub(super) fn handle_send_multi_disorder_tcp(
    stream: TcpStream,
    params: MultiDisorderParams,
) -> (HelperResponse, Option<OwnedFd>) {
    debug!(fd = stream.as_raw_fd(), segments = params.segments.len(), "send_multi_disorder_tcp");
    let segments: Vec<TcpPayloadSegment> =
        params.segments.iter().map(|s| TcpPayloadSegment { start: s.start, end: s.end }).collect();

    match platform::send_multi_disorder_tcp(
        &stream,
        &params.payload,
        &segments,
        params.default_ttl,
        None,
        super::wait_bounds::bounded_inter_segment_delay_ms(params.inter_segment_delay_ms, segments.len()),
        params.md5sig,
        platform::TcpFlagOverrides { set: params.tcp_flags_set, unset: params.tcp_flags_unset },
        &params.ipv4_identifications,
    ) {
        Ok(()) => (HelperResponse::success(serde_json::Value::Null), Some(OwnedFd::from(stream))),
        Err(e) => {
            // Drop `stream` to close the socket exactly once on the error path.
            error!(%e, "send_multi_disorder_tcp failed");
            (HelperResponse::error(e.to_string()), None)
        }
    }
}

pub(super) fn handle_send_ordered_tcp_segments(
    stream: TcpStream,
    params: OrderedTcpSegmentsParams,
) -> (HelperResponse, Option<OwnedFd>) {
    debug!(fd = stream.as_raw_fd(), segments = params.segments.len(), "send_ordered_tcp_segments");
    let segments: Vec<platform::OrderedTcpSegment<'_>> = params
        .segments
        .iter()
        .map(|segment| platform::OrderedTcpSegment {
            payload: segment.payload.as_slice(),
            ttl: segment.ttl,
            flags: platform::TcpFlagOverrides { set: segment.tcp_flags_set, unset: segment.tcp_flags_unset },
            sequence_offset: segment.sequence_offset,
            use_fake_timestamp: segment.use_fake_timestamp,
        })
        .collect();

    match platform::send_ordered_tcp_segments(
        &stream,
        &segments,
        params.original_payload_len,
        params.default_ttl,
        None,
        params.md5sig,
        params.timestamp_delta_ticks,
        &params.ipv4_identifications,
        (params.wait_enabled, super::wait_bounds::bounded_wait_poll(params.wait_poll_ms)),
    ) {
        Ok(()) => (HelperResponse::success(serde_json::Value::Null), Some(OwnedFd::from(stream))),
        Err(e) => {
            // Drop `stream` to close the socket exactly once on the error path.
            error!(%e, "send_ordered_tcp_segments failed");
            (HelperResponse::error(e.to_string()), None)
        }
    }
}

#[cfg(test)]
mod progress_tests {
    use super::*;

    #[test]
    fn fake_tcp_error_response_keeps_progress_and_first_error() {
        let response = fake_tcp_error_response(std::io::Error::new(
            std::io::ErrorKind::TimedOut,
            platform::TcpSendProgressError {
                bytes_committed: 3,
                source: std::io::Error::new(std::io::ErrorKind::TimedOut, "send queue did not drain"),
            },
        ));
        let encoded = serde_json::to_value(response).expect("error response");
        assert_eq!(encoded["ok"], false);
        assert_eq!(encoded["error"], "send queue did not drain");
        assert_eq!(encoded["data"], serde_json::json!({ "bytes_committed": 3 }));
    }

    #[cfg(any(target_os = "linux", target_os = "android"))]
    #[test]
    fn impossible_ordered_length_closes_the_received_socket_and_keeps_the_handler_usable() {
        use std::io::Read;
        use std::net::{TcpListener, TcpStream};
        use std::os::fd::AsFd;
        use std::os::unix::net::UnixStream;
        use std::time::Duration;

        use ripdpi_root_helper_protocol::{HelperResponse, PROTOCOL_VERSION, recv_message, send_message};

        let nonce = "abcdefghijklmnopqrstuvwxyzABCDEF";
        let listener = TcpListener::bind("127.0.0.1:0").expect("bind payload listener");
        let passed = TcpStream::connect(listener.local_addr().expect("listener address")).expect("connect payload");
        let (mut peer, _) = listener.accept().expect("accept payload");
        peer.set_read_timeout(Some(Duration::from_secs(1))).expect("set payload timeout");
        let (sender, receiver) = UnixStream::pair().expect("IPC pair");
        let request = serde_json::json!({
            "protocol_version": PROTOCOL_VERSION,
            "command": "v4/send_ordered_tcp_segments",
            "session_nonce": nonce,
            "params": {
                "segments": [{"payload": [], "ttl": 64, "sequence_offset": 0}],
                "original_payload_len": usize::MAX,
                "default_ttl": 64,
            },
        });
        let bytes = serde_json::to_vec(&request).expect("encode request");
        send_message(&sender, &bytes, Some(passed.as_fd())).expect("pass payload socket");
        drop(passed);

        crate::handle_connection(&receiver, nonce).expect("reject malformed request without unwinding");
        let (bytes, reply_fd) = recv_message(&sender, "helper closed").expect("error response");
        let response: HelperResponse = serde_json::from_slice(&bytes).expect("decode error response");
        assert!(!response.ok);
        assert!(reply_fd.is_none());
        assert_eq!(peer.read(&mut [0_u8]).expect("all received copies must close"), 0);

        let (sender, receiver) = UnixStream::pair().expect("next IPC pair");
        let request = serde_json::json!({
            "protocol_version": PROTOCOL_VERSION,
            "command": "v4/protocol_preflight",
            "session_nonce": nonce,
        });
        send_message(&sender, &serde_json::to_vec(&request).expect("encode preflight"), None).expect("send preflight");
        crate::handle_connection(&receiver, nonce).expect("handle next request");
        let (bytes, reply_fd) = recv_message(&sender, "helper closed").expect("preflight response");
        let response: HelperResponse = serde_json::from_slice(&bytes).expect("decode preflight response");
        assert!(response.ok);
        assert!(reply_fd.is_none());
    }
}
