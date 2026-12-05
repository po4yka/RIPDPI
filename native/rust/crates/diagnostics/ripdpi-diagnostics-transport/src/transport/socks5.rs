use std::io::{Read, Write};
use std::net::{IpAddr, Ipv4Addr, SocketAddr, UdpSocket};
use std::os::fd::OwnedFd;
use std::os::unix::net::UnixStream;
use std::time::Duration;

use socket2::{Domain, SockAddr, Socket, Type};

use ripdpi_socks5_core::client::{Config as Socks5Config, Socks5Stream};
use ripdpi_socks5_core::util::target_addr::TargetAddr as Socks5TargetAddr;
use ripdpi_socks5_core::{AuthenticationMethod, Socks5Command, SocksError, validate_udp_rsv_frag};

use crate::types::InPathUnixPath;
use ripdpi_diagnostics_contracts::util::{CONNECT_TIMEOUT, IO_TIMEOUT, bounded_scan_io_timeout};

use super::abort::{ABORT_POLL_INTERVAL, AbortCheck};
use super::stream::ProbeStream;
use super::tcp::connect_direct_observed;
use super::types::{
    Socks5Credentials, TargetAddress, TransportConnectError, TransportConnectResult, TransportError,
    TransportFailureStage,
};

mod udp;

const UNIX_CONNECT_RETRY_INTERVAL: Duration = Duration::from_millis(5);
pub use udp::{relay_udp_via_socks5, relay_udp_via_socks5_unix};
pub(super) use udp::{relay_udp_via_socks5_matching, relay_udp_via_socks5_unix_matching};

#[cfg(test)]
mod private_udp_tests;
#[cfg(test)]
mod reply_contract_tests;
#[cfg(test)]
mod unix_tests;

pub(super) fn connect_via_socks5_observed(
    targets: &[TargetAddress],
    port: u16,
    proxy_host: &str,
    proxy_port: u16,
    credentials: Option<&Socks5Credentials>,
    should_abort: Option<AbortCheck<'_>>,
) -> Result<TransportConnectResult, TransportConnectError> {
    connect_via_socks5(targets, port, credentials, should_abort, || {
        Ok(connect_direct_observed(&[TargetAddress::Host(proxy_host.to_string())], proxy_port, None, should_abort)?
            .stream)
    })
}

pub(super) fn connect_via_socks5_unix_observed(
    targets: &[TargetAddress],
    port: u16,
    path: &InPathUnixPath,
    credentials: Option<&Socks5Credentials>,
    should_abort: Option<AbortCheck<'_>>,
) -> Result<TransportConnectResult, TransportConnectError> {
    connect_via_socks5(targets, port, credentials, should_abort, || connect_unix(path, should_abort))
}

pub(super) fn connect_unix(
    path: &InPathUnixPath,
    should_abort: Option<AbortCheck<'_>>,
) -> Result<ProbeStream, TransportConnectError> {
    let failed =
        |error: std::io::Error| TransportConnectError::new(TransportFailureStage::TcpConnect, error.kind().to_string());
    let aborted = || should_abort.and_then(|check| check());
    if let Some(reason) = aborted() {
        return Err(TransportConnectError::aborted(TransportFailureStage::TcpConnect, reason));
    }
    let timeout = bounded_scan_io_timeout(CONNECT_TIMEOUT).map_err(|_| failed(std::io::ErrorKind::TimedOut.into()))?;
    let deadline = std::time::Instant::now() + timeout;
    let address = SockAddr::unix(path.as_str()).map_err(failed)?;
    let socket = Socket::new(Domain::UNIX, Type::STREAM, None).map_err(failed)?;
    socket.set_nonblocking(true).map_err(failed)?;
    loop {
        match socket.connect(&address) {
            Ok(()) => break,
            Err(error) if matches!(error.kind(), std::io::ErrorKind::WouldBlock | std::io::ErrorKind::Interrupted) => {}
            Err(error) => return Err(failed(error)),
        }
        if let Some(reason) = aborted() {
            return Err(TransportConnectError::aborted(TransportFailureStage::TcpConnect, reason));
        }
        if std::time::Instant::now() >= deadline {
            return Err(failed(std::io::ErrorKind::TimedOut.into()));
        }
        std::thread::sleep(UNIX_CONNECT_RETRY_INTERVAL);
    }
    socket.set_nonblocking(false).map_err(failed)?;
    Ok(ProbeStream::Unix(UnixStream::from(OwnedFd::from(socket))))
}

