use std::io::{self, ErrorKind, Read, Write};
use std::net::{IpAddr, Ipv4Addr, SocketAddr, TcpListener, TcpStream, ToSocketAddrs, UdpSocket};
use std::sync::Arc;
use std::sync::atomic::{AtomicBool, Ordering};
use std::thread::{self, JoinHandle};

use crate::event::{EventLog, event};
use crate::fault::FaultController;
use crate::stack::socks_udp::{advertised_udp_relay_addr, udp_forward_bind_address};
use crate::types::{
    FixtureConfig, FixtureFaultOutcome, FixtureFaultTarget, IO_POLL_DELAY, IO_TIMEOUT, SOCKS_IO_TIMEOUT,
};

pub(crate) fn start_socks5_server(
    config: FixtureConfig,
    stop: Arc<AtomicBool>,
    events: EventLog,
    faults: FaultController,
) -> io::Result<(JoinHandle<()>, u16)> {
    let listener = TcpListener::bind((config.bind_host.as_str(), config.socks5_port))?;
    let (listener, udp_socket) = bind_udp_relay_socket(&config, listener)?;
    listener.set_nonblocking(true)?;
    let local_port = listener.local_addr()?.port();
    udp_socket.set_read_timeout(Some(IO_TIMEOUT))?;
    let udp_local = udp_socket.local_addr()?;
    let advertised_udp_relay = advertised_udp_relay_addr(udp_local, &config.android_host)?;
    let udp_shared = Arc::new(udp_socket);
    Ok((
        thread::spawn(move || {
            let udp_worker = {
                let udp_socket = udp_shared.clone();
                let stop = stop.clone();
                let events = events.clone();
                let config = config.clone();
                thread::spawn(move || {
                    let mut frame = [0u8; 65535];
                    while !stop.load(Ordering::Relaxed) {
                        match udp_socket.recv_from(&mut frame) {
                            Ok((size, peer)) => {
                                if let Ok((destination, payload)) = decode_socks5_udp_frame(&frame[..size]) {
                                    let mapped = map_socket_addr(destination, &config);
                                    events.record(event(
                                        "socks5_relay",
                                        "udp",
                                        peer,
                                        Some(udp_local),
                                        &mapped.to_string(),
                                        payload.len(),
                                        None,
                                    ));
                                    if let Ok(forward) = UdpSocket::bind(udp_forward_bind_address(mapped)) {
                                        let _ = forward.set_read_timeout(Some(SOCKS_IO_TIMEOUT));
                                        let _ = forward.send_to(&payload, mapped);
                                        let mut response = [0u8; 4096];
                                        if let Ok((read, from)) = forward.recv_from(&mut response) {
                                            let reply = encode_socks5_udp_frame(from, &response[..read]);
                                            let _ = udp_socket.send_to(&reply, peer);
                                        }
                                    }
                                }
                            }
                            Err(err) if matches!(err.kind(), ErrorKind::WouldBlock | ErrorKind::TimedOut) => {}
                            Err(_) => break,
                        }
                    }
                })
            };

            while !stop.load(Ordering::Relaxed) {
                match listener.accept() {
                    Ok((mut stream, peer)) => {
                        let config = config.clone();
                        let events = events.clone();
                        let faults = faults.clone();
                        thread::spawn(move || {
                            let _ = stream.set_nonblocking(false);
                            let local = stream.local_addr().ok();
                            let _ = stream.set_read_timeout(Some(SOCKS_IO_TIMEOUT));
                            let _ = stream.set_write_timeout(Some(SOCKS_IO_TIMEOUT));
                            if let Err(err) = read_socks_greeting(&mut stream) {
                                events.record(event(
                                    "socks5_error",
                                    "tcp",
                                    peer,
                                    local,
                                    &format!("greeting:{err}"),
                                    0,
                                    None,
                                ));
                                return;
                            }
                            if let Err(err) = stream.write_all(&[0x05, 0x00]) {
                                events.record(event(
                                    "socks5_error",
                                    "tcp",
                                    peer,
                                    local,
                                    &format!("greeting_reply:{err}"),
                                    0,
                                    None,
                                ));
                                return;
                            }

                            let mut header = [0u8; 4];
                            if let Err(err) = read_exact_with_retry(&mut stream, &mut header) {
                                events.record(event(
                                    "socks5_error",
                                    "tcp",
                                    peer,
                                    local,
                                    &format!("header:{err}"),
                                    0,
                                    None,
                                ));
                                return;
                            }

                            match header[1] {
                                0x01 => {
                                    let target = match read_socks_target(&mut stream, header[3]) {
                                        Ok(target) => target,
                                        Err(err) => {
                                            events.record(event(
                                                "socks5_error",
                                                "tcp",
                                                peer,
                                                local,
                                                &format!("target:{err}"),
                                                0,
                                                None,
                                            ));
                                            return;
                                        }
                                    };
                                    let mapped = map_target(target, &config).and_then(|target| resolve_target(&target));
                                    let Some(mapped) = mapped.ok() else {
                                        events.record(event(
                                            "socks5_error",
                                            "tcp",
                                            peer,
                                            local,
                                            "mapped_target_unavailable",
                                            0,
                                            None,
                                        ));
                                        let _ = stream.write_all(&encode_socks_reply_failure());
                                        return;
                                    };
                                    if let Some(_fault) = faults
                                        .take_matching(FixtureFaultTarget::Socks5Relay, |outcome| {
                                            matches!(outcome, FixtureFaultOutcome::SocksRejectConnect)
                                        })
                                    {
                                        events.record(event(
                                            "socks5_relay",
                                            "tcp",
                                            peer,
                                            local,
                                            &format!("fault:{mapped}"),
                                            0,
                                            None,
                                        ));
                                        let _ = stream.write_all(&encode_socks_reply_failure());
                                        return;
                                    }
                                    events.record(event(
                                        "socks5_relay",
                                        "tcp",
                                        peer,
                                        local,
                                        &mapped.to_string(),
                                        0,
                                        None,
                                    ));
                                    match TcpStream::connect_timeout(&mapped, SOCKS_IO_TIMEOUT) {
                                        Ok(upstream) => {
                                            let _ = stream.write_all(&encode_socks_reply(mapped));
                                            relay_bidirectional(stream, upstream);
                                        }
                                        Err(_) => {
                                            let _ = stream.write_all(&encode_socks_reply_failure());
                                        }
                                    }
                                }
                                0x03 => {
                                    if consume_socks_addr(&mut stream, header[3]).is_err() {
                                        return;
                                    }
                                    events.record(event("socks5_relay", "udp", peer, local, "udp_associate", 0, None));
                                    let _ = stream.write_all(&encode_socks_reply(advertised_udp_relay));
                                    let mut buf = [0u8; 16];
                                    loop {
                                        match stream.read(&mut buf) {
                                            Ok(0) => break,
                                            Ok(_) => {}
                                            Err(err)
                                                if matches!(
                                                    err.kind(),
                                                    ErrorKind::WouldBlock | ErrorKind::TimedOut
                                                ) => {}
                                            Err(_) => break,
                                        }
                                        thread::sleep(IO_POLL_DELAY);
                                    }
                                }
                                _ => {
                                    let _ = stream.write_all(&encode_socks_reply_failure());
                                }
                            }
                        });
                    }
                    Err(err) if err.kind() == ErrorKind::WouldBlock => thread::sleep(IO_POLL_DELAY),
                    Err(_) => break,
                }
            }

            let _ = udp_worker.join();
        }),
        local_port,
    ))
}

