mod absolute_domain;
mod address_selection;
mod auth_correlation;
mod http_header_limits;
mod policy_reply;
mod socks4_boundary;
mod socks4_family;
mod socks4_limits;
mod udp_feedback;
mod upstream_reply;

use super::protocol_io::*;
use crate::negotiation::RuntimeClientRequest;
use crate::runtime::state::RuntimeState;
use local_network_fixture::{FixtureConfig, FixtureStack};
use ripdpi_proxy_runtime_adapter::model::config::{DesyncGroup, RuntimeConfig};
use ripdpi_proxy_runtime_adapter::model::protocol_auth::validate_http_proxy_auth;
use ripdpi_proxy_runtime_adapter::model::proxy_config::{ProxyEncryptedDnsContext, ProxyRuntimeContext};
use ripdpi_proxy_runtime_adapter::model::session::{
    ProxyReply, S_ATP_I4, S_ATP_I6, S_CMD_AUDP, S_CMD_CONN, S_ER_DENY, S_VER4, S_VER5, S4_OK,
};
use ripdpi_proxy_runtime_adapter::platform::listener as listener_platform;
use ripdpi_ws_transport_port::{ClientPeer, ClientStream};
use std::io::{ErrorKind, Read, Write};
use std::net::{IpAddr, Ipv4Addr, Shutdown, SocketAddr, TcpListener, TcpStream};
use std::os::unix::net::UnixStream;
use std::thread;
use std::time::{Duration, Instant};

fn test_deadline() -> Instant {
    Instant::now() + Duration::from_secs(5)
}

fn connected_pair() -> (TcpStream, ClientStream) {
    let listener = TcpListener::bind((Ipv4Addr::LOCALHOST, 0)).expect("bind listener");
    let addr = listener.local_addr().expect("listener addr");
    let client = TcpStream::connect(addr).expect("connect client");
    let (server, _) = listener.accept().expect("accept client");
    (client, ClientStream::Tcp(server))
}

fn runtime_state(config: RuntimeConfig) -> RuntimeState {
    runtime_state_with_context(config, None)
}

fn runtime_state_with_context(config: RuntimeConfig, runtime_context: Option<ProxyRuntimeContext>) -> RuntimeState {
    RuntimeState::test_with_context(config, runtime_context)
}

fn resolve_ip_literal(host: &str) -> Option<SocketAddr> {
    host.parse::<IpAddr>().ok().map(|ip| SocketAddr::new(ip, 0))
}

fn fixture_runtime_context(dns_http_port: u16) -> ProxyRuntimeContext {
    ProxyRuntimeContext {
        encrypted_dns: Some(ProxyEncryptedDnsContext {
            resolver_id: Some("fixture-doh".to_string()),
            protocol: "doh".to_string(),
            host: "127.0.0.1".to_string(),
            port: dns_http_port,
            tls_server_name: None,
            bootstrap_ips: vec!["127.0.0.1".to_string()],
            doh_url: Some(format!("http://127.0.0.1:{dns_http_port}/dns-query")),
            dnscrypt_provider_name: None,
            dnscrypt_public_key: None,
        }),
        protect_path: None,
        preferred_edges: std::collections::BTreeMap::default(),
        direct_path_capabilities: Vec::new(),
        morph_policy: None,
        connection_concurrency: None,
        strategy_chain_yaml: None,
        lua_script_base_dir: None,
    }
}

fn dynamic_fixture_config() -> FixtureConfig {
    FixtureConfig {
        tcp_echo_port: 0,
        udp_echo_port: 0,
        tls_echo_port: 0,
        dns_udp_port: 0,
        dns_http_port: 0,
        dns_dot_port: 0,
        dns_dnscrypt_port: 0,
        dns_doq_port: 0,
        dns_odoh_proxy_port: 0,
        dns_odoh_target_port: 0,
        socks5_port: 0,
        control_port: 0,
        ..FixtureConfig::default()
    }
}

#[test]
fn owned_stack_required_maps_to_socks5_ruleset_denied() {
    let (mut reader, mut writer) = connected_pair();
    reader.set_read_timeout(Some(Duration::from_secs(1))).expect("set read timeout");

    let error = super::handle_socks5_connect_error(
        &mut writer,
        super::connect_relay::ConnectRelayError::owned_stack_required(),
    )
    .expect_err("owned-stack-only rejection must remain an error");

    let mut reply = [0_u8; 10];
    reader.read_exact(&mut reply).expect("read SOCKS5 rejection");
    assert_eq!(reply[1], S_ER_DENY);
    assert_eq!(error.kind(), ErrorKind::PermissionDenied);
}

#[test]
fn owned_stack_required_maps_to_http_forbidden_with_reason() {
    let (mut reader, mut writer) = connected_pair();
    reader.set_read_timeout(Some(Duration::from_secs(1))).expect("set read timeout");

    let error =
        super::handle_http_connect_error(&mut writer, super::connect_relay::ConnectRelayError::owned_stack_required())
            .expect_err("owned-stack-only rejection must remain an error");

    let mut buffer = [0_u8; 160];
    let count = reader.read(&mut buffer).expect("read HTTP rejection");
    let reply = std::str::from_utf8(&buffer[..count]).expect("HTTP rejection is UTF-8");
    assert!(reply.starts_with("HTTP/1.1 403 Forbidden\r\n"), "unexpected response: {reply:?}");
    assert!(reply.contains("X-RIPDPI-Reason: OWNED_STACK_REQUIRED\r\n"));
    assert!(reply.ends_with("Content-Length: 0\r\n\r\n"));
    assert_eq!(error.kind(), ErrorKind::PermissionDenied);
}

