#![forbid(unsafe_code)]

use std::io::{self, ErrorKind};
use std::net::{IpAddr, Ipv4Addr, SocketAddr};
use std::sync::Arc;
use std::sync::atomic::{AtomicUsize, Ordering};
use std::time::Duration;

use hickory_proto::op::{Message, MessageType, OpCode, ResponseCode};
use ripdpi_dns_resolver::{
    EncryptedDnsConnectHooks, EncryptedDnsEndpoint, EncryptedDnsProtocol as Protocol, EncryptedDnsResolver,
    EncryptedDnsTransport as Transport, ensure_response_matches_query,
};
use ripdpi_packet_io::relay::{PacketDatagrams, PacketRelay, RelayFuture, RelayStream};
use tokio::io::{AsyncReadExt, AsyncWriteExt, DuplexStream};
use tokio::sync::{Mutex, Semaphore, mpsc};
use tokio::time::timeout;
use tokio_util::sync::CancellationToken;

pub const MTU: usize = 1500;
pub const GATEWAY: Ipv4Addr = Ipv4Addr::new(10, 77, 0, 2);
const TARGET: SocketAddr = SocketAddr::new(IpAddr::V4(GATEWAY), 53);
const BUDGET: Duration = Duration::from_secs(5);

pub struct Dns {
    resolvers: Vec<EncryptedDnsResolver>,
    current: AtomicUsize,
    limit: Arc<Semaphore>,
    pub stats: Arc<ripdpi_tunnel_core::Stats>,
}

fn key(ip: IpAddr) -> IpAddr {
    if let IpAddr::V6(v6) = ip {
        let bytes = v6.octets();
        if bytes[..12] == [0, 100, 255, 155, 0, 0, 0, 0, 0, 0, 0, 0] {
            return Ipv4Addr::new(bytes[12], bytes[13], bytes[14], bytes[15]).into();
        }
    }
    ip
}

fn valid_host(host: &str) -> bool {
    host.len() <= 253
        && host.contains('.')
        && host.rsplit('.').next().is_some_and(|s| s != "localhost" && s.bytes().any(|c| c.is_ascii_lowercase()))
        && host.split('.').all(|s| {
            (1..=63).contains(&s.len())
                && !s.starts_with('-')
                && !s.ends_with('-')
                && s.bytes().all(|c| c.is_ascii_lowercase() || c.is_ascii_digit() || c == b'-')
        })
}

fn permitted(ip: IpAddr) -> bool {
    if ip.is_unspecified() || ip.is_loopback() || ip.is_multicast() {
        return false;
    }
    match ip {
        IpAddr::V4(v) => {
            (1..224).contains(&v.octets()[0]) && !v.is_link_local() && v != Ipv4Addr::new(10, 77, 0, 1) && v != GATEWAY
        }
        IpAddr::V6(v) => {
            !v.is_unicast_link_local()
                && v.segments()[..4] != [0xfd77, 0, 0, 0]
                && v.segments()[0] != 0x2002
                && v.to_ipv4().is_none()
        }
    }
}

fn tcp_hooks(route: &Transport) -> EncryptedDnsConnectHooks {
    match route {
        Transport::Socks5 { .. } => EncryptedDnsConnectHooks::new()
            .with_direct_tcp_connector(
                |target, _| async move { tokio::net::TcpStream::connect(target).await?.into_std() },
            )
            .require_direct_tcp_connector(),
        _ => EncryptedDnsConnectHooks::new(),
    }
}

fn retryable(response: &[u8]) -> bool {
    if !matches!(response[3] & 15, 2 | 5) || response[2] & 2 != 0 {
        return false;
    }
    Message::from_vec(response).is_ok_and(|msg| {
        matches!(msg.metadata.response_code, ResponseCode::ServFail | ResponseCode::Refused)
            && msg.answers.is_empty()
            && msg.authorities.is_empty()
    })
}