fn bind_udp_relay_socket(config: &FixtureConfig, listener: TcpListener) -> io::Result<(TcpListener, UdpSocket)> {
    // A dynamic TCP port does not reserve the same number for UDP.
    // Keep explicit ports strict; advertise the separately bound UDP endpoint.
    let udp_socket = UdpSocket::bind((config.bind_host.as_str(), config.socks5_port))?;
    Ok((listener, udp_socket))
}

#[derive(Debug, Clone)]
pub(crate) enum SocksTarget {
    Socket(SocketAddr),
    Domain(String, u16),
}

fn read_socks_greeting(stream: &mut TcpStream) -> io::Result<()> {
    let mut header = [0u8; 2];
    read_exact_with_retry(stream, &mut header)?;
    let methods_len = header[1] as usize;
    let mut methods = vec![0u8; methods_len];
    read_exact_with_retry(stream, &mut methods)
}

fn consume_socks_addr(stream: &mut TcpStream, atyp: u8) -> io::Result<()> {
    match atyp {
        0x01 => {
            let mut buf = [0u8; 6];
            read_exact_with_retry(stream, &mut buf)
        }
        0x04 => {
            let mut buf = [0u8; 18];
            read_exact_with_retry(stream, &mut buf)
        }
        0x03 => {
            let mut len = [0u8; 1];
            read_exact_with_retry(stream, &mut len)?;
            let mut buf = vec![0u8; len[0] as usize + 2];
            read_exact_with_retry(stream, &mut buf)
        }
        _ => Err(io::Error::new(ErrorKind::InvalidData, "unsupported atyp")),
    }
}