#[test]
fn read_socks5_request_reads_domain_target() {
    let (mut writer, mut reader) = connected_pair();
    let request =
        [S_VER5, S_CMD_CONN, 0, 0x03, 11, b'e', b'x', b'a', b'm', b'p', b'l', b'e', b'.', b'c', b'o', b'm', 0x01, 0xbb];
    writer.write_all(&request).expect("write socks5 request");

    assert_eq!(read_socks5_request(&mut reader, test_deadline()).expect("read socks5 request"), request);
}

#[test]
fn socks5_udp_associate_preserves_declared_client_endpoint() {
    let state = runtime_state(RuntimeConfig::default());
    let request = [S_VER5, S_CMD_AUDP, 0, S_ATP_I4, 127, 0, 0, 1, 0x12, 0x34];
    let parsed =
        state.handshake.parse_socks5_client_request(&request, resolve_ip_literal).expect("parse UDP associate");
    assert_eq!(parsed, RuntimeClientRequest::Socks5UdpAssociate(SocketAddr::from(([127, 0, 0, 1], 0x1234))));
}

#[test]
fn read_http_connect_request_reads_delimiter_split_across_chunks() {
    let (mut writer, mut reader) = connected_pair();
    let mut request = b"CONNECT example.com:443 HTTP/1.1\r\n".to_vec();
    let padding_len = 510usize.checked_sub(request.len()).expect("request prefix fits in first chunk");
    request.extend(vec![b'A'; padding_len]);
    request.extend_from_slice(b"\r\n\r\n");
    writer.write_all(&request).expect("write http connect request");

    assert_eq!(
        read_http_connect_request(&mut reader, test_deadline()).expect("read http connect request"),
        Some(request)
    );
}

#[test]
fn read_http_connect_request_enforces_total_deadline_against_trickled_bytes() {
    let (mut writer, mut reader) = connected_pair();
    // Each read arrives well inside any per-read timeout; only an absolute
    // deadline can stop this peer.
    let trickle = thread::spawn(move || {
        for byte in b"CONNECT example.com:443 HTTP/1.1\r\n" {
            if writer.write_all(&[*byte]).is_err() {
                return;
            }
            thread::sleep(Duration::from_millis(60));
        }
    });
    let started = Instant::now();
    let err = read_http_connect_request(&mut reader, Instant::now() + Duration::from_millis(400))
        .expect_err("a trickling peer must hit the total deadline");
    assert_eq!(err.kind(), ErrorKind::TimedOut, "unexpected error: {err}");
    assert!(started.elapsed() < Duration::from_millis(1500), "deadline overran: {:?}", started.elapsed());
    drop(reader);
    trickle.join().expect("trickle thread");
}

#[test]
fn handshake_readers_report_a_silent_peer_as_timed_out() {
    let (_writer, mut reader) = connected_pair();
    // The socket timeout fires inside the read, which the OS reports as
    // WouldBlock; the reader must surface the deadline kind instead.
    let err = read_socks5_request(&mut reader, Instant::now() + Duration::from_millis(100))
        .expect_err("a silent peer must hit the deadline");
    assert_eq!(err.kind(), ErrorKind::TimedOut, "unexpected error: {err}");
    let err = read_http_connect_request(&mut reader, Instant::now() + Duration::from_millis(100))
        .expect_err("a silent peer must hit the deadline");
    assert_eq!(err.kind(), ErrorKind::TimedOut, "unexpected error: {err}");
}

#[test]
fn read_socks4_request_enforces_total_deadline_against_trickled_bytes() {
    let (mut writer, mut reader) = connected_pair();
    let trickle = thread::spawn(move || {
        for byte in [0x01u8, 0x00, 0x50, 0x7f, 0, 0, 1, b'u', b's', b'e', b'r'] {
            if writer.write_all(&[byte]).is_err() {
                return;
            }
            thread::sleep(Duration::from_millis(60));
        }
    });
    let started = Instant::now();
    let err = read_socks4_request(&mut reader, 0x04, Instant::now() + Duration::from_millis(300))
        .expect_err("a trickling peer must hit the total deadline");
    assert_eq!(err.kind(), ErrorKind::TimedOut, "unexpected error: {err}");
    assert!(started.elapsed() < Duration::from_millis(1500), "deadline overran: {:?}", started.elapsed());
    drop(reader);
    trickle.join().expect("trickle thread");
}

#[test]
fn read_http_connect_request_preserves_early_tunnel_data() {
    let (mut writer, mut reader) = connected_pair();
    reader.set_read_timeout(Some(Duration::from_secs(1))).expect("read timeout");
    let request = b"CONNECT example.com:443 HTTP/1.1\r\n\r\n";
    writer.write_all(&[request.as_slice(), b"early-data"].concat()).expect("write request and data");
    assert_eq!(
        read_http_connect_request(&mut reader, test_deadline()).expect("read request").as_deref(),
        Some(request.as_slice())
    );
    let mut data = [0; 10];
    reader.read_exact(&mut data).expect("read early data");
    assert_eq!(&data, b"early-data");
}