fn connect_via_socks5(
    targets: &[TargetAddress],
    port: u16,
    credentials: Option<&Socks5Credentials>,
    should_abort: Option<AbortCheck<'_>>,
    open_proxy: impl Fn() -> Result<ProbeStream, TransportConnectError>,
) -> Result<TransportConnectResult, TransportConnectError> {
    let mut last_error = None;
    for target in targets {
        let proxy = open_proxy()?;
        let result = negotiate_socks5_with_credentials(proxy, target, port, credentials, should_abort);
        if let Some(reason) = should_abort.and_then(|check| check()) {
            return Err(TransportConnectError::aborted(TransportFailureStage::Socks5Negotiation, reason));
        }
        match result {
            Ok(stream) => {
                let connected_addr = match target {
                    TargetAddress::Ip(ip) => Some(SocketAddr::new(*ip, port)),
                    TargetAddress::Host(_) => None,
                };
                let local_addr = stream.local_addr().ok().flatten();
                return Ok(TransportConnectResult { stream, connected_addr, local_addr, route_report: None });
            }
            Err(err) => {
                last_error =
                    Some(TransportConnectError::new(TransportFailureStage::Socks5Negotiation, err.to_string()));
            }
        }
    }
    Err(last_error.unwrap_or_else(|| {
        TransportConnectError::new(TransportFailureStage::Socks5Negotiation, "no_target_candidates")
    }))
}

pub fn negotiate_socks5(proxy: ProbeStream, target: &TargetAddress, port: u16) -> Result<ProbeStream, TransportError> {
    negotiate_socks5_with_credentials(proxy, target, port, None, None)
}

fn negotiate_socks5_with_credentials(
    proxy: ProbeStream,
    target: &TargetAddress,
    port: u16,
    credentials: Option<&Socks5Credentials>,
    should_abort: Option<AbortCheck<'_>>,
) -> Result<ProbeStream, TransportError> {
    let timeout = bounded_scan_io_timeout(IO_TIMEOUT).map_err(|_| TransportError::ScanDeadlineExceeded)?;
    let deadline = std::time::Instant::now() + timeout;
    let deadline =
        ripdpi_diagnostics_contracts::util::active_scan_io_deadline().map_or(deadline, |scan| scan.min(deadline));
    proxy.set_nonblocking(true)?;
    let target = socks5_target(target, port);
    debug_assert!(
        tokio::runtime::Handle::try_current().is_err(),
        "negotiate_socks5 builds its own runtime and must not be called from within a tokio runtime context",
    );
    let runtime = tokio::runtime::Builder::new_current_thread().enable_io().enable_time().build()?;
    let auth = credentials.map(|credentials| AuthenticationMethod::Password {
        username: credentials.username().to_string(),
        password: credentials.password().to_string(),
    });
    let proxy = runtime.block_on(async move {
        match proxy {
            ProbeStream::Tcp(stream) => {
                let stream = tokio::net::TcpStream::from_std(stream)?;
                Ok::<_, TransportError>(ProbeStream::Tcp(
                    socks5_connect(stream, auth, target, deadline, should_abort).await?.into_std()?,
                ))
            }
            ProbeStream::Unix(stream) => {
                let stream = tokio::net::UnixStream::from_std(stream)?;
                Ok(ProbeStream::Unix(socks5_connect(stream, auth, target, deadline, should_abort).await?.into_std()?))
            }
        }
    })?;
    proxy.set_nonblocking(false)?;
    proxy.set_read_timeout(Some(timeout))?;
    proxy.set_write_timeout(Some(timeout))?;
    Ok(proxy)
}

/// # Cancel safety
///
/// NOT cancel-safe: dropping the future mid-negotiation closes the stream and leaves the proxy handshake incomplete.
async fn socks5_connect<S>(
    stream: S,
    auth: Option<AuthenticationMethod>,
    target: Socks5TargetAddr,
    deadline: std::time::Instant,
    should_abort: Option<AbortCheck<'_>>,
) -> Result<S, TransportError>
where
    S: tokio::io::AsyncRead + tokio::io::AsyncWrite + Unpin,
{
    let operation = async move {
        let mut socks = Socks5Stream::use_stream(stream, auth, Socks5Config::default()).await?;
        socks.request(Socks5Command::TCPConnect, target).await?;
        Ok::<_, SocksError>(socks.get_socket())
    };
    let mut operation = std::pin::pin!(operation);
    let deadline = tokio::time::Instant::from_std(deadline);
    loop {
        if let Some(reason) = should_abort.and_then(|check| check()) {
            break Err(TransportError::ProbeAborted(reason));
        }
        let remaining = deadline.saturating_duration_since(tokio::time::Instant::now());
        if remaining.is_zero() {
            break Err(TransportError::SocksNegotiationTimedOut);
        }
        let wait = should_abort.map_or(remaining, |_| remaining.min(ABORT_POLL_INTERVAL));
        if let Ok(outcome) = tokio::time::timeout(wait, operation.as_mut()).await {
            break if tokio::time::Instant::now() >= deadline {
                Err(TransportError::SocksNegotiationTimedOut)
            } else {
                outcome.map_err(TransportError::Socks)
            };
        }
    }
}

