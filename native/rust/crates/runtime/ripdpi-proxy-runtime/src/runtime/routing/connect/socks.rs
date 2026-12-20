#[cfg(all(test, not(feature = "loom")))]
mod setup_tests;

mod setup_io;

use std::io::{self, Write};
use std::net::{IpAddr, SocketAddr, TcpStream};
use std::time::{Duration, Instant};

use super::error::ConnectAttemptError;
use super::refuse_after_shutdown;
use crate::runtime::state::RuntimeState;
pub(in crate::runtime::routing::connect) fn connect_via_socks(
    target: SocketAddr,
    upstream: SocketAddr,
    bind_ip: IpAddr,
    protect_path: Option<&str>,
    tfo: bool,
    connect_timeout: Option<Duration>,
    state: &RuntimeState,
    cancelled: Option<&dyn Fn() -> bool>,
) -> io::Result<TcpStream> {
    connect_via_socks_request(
        upstream,
        bind_ip,
        protect_path,
        tfo,
        connect_timeout,
        state,
        ripdpi_proxy_runtime_adapter::model::session::encode_upstream_socks_connect(target),
        cancelled,
    )
}

pub(in crate::runtime) fn connect_remote_domain(
    host: &str,
    port: u16,
    upstream: SocketAddr,
    state: &RuntimeState,
) -> io::Result<TcpStream> {
    if !upstream.ip().is_loopback() {
        return Err(io::Error::new(io::ErrorKind::PermissionDenied, "Tor listener must be loopback"));
    }
    state.listener.reject_listener_target(upstream)?;
    let len = u8::try_from(host.len())
        .ok()
        .filter(|len| *len > 0)
        .ok_or_else(|| io::Error::new(io::ErrorKind::InvalidInput, "invalid Tor hostname length"))?;
    let mut request = vec![5, 1, 0, 3, len];
    request.extend_from_slice(host.as_bytes());
    request.extend_from_slice(&port.to_be_bytes());
    connect_via_socks_request(
        upstream,
        IpAddr::V4(std::net::Ipv4Addr::UNSPECIFIED),
        None,
        false,
        Some(state.handshake.remote_dns_connect_timeout()),
        state,
        request,
        None,
    )
}

fn connect_via_socks_request(
    upstream: SocketAddr,
    bind_ip: IpAddr,
    protect_path: Option<&str>,
    tfo: bool,
    connect_timeout: Option<Duration>,
    state: &RuntimeState,
    request: Vec<u8>,
    cancelled: Option<&dyn Fn() -> bool>,
) -> io::Result<TcpStream> {
    let deadline = connect_timeout
        .map(|timeout| {
            Instant::now().checked_add(timeout).ok_or_else(|| {
                io::Error::new(io::ErrorKind::InvalidInput, "upstream SOCKS timeout exceeds clock range")
            })
        })
        .transpose()?;
    let stopped = || state.control.shutdown_requested() || cancelled.is_some_and(|stop| stop());
    let mut stream = super::socket::connect_socket_detailed_observed(
        upstream,
        bind_ip,
        protect_path,
        tfo,
        connect_timeout,
        None,
        state,
        &stopped,
    )
    .map_err(ConnectAttemptError::into_io_error)?;
    let _active_upstream = state.listener.register_active_upstream_tcp_socket(&stream)?;
    refuse_after_shutdown(state)?;
    {
        let mut setup =
            setup_io::SocksSetupIo::new(&mut stream, deadline, cancelled.map(|_| &stopped as &dyn Fn() -> bool));
        crate::socks::negotiate_upstream_socks_auth(&mut setup, state.routes.upstream_socks_auth(upstream))?;

        refuse_after_shutdown(state)?;
        setup.write_all(&request)?;
        let reply = ripdpi_proxy_runtime_adapter::model::session::read_upstream_socks_reply(&mut setup)?;
        setup.check_deadline()?;
        refuse_after_shutdown(state)?;
        if !crate::socks::upstream_socks_connect_succeeded(&reply) {
            return Err(crate::socks::upstream_socks_connect_error(&reply));
        }
    }
    stream.set_read_timeout(None)?;
    stream.set_write_timeout(None)?;
    Ok(stream)
}

#[cfg(test)]
mod tests {
    use super::*;
    use std::io::{self, Read};
    use std::net::{Ipv4Addr, TcpListener};
    use std::thread;
    use std::time::Instant;