#[test]
fn parse_shadowsocks_target_handles_ipv4_and_resolved_domain_targets() {
    let config = RuntimeConfig::default();
    let state = runtime_state(config);
    let ipv4_packet = [S_ATP_I4, 127, 0, 0, 1, 0x01, 0xbb];
    let (ipv4_target, ipv4_header_len) = state
        .handshake
        .parse_shadowsocks_target(&ipv4_packet, resolve_ip_literal)
        .expect("valid IPv4")
        .expect("parse ipv4 target");
    assert_eq!(ipv4_target.addr, SocketAddr::new(IpAddr::V4(Ipv4Addr::LOCALHOST), 443));
    assert_eq!(ipv4_target.host, None);
    assert_eq!(ipv4_header_len, ipv4_packet.len());

    let domain_packet = [0x03, 9, b'1', b'2', b'7', b'.', b'0', b'.', b'0', b'.', b'1', 0x00, 0x50];
    let (domain_target, domain_header_len) = state
        .handshake
        .parse_shadowsocks_target(&domain_packet, resolve_ip_literal)
        .expect("valid domain")
        .expect("parse domain target");
    assert_eq!(domain_target.addr, SocketAddr::new(IpAddr::V4(Ipv4Addr::LOCALHOST), 80));
    assert_eq!(domain_target.host.as_deref(), Some("127.0.0.1"));
    assert_eq!(domain_header_len, domain_packet.len());
}

#[test]
fn parse_shadowsocks_target_respects_ipv6_and_resolve_flags() {
    let mut config = RuntimeConfig::default();
    config.network.ipv6 = false;
    config.network.resolve = false;
    let state = runtime_state(config);
    let ipv6_packet = [S_ATP_I6, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 1, 0, 53];
    let domain_packet = [0x03, 9, b'1', b'2', b'7', b'.', b'0', b'.', b'0', b'.', b'1', 0, 80];

    assert!(state.handshake.parse_shadowsocks_target(&ipv6_packet, resolve_ip_literal).is_err());
    assert!(state.handshake.parse_shadowsocks_target(&domain_packet, resolve_ip_literal).is_err());
}

#[test]
fn read_shadowsocks_request_returns_fragmented_target_and_first_payload() {
    let config = RuntimeConfig::default();
    let state = runtime_state(config);
    let (mut writer, mut reader) = connected_pair();
    let payload = b"GET / HTTP/1.1\r\n\r\n";

    writer.write_all(&[127, 0]).expect("write first fragment");
    writer.write_all(&[0, 1, 0x01, 0xbb]).expect("write second fragment");
    writer.write_all(payload).expect("write first payload");
    reader.set_read_timeout(Some(Duration::from_secs(1))).expect("read timeout");

    let target = read_shadowsocks_request(&mut reader, S_ATP_I4, &state, resolve_ip_literal, test_deadline())
        .expect("read shadowsocks request");

    assert_eq!(target.addr, SocketAddr::new(IpAddr::V4(Ipv4Addr::LOCALHOST), 443));
    let mut remaining = vec![0; payload.len()];
    reader.read_exact(&mut remaining).expect("read remaining payload");
    assert_eq!(remaining, payload);
}

#[test]
fn read_shadowsocks_request_reports_eof_before_complete_target() {
    let config = RuntimeConfig::default();
    let state = runtime_state(config);
    let (writer, mut reader) = connected_pair();
    drop(writer);

    let err = read_shadowsocks_request(&mut reader, 0x03, &state, resolve_ip_literal, test_deadline())
        .expect_err("expected eof");

    assert_eq!(err.kind(), ErrorKind::UnexpectedEof);
}

#[test]
fn raw_terminal_errors_do_not_wait_for_payload_or_fin() {
    let mut config = RuntimeConfig::default();
    config.network.ipv6 = false;
    let state = runtime_state(config);
    for (atyp, tail) in [(0x7f, &[][..]), (0x04, &[][..]), (0x03, &[0][..]), (0x03, &b"\x03bad\x01\xbb"[..])] {
        let (mut peer, mut reader) = connected_pair();
        peer.write_all(tail).expect("address bytes");
        let err =
            read_shadowsocks_request(&mut reader, atyp, &state, |_| None, Instant::now() + Duration::from_millis(200))
                .expect_err("known invalid or unresolved address");
        assert_eq!(err.kind(), ErrorKind::InvalidData);
    }
}

#[test]
fn domain_protocols_resolve_through_encrypted_dns_runtime_context() {
    let stack = FixtureStack::start(dynamic_fixture_config()).expect("start fixture");
    let runtime_context = fixture_runtime_context(stack.manifest().dns_http_port);
    let state = runtime_state_with_context(RuntimeConfig::default(), Some(runtime_context));
    let resolver = |host: &str| state.resolve_handshake_name(host, test_deadline());
    let expected_ip = stack.manifest().dns_answer_ipv4.parse::<IpAddr>().expect("fixture ip");

    let socks4_request = [
        0x04, 0x01, 0x01, 0xbb, 0, 0, 0, 1, 0, b'f', b'i', b'x', b't', b'u', b'r', b'e', b'.', b't', b'e', b's', b't',
        0,
    ];
    let RuntimeClientRequest::Socks4Connect(socks4_target) =
        state.handshake.parse_socks4_client_request(&socks4_request, resolver).expect("parse socks4 request")
    else {
        panic!("expected SOCKS4 connect request");
    };
    assert_eq!(socks4_target.addr.ip(), expected_ip);

    let socks5_request = [
        S_VER5, S_CMD_CONN, 0, 0x03, 12, b'f', b'i', b'x', b't', b'u', b'r', b'e', b'.', b't', b'e', b's', b't', 0x01,
        0xbb,
    ];
    let RuntimeClientRequest::Socks5Connect(socks5_target) =
        state.handshake.parse_socks5_client_request(&socks5_request, resolver).expect("parse socks5 request")
    else {
        panic!("expected SOCKS5 connect request");
    };
    assert_eq!(socks5_target.addr.ip(), expected_ip);

    let http_request = b"CONNECT fixture.test:443 HTTP/1.1\r\nHost: fixture.test:443\r\n\r\n";
    let RuntimeClientRequest::HttpConnect(http_target) = crate::negotiation::parse_http_connect_client_request(
        super::HttpConnectHead::parse(http_request).expect("HTTP head"),
        resolver,
    )
    .expect("parse http connect request") else {
        panic!("expected HTTP CONNECT request");
    };
    assert_eq!(http_target.addr.ip(), expected_ip);

    let shadowsocks_request = [0x03, 12, b'f', b'i', b'x', b't', b'u', b'r', b'e', b'.', b't', b'e', b's', b't', 0, 80];
    let (shadowsocks_target, header_len) = state
        .handshake
        .parse_shadowsocks_target(&shadowsocks_request, resolver)
        .expect("valid target")
        .expect("parse shadowsocks target");
    assert_eq!(shadowsocks_target.addr.ip(), expected_ip);
    assert_eq!(shadowsocks_target.host.as_deref(), Some("fixture.test"));
    assert_eq!(header_len, shadowsocks_request.len());
}

