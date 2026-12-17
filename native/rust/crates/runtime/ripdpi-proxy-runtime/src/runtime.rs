mod handshake;
mod listeners;
mod probes;
mod relay;
mod routing;
mod state;
mod udp;

use std::io;
use std::sync::Arc;

use ripdpi_proxy_runtime_adapter::model::config::RuntimeConfig;
use ripdpi_ws_transport_port::WsTransport;

pub use self::listeners::{ProxyListener, ProxyRuntimeCleanupReceipt, UnixProxyListener};
use self::listeners::{build_listener, run_proxy_with_listener_internal};
use self::state::RuntimeState;
pub use crate::runtime::state::model::geo::{
    RuntimeGeoDatabaseVersions, RuntimeGeoIpMetadata, load_geo_database_versions, load_geoip_metadata,
    load_runtime_geo_matcher,
};
use ripdpi_proxy_runtime_adapter::model::runtime_api::EmbeddedProxyControl;

pub fn run_proxy(config: RuntimeConfig, ws_transport: Arc<dyn WsTransport>) -> io::Result<()> {
    let listener = create_listener(&config)?;
    run_proxy_with_listener(config, listener, ws_transport)
}

pub fn create_listener(config: &RuntimeConfig) -> io::Result<ProxyListener> {
    validate_proxy_config(config)?;
    build_listener(config)
}

pub fn validate_proxy_config(config: &RuntimeConfig) -> io::Result<()> {
    RuntimeState::validate_runtime_requirements(config)?;
    let _ = RuntimeState::listener_bind_addr(config);
    Ok(())
}

pub fn run_proxy_with_listener(
    config: RuntimeConfig,
    listener: ProxyListener,
    ws_transport: Arc<dyn WsTransport>,
) -> io::Result<()> {
    run_proxy_with_listener_internal(config, listener, None, ws_transport).and_then(ordinary_proxy_result)
}

pub fn run_proxy_with_embedded_control(
    config: RuntimeConfig,
    listener: ProxyListener,
    control: std::sync::Arc<EmbeddedProxyControl>,
    ws_transport: Arc<dyn WsTransport>,
) -> io::Result<()> {
    run_proxy_with_listener_internal(config, listener, Some(control), ws_transport).and_then(ordinary_proxy_result)
}

fn ordinary_proxy_result(receipt: ProxyRuntimeCleanupReceipt) -> io::Result<()> {
    match receipt.poll_error_kind() {
        Some(kind) => Err(io::Error::new(kind, "proxy accept loop failed")),
        None => Ok(()),
    }
}

/// Runs an embedded proxy and returns its terminal worker-cleanup receipt.
pub fn run_proxy_with_embedded_control_receipt(
    config: RuntimeConfig,
    listener: ProxyListener,
    control: std::sync::Arc<EmbeddedProxyControl>,
    ws_transport: Arc<dyn WsTransport>,
) -> io::Result<ProxyRuntimeCleanupReceipt> {
    run_proxy_with_listener_internal(config, listener, Some(control), ws_transport)
}

#[cfg(all(test, not(feature = "loom")))]
mod tests {
    use super::state::ClientSlotGuard;
    use super::{
        ProxyRuntimeCleanupReceipt, create_listener, ordinary_proxy_result, run_proxy_with_embedded_control_receipt,
    };
    use crate::runtime::routing::{advance_route_for_failure, select_route};
    use crate::runtime::state::RuntimeState;
    use crate::runtime::state::model::desync::DesyncSendRequest;
    use crate::sync::{Arc, AtomicUsize};
    use ripdpi_proxy_runtime_adapter::model::config::{
        DETECT_CONNECT, DETECT_HTTP_LOCAT, DesyncGroup, OffsetExpr, RuntimeConfig, TcpChainStep, TcpChainStepKind,
    };
    use ripdpi_proxy_runtime_adapter::model::session::{
        OutboundProgress, ProxyReply, S_ATP_I4, S_ATP_I6, S_CMD_CONN, S_ER_CONN, S_VER5,
    };
    use ripdpi_proxy_runtime_adapter::protocol_payload::{DEFAULT_FAKE_TLS, IS_HTTPS};
    use ripdpi_ws_transport_port::ClientStream;
    use socket2::{Domain, Socket, Type};
    use std::io::{self, Read, Write};
    use std::net::{IpAddr, Ipv4Addr, Ipv6Addr, SocketAddr, TcpListener, TcpStream};
    #[cfg(unix)]
    use std::os::fd::AsRawFd;
    use std::sync::atomic::Ordering;
    use std::sync::mpsc;
    use std::thread;
    use std::time::{Duration, Instant};