impl Dns {
    fn new(resolvers: Vec<EncryptedDnsResolver>) -> Self {
        Self { resolvers, current: AtomicUsize::new(0), limit: Arc::new(Semaphore::new(32)), stats: Arc::default() }
    }

    #[cfg(feature = "test-support")]
    pub fn for_test(resolvers: Vec<EncryptedDnsResolver>) -> Self {
        assert!((1..=3).contains(&resolvers.len()));
        Self::new(resolvers)
    }

    pub fn parse(value: &str, proxy: SocketAddr, trojan: bool) -> Option<Self> {
        let (url, ips) = value.split_once('|')?;
        let (scheme, name) = url.split_once("://")?;
        let (protocol, host, port) = match (scheme, trojan) {
            ("https", false) | ("direct+https", true) => (Protocol::Doh, name.strip_suffix("/dns-query")?, 443),
            ("tls", false) | ("direct+tls", true) => (Protocol::Dot, name, 853),
            ("direct+quic", _) => (Protocol::Doq, name, 853),
            _ => return None,
        };
        if !valid_host(host)
            || key(proxy.ip()) == TARGET.ip()
            || (protocol == Protocol::Doh && !trojan && proxy.ip().is_loopback())
        {
            return None;
        }
        let route = if trojan || protocol == Protocol::Doq {
            Transport::Direct
        } else {
            Transport::Socks5 { host: proxy.ip().to_string(), port: proxy.port(), credentials: None }
        };
        let mut seen = Vec::new();
        let mut resolvers = Vec::new();
        for address in ips.split(',') {
            let ip = address.parse::<IpAddr>().ok()?;
            let id = key(ip);
            if seen.len() == 3 || seen.contains(&id) || id == key(proxy.ip()) || !permitted(id) {
                return None;
            }
            seen.push(id);
            let endpoint = EncryptedDnsEndpoint {
                protocol,
                resolver_id: None,
                host: host.to_owned(),
                port,
                tls_server_name: Some(host.to_owned()),
                bootstrap_ips: vec![ip],
                doh_url: (protocol == Protocol::Doh).then(|| format!("https://{host}/dns-query")),
                dnscrypt_provider_name: None,
                dnscrypt_public_key: None,
                odoh: None,
            };
            resolvers.push(
                EncryptedDnsResolver::with_timeout_and_connect_hooks(
                    endpoint,
                    route.clone(),
                    BUDGET,
                    tcp_hooks(&route),
                )
                .ok()?,
            );
        }
        Some(Self::new(resolvers))
    }

    /// # Cancel safety:
    /// cancel-safe: dropping an exchange releases the query and its deadline.
    async fn answer(&self, bytes: &[u8], udp: bool) -> io::Result<Vec<u8>> {
        let query = Message::from_vec(bytes).map_err(|_| ErrorKind::InvalidData)?;
        if query.metadata.message_type != MessageType::Query
            || query.metadata.op_code != OpCode::Query
            || query.queries.len() != 1
        {
            return Err(ErrorKind::InvalidData.into());
        }
        let start = self.current.load(Ordering::Relaxed);
        let mut fallback = Message::response(query.metadata.id, OpCode::Query);
        fallback.metadata.recursion_desired = query.metadata.recursion_desired;
        fallback.metadata.recursion_available = true;
        fallback.metadata.response_code = ResponseCode::ServFail;
        fallback.queries = query.queries;
        let limit = query.edns.as_ref().map_or(512, |edns| usize::from(edns.max_payload()).clamp(512, MTU - 28));
        if let Some(edns) = query.edns {
            let opt = fallback.edns.get_or_insert_with(Default::default);
            opt.set_max_payload(1232);
            opt.set_dnssec_ok(edns.flags().dnssec_ok);
        }
        let count = self.resolvers.len();
        for offset in 0..count {
            let index = (start + offset) % count;
            let exchange = self.resolvers[index].exchange(bytes);
            let Ok(Ok(reply)) = timeout(BUDGET / count as u32, exchange).await else { continue };
            if ensure_response_matches_query(bytes, &reply).is_err() || reply.len() < 12 {
                continue;
            }
            if retryable(&reply) {
                if offset + 1 < count {
                    continue;
                }
            } else {
                let _ = self.current.compare_exchange(start, index, Ordering::Relaxed, Ordering::Relaxed);
            }
            if !udp || reply.len() <= limit {
                return Ok(reply);
            }
            fallback.metadata.truncation = true;
            fallback.metadata.response_code = ResponseCode::NoError;
            break;
        }
        fallback.to_vec().map_err(|_| ErrorKind::InvalidData.into())
    }