    #[test]
    fn shutdown_during_upstream_auth_sends_no_connect() {
        use crate::runtime_api::EmbeddedProxyControl;
        use std::sync::Arc;

        let listener = TcpListener::bind((Ipv4Addr::LOCALHOST, 0)).expect("bind upstream");
        let upstream = listener.local_addr().expect("upstream address");
        let control = Arc::new(EmbeddedProxyControl::new(None));
        let state = RuntimeState::new(
            crate::runtime::state::model::config::RuntimeConfig::default(),
            Some(control.clone()),
            Arc::new(ripdpi_ws_tunnel::TelegramWsTransport),
        )
        .expect("runtime state");
        let peer = thread::spawn(move || {
            let (mut stream, _) = listener.accept().expect("accept upstream");
            stream.set_read_timeout(Some(Duration::from_secs(2))).expect("read timeout");
            let mut greeting = [0; 3];
            stream.read_exact(&mut greeting).expect("upstream greeting");
            assert_eq!(greeting, [5, 1, 0]);
            control.request_shutdown();
            stream.write_all(&[5, 0]).expect("delayed auth success");
            let mut request = [0; 10];
            stream.read(&mut request).expect("read shutdown result")
        });
        let err = connect_via_socks(
            SocketAddr::from(([127, 0, 0, 1], 80)),
            upstream,
            IpAddr::V4(Ipv4Addr::UNSPECIFIED),
            None,
            false,
            Some(Duration::from_secs(2)),
            &state,
            None,
        )
        .expect_err("shutdown must stop negotiation");
        assert_eq!(err.kind(), io::ErrorKind::ConnectionAborted);
        assert_eq!(peer.join().expect("join upstream"), 0, "shutdown must not send CONNECT");
    }

    #[test]
    fn upstream_socks_auth_timeout_uses_connect_timeout() {
        let listener = TcpListener::bind((Ipv4Addr::LOCALHOST, 0)).expect("bind upstream socks listener");
        let upstream = listener.local_addr().expect("listener addr");
        let target = SocketAddr::from(([203, 0, 113, 7], 443));
        let server = thread::spawn(move || {
            let (_stream, _) = listener.accept().expect("accept upstream socks client");
            thread::sleep(Duration::from_millis(250));
        });

        let started = Instant::now();
        let state = RuntimeState::test(crate::runtime::state::model::config::RuntimeConfig::default());
        let err = connect_via_socks(
            target,
            upstream,
            IpAddr::V4(Ipv4Addr::UNSPECIFIED),
            None,
            false,
            Some(Duration::from_millis(75)),
            &state,
            None,
        )
        .expect_err("auth stall should time out");

        assert!(matches!(err.kind(), io::ErrorKind::TimedOut | io::ErrorKind::WouldBlock));
        assert!(started.elapsed() < Duration::from_millis(200));
        server.join().expect("join upstream socks server");
    }

    #[test]
    fn upstream_socks_connect_reply_timeout_uses_connect_timeout() {
        let listener = TcpListener::bind((Ipv4Addr::LOCALHOST, 0)).expect("bind upstream socks listener");
        let upstream = listener.local_addr().expect("listener addr");
        let target = SocketAddr::from(([203, 0, 113, 7], 443));
        let server = thread::spawn(move || {
            let (mut stream, _) = listener.accept().expect("accept upstream socks client");
            let mut auth = [0u8; 3];
            stream.read_exact(&mut auth).expect("read auth request");
            stream.write_all(&[0x05, 0x00]).expect("write auth response");
            let mut connect = [0u8; 10];
            stream.read_exact(&mut connect).expect("read connect request");
            thread::sleep(Duration::from_millis(250));
        });

        let started = Instant::now();
        let state = RuntimeState::test(crate::runtime::state::model::config::RuntimeConfig::default());
        let err = connect_via_socks(
            target,
            upstream,
            IpAddr::V4(Ipv4Addr::UNSPECIFIED),
            None,
            false,
            Some(Duration::from_millis(75)),
            &state,
            None,
        )
        .expect_err("connect reply stall should time out");

        assert!(matches!(err.kind(), io::ErrorKind::TimedOut | io::ErrorKind::WouldBlock));
        assert!(started.elapsed() < Duration::from_millis(200));
        server.join().expect("join upstream socks server");
    }

