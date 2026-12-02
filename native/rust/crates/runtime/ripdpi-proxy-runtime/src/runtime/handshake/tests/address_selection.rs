use super::*;
use ripdpi_proxy_runtime_adapter::model::config::{
    DestinationIpMatcher, DestinationIpMatcherKind, DestinationRoutingAction, DestinationRoutingNetwork,
    DestinationRoutingRule,
};
use std::io::{BufRead, BufReader};
use std::net::Ipv6Addr;

const HOST: &[u8] = b"dual.test";
const PAYLOAD: &[u8] = b"one proxy request\0\xff";

fn accept_by(listener: &TcpListener, deadline: Instant) -> TcpStream {
    listener.set_nonblocking(true).unwrap();
    loop {
        match listener.accept() {
            Ok((stream, _)) => {
                stream.set_nonblocking(false).unwrap();
                return stream;
            }
            Err(err) if err.kind() == ErrorKind::WouldBlock && Instant::now() < deadline => {
                thread::sleep(Duration::from_millis(5));
            }
            Err(err) => panic!("expected a loopback connection: {err}"),
        }
    }
}

fn address_dns(
    expected_types: &'static [u16],
    v4_answers: &'static [Ipv4Addr],
    before_reply: impl Fn() + Send + 'static,
) -> (ProxyRuntimeContext, thread::JoinHandle<()>) {
    let dns = TcpListener::bind((Ipv4Addr::LOCALHOST, 0)).unwrap();
    let context = fixture_runtime_context(dns.local_addr().unwrap().port());
    let worker = thread::spawn(move || {
        let deadline = Instant::now() + Duration::from_secs(6);
        let mut types = Vec::new();
        for _ in expected_types {
            let mut stream = accept_by(&dns, deadline);
            stream.set_read_timeout(Some(Duration::from_secs(3))).unwrap();
            stream.set_write_timeout(Some(Duration::from_secs(3))).unwrap();
            let mut reader = BufReader::new(&stream);
            let mut length = None;
            for line in reader.by_ref().lines().map(Result::unwrap).take_while(|line| !line.is_empty()) {
                if let Some((_, value)) = line.split_once(':').filter(|(k, _)| k.eq_ignore_ascii_case("content-length"))
                {
                    length = Some(value.trim().parse::<usize>().unwrap());
                }
            }
            let mut query = vec![0; length.expect("DNS POST length")];
            reader.read_exact(&mut query).unwrap();
            let name = b"\x04dual\x04test\0";
            assert_eq!(&query[12..12 + name.len()], name);
            let question_end = 12 + name.len() + 4;
            let kind = u16::from_be_bytes(query[question_end - 4..question_end - 2].try_into().unwrap());
            types.push(kind);
            let addresses: Vec<Vec<u8>> = match kind {
                1 => v4_answers.iter().map(|ip| ip.octets().to_vec()).collect(),
                28 => vec![Ipv6Addr::LOCALHOST.octets().to_vec()],
                _ => panic!("unexpected DNS type {kind}"),
            };
            let mut answer = query[..question_end].to_vec();
            answer[2..12].copy_from_slice(&[0x81, 0x80, 0, 1, 0, addresses.len() as u8, 0, 0, 0, 0]);
            for address in addresses {
                answer.extend([0xc0, 12]);
                answer.extend(kind.to_be_bytes());
                answer.extend([0, 1, 0, 0, 0, 30, 0, address.len() as u8]);
                answer.extend(address);
            }
            before_reply();
            write!(stream, "HTTP/1.1 200 OK\r\nContent-Type: application/dns-message\r\nContent-Length: {}\r\nConnection: close\r\n\r\n", answer.len()).unwrap();
            stream.write_all(&answer).unwrap();
        }
        types.sort_unstable();
        assert_eq!(types, expected_types);
    });
    (context, worker)
}

fn test_config() -> RuntimeConfig {
    let mut config = RuntimeConfig::default();
    config.timeouts.connect_timeout_ms = 600;
    config
}

fn proxy_exchange(
    config: RuntimeConfig,
    port: u16,
    http: bool,
    v4_answers: &'static [Ipv4Addr],
) -> (TcpStream, thread::JoinHandle<std::io::Result<()>>, thread::JoinHandle<()>) {
    let (context, dns) = address_dns(if config.network.ipv6 { &[1, 28] } else { &[1] }, v4_answers, || {});
    let state = runtime_state_with_context(config, Some(context));
    let (mut client, server) = connected_pair();
    client.set_read_timeout(Some(Duration::from_secs(5))).unwrap();
    client.set_write_timeout(Some(Duration::from_secs(5))).unwrap();
    let proxy = thread::spawn(move || super::super::handle_client(server, &state));
    if http {
        write!(client, "CONNECT dual.test:{port} HTTP/1.1\r\nHost: dual.test:{port}\r\n\r\n").unwrap();
    } else {
        let mut request = vec![5, 1, 0, 5, 1, 0, 3, HOST.len() as u8];
        request.extend(HOST);
        request.extend(port.to_be_bytes());
        client.write_all(&request).unwrap();
        let mut negotiation = [0; 2];
        client.read_exact(&mut negotiation).unwrap();
        assert_eq!(negotiation, [5, 0]);
    }
    (client, proxy, dns)
}