    /// # Cancel safety:
    /// NOT cancel-safe: dropping this task closes the stream and abandons its partial frame.
    async fn serve(&self, mut stream: DuplexStream) -> io::Result<()> {
        loop {
            let mut query = vec![0; usize::from(stream.read_u16().await?)];
            stream.read_exact(&mut query).await?;
            let slot = self.limit.acquire().await.map_err(|_| ErrorKind::Interrupted)?;
            let response = self.answer(&query, false).await?;
            drop(slot);
            stream.write_u16(u16::try_from(response.len()).map_err(|_| ErrorKind::InvalidData)?).await?;
            stream.write_all(&response).await?;
        }
    }
}

pub struct Relay(pub Arc<Dns>);

impl PacketRelay for Relay {
    fn server(&self) -> io::Result<SocketAddr> {
        Ok(TARGET)
    }

    fn connect_tcp(&self, target: SocketAddr) -> RelayFuture<'_, Box<dyn RelayStream>> {
        Box::pin(async move {
            if target != TARGET {
                return Err(ErrorKind::PermissionDenied.into());
            }
            let (session, stream) = tokio::io::duplex(8192);
            let dns = Arc::clone(&self.0);
            tokio::spawn(async move {
                let _ = dns.serve(stream).await;
            });
            Ok(Box::new(session) as Box<dyn RelayStream>)
        })
    }

    fn connect_udp(&self) -> RelayFuture<'_, Box<dyn PacketDatagrams>> {
        Box::pin(async move {
            let (tx, rx) = mpsc::channel(8);
            Ok(Box::new(Datagrams { dns: Arc::clone(&self.0), tx, rx: Mutex::new(rx) }) as Box<dyn PacketDatagrams>)
        })
    }
}

struct Datagrams {
    dns: Arc<Dns>,
    tx: mpsc::Sender<Vec<u8>>,
    rx: Mutex<mpsc::Receiver<Vec<u8>>>,
}

impl PacketDatagrams for Datagrams {
    fn max_payload(&self) -> usize {
        MTU - 28
    }

