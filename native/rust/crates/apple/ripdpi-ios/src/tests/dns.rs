use ripdpi_dns_resolver::{
    EncryptedDnsConnectHooks, EncryptedDnsEndpoint, EncryptedDnsProtocol as Protocol, EncryptedDnsResolver,
    EncryptedDnsTransport as Transport, ensure_response_matches_query,
};
use ripdpi_packet_dns::{Dns, GATEWAY, Relay};
use ripdpi_packet_io::relay::PacketRelay;
use std::net::{IpAddr, Ipv4Addr, SocketAddr};
use std::sync::{Arc, atomic::Ordering};
use std::time::Duration;
use tokio::io::{AsyncReadExt, AsyncWriteExt};
use tokio::time::timeout;
use tokio_util::sync::CancellationToken;
const TARGET: SocketAddr = SocketAddr::new(IpAddr::V4(GATEWAY), 53);
const BUDGET: Duration = Duration::from_secs(5);
use crate::{MTU, TUNNELS, ripdpi_read, ripdpi_stop, ripdpi_write, start};
use local_network_fixture::{FixtureConfig, FixtureStack};
use ripdpi_dns_resolver::extract_ip_answers;
use rustls::pki_types::{CertificateDer, pem::PemObject};
use std::thread;

const QUERY: &[u8] = b"\xab\xcd\x01\x00\x00\x01\x00\x00\x00\x00\x00\x00\x07fixture\x04test\x00\x00\x01\x00\x01";

fn stack() -> FixtureStack {
    FixtureStack::start(FixtureConfig {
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
    })
    .unwrap()
}

fn resolver(stack: &FixtureStack, protocol: Protocol, proxy: bool, trusted: bool) -> EncryptedDnsResolver {
    with_target(stack, protocol, proxy, trusted, None)
}

fn with_target(
    stack: &FixtureStack,
    protocol: Protocol,
    proxy: bool,
    trusted: bool,
    override_ip: Option<IpAddr>,
) -> EncryptedDnsResolver {
    let m = stack.manifest();
    let port = match protocol {
        Protocol::Doh => m.dns_https_port,
        Protocol::Dot => m.dns_dot_port,
        Protocol::Doq => m.dns_doq_port,
        _ => unreachable!(),
    };
    let cert = CertificateDer::from_pem_slice(m.tls_certificate_pem.as_bytes()).unwrap();
    let host = m.fixture_domain.clone();
    let ip = if proxy { m.fixture_ipv4.parse().unwrap() } else { Ipv4Addr::LOCALHOST.into() };
    let transport = if proxy {
        Transport::Socks5 { host: "192.0.2.99".to_owned(), port: m.socks5_port, credentials: None }
    } else {
        Transport::Direct
    };
    let hooks = if proxy {
        let server = SocketAddr::from((Ipv4Addr::LOCALHOST, m.socks5_port));
        EncryptedDnsConnectHooks::new().with_direct_tcp_connector(move |addr, _| async move {
            assert_eq!(addr.ip(), IpAddr::from([192, 0, 2, 99]));
            tokio::net::TcpStream::connect(server).await?.into_std()
        })
    } else {
        EncryptedDnsConnectHooks::new()
    };
    EncryptedDnsResolver::with_extra_tls_roots_and_connect_hooks(
        EncryptedDnsEndpoint {
            protocol,
            resolver_id: None,
            host: host.clone(),
            port,
            tls_server_name: Some(host.clone()),
            bootstrap_ips: vec![override_ip.unwrap_or(ip)],
            doh_url: (protocol == Protocol::Doh).then(|| format!("https://{host}:{port}/dns-query")),
            dnscrypt_provider_name: None,
            dnscrypt_public_key: None,
            odoh: None,
        },
        transport,
        Duration::from_secs(2),
        if trusted { vec![cert] } else { Vec::new() },
        hooks,
    )
    .unwrap()
}

fn packet_answer(stack: &FixtureStack, resolvers: Vec<EncryptedDnsResolver>) -> Vec<u8> {
    let dns = Dns::for_test(resolvers);
    let worker = start(Ipv4Addr::LOCALHOST.into(), stack.manifest().socks5_port, None, Some(dns)).unwrap();
    let id = TUNNELS.insert(worker);
    let mut packet =
        vec![69, 0, 0, 0, 0, 0, 64, 0, 64, 17, 0, 0, 10, 77, 0, 1, 10, 77, 0, 2, 195, 81, 0, 53, 0, 0, 0, 0];
    packet.extend_from_slice(QUERY);
    let len = u16::try_from(packet.len()).unwrap();
    packet[2..4].copy_from_slice(&len.to_be_bytes());
    packet[24..26].copy_from_slice(&(len - 20).to_be_bytes());
    let sum: u32 = packet[..20].as_chunks::<2>().0.iter().map(|w| u32::from(u16::from_be_bytes(*w))).sum();
    packet[10..12].copy_from_slice(&(!((sum as u16).wrapping_add((sum >> 16) as u16))).to_be_bytes());
    // SAFETY: The packet stays readable and immutable until the write returns.
    assert_eq!(unsafe { ripdpi_write(id, packet.as_ptr(), packet.len()) }, i32::from(len));
    let (tx, rx) = std::sync::mpsc::channel();
    let reader = thread::spawn(move || {
        let mut reply = vec![0; MTU];
        // SAFETY: Only this thread accesses the initialized reply buffer.
        let n = unsafe { ripdpi_read(id, reply.as_mut_ptr(), reply.len()) };
        reply.truncate(usize::try_from(n).unwrap_or_default());
        let _ = tx.send(reply);
    });
    let response = rx.recv_timeout(Duration::from_secs(8));
    let stopped = ripdpi_stop(id);
    reader.join().unwrap();
    assert_eq!(stopped, 0);
    let response = response.unwrap();
    assert_eq!(response[12..20], [10, 77, 0, 2, 10, 77, 0, 1]);
    assert_eq!(response[20..24], [0, 53, 195, 81]);
    let answer = response[28..].to_vec();
    ensure_response_matches_query(QUERY, &answer).unwrap();
    answer
}