fn origins() -> (TcpListener, socket2::Socket, u16) {
    for _ in 0..64 {
        let refused = socket2::Socket::new(socket2::Domain::IPV4, socket2::Type::STREAM, None).unwrap();
        refused.bind(&SocketAddr::from((Ipv4Addr::LOCALHOST, 0)).into()).unwrap();
        let port = refused.local_addr().unwrap().as_socket().unwrap().port();
        match TcpListener::bind((Ipv6Addr::LOCALHOST, port)) {
            Ok(origin) => return (origin, refused, port),
            Err(err) if err.kind() == ErrorKind::AddrInUse => continue,
            Err(err) => panic!("unable to bind IPv6 loopback: {err}"),
        }
    }
    panic!("no free loopback port shared by both address families")
}

fn join<T>(worker: thread::JoinHandle<T>) -> T {
    let deadline = Instant::now() + Duration::from_secs(7);
    while !worker.is_finished() {
        assert!(Instant::now() < deadline, "test worker did not stop");
        thread::sleep(Duration::from_millis(5));
    }
    worker.join().unwrap()
}

fn check_delivery(client: &mut TcpStream, origin: &TcpListener) {
    client.write_all(PAYLOAD).unwrap();
    client.shutdown(Shutdown::Write).unwrap();
    origin.set_nonblocking(true).unwrap();
    let (mut peer, _) = origin.accept().expect("SOCKS/HTTP success requires an established upstream");
    peer.set_nonblocking(false).unwrap();
    peer.set_read_timeout(Some(Duration::from_secs(3))).unwrap();
    let mut delivered = Vec::new();
    peer.read_to_end(&mut delivered).unwrap();
    assert_eq!(delivered, PAYLOAD);
    drop(peer);
}

#[test]
fn domain_connect_uses_second_ipv4_with_ipv6_disabled() {
    const V4_ANSWERS: &[Ipv4Addr] = &[Ipv4Addr::new(127, 0, 0, 2), Ipv4Addr::LOCALHOST];
    let origin = TcpListener::bind((Ipv4Addr::LOCALHOST, 0)).unwrap();
    let port = origin.local_addr().unwrap().port();
    let mut config = test_config();
    config.network.ipv6 = false;
    let (mut client, proxy, dns) = proxy_exchange(config, port, false, V4_ANSWERS);
    let mut reply = [0; 10];
    client.read_exact(&mut reply).unwrap();
    assert_eq!(&reply[..4], &[5, 0, 0, 1]);
    check_delivery(&mut client, &origin);
    drop(client);
    join(proxy).unwrap();
    join(dns);
    assert_eq!(origin.accept().unwrap_err().kind(), ErrorKind::WouldBlock);
}

#[test]
fn domain_connect_forwards_once_to_ipv6_when_ipv4_is_unreachable() {
    for http in [false, true] {
        let (origin, _refused, port) = origins();
        let mut config = test_config();
        config.network.ipv6 = true;
        config.network.http_connect = http;
        let (mut client, proxy, dns) = proxy_exchange(config, port, http, &[Ipv4Addr::LOCALHOST]);
        if http {
            let mut reply = [0; 19];
            client.read_exact(&mut reply).unwrap();
            assert_eq!(&reply, b"HTTP/1.1 200 OK\r\n\r\n");
        } else {
            let mut header = [0; 4];
            client.read_exact(&mut header).unwrap();
            assert_eq!(header, [5, 0, 0, 4], "the IPv6 origin must accept the connection");
            client.read_exact(&mut [0; 18]).unwrap();
        }
        check_delivery(&mut client, &origin);
        drop(client);
        join(proxy).unwrap();
        join(dns);
        assert_eq!(origin.accept().unwrap_err().kind(), ErrorKind::WouldBlock);
    }
}

