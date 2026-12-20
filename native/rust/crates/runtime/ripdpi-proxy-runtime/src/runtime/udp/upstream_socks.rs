mod setup_io;

use crate::sync::{AtomicBool, Ordering};
use setup_io::UdpSetupIo;
use std::io::{self, Read, Write};
use std::net::{IpAddr, Ipv4Addr, Ipv6Addr, SocketAddr, TcpStream};
use std::time::{Duration, Instant};

use ripdpi_proxy_runtime_adapter::platform::connect as connect_platform;

use crate::runtime::state::RuntimeState;

/// A live SOCKS5 UDP ASSOCIATE session for one UDP flow.
///
/// Per RFC 1928 the UDP relay binding stays valid only while the control TCP
/// connection that requested the ASSOCIATE is open; the server tears the relay
/// down when this stream closes. The flow retains and probes `_control` before
/// forwarding more datagrams.
pub(super) struct UpstreamUdpSocks {
    _control: TcpStream,
    pub(super) relay_endpoint: SocketAddr,
}

impl UpstreamUdpSocks {
    pub(super) fn is_open(&self) -> bool {
        // The control channel has no payload after ASSOCIATE; data or EOF invalidates it.
        matches!(self._control.peek(&mut [0; 1]), Err(error) if error.kind() == io::ErrorKind::WouldBlock)
    }
}

/// Open a protected control TCP connection to the upstream SOCKS5 server and run
/// a synchronous UDP ASSOCIATE handshake, mirroring the blocking CONNECT path in
/// `runtime::routing::connect::socks`.
///
/// The control socket is protected before `connect` via the shared
/// [`connect_platform::connect_tcp_stream`] connector (the same protected
/// connector the TCP CONNECT path uses), satisfying the
/// `vpnservice-protect-invariant` rule for the control channel. The returned
/// `relay_endpoint` is the `BND.ADDR:BND.PORT` the caller must connect the
/// (separately protected) relay UDP socket to.
pub(super) fn open_upstream_udp_associate(
    upstream: SocketAddr,
    protect_path: Option<&str>,
    connect_timeout: Option<Duration>,
    state: &RuntimeState,
    running: &AtomicBool,
) -> io::Result<UpstreamUdpSocks> {
    let bind_ip = match upstream {
        SocketAddr::V4(_) => IpAddr::V4(Ipv4Addr::UNSPECIFIED),
        SocketAddr::V6(_) => IpAddr::V6(Ipv6Addr::UNSPECIFIED),
    };
    let deadline = connect_timeout.map(|timeout| Instant::now() + timeout);
    let cancelled = || !running.load(Ordering::Relaxed) || state.control.shutdown_requested();
    let mut control =
        connect_platform::connect_tcp_stream_cancellable(upstream, bind_ip, protect_path, connect_timeout, &cancelled)
            .map_err(|err| err.source)?;
    let _active_upstream = state.listener.register_active_upstream_tcp_socket(&control)?;
    let control_peer_ip = control.peer_addr()?.ip();
    let mut checked = UdpSetupIo::new(&mut control, state, running, deadline);
    let setup_cancelled = || cancelled() || deadline.is_some_and(|deadline| Instant::now() >= deadline);
    let relay_endpoint = run_udp_associate_handshake(&mut checked, upstream, state, control_peer_ip, &setup_cancelled);
    checked.check_running()?;
    let mut relay_endpoint = relay_endpoint?;
    if relay_endpoint.ip().is_unspecified() {
        relay_endpoint.set_ip(control.peer_addr()?.ip());
    }

    control.set_read_timeout(None)?;
    control.set_write_timeout(None)?;
    control.set_nonblocking(true)?;
    Ok(UpstreamUdpSocks { _control: control, relay_endpoint })
}

fn run_udp_associate_handshake(
    control: &mut (impl Read + Write),
    upstream: SocketAddr,
    state: &RuntimeState,
    control_peer_ip: IpAddr,
    should_cancel: &dyn Fn() -> bool,
) -> io::Result<SocketAddr> {
    crate::socks::negotiate_upstream_socks_auth(control, state.routes.upstream_socks_auth(upstream))?;

    control.write_all(&encode_udp_associate_request())?;
    let reply = ripdpi_proxy_runtime_adapter::model::session::read_upstream_socks_reply(control)?;
    if !crate::socks::upstream_socks_connect_succeeded(&reply) {
        return Err(io::Error::new(io::ErrorKind::ConnectionRefused, "upstream socks udp associate failed"));
    }
    parse_associate_relay_endpoint(&reply, state, control_peer_ip, should_cancel)
}

/// RFC 1928 UDP ASSOCIATE request: `VER=5, CMD=3, RSV=0, ATYP=IPv4, 0.0.0.0:0`.
fn encode_udp_associate_request() -> [u8; 10] {
    [0x05, 0x03, 0x00, 0x01, 0, 0, 0, 0, 0, 0]
}