#[test]
fn encrypted_packet_routes_and_trust() {
    let stack = stack();
    for (protocol, proxy) in [
        (Protocol::Doh, true),
        (Protocol::Dot, true),
        (Protocol::Doq, false),
        (Protocol::Doh, false),
        (Protocol::Dot, false),
    ] {
        let first = stack.events().snapshot().len();
        let answer = packet_answer(&stack, vec![resolver(&stack, protocol, proxy, true)]);
        assert_eq!(
            extract_ip_answers(&answer).unwrap(),
            [stack.manifest().dns_answer_ipv4.clone()],
            "{protocol:?} via proxy {proxy}"
        );
        let events = stack.events().snapshot();
        assert_eq!(events[first..].iter().any(|e| e.service == "socks5_relay"), proxy);
    }
    let unreachable = with_target(&stack, Protocol::Doh, true, true, Some(IpAddr::from([127, 0, 0, 2])));
    assert_eq!(packet_answer(&stack, vec![unreachable])[3] & 15, 2);
    let untrusted = || resolver(&stack, Protocol::Dot, true, false);
    let rejected = packet_answer(&stack, vec![untrusted()]);
    assert_eq!(rejected[3] & 15, 2);
    let answer = packet_answer(&stack, vec![untrusted(), resolver(&stack, Protocol::Dot, true, true)]);
    assert_eq!(extract_ip_answers(&answer).unwrap(), [stack.manifest().dns_answer_ipv4.clone()]);
    assert!(!stack.events().snapshot().iter().any(|e| e.service == "dns_udp"));
}

#[test]
fn tcp_framing_and_destination_guard() {
    let stack = stack();
    let relay = Relay(Arc::new(Dns::for_test(vec![resolver(&stack, Protocol::Doq, false, true)])));
    tokio::runtime::Builder::new_current_thread().enable_all().build().unwrap().block_on(async {
        assert!(relay.connect_tcp("192.0.2.1:53".parse().unwrap()).await.is_err());
        let mut stream = relay.connect_tcp(TARGET).await.unwrap();
        for _ in 0..2 {
            stream.write_u16(u16::try_from(QUERY.len()).unwrap()).await.unwrap();
            stream.write_all(QUERY).await.unwrap();
            let mut reply = vec![0; usize::from(stream.read_u16().await.unwrap())];
            stream.read_exact(&mut reply).await.unwrap();
            ensure_response_matches_query(QUERY, &reply).unwrap();
            assert_eq!(extract_ip_answers(&reply).unwrap(), [stack.manifest().dns_answer_ipv4.clone()]);
        }
    });
}

#[test]
fn udp_accepts_bounded_concurrent_queries() {
    let stack = stack();
    let relay = Relay(Arc::new(Dns::for_test(vec![resolver(&stack, Protocol::Dot, true, true)])));
    tokio::runtime::Builder::new_current_thread().enable_all().build().unwrap().block_on(async {
        let session = relay.connect_udp().await.unwrap();
        let token = CancellationToken::new();
        let mut query = QUERY.to_vec();
        for id in 0..8 {
            query[1] = id;
            session.send(TARGET, &query, BUDGET, &token).await.unwrap();
        }
        session.send(TARGET, QUERY, BUDGET, &token).await.unwrap();
        assert_eq!(relay.0.stats.tun.tun_queue_drops.load(Ordering::Relaxed), 1);
        let second = relay.connect_udp().await.unwrap();
        let mut other_sources = Vec::new();
        for _ in 0..3 {
            let source = relay.connect_udp().await.unwrap();
            for _ in 0..8 {
                source.send(TARGET, QUERY, BUDGET, &token).await.unwrap();
            }
            other_sources.push(source);
        }
        second.send(TARGET, QUERY, BUDGET, &token).await.unwrap();
        assert_eq!(relay.0.stats.tun.tun_queue_drops.load(Ordering::Relaxed), 2);
        drop(other_sources);
        let mut ids = Vec::new();
        for _ in 0..8 {
            let (from, reply) = timeout(BUDGET, session.receive(&token)).await.unwrap().unwrap();
            assert_eq!(from, TARGET);
            ids.push(reply[1]);
        }
        ids.sort_unstable();
        assert_eq!(ids, (0..8).collect::<Vec<_>>());
    });
}