    use ripdpi_proxy_runtime_adapter::failure::{ClassifiedFailure, FailureAction, FailureClass, FailureStage};

    pub(super) fn dual_stack_loopback() -> (TcpListener, Socket) {
        for _ in 0..16 {
            let ipv6 = TcpListener::bind((Ipv6Addr::LOCALHOST, 0)).expect("bind IPv6 origin");
            let port = ipv6.local_addr().expect("IPv6 origin address").port();
            let ipv4 = Socket::new(Domain::IPV4, Type::STREAM, None).expect("create IPv4 socket");
            match ipv4.bind(&SocketAddr::from((Ipv4Addr::LOCALHOST, port)).into()) {
                Ok(()) => return (ipv6, ipv4),
                Err(error) if error.kind() == io::ErrorKind::AddrInUse => continue,
                Err(error) => panic!("bind IPv4 origin: {error}"),
            }
        }
        panic!("could not reserve the same loopback port for IPv4 and IPv6");
    }

    fn tcp_listener(config: &RuntimeConfig) -> TcpListener {
        match create_listener(config).expect("create listener") {
            super::ProxyListener::Tcp(listener) => listener,
            super::ProxyListener::Unix(_) => panic!("expected a TCP listener"),
        }
    }

    #[test]
    fn listener_validation_rejects_unauthenticated_lan_and_unsupported_auth_modes() {
        let mut config = RuntimeConfig::default();
        config.network.listen.listen_ip = IpAddr::V4(Ipv4Addr::UNSPECIFIED);
        assert_eq!(super::validate_proxy_config(&config).unwrap_err().kind(), io::ErrorKind::PermissionDenied);

        config.network.listen.auth_token = Some("secret".to_string());
        assert!(super::validate_proxy_config(&config).is_ok());
        config.network.transparent = true;
        assert_eq!(super::validate_proxy_config(&config).unwrap_err().kind(), io::ErrorKind::InvalidInput);
        config.network.transparent = false;
        config.network.shadowsocks = true;
        assert_eq!(super::validate_proxy_config(&config).unwrap_err().kind(), io::ErrorKind::InvalidInput);
    }

    #[test]
    fn programmatic_window_settings_reject_invalid_socket_values() {
        use ripdpi_proxy_runtime_adapter::model::config::WsizeConfig;

        for (window, scale) in [(0, None), (262144, Some(14)), (u32::MAX, None)] {
            let mut config = RuntimeConfig::default();
            config.groups[0].actions.wsize = Some(WsizeConfig { window, scale });
            assert_eq!(super::validate_proxy_config(&config).unwrap_err().kind(), io::ErrorKind::InvalidInput);
        }
        for clamp in [0, i32::MAX as u32 + 1, u32::MAX] {
            let mut config = RuntimeConfig::default();
            config.groups[0].actions.window_clamp = Some(clamp);
            assert_eq!(super::validate_proxy_config(&config).unwrap_err().kind(), io::ErrorKind::InvalidInput);
        }
    }