/// Parse `BND.ADDR:BND.PORT` from a validated SOCKS5 reply (`VER REP RSV ATYP …`).
fn parse_associate_relay_endpoint(
    reply: &[u8],
    state: &RuntimeState,
    control_peer_ip: IpAddr,
    should_cancel: &dyn Fn() -> bool,
) -> io::Result<SocketAddr> {
    let invalid = || io::Error::new(io::ErrorKind::InvalidData, "malformed udp associate reply");
    match reply.get(3).copied().ok_or_else(invalid)? {
        0x01 => {
            let octets: [u8; 4] = reply.get(4..8).ok_or_else(invalid)?.try_into().map_err(|_| invalid())?;
            let port = read_port(reply, 8).ok_or_else(invalid)?;
            Ok(SocketAddr::new(IpAddr::V4(Ipv4Addr::from(octets)), port))
        }
        0x04 => {
            let octets: [u8; 16] = reply.get(4..20).ok_or_else(invalid)?.try_into().map_err(|_| invalid())?;
            let port = read_port(reply, 20).ok_or_else(invalid)?;
            Ok(SocketAddr::new(IpAddr::V6(Ipv6Addr::from(octets)), port))
        }
        0x03 => {
            let len = *reply.get(4).ok_or_else(invalid)? as usize;
            if len == 0 {
                return Err(invalid());
            }
            let host = std::str::from_utf8(reply.get(5..5 + len).ok_or_else(invalid)?).map_err(|_| invalid())?;
            let port = read_port(reply, 5 + len).ok_or_else(invalid)?;
            let ip = if host.eq_ignore_ascii_case("localhost") || host.eq_ignore_ascii_case("localhost.") {
                control_peer_ip
            } else {
                state
                    .resolve_udp_name_with_cancel(host, should_cancel)
                    .ok_or_else(|| {
                        io::Error::new(
                            io::ErrorKind::AddrNotAvailable,
                            "upstream socks udp relay domain could not be resolved",
                        )
                    })?
                    .ip()
            };
            Ok(SocketAddr::new(ip, port))
        }
        _ => Err(invalid()),
    }
}

fn read_port(reply: &[u8], offset: usize) -> Option<u16> {
    Some(u16::from_be_bytes([*reply.get(offset)?, *reply.get(offset + 1)?]))
}

#[cfg(all(test, not(feature = "loom")))]
mod tests {
    use super::*;
    use std::io::{Read, Write};
    use std::net::{Ipv4Addr, Ipv6Addr, TcpListener, UdpSocket};
    use std::thread;

    fn test_state(ipv6: bool, resolve: bool) -> RuntimeState {
        let mut config = crate::runtime::state::model::config::RuntimeConfig::default();
        config.network.ipv6 = ipv6;
        config.network.resolve = resolve;
        RuntimeState::test(config)
    }

    fn domain_reply(host: &[u8], port: u16) -> Vec<u8> {
        let mut reply = vec![0x05, 0x00, 0x00, 0x03, host.len() as u8];
        reply.extend_from_slice(host);
        reply.extend_from_slice(&port.to_be_bytes());
        reply
    }

    fn spawn_associate_server(relay: [u8; 4], port: u16) -> (SocketAddr, thread::JoinHandle<()>) {
        let mut reply = vec![0x05, 0x00, 0x00, 0x01];
        reply.extend_from_slice(&relay);
        reply.extend_from_slice(&port.to_be_bytes());
        spawn_associate_server_with_reply(reply)
    }

    fn spawn_associate_server_with_reply(reply: Vec<u8>) -> (SocketAddr, thread::JoinHandle<()>) {
        let listener = TcpListener::bind((Ipv4Addr::LOCALHOST, 0)).expect("bind associate server");
        let addr = listener.local_addr().expect("listener addr");
        let handle = thread::spawn(move || {
            let (mut stream, _) = listener.accept().expect("accept associate client");
            let mut greeting = [0u8; 3];
            stream.read_exact(&mut greeting).expect("read auth request");
            stream.write_all(&[0x05, 0x00]).expect("write auth response");
            let mut request = [0u8; 10];
            stream.read_exact(&mut request).expect("read associate request");
            assert_eq!(request[1], 0x03, "CMD must be UDP ASSOCIATE");
            stream.write_all(&reply).expect("write associate reply");
            // Hold the control connection open until the client drops it.
            let mut sink = [0u8; 1];
            let _ = stream.read(&mut sink);
        });
        (addr, handle)
    }

    #[test]
    fn udp_associate_returns_ipv4_relay_endpoint() {
        let (upstream, server) = spawn_associate_server([127, 0, 0, 1], 5300);
        let state = test_state(false, true);
        let session =
            open_upstream_udp_associate(upstream, None, Some(Duration::from_secs(2)), &state, &AtomicBool::new(true))
                .expect("associate ok");
        assert_eq!(session.relay_endpoint, SocketAddr::from(([127, 0, 0, 1], 5300)));
        drop(session);
        server.join().expect("join associate server");
    }