fn socks5_target(target: &TargetAddress, port: u16) -> Socks5TargetAddr {
    match target {
        TargetAddress::Ip(ip) => Socks5TargetAddr::Ip(SocketAddr::new(*ip, port)),
        TargetAddress::Host(host) => Socks5TargetAddr::Domain(host.clone(), port),
    }
}

pub fn socks5_noauth_handshake(stream: &mut ProbeStream) -> Result<(), TransportError> {
    socks5_handshake(stream, None)
}

fn socks5_handshake(stream: &mut ProbeStream, credentials: Option<&Socks5Credentials>) -> Result<(), TransportError> {
    let method = if credentials.is_some() { 0x02 } else { 0x00 };
    stream.write_all(&[0x05, 0x01, method])?;
    let mut reply = [0u8; 2];
    stream.read_exact(&mut reply)?;
    if reply != [0x05, method] {
        return Err(TransportError::SocksAuthFailed(reply));
    }
    if let Some(credentials) = credentials {
        let username = credentials.username().as_bytes();
        let password = credentials.password().as_bytes();
        let mut request = Vec::with_capacity(username.len() + password.len() + 3);
        request.extend_from_slice(&[0x01, username.len() as u8]);
        request.extend_from_slice(username);
        request.push(password.len() as u8);
        request.extend_from_slice(password);
        stream.write_all(&request)?;
        stream.read_exact(&mut reply)?;
        if reply != [0x01, 0x00] {
            return Err(TransportError::SocksUserpassFailed(reply[1]));
        }
    }
    Ok(())
}

pub fn socks5_udp_associate(stream: &mut ProbeStream) -> Result<SocketAddr, TransportError> {
    socks5_udp_associate_with_abort(stream, None)
}

fn socks5_udp_associate_with_abort(
    stream: &mut ProbeStream,
    should_abort: Option<AbortCheck<'_>>,
) -> Result<SocketAddr, TransportError> {
    let request = [0x05, 0x03, 0x00, 0x01, 0x00, 0x00, 0x00, 0x00, 0x00, 0x00];
    stream.write_all(&request)?;
    let mut header = [0u8; 4];
    stream.read_exact(&mut header)?;
    if header[0] != 0x05 || header[2] != 0 {
        return Err(std::io::Error::new(std::io::ErrorKind::InvalidData, "invalid SOCKS5 reply header").into());
    }
    if header[1] != 0x00 {
        return Err(TransportError::SocksUdpAssociateFailed(header[1]));
    }
    match header[3] {
        0x01 => {
            let mut addr = [0u8; 4];
            let mut port = [0u8; 2];
            stream.read_exact(&mut addr)?;
            stream.read_exact(&mut port)?;
            Ok(SocketAddr::new(IpAddr::V4(Ipv4Addr::from(addr)), u16::from_be_bytes(port)))
        }
        0x04 => {
            let mut addr = [0u8; 16];
            let mut port = [0u8; 2];
            stream.read_exact(&mut addr)?;
            stream.read_exact(&mut port)?;
            Ok(SocketAddr::new(IpAddr::V6(std::net::Ipv6Addr::from(addr)), u16::from_be_bytes(port)))
        }
        0x03 => {
            let mut length = [0];
            stream.read_exact(&mut length)?;
            if length[0] == 0 {
                return Err(std::io::Error::new(std::io::ErrorKind::InvalidData, "empty SOCKS5 relay host").into());
            }
            let mut host = vec![0; usize::from(length[0])];
            stream.read_exact(&mut host)?;
            let host = String::from_utf8(host)
                .map_err(|_| std::io::Error::new(std::io::ErrorKind::InvalidData, "invalid SOCKS5 relay host"))?;
            let mut port = [0; 2];
            stream.read_exact(&mut port)?;
            let port = u16::from_be_bytes(port);
            if port == 0 {
                return Err(std::io::Error::new(std::io::ErrorKind::InvalidData, "invalid SOCKS5 relay port").into());
            }
            if host.eq_ignore_ascii_case("localhost") || host.eq_ignore_ascii_case("localhost.") {
                return Ok(SocketAddr::new(tcp_peer_addr(stream)?.ip(), port));
            }
            if let Ok(ip) = host.parse() {
                return Ok(SocketAddr::new(ip, port));
            }
            let timeout = bounded_scan_io_timeout(IO_TIMEOUT).map_err(|_| TransportError::ScanDeadlineExceeded)?;
            super::address::resolve_addresses_with_timeout_and_abort(
                &TargetAddress::Host(host),
                port,
                timeout,
                should_abort,
            )?
            .into_iter()
            .next()
            .ok_or(TransportError::NoSocketAddrs)
        }
        atyp => Err(TransportError::SocksUdpAssociateAtypUnsupported(atyp)),
    }
}