    #[test]
    fn listener_rejects_unrepresentable_socks5_tokens_before_bind() {
        let occupied = TcpListener::bind((Ipv4Addr::LOCALHOST, 0)).expect("reserve listener address");
        for mixed in [false, true] {
            for token in [String::new(), "t".repeat(256), "é".repeat(128)] {
                let mut config = RuntimeConfig::default();
                config.network.listen.listen_ip = IpAddr::V4(Ipv4Addr::LOCALHOST);
                config.network.listen.listen_port = occupied.local_addr().expect("reserved address").port();
                config.network.listen.auth_token = Some(token.clone());
                config.network.mixed = mixed;

                let err = create_listener(&config).expect_err("invalid token must fail before bind");
                assert_eq!(err.kind(), io::ErrorKind::InvalidInput, "mixed={mixed}, bytes={}", token.len());
                if !token.is_empty() {
                    assert!(!err.to_string().contains(&token), "validation must not expose the token");
                }
            }
        }
    }

    #[test]
    fn listener_authenticates_valid_socks5_token_byte_boundaries() {
        for mixed in [false, true] {
            for token in ["t".to_string(), "t".repeat(255), "é".repeat(127), format!("{}t", "é".repeat(127))] {
                let mut config = RuntimeConfig::default();
                config.network.listen.listen_ip = IpAddr::V4(Ipv4Addr::LOCALHOST);
                config.network.listen.listen_port = 0;
                config.network.listen.auth_token = Some(token.clone());
                config.network.mixed = mixed;
                let listener = tcp_listener(&config);
                listener.set_nonblocking(false).expect("blocking listener");
                let address = listener.local_addr().expect("listener address");
                let worker = thread::spawn(move || {
                    let (client, _) = listener.accept().expect("accept authenticated client");
                    let client = ClientStream::Tcp(client);
                    super::handshake::handle_client(client, &RuntimeState::test(config))
                });
                let mut client = TcpStream::connect(address).expect("connect client");
                client.set_read_timeout(Some(Duration::from_secs(2))).expect("client read deadline");
                client.write_all(&[5, 1, 2]).expect("offer username/password");
                let mut reply = [0; 2];
                client.read_exact(&mut reply).expect("read selected method");
                assert_eq!(reply, [5, 2]);
                let mut request = vec![1, 1, b'u', token.len() as u8];
                request.extend_from_slice(token.as_bytes());
                client.write_all(&request).expect("send literal authentication frame");
                client.read_exact(&mut reply).expect("read authentication result");
                assert_eq!(reply, [1, 0], "mixed={mixed}, bytes={}", token.len());
                drop(client);
                assert_eq!(
                    worker.join().expect("join authentication worker").expect_err("no target request").kind(),
                    io::ErrorKind::UnexpectedEof
                );
            }
        }
    }

    #[test]
    fn listener_preserves_http_only_token_lengths() {
        for token in [String::new(), "t".repeat(256), "é".repeat(128)] {
            let mut config = RuntimeConfig::default();
            config.network.listen.listen_ip = IpAddr::V4(Ipv4Addr::LOCALHOST);
            config.network.listen.listen_port = 0;
            config.network.listen.auth_token = Some(token);
            config.network.http_connect = true;
            create_listener(&config).expect("HTTP-only token length is not restricted by RFC 1929");
        }
    }

    #[test]
    fn prebound_lan_listener_cannot_bypass_auth_validation() {
        let config = RuntimeConfig::default();
        let listener = TcpListener::bind((Ipv4Addr::UNSPECIFIED, 0)).expect("bind LAN listener");
        let err =
            super::run_proxy_with_listener(config, listener.into(), Arc::new(ripdpi_ws_tunnel::TelegramWsTransport))
                .expect_err("prebound LAN listener needs auth");
        assert_eq!(err.kind(), io::ErrorKind::PermissionDenied);
    }

    #[test]
    fn ordinary_api_preserves_poll_error_while_receipt_retains_cleanup_evidence() {
        let receipt =
            ProxyRuntimeCleanupReceipt::clean(false, false, Vec::new(), false, 2, 1, Some(io::ErrorKind::BrokenPipe));

        assert_eq!(receipt.connection_refused_count(), 2);
        assert_eq!(receipt.duplicate_refusal_count(), 1);
        assert_eq!(receipt.poll_error_kind(), Some(io::ErrorKind::BrokenPipe));
        assert_eq!(
            ordinary_proxy_result(receipt).expect_err("ordinary API must keep the poll error").kind(),
            io::ErrorKind::BrokenPipe
        );
    }