    #[test]
    fn upstream_socks_connect_clears_temporary_timeouts_after_success() {
        let listener = TcpListener::bind((Ipv4Addr::LOCALHOST, 0)).expect("bind upstream socks listener");
        let upstream = listener.local_addr().expect("listener addr");
        let target = SocketAddr::from(([203, 0, 113, 7], 443));
        let server = thread::spawn(move || {
            let (mut stream, _) = listener.accept().expect("accept upstream socks client");
            let mut auth = [0u8; 3];
            stream.read_exact(&mut auth).expect("read auth request");
            stream.write_all(&[0x05, 0x00]).expect("write auth response");
            let mut connect = [0u8; 10];
            stream.read_exact(&mut connect).expect("read connect request");
            stream.write_all(&[0x05, 0, 0, 0x01, 127, 0, 0, 1, 0x1f, 0x90]).expect("write connect success");
        });

        let state = RuntimeState::test(crate::runtime::state::model::config::RuntimeConfig::default());
        let stream = connect_via_socks(
            target,
            upstream,
            IpAddr::V4(Ipv4Addr::UNSPECIFIED),
            None,
            false,
            Some(Duration::from_millis(75)),
            &state,
            None,
        )
        .expect("connect via upstream socks");

        assert_eq!(stream.read_timeout().expect("read timeout"), None);
        assert_eq!(stream.write_timeout().expect("write timeout"), None);
        server.join().expect("join upstream socks server");
    }

    #[test]
    fn upstream_socks_connect_presents_configured_listener_credentials() {
        let listener = TcpListener::bind((Ipv4Addr::LOCALHOST, 0)).expect("bind upstream socks listener");
        let upstream = listener.local_addr().expect("listener addr");
        let target = SocketAddr::from(([203, 0, 113, 7], 443));
        let server = thread::spawn(move || {
            let (mut stream, _) = listener.accept().expect("accept upstream socks client");
            let mut greeting = [0u8; 3];
            stream.read_exact(&mut greeting).expect("read greeting");
            stream.write_all(&[0x05, 0x02]).expect("select username/password");
            let mut userpass = [0u8; 13];
            stream.read_exact(&mut userpass).expect("read RFC 1929 request");
            stream.write_all(&[0x01, 0x00]).expect("accept credentials");
            let mut connect = [0u8; 10];
            stream.read_exact(&mut connect).expect("read connect request");
            stream.write_all(&[0x05, 0, 0, 0x01, 127, 0, 0, 1, 0x1f, 0x90]).expect("write connect success");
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

        connect_via_socks(
            target,
            upstream,
            IpAddr::V4(Ipv4Addr::UNSPECIFIED),
            None,
            false,
            Some(Duration::from_secs(2)),
            &state,
            None,
        )
        .expect("authenticated connect via upstream socks");

        let (greeting, userpass) = server.join().expect("join upstream socks server");
        assert_eq!(greeting, [0x05, 0x01, 0x02], "only username/password is offered");
        assert_eq!(&userpass, b"\x01\x04user\x06secret");
    }

    #[test]
    fn upstream_socks_connect_fails_when_listener_rejects_credentials() {
        let listener = TcpListener::bind((Ipv4Addr::LOCALHOST, 0)).expect("bind upstream socks listener");
        let upstream = listener.local_addr().expect("listener addr");
        let server = thread::spawn(move || {
            let (mut stream, _) = listener.accept().expect("accept upstream socks client");
            let mut greeting = [0u8; 3];
            stream.read_exact(&mut greeting).expect("read greeting");
            stream.write_all(&[0x05, 0x02]).expect("select username/password");
            let mut userpass = [0u8; 13];
            stream.read_exact(&mut userpass).expect("read RFC 1929 request");
            stream.write_all(&[0x01, 0x01]).expect("reject credentials");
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

        let err = connect_via_socks(
            SocketAddr::from(([203, 0, 113, 7], 443)),
            upstream,
            IpAddr::V4(Ipv4Addr::UNSPECIFIED),
            None,
            false,
            Some(Duration::from_secs(2)),
            &state,
            None,
        )
        .expect_err("rejected credentials must fail the connect");

        assert_eq!(err.kind(), io::ErrorKind::PermissionDenied);
        server.join().expect("join upstream socks server");
    }
}