fn tcp_peer_addr(stream: &ProbeStream) -> std::io::Result<SocketAddr> {
    stream.peer_addr()?.ok_or_else(|| std::io::Error::new(std::io::ErrorKind::Unsupported, "peer address unavailable"))
}

pub fn normalize_udp_relay_addr(relay_addr: SocketAddr, control: &ProbeStream) -> Result<SocketAddr, TransportError> {
    if relay_addr.port() == 0 {
        return Err(std::io::Error::new(std::io::ErrorKind::InvalidData, "invalid SOCKS5 relay port").into());
    }
    if relay_addr.ip().is_unspecified() {
        let peer = tcp_peer_addr(control)?;
        Ok(SocketAddr::new(peer.ip(), relay_addr.port()))
    } else {
        Ok(relay_addr)
    }
}

pub fn encode_socks5_udp_frame(destination: SocketAddr, payload: &[u8]) -> Vec<u8> {
    let mut frame = Vec::with_capacity(payload.len() + 22);
    frame.extend_from_slice(&[0x00, 0x00, 0x00]);
    match destination {
        SocketAddr::V4(addr) => {
            frame.push(0x01);
            frame.extend_from_slice(&addr.ip().octets());
            frame.extend_from_slice(&addr.port().to_be_bytes());
        }
        SocketAddr::V6(addr) => {
            frame.push(0x04);
            frame.extend_from_slice(&addr.ip().octets());
            frame.extend_from_slice(&addr.port().to_be_bytes());
        }
    }
    frame.extend_from_slice(payload);
    frame
}

pub fn decode_socks5_udp_frame(frame: &[u8]) -> Result<(SocketAddr, Vec<u8>), TransportError> {
    if frame.len() < 10 {
        return Err(TransportError::SocksUdpFrameTooShort);
    }
    validate_udp_rsv_frag(frame)?;
    match frame[3] {
        0x01 => {
            let address = SocketAddr::new(
                IpAddr::V4(Ipv4Addr::new(frame[4], frame[5], frame[6], frame[7])),
                u16::from_be_bytes([frame[8], frame[9]]),
            );
            Ok((address, frame[10..].to_vec()))
        }
        0x04 => {
            if frame.len() < 22 {
                return Err(TransportError::SocksUdpFrameTooShortIpv6);
            }
            let mut raw = [0u8; 16];
            raw.copy_from_slice(&frame[4..20]);
            let address =
                SocketAddr::new(IpAddr::V6(std::net::Ipv6Addr::from(raw)), u16::from_be_bytes([frame[20], frame[21]]));
            Ok((address, frame[22..].to_vec()))
        }
        0x03 => {
            let name_end = 5 + usize::from(frame[4]);
            let full_header = frame.get(..name_end + 2).ok_or(TransportError::SocksUdpFrameTooShort)?;
            let address = std::str::from_utf8(&full_header[5..name_end])
                .ok()
                .and_then(|host| host.parse::<IpAddr>().ok())
                .ok_or(TransportError::SocksUdpAtypUnsupported(0x03))?;
            let port = u16::from_be_bytes([full_header[name_end], full_header[name_end + 1]]);
            Ok((SocketAddr::new(address, port), frame[name_end + 2..].to_vec()))
        }
        atyp => Err(TransportError::SocksUdpAtypUnsupported(atyp)),
    }
}