    #[cfg(unix)]
    #[test]
    fn create_listener_sets_reuseaddr_on_bound_socket() {
        let mut config = RuntimeConfig::default();
        config.network.listen.listen_ip = IpAddr::V4(Ipv4Addr::LOCALHOST);
        config.network.listen.listen_port = 0;

        let listener = tcp_listener(&config);
        let mut reuseaddr = 0i32;
        let mut len = std::mem::size_of_val(&reuseaddr) as libc::socklen_t;
        // SAFETY: getsockopt is called with a live listener fd, SOL_SOCKET/SO_REUSEADDR,
        // and a correctly sized i32 output buffer plus its socklen_t length.
        let result = unsafe {
            libc::getsockopt(
                listener.as_raw_fd(),
                libc::SOL_SOCKET,
                libc::SO_REUSEADDR,
                (&mut reuseaddr as *mut i32).cast(),
                &mut len,
            )
        };

        assert_eq!(result, 0, "getsockopt(SO_REUSEADDR) failed: {}", std::io::Error::last_os_error());
        assert_ne!(reuseaddr, 0, "listener must set SO_REUSEADDR before bind");
    }

    #[test]
    fn client_slot_guard_enforces_limit_and_releases_slot() {
        let active = Arc::new(AtomicUsize::new(0));

        let guard = ClientSlotGuard::acquire(active.clone(), 1).expect("first slot");
        assert_eq!(active.load(Ordering::Relaxed), 1);
        assert!(ClientSlotGuard::acquire(active.clone(), 1).is_none());

        drop(guard);
        assert_eq!(active.load(Ordering::Relaxed), 0);
        assert!(ClientSlotGuard::acquire(active, 1).is_some());
    }

    #[test]
    fn encode_upstream_socks_connect_encodes_ipv6_targets() {
        let target = SocketAddr::new(IpAddr::V6(Ipv6Addr::LOCALHOST), 8080);
        let encoded = ripdpi_proxy_runtime_adapter::model::session::encode_upstream_socks_connect(target);

        assert_eq!(encoded[..4], [S_VER5, S_CMD_CONN, 0, S_ATP_I6]);
        assert_eq!(&encoded[4..20], &Ipv6Addr::LOCALHOST.octets());
        assert_eq!(&encoded[20..22], &8080u16.to_be_bytes());
    }

    // -- Characterization: protocol reply byte sequences --

    #[test]
    fn socks4_success_reply_byte_sequence() {
        let reply = ProxyReply::socks4(true);
        let bytes = reply.as_bytes();
        assert_eq!(bytes[0], 0x00, "VN must be 0");
        assert_eq!(bytes[1], 0x5a, "CD must be 0x5a (granted)");
        assert_eq!(bytes.len(), 8, "SOCKS4 reply is always 8 bytes");
    }

    #[test]
    fn socks4_failure_reply_byte_sequence() {
        let reply = ProxyReply::socks4(false);
        let bytes = reply.as_bytes();
        assert_eq!(bytes[0], 0x00);
        assert_eq!(bytes[1], 0x5b, "CD must be 0x5b (rejected)");
    }

    #[test]
    fn socks5_success_reply_preserves_bind_address() {
        let addr = SocketAddr::new(IpAddr::V4(Ipv4Addr::new(192, 168, 1, 100)), 8080);
        let reply = ProxyReply::socks5(0, addr);
        let bytes = reply.as_bytes();
        assert_eq!(bytes[0], S_VER5);
        assert_eq!(bytes[1], 0x00, "REP success");
        assert_eq!(bytes[3], S_ATP_I4);
        assert_eq!(&bytes[4..8], &[192, 168, 1, 100]);
        assert_eq!(&bytes[8..10], &8080u16.to_be_bytes());
    }