    fn send<'a>(
        &'a self,
        target: SocketAddr,
        payload: &'a [u8],
        wait: Duration,
        invalidated: &'a CancellationToken,
    ) -> RelayFuture<'a, ()> {
        Box::pin(async move {
            let (true, Ok(permit), Ok(slot)) = (
                target == TARGET,
                self.tx.clone().try_reserve_owned(),
                Arc::clone(&self.dns.limit).try_acquire_owned(),
            ) else {
                self.dns.stats.tun.tun_queue_drops.fetch_add(1, Ordering::Relaxed);
                return Ok(());
            };
            let tx = self.tx.clone();
            let dns = Arc::clone(&self.dns);
            let query = payload.to_vec();
            let cancel = invalidated.clone();
            tokio::spawn(async move {
                let _slot = slot;
                tokio::select! {
                    () = cancel.cancelled() => {},
                    () = tx.closed() => {},
                    result = timeout(wait, dns.answer(&query, true)) => {
                        if let Ok(Ok(reply)) = result { permit.send(reply); }
                    }
                }
            });
            Ok(())
        })
    }

    fn receive<'a>(&'a self, invalidated: &'a CancellationToken) -> RelayFuture<'a, (SocketAddr, Vec<u8>)> {
        Box::pin(async move {
            let mut receiver = self.rx.lock().await;
            tokio::select! {
                () = invalidated.cancelled() => Err(ErrorKind::Interrupted.into()),
                result = receiver.recv() => Ok((TARGET, result.ok_or(ErrorKind::BrokenPipe)?))
            }
        })
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn doh_socks_connect_uses_the_selected_ip() {
        tokio::runtime::Builder::new_current_thread().enable_all().build().unwrap().block_on(async {
            let listener = tokio::net::TcpListener::bind((Ipv4Addr::LOCALHOST, 0)).await.unwrap();
            let proxy =
                SocketAddr::new(Ipv4Addr::LOCALHOST.to_ipv6_mapped().into(), listener.local_addr().unwrap().port());
            let dns = Dns::parse("https://dns.example/dns-query|192.0.2.53", proxy, false).unwrap();
            let server = async {
                let (mut stream, _) = listener.accept().await.unwrap();
                let mut greeting = [0; 2];
                stream.read_exact(&mut greeting).await.unwrap();
                assert_eq!(greeting[0], 5);
                let mut methods = vec![0; usize::from(greeting[1])];
                stream.read_exact(&mut methods).await.unwrap();
                assert!(methods.contains(&0));
                stream.write_all(&[5, 0]).await.unwrap();
                let mut connect = [0; 10];
                stream.read_exact(&mut connect).await.unwrap();
                assert_eq!(connect, [5, 1, 0, 1, 192, 0, 2, 53, 1, 187]);
                stream.write_all(&[5, 2, 0, 1, 0, 0, 0, 0, 0, 0]).await.unwrap();
            };
            let query = b"\xab\xcd\x01\x00\x00\x01\x00\x00\x00\x00\x00\x00\x07fixture\x04test\x00\x00\x01\x00\x01";
            let ((), answer) =
                timeout(Duration::from_secs(7), async { tokio::join!(server, dns.answer(query, true)) }).await.unwrap();
            assert_eq!(answer.unwrap()[3] & 15, 2);
        });
    }

    #[test]
    fn rejects_unbound_and_misdirected_dns() {
        let proxy = "192.0.2.1:1080".parse().unwrap();
        for value in [
            "tls://dns.example|",
            "tls://dns.example|10.77.0.2",
            "tls://dns.example|fd77::1",
            "tls://dns.example|2002::1",
            "tls://dns.example|240.0.0.1",
            "direct+tls://dns.example|192.0.2.2",
            "quic://dns.example|192.0.2.2",
            "https://dns.example/token|192.0.2.2",
            "tls://user@dns.example|192.0.2.2",
            "tls://dns.example|64:ff9b::c000:201",
            "tls://dns.example|192.0.2.2,64:ff9b::c000:202",
            "tls://dns.example|192.0.2.2,192.0.2.3,192.0.2.4,192.0.2.5",
        ] {
            assert!(Dns::parse(value, proxy, false).is_none(), "{value}");
        }
        assert!(Dns::parse("tls://dns.example|192.0.2.2", proxy, true).is_none());
        assert!(Dns::parse("direct+quic://dns.example|2001:db8::53", proxy, true).is_some());
    }

    #[test]
    fn retry_only_applies_to_complete_errors() {
        let mut reply =
            b"\xab\xcd\x01\x00\x00\x01\x00\x00\x00\x00\x00\x00\x07fixture\x04test\x00\x00\x01\x00\x01".to_vec();
        reply[2] = 0x81;
        reply[3] = 0x82;
        assert!(retryable(&reply));
        reply[3] = 0x85;
        assert!(retryable(&reply));
        reply[2] |= 2;
        assert!(!retryable(&reply));
        reply[2] &= !2;
        reply[11] = 1;
        reply.extend_from_slice(&[0, 0, 41, 4, 208, 1, 0, 0, 0, 0, 0]);
        assert!(!retryable(&reply));
    }
}