fn read_socks_target(stream: &mut TcpStream, atyp: u8) -> io::Result<SocksTarget> {
    match atyp {
        0x01 => {
            let mut addr = [0u8; 4];
            let mut port = [0u8; 2];
            read_exact_with_retry(stream, &mut addr)?;
            read_exact_with_retry(stream, &mut port)?;
            Ok(SocksTarget::Socket(SocketAddr::new(IpAddr::V4(Ipv4Addr::from(addr)), u16::from_be_bytes(port))))
        }
        0x03 => {
            let mut len = [0u8; 1];
            read_exact_with_retry(stream, &mut len)?;
            let mut domain = vec![0u8; len[0] as usize];
            let mut port = [0u8; 2];
            read_exact_with_retry(stream, &mut domain)?;
            read_exact_with_retry(stream, &mut port)?;
            Ok(SocksTarget::Domain(String::from_utf8_lossy(&domain).to_string(), u16::from_be_bytes(port)))
        }
        0x04 => {
            let mut addr = [0u8; 16];
            let mut port = [0u8; 2];
            read_exact_with_retry(stream, &mut addr)?;
            read_exact_with_retry(stream, &mut port)?;
            Ok(SocksTarget::Socket(SocketAddr::new(IpAddr::from(addr), u16::from_be_bytes(port))))
        }
        _ => Err(io::Error::new(ErrorKind::InvalidData, "unsupported atyp")),
    }
}

fn read_exact_with_retry(stream: &mut TcpStream, mut buf: &mut [u8]) -> io::Result<()> {
    let deadline = std::time::Instant::now() + SOCKS_IO_TIMEOUT;
    while !buf.is_empty() {
        match stream.read(buf) {
            Ok(0) => return Err(io::Error::new(ErrorKind::UnexpectedEof, "unexpected EOF")),
            Ok(read) => {
                let (_, rest) = buf.split_at_mut(read);
                buf = rest;
            }
            Err(err) if matches!(err.kind(), ErrorKind::WouldBlock | ErrorKind::TimedOut) => {
                if std::time::Instant::now() >= deadline {
                    return Err(err);
                }
                thread::sleep(IO_POLL_DELAY);
            }
            Err(err) => return Err(err),
        }
    }
    Ok(())
}

pub(crate) fn map_target(target: SocksTarget, config: &FixtureConfig) -> io::Result<SocksTarget> {
    Ok(match target {
        SocksTarget::Socket(address) => SocksTarget::Socket(map_socket_addr(address, config)),
        SocksTarget::Domain(domain, port) => {
            if domain == config.fixture_domain {
                SocksTarget::Socket(SocketAddr::new(IpAddr::V4(Ipv4Addr::LOCALHOST), port))
            } else {
                SocksTarget::Domain(domain, port)
            }
        }
    })
}

fn resolve_target(target: &SocksTarget) -> io::Result<SocketAddr> {
    match target {
        SocksTarget::Socket(address) => Ok(*address),
        SocksTarget::Domain(domain, port) => (domain.as_str(), *port)
            .to_socket_addrs()?
            .next()
            .ok_or_else(|| io::Error::new(ErrorKind::AddrNotAvailable, "no target addr")),
    }
}

pub(crate) fn map_socket_addr(address: SocketAddr, config: &FixtureConfig) -> SocketAddr {
    let fixture_ip =
        config.fixture_ipv4.parse::<IpAddr>().unwrap_or_else(|_| IpAddr::V4(Ipv4Addr::new(198, 18, 0, 10)));
    if address.ip() == fixture_ip { SocketAddr::new(IpAddr::V4(Ipv4Addr::LOCALHOST), address.port()) } else { address }
}

fn encode_socks_reply(address: SocketAddr) -> Vec<u8> {
    match address {
        SocketAddr::V4(addr) => {
            let mut reply = vec![0x05, 0x00, 0x00, 0x01];
            reply.extend_from_slice(&addr.ip().octets());
            reply.extend_from_slice(&addr.port().to_be_bytes());
            reply
        }
        SocketAddr::V6(addr) => {
            let mut reply = vec![0x05, 0x00, 0x00, 0x04];
            reply.extend_from_slice(&addr.ip().octets());
            reply.extend_from_slice(&addr.port().to_be_bytes());
            reply
        }
    }
}