    #[test]
    fn socks5_error_reply_carries_error_code() {
        let addr = SocketAddr::new(IpAddr::V4(Ipv4Addr::UNSPECIFIED), 0);
        let reply = ProxyReply::socks5(S_ER_CONN, addr);
        let bytes = reply.as_bytes();
        assert_eq!(bytes[1], S_ER_CONN);
    }

    #[test]
    fn http_connect_success_reply_is_200_ok() {
        let reply = ProxyReply::http_connect(true);
        let text = std::str::from_utf8(reply.as_bytes()).expect("utf8");
        assert!(text.starts_with("HTTP/1.1 200 OK\r\n"));
        assert!(text.ends_with("\r\n\r\n"));
    }

    #[test]
    fn http_connect_failure_reply_is_502() {
        let reply = ProxyReply::http_connect(false);
        let text = std::str::from_utf8(reply.as_bytes()).expect("utf8");
        assert!(text.starts_with("HTTP/1.1 502 Bad Gateway\r\n"));
    }

    // -- Characterization: failure classification trigger mapping --

    #[test]
    fn failure_trigger_mask_covers_all_detection_classes() {
        use ripdpi_proxy_runtime_adapter::model::config::{
            DETECT_DNS_TAMPER, DETECT_HTTP_BLOCKPAGE, DETECT_SILENT_DROP, DETECT_TCP_RESET, DETECT_TLS_ALERT,
            DETECT_TLS_HANDSHAKE_FAILURE,
        };

        let cases = [
            (FailureClass::TcpReset, DETECT_TCP_RESET),
            (FailureClass::SilentDrop, DETECT_SILENT_DROP),
            (FailureClass::TlsAlert, DETECT_TLS_ALERT),
            (FailureClass::HttpBlockpage, DETECT_HTTP_BLOCKPAGE),
            (FailureClass::Redirect, DETECT_HTTP_LOCAT),
            (FailureClass::TlsHandshakeFailure, DETECT_TLS_HANDSHAKE_FAILURE),
            (FailureClass::DnsTampering, DETECT_DNS_TAMPER),
            (FailureClass::ConnectFailure, DETECT_CONNECT),
            (FailureClass::StrategyExecutionFailure, DETECT_CONNECT),
        ];

        for (class, expected_mask) in cases {
            let failure =
                ClassifiedFailure::new(class, FailureStage::FirstResponse, FailureAction::RetryWithMatchingGroup, "");
            assert_eq!(
                RuntimeState::failure_trigger_mask(&failure),
                expected_mask,
                "trigger mask mismatch for {class:?}"
            );
        }

        // Classes with zero trigger mask
        for class in [FailureClass::DnsResolutionFailure, FailureClass::QuicBreakage, FailureClass::Unknown] {
            let failure =
                ClassifiedFailure::new(class, FailureStage::FirstResponse, FailureAction::RetryWithMatchingGroup, "");
            assert_eq!(RuntimeState::failure_trigger_mask(&failure), 0, "{class:?} should have zero mask");
        }
    }

    #[test]
    fn failure_penalizes_strategy_for_expected_classes() {
        let penalizing = [
            FailureClass::TcpReset,
            FailureClass::SilentDrop,
            FailureClass::TlsAlert,
            FailureClass::HttpBlockpage,
            FailureClass::Redirect,
            FailureClass::TlsHandshakeFailure,
        ];
        let non_penalizing = [
            FailureClass::DnsTampering,
            FailureClass::ConnectFailure,
            FailureClass::DnsResolutionFailure,
            FailureClass::StrategyExecutionFailure,
            FailureClass::QuicBreakage,
            FailureClass::Unknown,
        ];

        for class in penalizing {
            let failure =
                ClassifiedFailure::new(class, FailureStage::FirstResponse, FailureAction::RetryWithMatchingGroup, "");
            assert!(
                ripdpi_proxy_runtime_adapter::response_triggers::failure_penalizes_strategy(&failure),
                "{class:?} should penalize"
            );
        }
        for class in non_penalizing {
            let failure =
                ClassifiedFailure::new(class, FailureStage::FirstResponse, FailureAction::RetryWithMatchingGroup, "");
            assert!(
                !ripdpi_proxy_runtime_adapter::response_triggers::failure_penalizes_strategy(&failure),
                "{class:?} should not penalize"
            );
        }
    }

