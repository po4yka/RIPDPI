mod capabilities;
mod fake_tcp;
mod fragment_error;
mod fragmentation;
mod raw_send;
mod socket_validation;
mod wait_bounds;

use std::net::{TcpStream, UdpSocket};
use std::os::fd::{AsFd, BorrowedFd, OwnedFd};

use ripdpi_root_helper_protocol as protocol;
use ripdpi_root_helper_protocol::{
    CMD_NFQWS2_STATUS, CMD_PROBE_CAPABILITIES, CMD_PROTOCOL_PREFLIGHT, CMD_RECV_ICMP_WRAPPED_UDP, CMD_SEND_FAKE_RST,
    CMD_SEND_FAKE_TCP, CMD_SEND_FLAGGED_TCP_PAYLOAD, CMD_SEND_ICMP_WRAPPED_UDP, CMD_SEND_IP_FRAGMENTED_TCP,
    CMD_SEND_IP_FRAGMENTED_UDP, CMD_SEND_MULTI_DISORDER_TCP, CMD_SEND_ORDERED_TCP_SEGMENTS, CMD_SEND_RAW_IP_PACKET,
    CMD_SEND_SEQOVL_TCP, CMD_SEND_SYN_HIDE_TCP, CMD_SHUTDOWN, CMD_START_NFQWS2, CMD_STOP_NFQWS2,
    DescriptorValidationError, HelperRequest, HelperResponse, RoutedSendParams, validate_request,
};

/// The wire strings the dispatch `match` below has an arm for, in match order.
///
/// Companion to `protocol::COMMAND_DESCRIPTORS` for the descriptor-coverage
/// drift test: every entry here must have a descriptor and vice versa. Update
/// this table whenever a dispatch arm is added or removed.
///
/// Test-only: the production dispatch path uses the match directly; this
/// table exists so a future refactor that adds or removes a dispatch arm
/// without updating the descriptor table fails the drift test.
#[cfg(test)]
pub(crate) const DISPATCH_COMMANDS: &[&str] = &[
    CMD_PROTOCOL_PREFLIGHT,
    CMD_PROBE_CAPABILITIES,
    CMD_SEND_FAKE_TCP,
    CMD_SEND_FAKE_RST,
    CMD_SEND_FLAGGED_TCP_PAYLOAD,
    CMD_SEND_SEQOVL_TCP,
    CMD_SEND_MULTI_DISORDER_TCP,
    CMD_SEND_ORDERED_TCP_SEGMENTS,
    CMD_SEND_IP_FRAGMENTED_TCP,
    CMD_SEND_IP_FRAGMENTED_UDP,
    CMD_SEND_SYN_HIDE_TCP,
    CMD_SEND_ICMP_WRAPPED_UDP,
    CMD_RECV_ICMP_WRAPPED_UDP,
    CMD_SEND_RAW_IP_PACKET,
    CMD_START_NFQWS2,
    CMD_STOP_NFQWS2,
    CMD_NFQWS2_STATUS,
    CMD_SHUTDOWN,
];

pub(crate) struct DispatchOutcome {
    pub(crate) response: protocol::HelperResponse,
    pub(crate) reply_fd: Option<OwnedFd>,
    pub(crate) shutdown_requested: bool,
}

impl DispatchOutcome {
    pub(crate) fn command(response: protocol::HelperResponse, reply_fd: Option<OwnedFd>) -> Self {
        Self { response, reply_fd, shutdown_requested: false }
    }

    pub(crate) fn shutdown(response: protocol::HelperResponse) -> Self {
        Self { response, reply_fd: None, shutdown_requested: true }
    }
}

/// Dispatch a single request against the descriptor-validated command set.
///
/// Order of operations:
///
/// 1. The request protocol version is validated before descriptor lookup or
///    handler dispatch. A stale/unversioned client cannot trigger a privileged
///    side effect.
/// 2. `validate_request` checks the request against the static
///    `CommandDescriptor` table — unknown command, missing inbound fd, extra
///    inbound fd, missing params. On failure the response is the typed
///    error's `Display` form and no per-handler arm runs.
/// 2. On `UnexpectedFd`, `UnknownCommand`, or `MissingParams` failure the
///    owned `received_fd` drops, so an inbound fd attached to a
///    rejected request never leaks across the uid-0 boundary — the
///    pre-validation helper used to silently leak in these paths.
/// 3. On success the per-command match arm dispatches as before. The
///    per-handler `require_fd` / `decode_params` checks remain in place as
///    defence-in-depth.
#[cfg(test)]
pub(crate) fn dispatch_command(request: &HelperRequest, received_fd: Option<OwnedFd>) -> DispatchOutcome {
    dispatch_command_with_backend(request, received_fd, None)
}