#[test]
fn localhost_resolves_to_loopback_without_runtime_context() {
    let mut config = RuntimeConfig::default();
    config.network.resolve = false;
    config.network.ipv6 = false;
    let state = runtime_state(config);

    assert_eq!(
        state.resolve_handshake_name("localhost", test_deadline()),
        Some(SocketAddr::new(IpAddr::V4(Ipv4Addr::LOCALHOST), 0))
    );
}

#[test]
fn localhost_prefers_ipv6_loopback_when_enabled() {
    let mut config = RuntimeConfig::default();
    config.network.resolve = false;
    config.network.ipv6 = true;
    let state = runtime_state(config);

    assert_eq!(
        state.resolve_handshake_name("LOCALHOST.", test_deadline()),
        Some(SocketAddr::new(IpAddr::V6(std::net::Ipv6Addr::LOCALHOST), 0))
    );
}

#[test]
fn handle_client_sends_socks5_failure_reply_when_upstream_connect_fails() {
    let probe = TcpListener::bind((Ipv4Addr::LOCALHOST, 0)).expect("bind probe listener");
    let target = probe.local_addr().expect("probe addr");
    drop(probe);

    let mut config = RuntimeConfig { groups: vec![DesyncGroup::new(0)], ..Default::default() };
    config.network.resolve = false;
    let state = runtime_state(config);
    let (mut client, server) = connected_pair();
    client.set_read_timeout(Some(Duration::from_secs(1))).expect("set read timeout");

    let mut request = vec![S_VER5, 1, 0];
    request.extend([S_VER5, S_CMD_CONN, 0, S_ATP_I4]);
    request.extend_from_slice(&Ipv4Addr::LOCALHOST.octets());
    request.extend_from_slice(&target.port().to_be_bytes());
    client.write_all(&request).expect("write socks5 connect request");

    let err = super::handle_client(server, &state).expect_err("upstream connect should fail");
    assert!(
        matches!(
            err.kind(),
            std::io::ErrorKind::ConnectionRefused | std::io::ErrorKind::ConnectionReset | std::io::ErrorKind::TimedOut
        ),
        "unexpected connect failure kind: {err}"
    );

    let mut auth = [0u8; 2];
    client.read_exact(&mut auth).expect("read socks5 auth reply");
    assert_eq!(auth, [S_VER5, 0]);

    let mut failure = [0u8; 10];
    client.read_exact(&mut failure).expect("read socks5 failure reply");
    assert_eq!(failure[0], S_VER5);
    // The SOCKS5 reply code must mirror the actual connect-failure kind per
    // RFC 1928 §6 (e.g. ConnectionRefused -> 0x05), not a hard-coded generic
    // failure — the accepted kinds above map to distinct REP codes.
    assert_eq!(failure[1], crate::socks::socks5_reply_code_for_kind(err.kind()));
}

#[test]
fn handle_client_relays_successful_socks5_connect_flow() {
    let upstream = TcpListener::bind((Ipv4Addr::LOCALHOST, 0)).expect("bind upstream listener");
    let target = upstream.local_addr().expect("upstream addr");
    let upstream_thread = thread::spawn(move || {
        let (mut stream, _) = upstream.accept().expect("accept upstream");
        let mut request = [0u8; 4];
        stream.read_exact(&mut request).expect("read upstream payload");
        assert_eq!(&request, b"ping");
        stream.write_all(b"pong").expect("write upstream response");
        let _ = stream.shutdown(Shutdown::Both);
    });

    let mut config = RuntimeConfig { groups: vec![DesyncGroup::new(0)], ..Default::default() };
    config.network.resolve = false;
    let state = runtime_state(config);
    let (mut client, server) = connected_pair();
    client.set_read_timeout(Some(Duration::from_secs(2))).expect("set client timeout");
    let proxy_thread = thread::spawn(move || super::handle_client(server, &state));

    let mut request = vec![S_VER5, 1, 0];
    request.extend([S_VER5, S_CMD_CONN, 0, S_ATP_I4]);
    request.extend_from_slice(&Ipv4Addr::LOCALHOST.octets());
    request.extend_from_slice(&target.port().to_be_bytes());
    request.extend_from_slice(b"ping");
    client.write_all(&request).expect("write socks5 connect request");
    client.shutdown(Shutdown::Write).expect("finish client write side");

    let mut auth = [0u8; 2];
    client.read_exact(&mut auth).expect("read socks5 auth reply");
    assert_eq!(auth, [S_VER5, 0]);
    let mut success = [0u8; 10];
    client.read_exact(&mut success).expect("read socks5 success reply");
    assert_eq!(success[0], S_VER5);
    assert_eq!(success[1], 0);
    let mut response = [0u8; 4];
    client.read_exact(&mut response).expect("read relayed response");
    assert_eq!(&response, b"pong");

    upstream_thread.join().expect("upstream thread finished");
    proxy_thread.join().expect("proxy thread finished").expect("proxy flow succeeds");
}