    // -----------------------------------------------------------------------
    // CapabilitySkipped routing invariants (slice 2.5 regression)
    // -----------------------------------------------------------------------

    /// Regression (slice 2.5): `FailureClass::CapabilitySkipped` must:
    ///   1. produce zero `failure_trigger_mask` (no wire-visible block signal),
    ///   2. return `false` from `failure_penalizes_strategy` (capability-skipped
    ///      runs must not penalise the strategy in downstream learning), and
    ///   3. serialize to the exact string `"capability_skipped"`.
    ///
    /// This pins the no-penalty contract that slice 2.6 will consume when
    /// excluding capability-skipped runs from strategy learning.
    #[test]
    fn capability_skipped_has_zero_trigger_mask_no_penalty_and_correct_str() {
        let failure = ClassifiedFailure::new(
            FailureClass::CapabilitySkipped,
            FailureStage::FirstWrite,
            FailureAction::RetryWithMatchingGroup,
            "capability unavailable: ttl_write",
        );

        assert_eq!(
            RuntimeState::failure_trigger_mask(&failure),
            0,
            "CapabilitySkipped must not trigger any block-detection signal"
        );
        assert!(
            !ripdpi_proxy_runtime_adapter::response_triggers::failure_penalizes_strategy(&failure),
            "CapabilitySkipped must not penalise the strategy"
        );
        assert_eq!(failure.class.as_str(), "capability_skipped", "CapabilitySkipped string form must be stable");
    }

    #[test]
    fn strategy_execution_failure_advances_to_plain_connect_fallback_and_replays_payload() {
        let listener = TcpListener::bind((Ipv4Addr::LOCALHOST, 0)).expect("bind fixture listener");
        let target = listener.local_addr().expect("listener addr");
        let payload = DEFAULT_FAKE_TLS.to_vec();
        let expected = payload.clone();

        let server = thread::spawn(move || {
            let (mut socket, _) = listener.accept().expect("accept fallback connection");
            let mut received = vec![0u8; expected.len()];
            socket.read_exact(&mut received).expect("read fallback payload");
            received
        });

        let mut primary = DesyncGroup::new(0);
        primary.matches.proto = IS_HTTPS;
        primary.actions.tcp_chain.push(TcpChainStep::new(TcpChainStepKind::Disorder, OffsetExpr::tls_host(1)));

        let mut fallback = DesyncGroup::new(1);
        fallback.matches.detect = DETECT_CONNECT;

        let config = ripdpi_proxy_runtime_adapter::model::config::RuntimeConfig {
            groups: vec![primary, fallback],
            ..ripdpi_proxy_runtime_adapter::model::config::RuntimeConfig::default()
        };
        let state = RuntimeState::test(config.clone());

        let initial = select_route(&state, target, Some(&payload), None, false).expect("initial route");
        assert_eq!(initial.group_index, 0);

        let failure = ClassifiedFailure::new(
            FailureClass::StrategyExecutionFailure,
            FailureStage::FirstWrite,
            FailureAction::RetryWithMatchingGroup,
            "desync action=set_ttl: Invalid argument (os error 22)",
        )
        .with_tag("action", "set_ttl")
        .with_tag("errno", libc::EINVAL.to_string());
        let next = advance_route_for_failure(&state, target, &initial, None, Some(&payload), &failure, None, None)
            .expect("advance route")
            .expect("fallback route");
        assert_eq!(next.group_index, 1);

        let mut upstream = TcpStream::connect(target).expect("connect fallback upstream");
        let progress = OutboundProgress {
            round: 1,
            payload_size: payload.len(),
            stream_start: 0,
            stream_end: payload.len().saturating_sub(1),
        };
        state
            .send_tcp_desync_payload(
                &mut upstream,
                DesyncSendRequest {
                    fake_ttl_attempt: None,
                    evolution_attempt: None,
                    lua_flow: None,
                    group_index: next.group_index,
                    group_override: None,
                    payload: &payload,
                    progress,
                    host: Some("example.org"),
                    target,
                },
            )
            .expect("send via fallback group");

        assert_eq!(server.join().expect("join fallback server"), payload);
    }