pub(crate) fn dispatch_command_with_backend(
    request: &HelperRequest,
    received_fd: Option<OwnedFd>,
    backend: Option<&mut crate::nfqws2::Nfqws2Backend>,
) -> DispatchOutcome {
    if let Err(error) = request.validate_protocol_version() {
        return DispatchOutcome::command(protocol::HelperResponse::error(error.to_string()), None);
    }
    match validate_request(&request.command, received_fd.is_some(), !request.params.is_null()) {
        Ok(_) => {}
        Err(error) => {
            return DispatchOutcome::command(protocol::HelperResponse::error(error.to_string()), None);
        }
    }

    if let Some(fd) = &received_fd
        && let Err(error) = socket_validation::validate_socket_fd(fd.as_fd(), &request.command)
    {
        return DispatchOutcome::command(protocol::HelperResponse::error(error.to_string()), None);
    }

    match request.command.as_str() {
        CMD_PROTOCOL_PREFLIGHT => {
            DispatchOutcome::command(protocol::HelperResponse::success(protocol::bulk_tcp_preflight_data()), None)
        }
        CMD_PROBE_CAPABILITIES => {
            let (response, reply_fd) = capabilities::handle_probe_capabilities();
            DispatchOutcome::command(response, reply_fd)
        }
        CMD_SEND_FAKE_TCP => with_socket::<TcpStream, _>(
            request,
            received_fd,
            "send_fake_tcp requires a stream fd",
            fake_tcp::handle_send_fake_tcp,
        ),
        CMD_SEND_FAKE_RST => with_socket::<TcpStream, _>(
            request,
            received_fd,
            "send_fake_rst requires a stream fd",
            fake_tcp::handle_send_fake_rst,
        ),
        CMD_SEND_FLAGGED_TCP_PAYLOAD => with_socket::<TcpStream, _>(
            request,
            received_fd,
            "send_flagged_tcp_payload requires a stream fd",
            fake_tcp::handle_send_flagged_tcp_payload,
        ),
        CMD_SEND_SEQOVL_TCP => with_socket::<TcpStream, _>(
            request,
            received_fd,
            "send_seqovl_tcp requires a stream fd",
            fake_tcp::handle_send_seqovl_tcp,
        ),
        CMD_SEND_MULTI_DISORDER_TCP => with_socket::<TcpStream, _>(
            request,
            received_fd,
            "send_multi_disorder_tcp requires a stream fd",
            fake_tcp::handle_send_multi_disorder_tcp,
        ),
        CMD_SEND_ORDERED_TCP_SEGMENTS => with_socket::<TcpStream, _>(
            request,
            received_fd,
            "send_ordered_tcp_segments requires a stream fd",
            fake_tcp::handle_send_ordered_tcp_segments,
        ),
        CMD_SEND_IP_FRAGMENTED_TCP => with_socket::<TcpStream, _>(
            request,
            received_fd,
            "send_ip_fragmented_tcp requires a stream fd",
            fragmentation::handle_send_ip_fragmented_tcp,
        ),
        CMD_SEND_IP_FRAGMENTED_UDP => with_socket::<UdpSocket, _>(
            request,
            received_fd,
            "send_ip_fragmented_udp requires a socket fd",
            fragmentation::handle_send_ip_fragmented_udp,
        ),
        CMD_SEND_SYN_HIDE_TCP => routed(request, received_fd, raw_send::handle_send_syn_hide_tcp),
        CMD_SEND_ICMP_WRAPPED_UDP => routed(request, received_fd, raw_send::handle_send_icmp_wrapped_udp),
        CMD_RECV_ICMP_WRAPPED_UDP => without_fd(request, raw_send::handle_recv_icmp_wrapped_udp),
        CMD_SEND_RAW_IP_PACKET => routed(request, received_fd, raw_send::handle_send_raw_ip_packet),
        CMD_START_NFQWS2 | CMD_STOP_NFQWS2 | CMD_NFQWS2_STATUS => {
            let Some(backend) = backend else {
                return DispatchOutcome::command(
                    protocol::HelperResponse::error("nfqws2 backend is unavailable"),
                    None,
                );
            };
            let status = match request.command.as_str() {
                CMD_START_NFQWS2 => {
                    let params = match decode_params(request) {
                        Ok(params) => params,
                        Err(error) => return DispatchOutcome::command(error, None),
                    };
                    backend.start(params)
                }
                CMD_STOP_NFQWS2 => backend.stop(),
                _ => {
                    backend.poll();
                    backend.status()
                }
            };
            let data = match serde_json::to_value(&status) {
                Ok(data) => data,
                Err(error) => {
                    return DispatchOutcome::command(protocol::HelperResponse::error(error.to_string()), None);
                }
            };
            // Lifecycle failures retain their typed state for the app to inspect.
            let mut response = protocol::HelperResponse::success(data);
            if status.capability_error.is_some() && request.command != CMD_NFQWS2_STATUS {
                response.ok = false;
                response.error = status.capability_error;
            }
            DispatchOutcome::command(response, None)
        }
        CMD_SHUTDOWN => {
            if let Some(backend) = backend {
                let status = backend.shut_down();
                if status.cleanup_pending {
                    let data = serde_json::to_value(&status).unwrap_or(serde_json::Value::Null);
                    let mut response =
                        protocol::HelperResponse::error("nfqws2 cleanup is pending; helper remains active");
                    response.data = data;
                    return DispatchOutcome::command(response, None);
                }
            }
            DispatchOutcome::shutdown(HelperResponse::success(serde_json::Value::Null))
        }
        // Unreachable: validate_request above already maps every wire string
        // in DISPATCH_COMMANDS to Ok and every other string to UnknownCommand
        // — kept defensively so a missing arm produces a clear runtime error
        // rather than a `match` non-exhaustiveness compile failure on a
        // string. The drift test `every_dispatch_arm_has_a_descriptor` keeps
        // DISPATCH_COMMANDS in sync.
        other => DispatchOutcome::command(
            protocol::HelperResponse::error(DescriptorValidationError::UnknownCommand(other.to_owned()).to_string()),
            None,
        ),
    }
}