    #[test]
    fn udp_associate_presents_configured_listener_credentials() {
        let listener = TcpListener::bind((Ipv4Addr::LOCALHOST, 0)).expect("bind associate server");
        let upstream = listener.local_addr().expect("listener addr");
        let server = thread::spawn(move || {
            let (mut stream, _) = listener.accept().expect("accept associate client");
            let mut greeting = [0u8; 3];
            stream.read_exact(&mut greeting).expect("read greeting");
            stream.write_all(&[0x05, 0x02]).expect("select username/password");
            let mut userpass = [0u8; 13];
            stream.read_exact(&mut userpass).expect("read RFC 1929 request");
            stream.write_all(&[0x01, 0x00]).expect("accept credentials");
            let mut request = [0u8; 10];
            stream.read_exact(&mut request).expect("read associate request");
            stream.write_all(&[0x05, 0x00, 0x00, 0x01, 127, 0, 0, 1, 0x14, 0xb4]).expect("write associate reply");
            let mut sink = [0u8; 1];
            let _ = stream.read(&mut sink);
            (greeting, userpass)
        });
        let mut config = crate::runtime::state::model::config::RuntimeConfig::default();
        config.groups[0].policy.ext_socks = Some(ripdpi_proxy_runtime_adapter::model::config::UpstreamSocksConfig {
            addr: upstream,
            auth: Some(ripdpi_proxy_runtime_adapter::model::config::UpstreamSocksAuth {
                username: "user".to_string(),
                password: "secret".to_string(),
            }),
        });
        let state = RuntimeState::test(config);

        let session =
            open_upstream_udp_associate(upstream, None, Some(Duration::from_secs(2)), &state, &AtomicBool::new(true))
                .expect("authenticated associate");

        assert_eq!(session.relay_endpoint, SocketAddr::from(([127, 0, 0, 1], 5300)));
        drop(session);
        let (greeting, userpass) = server.join().expect("join associate server");
        assert_eq!(greeting, [0x05, 0x01, 0x02], "only username/password is offered");
        assert_eq!(&userpass, b"\x01\x04user\x06secret");
    }

    #[test]
    fn udp_associate_replaces_wildcard_relay_address_with_tcp_peer() {
        let (upstream, server) = spawn_associate_server([0, 0, 0, 0], 5300);
        let state = test_state(false, true);
        let session =
            open_upstream_udp_associate(upstream, None, Some(Duration::from_secs(2)), &state, &AtomicBool::new(true))
                .expect("associate ok");
        assert_eq!(session.relay_endpoint, SocketAddr::from(([127, 0, 0, 1], 5300)));
        drop(session);
        server.join().expect("join associate server");
    }

    #[test]
    fn udp_associate_resolves_domain_relay_and_keeps_port() {
        let relay = UdpSocket::bind((Ipv4Addr::LOCALHOST, 0)).expect("bind relay");
        relay.set_read_timeout(Some(Duration::from_secs(1))).expect("relay timeout");
        let relay_addr = relay.local_addr().expect("relay addr");
        let (upstream, server) = spawn_associate_server_with_reply(domain_reply(b"localhost", relay_addr.port()));
        let state = test_state(true, true);
        let session =
            open_upstream_udp_associate(upstream, None, Some(Duration::from_secs(2)), &state, &AtomicBool::new(true))
                .expect("associate domain relay");
        assert_eq!(session.relay_endpoint, relay_addr);
        let socket =
            super::super::sockets::build_udp_upstream_socket(session.relay_endpoint, None, false).expect("udp socket");
        socket.send(b"ping").expect("send relay datagram");
        let mut received = [0; 4];
        let (n, _) = relay.recv_from(&mut received).expect("receive relay datagram");
        assert_eq!(&received[..n], b"ping");
        drop(session);
        server.join().expect("join associate server");
    }

    #[test]
    fn domain_relay_supports_ipv6_and_rejects_invalid_or_disabled_resolution() {
        let ipv6_state = test_state(true, true);
        assert_eq!(
            parse_associate_relay_endpoint(
                &domain_reply(b"localhost", 5300),
                &ipv6_state,
                IpAddr::V6(Ipv6Addr::LOCALHOST),
                &|| false
            )
            .expect("IPv6 relay"),
            SocketAddr::from((Ipv6Addr::LOCALHOST, 5300)),
        );

        let disabled_state = test_state(false, false);
        assert_eq!(
            parse_associate_relay_endpoint(
                &domain_reply(b"example.invalid", 5300),
                &disabled_state,
                IpAddr::V4(Ipv4Addr::LOCALHOST),
                &|| false
            )
            .expect_err("disabled resolution must fail")
            .kind(),
            io::ErrorKind::AddrNotAvailable,
        );
        for host in [&b""[..], &b"\xff"[..]] {
            assert_eq!(
                parse_associate_relay_endpoint(
                    &domain_reply(host, 5300),
                    &disabled_state,
                    IpAddr::V4(Ipv4Addr::LOCALHOST),
                    &|| false
                )
                .expect_err("invalid relay domain must fail")
                .kind(),
                io::ErrorKind::InvalidData,
            );
        }
    }

    #[test]
    fn parse_relay_endpoint_rejects_truncated_reply() {
        assert!(
            parse_associate_relay_endpoint(
                &[0x05, 0x00, 0x00, 0x01, 127, 0, 0],
                &test_state(false, true),
                IpAddr::V4(Ipv4Addr::LOCALHOST),
                &|| false,
            )
            .is_err()
        );
    }
}