    #[test]
    fn connect_socket_respects_timeout() {
        use super::routing::connect_socket;
        use std::time::{Duration, Instant};

        // 192.0.2.1 is RFC 5737 TEST-NET-1 — guaranteed non-routable.
        let target = SocketAddr::new(IpAddr::V4(Ipv4Addr::new(192, 0, 2, 1)), 80);
        let timeout = Duration::from_secs(1);
        let start = Instant::now();

        let result = connect_socket(target, IpAddr::V4(Ipv4Addr::UNSPECIFIED), None, false, Some(timeout));
        let elapsed = start.elapsed();

        assert!(result.is_err(), "connect to TEST-NET should fail");
        assert!(elapsed < Duration::from_secs(5), "connect should respect the 1s timeout, but took {elapsed:?}");
    }

    #[test]
    fn blocking_upstream_relay_is_force_closed_and_joined_before_runtime_returns() {
        let upstream_listener = TcpListener::bind((Ipv4Addr::LOCALHOST, 0)).expect("bind upstream");
        let target = upstream_listener.local_addr().expect("upstream address");
        let (accepted_tx, accepted_rx) = mpsc::channel();
        let upstream_worker = thread::spawn(move || {
            let (mut upstream, _) = upstream_listener.accept().expect("accept upstream connection");
            accepted_tx.send(()).expect("signal upstream accepted");
            upstream.set_read_timeout(Some(Duration::from_secs(6))).expect("set upstream timeout");
            let mut byte = [0_u8; 1];
            let _ = upstream.read(&mut byte);
        });

        let mut config = RuntimeConfig::default();
        config.network.listen.listen_ip = IpAddr::V4(Ipv4Addr::LOCALHOST);
        config.network.listen.listen_port = 0;
        let listener = create_listener(&config).expect("create proxy listener");
        let proxy_addr = listener.local_addr().expect("proxy address");
        let control = Arc::new(ripdpi_proxy_runtime_adapter::model::runtime_api::EmbeddedProxyControl::new(None));
        let worker_control = control.clone();
        let proxy = thread::spawn(move || {
            run_proxy_with_embedded_control_receipt(
                config,
                listener,
                worker_control,
                Arc::new(ripdpi_ws_tunnel::TelegramWsTransport),
            )
        });

        let mut client = TcpStream::connect(proxy_addr).expect("connect proxy");
        client.write_all(&[5, 1, 0]).expect("send SOCKS greeting");
        let mut greeting = [0_u8; 2];
        client.read_exact(&mut greeting).expect("read SOCKS greeting");
        assert_eq!(greeting, [5, 0]);
        client
            .write_all(&[5, 1, 0, 1, 127, 0, 0, 1, (target.port() >> 8) as u8, target.port() as u8])
            .expect("send SOCKS connect");
        let mut reply = [0_u8; 10];
        client.read_exact(&mut reply).expect("read SOCKS connect reply");
        assert_eq!(reply[1], 0, "upstream must be connected before shutdown");
        accepted_rx.recv_timeout(Duration::from_secs(2)).expect("upstream relay accepted");

        let started = Instant::now();
        control.request_shutdown();
        let receipt = proxy.join().expect("join proxy").expect("proxy shutdown");

        assert!(started.elapsed() < Duration::from_secs(5), "forced cleanup must remain bounded");
        assert!(receipt.forced_abort(), "hung relay must be reported as forced abort");
        upstream_worker.join().expect("upstream worker joined");
    }
}