fn encode_socks_reply_failure() -> Vec<u8> {
    vec![0x05, 0x01, 0x00, 0x01, 0, 0, 0, 0, 0, 0]
}

fn relay_bidirectional(client: TcpStream, upstream: TcpStream) {
    let _ = client.set_read_timeout(None);
    let _ = client.set_write_timeout(None);
    let _ = upstream.set_read_timeout(None);
    let _ = upstream.set_write_timeout(None);
    let Ok(mut client_reader) = client.try_clone() else {
        return;
    };
    let mut client_writer = client;
    let Ok(mut upstream_reader) = upstream.try_clone() else {
        return;
    };
    let mut upstream_writer = upstream;
    let to_upstream = thread::spawn(move || {
        let _ = io::copy(&mut client_reader, &mut upstream_writer);
    });
    let _ = io::copy(&mut upstream_reader, &mut client_writer);
    let _ = to_upstream.join();
}

pub(crate) fn encode_socks5_udp_frame(destination: SocketAddr, payload: &[u8]) -> Vec<u8> {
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

pub(crate) fn decode_socks5_udp_frame(frame: &[u8]) -> Result<(SocketAddr, Vec<u8>), io::Error> {
    if frame.len() < 10 {
        return Err(io::Error::new(ErrorKind::InvalidData, "SOCKS5 UDP frame too short"));
    }
    match frame[3] {
        0x01 => Ok((
            SocketAddr::new(
                IpAddr::V4(Ipv4Addr::new(frame[4], frame[5], frame[6], frame[7])),
                u16::from_be_bytes([frame[8], frame[9]]),
            ),
            frame[10..].to_vec(),
        )),
        0x04 => {
            if frame.len() < 22 {
                return Err(io::Error::new(ErrorKind::InvalidData, "SOCKS5 UDP IPv6 frame too short"));
            }
            let mut raw = [0u8; 16];
            raw.copy_from_slice(&frame[4..20]);
            Ok((SocketAddr::new(IpAddr::from(raw), u16::from_be_bytes([frame[20], frame[21]])), frame[22..].to_vec()))
        }
        atyp => Err(io::Error::new(ErrorKind::InvalidData, format!("SOCKS5 UDP atyp unsupported: {atyp}"))),
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    fn reserve_tcp_and_udp_port() -> (TcpListener, UdpSocket) {
        for _ in 0..32 {
            let tcp = TcpListener::bind((crate::types::DEFAULT_BIND_HOST, 0)).expect("bind TCP candidate");
            let address = tcp.local_addr().expect("TCP candidate address");
            match UdpSocket::bind(address) {
                Ok(udp) => return (tcp, udp),
                Err(error) if error.kind() == ErrorKind::AddrInUse => continue,
                Err(error) => panic!("reserve UDP candidate: {error}"),
            }
        }
        panic!("could not reserve a TCP/UDP port pair after 32 candidates");
    }

    #[test]
    fn dynamic_udp_relay_does_not_reuse_occupied_tcp_listener_port() {
        let (listener, occupied_udp) = reserve_tcp_and_udp_port();
        let tcp_address = listener.local_addr().expect("TCP listener address");
        let config = FixtureConfig { socks5_port: 0, ..FixtureConfig::default() };

        let (listener, relay) = bind_udp_relay_socket(&config, listener).expect("independent ephemeral UDP relay");

        assert_eq!(listener.local_addr().unwrap(), tcp_address);
        assert_ne!(relay.local_addr().unwrap().port(), occupied_udp.local_addr().unwrap().port());
        assert_ne!(relay.local_addr().unwrap().port(), 0);
    }

    #[test]
    fn fixed_udp_relay_port_remains_strict_when_occupied() {
        let (listener, _occupied_udp) = reserve_tcp_and_udp_port();
        let config = FixtureConfig {
            socks5_port: listener.local_addr().expect("TCP listener address").port(),
            ..FixtureConfig::default()
        };

        let result = bind_udp_relay_socket(&config, listener);

        assert!(matches!(result, Err(error) if error.kind() == ErrorKind::AddrInUse));
    }
}