fn decode_params<T>(request: &HelperRequest) -> Result<T, protocol::HelperResponse>
where
    T: serde::de::DeserializeOwned,
{
    serde_json::from_value(request.params.clone())
        .map_err(|error| protocol::HelperResponse::error(format!("invalid params: {error}")))
}

fn require_fd(received_fd: Option<OwnedFd>, error: &'static str) -> Result<OwnedFd, protocol::HelperResponse> {
    received_fd.ok_or_else(|| protocol::HelperResponse::error(error))
}

fn with_socket<S, T>(
    request: &HelperRequest,
    received_fd: Option<OwnedFd>,
    missing_fd_error: &'static str,
    handler: fn(S, T) -> (HelperResponse, Option<OwnedFd>),
) -> DispatchOutcome
where
    S: From<OwnedFd>,
    T: serde::de::DeserializeOwned,
{
    let fd = match require_fd(received_fd, missing_fd_error) {
        Ok(fd) => fd,
        Err(response) => return DispatchOutcome::command(response, None),
    };
    match decode_params(request) {
        Ok(params) => {
            let (response, reply_fd) = handler(S::from(fd), params);
            DispatchOutcome::command(response, reply_fd)
        }
        Err(response) => DispatchOutcome::command(response, None),
    }
}

fn routed<T>(
    request: &HelperRequest,
    received_fd: Option<OwnedFd>,
    handler: fn(T, BorrowedFd<'_>, bool) -> (HelperResponse, Option<OwnedFd>),
) -> DispatchOutcome
where
    T: serde::de::DeserializeOwned,
{
    let route_source = match require_fd(received_fd, "raw send requires a route-source socket") {
        Ok(fd) => fd,
        Err(response) => return DispatchOutcome::command(response, None),
    };
    match decode_params::<RoutedSendParams<T>>(request) {
        Ok(params) => {
            let (response, reply_fd) = handler(params.send, route_source.as_fd(), params.require_route_mark);
            DispatchOutcome::command(response, reply_fd)
        }
        Err(response) => DispatchOutcome::command(response, None),
    }
}

fn without_fd<T>(request: &HelperRequest, handler: fn(T) -> (HelperResponse, Option<OwnedFd>)) -> DispatchOutcome
where
    T: serde::de::DeserializeOwned,
{
    match decode_params(request) {
        Ok(params) => {
            let (response, reply_fd) = handler(params);
            DispatchOutcome::command(response, reply_fd)
        }
        Err(response) => DispatchOutcome::command(response, None),
    }
}

#[cfg(test)]
mod tests {
    use std::io::Read;
    use std::net::{TcpListener, TcpStream};
    use std::os::fd::OwnedFd;
    use std::time::Duration;

    use ripdpi_root_helper_protocol::{
        CMD_PROTOCOL_PREFLIGHT, CMD_SEND_FAKE_RST, CMD_SEND_IP_FRAGMENTED_TCP, COMMAND_DESCRIPTORS, HelperRequest,
        PROTOCOL_VERSION,
    };

    use super::{DISPATCH_COMMANDS, dispatch_command};

    fn request_for(command: &str) -> HelperRequest {
        HelperRequest {
            protocol_version: Some(PROTOCOL_VERSION),
            command: command.to_string(),
            params: serde_json::json!({}),
            session_nonce: None,
        }
    }

    #[test]
    fn stale_protocol_request_is_rejected_before_shutdown_dispatch() {
        let mut request = request_for(ripdpi_root_helper_protocol::CMD_SHUTDOWN);
        request.protocol_version = Some(PROTOCOL_VERSION - 1);

        let outcome = dispatch_command(&request, None);

        assert!(!outcome.response.ok);
        assert!(outcome.response.error.as_deref().is_some_and(|error| error.contains("protocol version mismatch")));
        assert!(!outcome.shutdown_requested);
    }

    /// Every command in the protocol descriptor inventory must resolve to a
    /// real dispatch arm — never the `unknown command` catch-all. Each request
    /// carries empty params and no fd, so fd-requiring handlers stop at the
    /// `require_fd` gate and typed-params handlers stop at `decode_params`,
    /// before any privileged syscall — the test needs no root.
    #[test]
    fn every_command_descriptor_has_a_dispatch_handler() {
        for descriptor in COMMAND_DESCRIPTORS {
            let outcome = dispatch_command(&request_for(descriptor.command), None);
            let error = outcome.response.error.clone().unwrap_or_default();
            assert!(
                !error.starts_with("unknown command"),
                "no dispatch handler for `{}` (response error: {error:?})",
                descriptor.command,
            );
        }
    }

    /// The discriminator the coverage test relies on: an unrecognized command
    /// really does fall through to the `unknown command` catch-all.
    #[test]
    fn unknown_command_falls_through_to_the_catch_all() {
        let outcome = dispatch_command(&request_for("totally_unknown_command_v999"), None);
        let error = outcome.response.error.unwrap_or_default();
        assert!(error.starts_with("unknown command"), "unexpected response for an unknown command: {error:?}");
    }

    #[test]
    fn protocol_preflight_is_a_pure_limits_success() {
        let outcome = dispatch_command(&request_for(CMD_PROTOCOL_PREFLIGHT), None);

        assert!(outcome.response.ok);
        assert_eq!(outcome.response.data, ripdpi_root_helper_protocol::bulk_tcp_preflight_data());
        assert!(outcome.reply_fd.is_none());
        assert!(!outcome.shutdown_requested);
    }

    /// A descriptor that requires an inbound fd must make dispatch reject a
    /// request that arrives without one — this ties the descriptor's
    /// `requires_inbound_fd` flag to the helper's descriptor pre-validator and
    /// the per-handler `require_fd` gate underneath it.
    #[test]
    fn fd_requiring_commands_reject_a_missing_inbound_fd() {
        for descriptor in COMMAND_DESCRIPTORS {
            if !descriptor.requires_inbound_fd {
                continue;
            }
            let outcome = dispatch_command(&request_for(descriptor.command), None);
            assert!(!outcome.response.ok, "{} must fail without an inbound fd", descriptor.command);
            let error = outcome.response.error.unwrap_or_default();
            assert!(error.contains("fd"), "{} should report a missing-fd error, got: {error:?}", descriptor.command,);
        }
    }

    /// A descriptor that does NOT require an inbound fd must reject a request
    /// that arrives with one, instead of silently leaking the descriptor as
    /// the pre-validation dispatch path used to. The validator-side test pins
    /// the typed error; this test pins the helper end-to-end behavior.
    #[test]
    fn non_fd_commands_reject_an_unexpected_inbound_fd() {
        // `/dev/null` is a cheap, side-effect-free, real fd suitable for
        // exercising the SCM_RIGHTS rejection path. The dispatcher drops
        // its owned fd; the test re-opening `/dev/null`
        // never observes a stale descriptor.
        for descriptor in COMMAND_DESCRIPTORS {
            if descriptor.requires_inbound_fd {
                continue;
            }
            let dev_null = std::fs::File::open("/dev/null").expect("open /dev/null");
            let outcome = dispatch_command(&request_for(descriptor.command), Some(OwnedFd::from(dev_null)));
            assert!(!outcome.response.ok, "{} must reject an unexpected inbound fd", descriptor.command);
            let error = outcome.response.error.unwrap_or_default();
            assert!(
                error.contains("does not accept a stream fd"),
                "{} should report an unexpected-fd error, got: {error:?}",
                descriptor.command,
            );
            assert!(outcome.reply_fd.is_none(), "{} must not return a reply fd on rejection", descriptor.command);
        }
    }

    /// Every dispatch arm in `dispatch_command` has a matching descriptor in
    /// `COMMAND_DESCRIPTORS`. Together with
    /// `every_command_descriptor_has_a_dispatch_handler` this is the
    /// bidirectional coverage pin: no orphan dispatch arm, no orphan
    /// descriptor.
    #[test]
    fn every_dispatch_arm_has_a_descriptor() {
        for command in DISPATCH_COMMANDS {
            assert!(
                COMMAND_DESCRIPTORS.iter().any(|descriptor| descriptor.command == *command),
                "dispatch arm `{command}` has no entry in COMMAND_DESCRIPTORS",
            );
        }
        assert_eq!(
            DISPATCH_COMMANDS.len(),
            COMMAND_DESCRIPTORS.len(),
            "DISPATCH_COMMANDS and COMMAND_DESCRIPTORS must be the same size",
        );
    }

    /// A legacy request JSON still decodes so the helper can reject it with a
    /// precise protocol error before any privileged handler runs.
    #[test]
    fn legacy_request_json_without_version_metadata_is_rejected_before_dispatch() {
        let legacy_shutdown = r#"{"command":"shutdown"}"#;
        let request: HelperRequest = serde_json::from_str(legacy_shutdown).expect("legacy shutdown JSON decodes");
        let outcome = dispatch_command(&request, None);
        assert!(!outcome.response.ok, "legacy shutdown request must fail closed");
        assert!(!outcome.shutdown_requested, "legacy shutdown must not request shutdown");
        assert!(outcome.response.error.as_deref().is_some_and(|error| error.contains("missing protocol_version")));

        let legacy_probe = r#"{"command":"probe_capabilities","params":null}"#;
        let request: HelperRequest = serde_json::from_str(legacy_probe).expect("legacy probe JSON decodes");
        let outcome = dispatch_command(&request, None);
        assert!(!outcome.response.ok, "legacy probe_capabilities request must fail closed");
    }

    #[test]
    fn decode_params_failure_closes_inbound_stream_fd() {
        for command in [CMD_SEND_FAKE_RST, CMD_SEND_IP_FRAGMENTED_TCP] {
            let listener = TcpListener::bind("127.0.0.1:0").expect("bind listener");
            let inbound = TcpStream::connect(listener.local_addr().expect("listener address")).expect("connect");
            let (mut peer, _) = listener.accept().expect("accept");
            peer.set_read_timeout(Some(Duration::from_secs(1))).expect("peer timeout");
            let mut request = request_for(command);
            request.params = serde_json::json!("not-a-params-object");

            let outcome = dispatch_command(&request, Some(OwnedFd::from(inbound)));

            assert!(!outcome.response.ok, "{command}: malformed params must produce an error response");
            assert!(outcome.reply_fd.is_none(), "{command}: no reply fd on a decode failure");
            assert!(outcome.response.error.as_deref().is_some_and(|error| error.starts_with("invalid params")));
            assert_eq!(peer.read(&mut [0_u8]).expect("inbound descriptor must close after decode failure"), 0);
        }
    }
}