#[test]
fn handle_client_relays_successful_socks5_connect_flow_for_a_unix_client() {
    let upstream = TcpListener::bind((Ipv4Addr::LOCALHOST, 0)).expect("bind upstream listener");
    let target = upstream.local_addr().expect("upstream addr");
    let upstream_thread = thread::spawn(move || {
        let (mut stream, _) = upstream.accept().expect("accept upstream");
        let mut request = [0u8; 4];
        stream.read_exact(&mut request).expect("read upstream payload");
        assert_eq!(&request, b"ping");
        stream.write_all(b"pong").expect("write upstream response");
        let _ = stream.shutdown(Shutdown::Both);
    });

    let mut config = RuntimeConfig { groups: vec![DesyncGroup::new(0)], ..Default::default() };
    config.network.resolve = false;
    let state = runtime_state(config);
    let (mut client, server) = UnixStream::pair().expect("unix pair");
    client.set_read_timeout(Some(Duration::from_secs(2))).expect("set client timeout");
    let proxy_thread = thread::spawn(move || super::handle_client(ClientStream::Unix(server), &state));

    let mut request = vec![S_VER5, 1, 0];
    request.extend([S_VER5, S_CMD_CONN, 0, S_ATP_I4]);
    request.extend_from_slice(&Ipv4Addr::LOCALHOST.octets());
    request.extend_from_slice(&target.port().to_be_bytes());
    request.extend_from_slice(b"ping");
    client.write_all(&request).expect("write socks5 connect request");
    client.shutdown(Shutdown::Write).expect("finish client write side");

    let mut auth = [0u8; 2];
    client.read_exact(&mut auth).expect("read socks5 auth reply");
    assert_eq!(auth, [S_VER5, 0]);
    let mut success = [0u8; 10];
    client.read_exact(&mut success).expect("read socks5 success reply");
    assert_eq!(success[0], S_VER5);
    assert_eq!(success[1], 0);
    let mut response = [0u8; 4];
    client.read_exact(&mut response).expect("read relayed response");
    assert_eq!(&response, b"pong");

    upstream_thread.join().expect("upstream thread finished");
    proxy_thread.join().expect("proxy thread finished").expect("proxy flow succeeds");
}

#[test]
fn handle_client_refuses_socks5_udp_associate_for_a_unix_client() {
    let state = runtime_state(RuntimeConfig::default());
    let (mut client, server) = UnixStream::pair().expect("unix pair");
    client.set_read_timeout(Some(Duration::from_secs(2))).expect("set client timeout");
    let proxy_thread = thread::spawn(move || super::handle_client(ClientStream::Unix(server), &state));

    let mut request = vec![S_VER5, 1, 0];
    request.extend([S_VER5, S_CMD_AUDP, 0, S_ATP_I4, 0, 0, 0, 0, 0, 0]);
    client.write_all(&request).expect("write udp associate request");

    let mut reply = [0u8; 12];
    client.read_exact(&mut reply).expect("read auth and command replies");
    assert_eq!(reply[..2], [S_VER5, 0]);
    assert_eq!(reply[2], S_VER5);
    assert_eq!(reply[3], ripdpi_proxy_runtime_adapter::model::session::S_ER_CMD);
    proxy_thread.join().expect("proxy thread finished").expect("refusal is a protocol reply");
}

#[test]
fn handle_client_rejects_socks4_when_auth_required() {
    let mut config = RuntimeConfig::default();
    config.network.listen.auth_token = Some("secret".to_string());
    let state = runtime_state(config);
    let (mut client, server) = connected_pair();
    client.write_all(&[S_VER4]).expect("write SOCKS4 version");

    let err = super::handle_client(server, &state).expect_err("SOCKS4 has no token authentication");
    assert_eq!(err.kind(), ErrorKind::PermissionDenied);
    let mut reply = [0u8; 8];
    client.read_exact(&mut reply).expect("read SOCKS4 rejection");
    assert_eq!(reply, ProxyReply::socks4(false).as_bytes());
}

#[test]
fn handle_client_relays_successful_socks4_connect_flow() {
    let upstream = TcpListener::bind((Ipv4Addr::LOCALHOST, 0)).expect("bind upstream listener");
    let target = upstream.local_addr().expect("upstream addr");
    let upstream_thread = thread::spawn(move || {
        let (mut stream, _) = upstream.accept().expect("accept upstream");
        let mut request = [0u8; 4];
        stream.read_exact(&mut request).expect("read upstream payload");
        assert_eq!(&request, b"ping");
        stream.write_all(b"pong").expect("write upstream response");
        let _ = stream.shutdown(Shutdown::Both);
    });

    let mut config = RuntimeConfig { groups: vec![DesyncGroup::new(0)], ..Default::default() };
    config.network.resolve = false;
    let state = runtime_state(config);
    let (mut client, server) = connected_pair();
    client.set_read_timeout(Some(Duration::from_secs(2))).expect("set client timeout");
    let proxy_thread = thread::spawn(move || super::handle_client(server, &state));

    let mut request = vec![S_VER4, S_CMD_CONN];
    request.extend_from_slice(&target.port().to_be_bytes());
    request.extend_from_slice(&Ipv4Addr::LOCALHOST.octets());
    request.push(0);
    request.extend_from_slice(b"ping");
    client.write_all(&request).expect("write socks4 connect request");
    client.shutdown(Shutdown::Write).expect("finish client write side");

    let mut success = [0u8; 8];
    client.read_exact(&mut success).expect("read socks4 success reply");
    assert_eq!(success[1], S4_OK);
    let mut response = [0u8; 4];
    client.read_exact(&mut response).expect("read relayed response");
    assert_eq!(&response, b"pong");

    upstream_thread.join().expect("upstream thread finished");
    proxy_thread.join().expect("proxy thread finished").expect("proxy flow succeeds");
}