#[test]
fn reachable_ipv6_is_excluded_by_family_setting_or_address_policy() {
    for ipv6 in [false, true] {
        let (origin, _refused, port) = origins();
        let mut config = test_config();
        config.network.ipv6 = ipv6;
        if ipv6 {
            config.destination_routing.rules.push(DestinationRoutingRule {
                action: DestinationRoutingAction::Block,
                network: DestinationRoutingNetwork::Tcp,
                domains: Vec::new(),
                ip_ranges: vec![DestinationIpMatcher { kind: DestinationIpMatcherKind::Cidr, value: "::1/128".into() }],
                destination_ports: Vec::new(),
            });
        }
        let (mut client, proxy, dns) = proxy_exchange(config, port, false, &[Ipv4Addr::LOCALHOST]);
        let mut header = [0; 4];
        client.read_exact(&mut header).unwrap();
        assert_eq!(header[0], 5);
        assert_ne!(header[1], 0, "excluded address received a successful SOCKS reply");
        drop(client);
        assert!(join(proxy).is_err());
        join(dns);
        origin.set_nonblocking(true).unwrap();
        assert_eq!(origin.accept().unwrap_err().kind(), ErrorKind::WouldBlock);
    }
}

#[test]
fn direct_ipv6_wins_while_ipv4_waits_for_its_socks_greeting() {
    use ripdpi_proxy_runtime_adapter::model::config::UpstreamSocksConfig;

    let (origin, _refused, port) = origins();
    let carrier = TcpListener::bind((Ipv4Addr::LOCALHOST, 0)).unwrap();
    let mut config = test_config();
    config.timeouts.connect_timeout_ms = 10_000;
    config.network.ipv6 = true;
    config.groups[0].policy.ext_socks = Some(UpstreamSocksConfig { addr: carrier.local_addr().unwrap(), auth: None });
    config.destination_routing.rules.push(DestinationRoutingRule {
        action: DestinationRoutingAction::Direct,
        network: DestinationRoutingNetwork::Tcp,
        domains: Vec::new(),
        ip_ranges: vec![DestinationIpMatcher { kind: DestinationIpMatcherKind::Cidr, value: "::1/128".into() }],
        destination_ports: Vec::new(),
    });
    let (mut client, proxy, dns) = proxy_exchange(config, port, false, &[Ipv4Addr::LOCALHOST]);
    let mut pending = accept_by(&carrier, Instant::now() + Duration::from_secs(3));
    pending.set_read_timeout(Some(Duration::from_secs(2))).unwrap();
    let mut greeting = [0; 3];
    pending.read_exact(&mut greeting).unwrap();
    assert_eq!(greeting, [5, 1, 0]);
    client.set_read_timeout(Some(Duration::from_secs(3))).unwrap();
    let mut reply = [0; 22];
    client.read_exact(&mut reply).expect("the direct IPv6 reply must precede the ten-second carrier timeout");
    assert_eq!(&reply[..4], &[5, 0, 0, 4]);
    check_delivery(&mut client, &origin);
    match pending.read(&mut [0; 1]) {
        Ok(0) => {}
        Err(err) if err.kind() == ErrorKind::ConnectionReset => {}
        observed => panic!("unused SOCKS carrier should close after the greeting: {observed:?}"),
    }
    drop(client);
    join(proxy).unwrap();
    join(dns);
    assert_eq!(origin.accept().unwrap_err().kind(), ErrorKind::WouldBlock);
}

#[test]
fn overlapping_tcp_and_udp_handshakes_receive_one_local_dns_answer() {
    use std::sync::mpsc;
    for same_runtime in [true, false] {
        let (started, waiting) = mpsc::channel();
        let (release, gate) = mpsc::channel();
        let timeout = Duration::from_secs(4);
        let expected_types: &[u16] = if same_runtime { &[1] } else { &[1, 1] };
        let (context, dns) = address_dns(expected_types, &[Ipv4Addr::LOCALHOST], move || {
            if started.send(()).is_ok() {
                gate.recv_timeout(timeout).unwrap();
            }
        });
        let mut config = test_config();
        config.network.ipv6 = false;
        let state = runtime_state_with_context(config.clone(), Some(context.clone()));
        let udp_state = if same_runtime { state.clone() } else { runtime_state_with_context(config, Some(context)) };
        thread::scope(|scope| {
            let tcp = scope.spawn(|| state.resolve_tcp_addresses("dual.test", Instant::now() + timeout));
            waiting.recv_timeout(timeout).expect("TCP lookup reached the local resolver");
            drop(waiting);
            let polls = std::cell::Cell::new(0);
            let answer = udp_state.resolve_udp_name_with_cancel("dual.test", &|| {
                polls.set(polls.get() + 1);
                if polls.get() == 3 {
                    let _ = release.send(());
                }
                false
            });
            assert_eq!(answer.map(|addr| addr.ip()), Some(Ipv4Addr::LOCALHOST.into()));
            assert_eq!(tcp.join().unwrap(), vec![std::net::IpAddr::V4(Ipv4Addr::LOCALHOST)]);
        });
        dns.join().unwrap();
    }
}