#[cfg(test)]
mod tests {
    use std::net::{Ipv6Addr, SocketAddr, TcpListener, TcpStream};
    use std::thread;

    use super::*;

    #[test]
    fn encode_decode_socks5_udp_frame_ipv4_roundtrip() {
        let addr: SocketAddr = "1.2.3.4:5678".parse().unwrap();
        let payload = b"hello world";
        let frame = encode_socks5_udp_frame(addr, payload);
        let (decoded_addr, decoded_payload) = decode_socks5_udp_frame(&frame).unwrap();
        assert_eq!(decoded_addr, addr);
        assert_eq!(decoded_payload, payload);
    }

    #[test]
    fn encode_decode_socks5_udp_frame_ipv6_roundtrip() {
        let addr = SocketAddr::new(IpAddr::V6(Ipv6Addr::new(0x2001, 0xdb8, 0, 0, 0, 0, 0, 1)), 443);
        let payload = b"ipv6 test";
        let frame = encode_socks5_udp_frame(addr, payload);
        let (decoded_addr, decoded_payload) = decode_socks5_udp_frame(&frame).unwrap();
        assert_eq!(decoded_addr, addr);
        assert_eq!(decoded_payload, payload);
    }

    #[test]
    fn decode_socks5_udp_frame_rejects_short() {
        assert!(decode_socks5_udp_frame(&[0; 5]).is_err());
    }

    #[test]
    fn decode_socks5_udp_frame_rejects_unknown_atyp() {
        let mut frame = vec![0x00, 0x00, 0x00, 0x02];
        frame.extend_from_slice(&[0; 10]);
        assert!(decode_socks5_udp_frame(&frame).is_err());
    }

    #[test]
    fn decode_socks5_udp_frame_rejects_nonzero_reserved_bytes() {
        let addr: SocketAddr = "1.2.3.4:5678".parse().unwrap();
        let mut frame = encode_socks5_udp_frame(addr, b"payload");
        frame[0] = 0x01;

        let err = decode_socks5_udp_frame(&frame).unwrap_err();
        assert!(err.to_string().contains("reserved"));
    }

    #[test]
    fn decode_socks5_udp_frame_rejects_nonzero_frag() {
        let addr: SocketAddr = "1.2.3.4:5678".parse().unwrap();
        let mut frame = encode_socks5_udp_frame(addr, b"payload");
        frame[2] = 0x01;

        let err = decode_socks5_udp_frame(&frame).unwrap_err();
        assert!(err.to_string().contains("fragmentation"));
    }

    #[test]
    fn authenticated_handshake_precedes_udp_associate() {
        let listener = TcpListener::bind((Ipv4Addr::LOCALHOST, 0)).expect("bind SOCKS fixture");
        let address = listener.local_addr().expect("SOCKS fixture address");
        let server = thread::spawn(move || {
            let (mut stream, _) = listener.accept().expect("accept SOCKS control stream");
            let mut greeting = [0u8; 3];
            stream.read_exact(&mut greeting).expect("read USERPASS greeting");
            assert_eq!(greeting, [0x05, 0x01, 0x02]);
            stream.write_all(&[0x05, 0x02]).expect("select USERPASS");

            let mut auth = [0u8; 14];
            stream.read_exact(&mut auth).expect("read USERPASS credentials");
            assert_eq!(&auth, b"\x01\x07attempt\x04test");
            stream.write_all(&[0x01, 0x00]).expect("accept USERPASS credentials");

            let mut associate = [0u8; 10];
            stream.read_exact(&mut associate).expect("read UDP ASSOCIATE");
            assert_eq!(associate, [0x05, 0x03, 0x00, 0x01, 0, 0, 0, 0, 0, 0]);
            stream
                .write_all(&[0x05, 0x00, 0x00, 0x01, 127, 0, 0, 1, 0x12, 0x34])
                .expect("write UDP ASSOCIATE response");
        });

        let credentials = Socks5Credentials::new("attempt", "test").expect("valid credentials");
        let mut control: ProbeStream = TcpStream::connect(address).expect("connect SOCKS fixture").into();
        socks5_handshake(&mut control, Some(&credentials)).expect("authenticate SOCKS control stream");
        assert_eq!(
            socks5_udp_associate(&mut control).expect("associate UDP relay"),
            "127.0.0.1:4660".parse().expect("relay address"),
        );
        server.join().expect("SOCKS fixture thread");
    }
}