#[test]
fn handle_client_rejects_unsupported_byte_prefixed_protocol() {
    let state = runtime_state(RuntimeConfig::default());
    let (mut client, server) = connected_pair();
    client.write_all(&[0x99]).expect("write unsupported protocol byte");

    let err = super::handle_client(server, &state).expect_err("unsupported protocol should fail");

    assert_eq!(err.kind(), ErrorKind::InvalidData);
}

#[test]
fn handle_client_sends_socks5_command_unsupported_when_udp_disabled() {
    let mut config = RuntimeConfig { groups: vec![DesyncGroup::new(0)], ..Default::default() };
    config.network.udp = false;
    let state = runtime_state(config);
    let (mut client, server) = connected_pair();
    client.set_read_timeout(Some(Duration::from_secs(1))).expect("set read timeout");

    let request = [S_VER5, 1, 0, S_VER5, S_CMD_AUDP, 0, S_ATP_I4, 0, 0, 0, 0, 0, 0];
    client.write_all(&request).expect("write socks5 udp associate request");

    super::handle_client(server, &state).expect("udp associate disabled returns a protocol reply");

    let mut auth = [0u8; 2];
    client.read_exact(&mut auth).expect("read socks5 auth reply");
    assert_eq!(auth, [S_VER5, 0]);
    let mut failure = [0u8; 10];
    client.read_exact(&mut failure).expect("read socks5 failure reply");
    assert_eq!(failure[0], S_VER5);
    assert_eq!(failure[1], ripdpi_proxy_runtime_adapter::model::session::S_ER_CMD);
}

#[test]
fn handle_socks5_rejects_invalid_version_when_called_directly() {
    let state = runtime_state(RuntimeConfig::default());
    let (_client, server) = connected_pair();

    let err =
        super::handle_socks5(server, &state, S_VER4, test_deadline()).expect_err("invalid socks5 version should fail");

    assert_eq!(err.kind(), ErrorKind::InvalidData);
}

#[test]
fn handle_socks4_writes_failure_for_unsupported_command() {
    let state = runtime_state(RuntimeConfig::default());
    let (mut client, server) = connected_pair();
    client.set_read_timeout(Some(Duration::from_secs(1))).expect("set read timeout");
    let request = [S_VER4, 0x02, 0, 80, 127, 0, 0, 1, 0];
    client.write_all(&request).expect("write socks4 bind request");

    super::handle_socks4(server, &state, S_VER4, test_deadline()).expect("unsupported socks4 command returns reply");

    let mut failure = [0u8; 8];
    client.read_exact(&mut failure).expect("read socks4 failure reply");
    assert_ne!(failure[1], S4_OK);
}

#[test]
fn handle_http_connect_writes_failure_for_invalid_request() {
    let mut config = RuntimeConfig { groups: vec![DesyncGroup::new(0)], ..Default::default() };
    config.network.http_connect = true;
    let state = runtime_state(config);
    let cases: [(&[u8], &str); 3] = [
        (b"GET / HTTP/1.1\r\n\r\n", "HTTP/1.1 405 Method Not Allowed\r\nAllow: CONNECT\r\n"),
        (b"CONNECT a.test:443 HTTP/1.1\r\nHost: a.test\r\nHost: b.test\r\n\r\n", "HTTP/1.1 400 Bad Request\r\n"),
        (b"CONNECT a.test:0 HTTP/1.1\r\nHost: a.test\r\n\r\n", "HTTP/1.1 400 Bad Request\r\n"),
    ];
    for (request, status) in cases {
        let (mut client, server) = connected_pair();
        client.set_read_timeout(Some(Duration::from_secs(1))).expect("set read timeout");
        client.write_all(request).expect("write invalid http connect request");

        super::handle_http_connect(server, &state, test_deadline()).expect("invalid http connect returns reply");

        let mut reply = Vec::new();
        client.read_to_end(&mut reply).expect("read http failure reply");
        let reply = String::from_utf8(reply).expect("utf8 reply");
        assert!(reply.starts_with(status), "{reply:?}");
        assert!(reply.ends_with("Content-Length: 0\r\nConnection: close\r\n\r\n"), "{reply:?}");
    }
}

#[test]
fn validate_http_proxy_auth_valid() {
    use base64::engine::{Engine, general_purpose::STANDARD};
    let token = "abc123";
    let encoded = STANDARD.encode(format!("ripdpi:{token}"));
    let request = format!(
        "CONNECT example.com:443 HTTP/1.1\r\nHost: example.com:443\r\nProxy-Authorization: Basic {encoded}\r\n\r\n"
    );
    assert!(validate_http_proxy_auth(request.as_bytes(), token));
}

#[test]
fn validate_http_proxy_auth_missing_header() {
    let request = b"CONNECT example.com:443 HTTP/1.1\r\nHost: example.com:443\r\n\r\n";
    assert!(!validate_http_proxy_auth(request, "abc123"));
}

#[test]
fn validate_http_proxy_auth_wrong_token() {
    use base64::engine::{Engine, general_purpose::STANDARD};
    let encoded = STANDARD.encode("ripdpi:wrong_token");
    let request = format!("CONNECT example.com:443 HTTP/1.1\r\nProxy-Authorization: Basic {encoded}\r\n\r\n");
    assert!(!validate_http_proxy_auth(request.as_bytes(), "correct_token"));
}

#[test]
fn validate_http_proxy_auth_invalid_base64() {
    let request = b"CONNECT example.com:443 HTTP/1.1\r\nProxy-Authorization: Basic !!!invalid!!!\r\n\r\n";
    assert!(!validate_http_proxy_auth(request, "abc123"));
}

#[test]
fn negotiate_socks5_rejects_unauthenticated_method_when_token_required() {
    let (mut client, mut server) = connected_pair();
    client.write_all(&[0x01, 0x00]).expect("write socks5 methods");

    let err = negotiate_socks5(&mut server, Some("alpha-123"), test_deadline())
        .expect_err("missing userpass method should fail");
    assert_eq!(err.kind(), std::io::ErrorKind::PermissionDenied);

    let mut reply = [0u8; 2];
    client.read_exact(&mut reply).expect("read auth method reply");
    assert_eq!(reply, [S_VER5, ripdpi_proxy_runtime_adapter::model::session::S_AUTH_BAD]);
}

#[test]
fn negotiate_socks5_rejects_wrong_password() {
    let (mut client, mut server) = connected_pair();
    let mut request = vec![0x01, ripdpi_proxy_runtime_adapter::model::session::S_AUTH_USERPASS];
    request.extend([0x01, 0x06]);
    request.extend_from_slice(b"ripdpi");
    request.push(0x05);
    request.extend_from_slice(b"wrong");
    client.write_all(&request).expect("write socks5 auth exchange");

    let err =
        negotiate_socks5(&mut server, Some("alpha-123"), test_deadline()).expect_err("wrong password should fail");
    assert_eq!(err.kind(), std::io::ErrorKind::PermissionDenied);

    let mut method_reply = [0u8; 2];
    client.read_exact(&mut method_reply).expect("read method reply");
    assert_eq!(method_reply, [S_VER5, ripdpi_proxy_runtime_adapter::model::session::S_AUTH_USERPASS]);

    let mut auth_reply = [0u8; 2];
    client.read_exact(&mut auth_reply).expect("read auth status");
    assert_eq!(auth_reply, [0x01, 0x01]);
}

#[test]
fn negotiate_socks5_rejects_wrong_password_prefix_and_suffix() {
    for password in ["Alpha-123", "alpha-124"] {
        let (mut client, mut server) = connected_pair();
        let mut request = vec![0x01, ripdpi_proxy_runtime_adapter::model::session::S_AUTH_USERPASS];
        request.extend([0x01, 0x06]);
        request.extend_from_slice(b"ripdpi");
        request.push(password.len() as u8);
        request.extend_from_slice(password.as_bytes());
        client.write_all(&request).expect("write socks5 auth exchange");

        let err =
            negotiate_socks5(&mut server, Some("alpha-123"), test_deadline()).expect_err("wrong password should fail");
        assert_eq!(err.kind(), std::io::ErrorKind::PermissionDenied);
        let mut reply = [0u8; 4];
        client.read_exact(&mut reply).expect("read method and auth replies");
        assert_eq!(reply, [S_VER5, ripdpi_proxy_runtime_adapter::model::session::S_AUTH_USERPASS, 0x01, 0x01]);
    }
}

#[test]
fn handle_http_connect_rejects_missing_proxy_auth_when_token_required() {
    let mut config = RuntimeConfig { groups: vec![DesyncGroup::new(0)], ..Default::default() };
    config.network.http_connect = true;
    config.network.listen.auth_token = Some("alpha-123".to_string());
    let state = runtime_state(config);
    let (mut client, server) = connected_pair();
    client.set_read_timeout(Some(Duration::from_secs(1))).expect("set read timeout");
    client
        .write_all(b"CONNECT example.com:443 HTTP/1.1\r\nHost: example.com:443\r\n\r\n")
        .expect("write http connect request");

    let err = super::handle_client(server, &state).expect_err("missing auth should fail");
    assert_eq!(err.kind(), std::io::ErrorKind::PermissionDenied);

    let mut reply = Vec::new();
    client.read_to_end(&mut reply).expect("read http auth failure reply");
    let reply = String::from_utf8(reply).expect("utf8 reply");
    assert!(reply.contains("407 Proxy Authentication Required"));
    assert!(reply.contains("Proxy-Authenticate: Basic realm=\"ripdpi\""));
}

#[test]
fn proxy_target_equal_to_the_listener_is_rejected_for_a_local_client() {
    let listener = TcpListener::bind((Ipv4Addr::LOCALHOST, 0)).expect("bind listener");
    let listener_addr = listener.local_addr().expect("listener addr");
    let _client = TcpStream::connect(listener_addr).expect("connect client");
    let (server_side, _) = listener.accept().expect("accept client");
    let server_side = ClientStream::Tcp(server_side);
    let mut state = runtime_state(RuntimeConfig::default());
    let (bound_addr, ipv6_only) = listener_platform::tcp_listener_binding(&listener).expect("actual listener binding");
    state.listener.set_tcp_binding(bound_addr, ipv6_only);

    let err =
        super::reject_forbidden_target(&server_side, listener_addr, &state).expect_err("self-connect must be refused");

    assert_eq!(err.kind(), ErrorKind::PermissionDenied);
    let other_loopback_port = SocketAddr::new(listener_addr.ip(), listener_addr.port().wrapping_add(1));
    assert!(
        super::reject_forbidden_target(&server_side, other_loopback_port, &state).is_ok(),
        "the tunnel hop may use loopback"
    );
    // Unspecified local targets on this port stay rejected.
    let wildcard_self = SocketAddr::new(Ipv4Addr::UNSPECIFIED.into(), listener_addr.port());
    assert!(
        super::reject_forbidden_target(&server_side, wildcard_self, &state).is_err(),
        "0.0.0.0 reaches the listener"
    );
    let lan_ip = std::net::UdpSocket::bind((Ipv4Addr::UNSPECIFIED, 0))
        .and_then(|probe| probe.connect((Ipv4Addr::new(192, 0, 2, 1), 9)).map(|()| probe))
        .and_then(|probe| probe.local_addr())
        .map(|addr| addr.ip());
    if let Ok(lan_ip) = lan_ip {
        let lan_self = SocketAddr::new(lan_ip, listener_addr.port());
        assert!(
            super::reject_forbidden_target(&server_side, lan_self, &state).is_ok(),
            "an exact bind does not cover {lan_self}"
        );
        let mut wildcard_state = state.clone();
        wildcard_state.listener.set_tcp_binding(wildcard_self, false);
        assert!(wildcard_state.listener.covers_target(wildcard_self, lan_self), "a wildcard bind covers {lan_self}");
    }
    let foreign = SocketAddr::new(Ipv4Addr::new(192, 0, 2, 1).into(), listener_addr.port());
    assert!(super::reject_forbidden_target(&server_side, foreign, &state).is_ok(), "a foreign host may share the port");
}

#[test]
fn lan_client_cannot_reach_device_local_targets() {
    let state = runtime_state(RuntimeConfig::default());
    let lan_peer: SocketAddr = "192.168.1.20:40000".parse().expect("peer");
    let listener: SocketAddr = "192.168.1.5:1080".parse().expect("listener");
    for target in [
        "127.0.0.1:5555",
        "0.0.0.0:80",
        "169.254.10.1:80",
        "[::1]:22",
        "[::]:80",
        "[fe80::1]:80",
        "[::ffff:127.0.0.1]:5555",
        "192.168.1.5:1080",
    ] {
        let target: SocketAddr = target.parse().expect("target");
        assert!(
            super::forbidden_target_reason(ClientPeer::Ip(lan_peer), Some(listener), target, &state).is_some(),
            "{target} must be refused"
        );
    }
    for target in ["93.184.216.34:443", "192.168.1.1:80", "[2001:db8::1]:443", "192.168.1.5:8080"] {
        let target: SocketAddr = target.parse().expect("target");
        assert!(
            super::forbidden_target_reason(ClientPeer::Ip(lan_peer), Some(listener), target, &state).is_none(),
            "{target} must be allowed"
        );
    }
}

#[test]
fn socks5_request_header_is_rejected_before_reading_the_address() {
    for header in [[4, 1, 0, 1], [5, 1, 255, 1]] {
        let (mut client, server) = connected_pair();
        client.write_all(&[5, 1, 0]).expect("write negotiation");
        client.write_all(&header).expect("write malformed request header");
        client.shutdown(Shutdown::Write).expect("finish request");
        let error = super::handle_client(server, &runtime_state(RuntimeConfig::default()))
            .expect_err("invalid header must fail before address read");
        assert_eq!(error.kind(), ErrorKind::InvalidData);
        let mut reply = Vec::new();
        client.read_to_end(&mut reply).expect("read rejection");
        assert_eq!(reply, [5, 0], "no CONNECT success may follow negotiation");
    }
}

#[test]
fn unsupported_socks5_address_type_sends_reply_then_closes() {
    let (mut client, server) = connected_pair();
    client.write_all(&[5, 1, 0, 5, 1, 0, 9]).expect("write negotiation and unknown address header");
    let result = super::handle_client(server, &runtime_state(RuntimeConfig::default()));
    result.expect("unsupported address type has a protocol failure reply");
    let mut reply = Vec::new();
    client.read_to_end(&mut reply).expect("read unsupported address reply and EOF");
    assert_eq!(reply, [5, 0, 5, 8, 0, 1, 0, 0, 0, 0, 0, 0]);
}

#[test]
fn socks5_userpass_rejects_empty_fields_and_accepts_boundary_lengths() {
    for (username_len, password_len) in [(0, 11), (1, 0), (1, 1), (255, 255)] {
        let token = "t".repeat(password_len.max(1));
        let (mut client, mut server) = connected_pair();
        let mut frame = vec![1, 2, 1, username_len as u8];
        frame.extend(vec![b'u'; username_len]);
        frame.push(password_len as u8);
        frame.extend(vec![b't'; password_len]);
        client.write_all(&frame).expect("write userpass negotiation");
        client.shutdown(Shutdown::Write).expect("finish auth bytes");
        let result = negotiate_socks5(&mut server, Some(&token), test_deadline());
        let valid = username_len > 0 && password_len > 0;
        if valid {
            result.expect("nonempty boundary credentials must authenticate");
        } else {
            assert_eq!(result.expect_err("empty fields must fail").kind(), ErrorKind::PermissionDenied);
        }
        drop(server);
        let mut reply = [0; 4];
        client.read_exact(&mut reply).expect("read auth result");
        assert_eq!(reply, [5, 2, 1, u8::from(!valid)]);
    }
}

#[test]
fn local_connect_deadlines_do_not_claim_ip_ttl_expiration() {
    for kind in [ErrorKind::TimedOut, ErrorKind::WouldBlock] {
        let (mut reader, mut writer) = connected_pair();
        reader.set_read_timeout(Some(Duration::from_secs(1))).expect("bound reply read");
        let error = super::handle_socks5_connect_error(
            &mut writer,
            std::io::Error::new(kind, "local connection deadline expired").into(),
        )
        .expect_err("deadline remains an error");
        let mut reply = [0_u8; 10];
        reader.read_exact(&mut reply).expect("read deadline failure reply");
        assert_eq!(reply, [5, 1, 0, 1, 0, 0, 0, 0, 0, 0], "local deadline is not TTL expiry");
        assert_eq!(error.kind(), kind);
    }
}
