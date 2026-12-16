mod bootstrap;
mod health;
mod hooks;
mod socks5;
mod timeouts;
mod tokio_connect;
mod unix;

use std::net::IpAddr;

use tokio::net::TcpStream as TokioTcpStream;

use super::EncryptedDnsResolver;
use super::proxy_stream::ResolverStream;
use super::state::ResolverInner;
use crate::types::{BoxedDnsTcpStream, EncryptedDnsError, EncryptedDnsTransport};

impl EncryptedDnsResolver {
    pub(super) fn dialer(&self) -> TcpDialer<'_> {
        TcpDialer::new(&self.inner)
    }
}

pub(super) struct TcpDialer<'a> {
    inner: &'a ResolverInner,
}

impl<'a> TcpDialer<'a> {
    pub(super) fn new(inner: &'a ResolverInner) -> Self {
        Self { inner }
    }

    /// # Cancel safety:
    /// cancel-safe: it only delegates to `connect_plain_tcp_to`.
    pub(super) async fn connect_plain_tcp(&self) -> Result<ResolverStream, EncryptedDnsError> {
        self.connect_plain_tcp_to(self.ranked_bootstrap_ips(), true).await
    }

    /// Connects through the given bootstrap IPs in order. Over SOCKS5 an empty
    /// list makes the proxy resolve the endpoint host. A caller with a later stage
    /// (TLS) passes `record_success = false` and records one outcome per IP itself.
    ///
    /// # Cancel safety:
    /// cancel-safe: each branch owns its partial stream and drops it on cancellation; the proxy connect loop
    /// records bootstrap health only after a finished attempt.
    pub(super) async fn connect_plain_tcp_to(
        &self,
        ips: Vec<IpAddr>,
        record_success: bool,
    ) -> Result<ResolverStream, EncryptedDnsError> {
        match &self.inner.transport {
            EncryptedDnsTransport::Direct => {
                self.connect_direct_tcp(ips, record_success).await.map(ResolverStream::Tcp)
            }
            EncryptedDnsTransport::Socks5 { host, port, .. } => {
                self.connect_socks5_tcp(ips, record_success, host, *port).await.map(ResolverStream::Tcp)
            }
            EncryptedDnsTransport::Socks5Unix { path, .. } => {
                unix::connect_socks5_unix(self.inner, ips, record_success, path.as_path())
                    .await
                    .map(ResolverStream::Unix)
            }
        }
    }

    pub(super) fn ranked_bootstrap_ips(&self) -> Vec<IpAddr> {
        health::ranked_bootstrap_ips(self.inner)
    }

    pub(super) fn record_bootstrap_outcome(&self, ip: IpAddr, success: bool, latency: std::time::Duration) {
        health::record_bootstrap_outcome(self.inner, ip, success, latency);
    }

    async fn connect_direct_tcp(
        &self,
        ips: Vec<IpAddr>,
        record_success: bool,
    ) -> Result<TokioTcpStream, EncryptedDnsError> {
        if let Some(connector) = &self.inner.connect_hooks.direct_tcp_connector {
            return hooks::connect_tokio_tcp_with_hook(self.inner, ips, record_success, connector.clone()).await;
        }
        if self.inner.connect_hooks.requires_direct_tcp_connector() {
            return Err(EncryptedDnsError::Request("direct TCP connector is required".to_string()));
        }
        bootstrap::connect_direct_tcp_with(self.inner, ips, record_success, tokio_connect::connect).await
    }

    /// # Cancel safety:
    /// cancel-safe: each branch has one connect await and returns an owned stream; a drop closes the partial socket.
    pub(super) async fn connect_doh_tcp(&self) -> Result<BoxedDnsTcpStream, EncryptedDnsError> {
        match &self.inner.transport {
            EncryptedDnsTransport::Direct => {
                if let Some(connector) = &self.inner.connect_hooks.direct_tcp_connector {
                    hooks::connect_boxed_tcp_with_hook(self.inner, connector.clone()).await
                } else if self.inner.connect_hooks.requires_direct_tcp_connector() {
                    Err(EncryptedDnsError::Request("direct TCP connector is required".to_string()))
                } else {
                    self.connect_plain_tcp().await.map(|stream| Box::new(stream) as BoxedDnsTcpStream)
                }
            }
            EncryptedDnsTransport::Socks5 { host, port, .. } => self
                .connect_socks5_tcp(self.ranked_bootstrap_ips(), true, host, *port)
                .await
                .map(|stream| Box::new(stream) as BoxedDnsTcpStream),
            EncryptedDnsTransport::Socks5Unix { path, .. } => {
                unix::connect_socks5_unix_target(self.inner, path.as_path())
                    .await
                    .map(|stream| Box::new(stream) as BoxedDnsTcpStream)
            }
        }
    }

    #[cfg(test)]
    async fn connect_direct_tcp_with<S, C, F>(&self, connect: C) -> Result<S, EncryptedDnsError>
    where
        S: super::connection::TcpClientStream,
        C: FnMut(std::net::SocketAddr) -> F,
        F: std::future::Future<Output = std::io::Result<S>>,
    {
        bootstrap::connect_direct_tcp_with(self.inner, self.ranked_bootstrap_ips(), true, connect).await
    }

    async fn connect_socks5_tcp(
        &self,
        ips: Vec<IpAddr>,
        record_success: bool,
        proxy_host: &str,
        proxy_port: u16,
    ) -> Result<TokioTcpStream, EncryptedDnsError> {
        // Async lookup: a hostname proxy must not block a runtime worker in getaddrinfo.
        let proxy_target = tokio::net::lookup_host((proxy_host, proxy_port))
            .await
            .map_err(|err| EncryptedDnsError::Request(err.to_string()))?
            .next()
            .ok_or_else(|| EncryptedDnsError::Request("no socket addresses resolved".to_string()))?;
        if let Some(connector) = &self.inner.connect_hooks.direct_tcp_connector {
            let connector = connector.clone();
            let timeout = self.inner.timeout;
            return socks5::connect_socks5_tcp_with(self.inner, ips, record_success, proxy_target, move |target| {
                hooks::connect_tokio_tcp_target_with_hook(connector.clone(), target, timeout)
            })
            .await;
        }
        if self.inner.connect_hooks.requires_direct_tcp_connector() && !proxy_target.ip().is_loopback() {
            return Err(EncryptedDnsError::Request(
                "direct TCP connector is required for non-loopback SOCKS5 proxy".to_string(),
            ));
        }
        socks5::connect_socks5_tcp_with(self.inner, ips, record_success, proxy_target, tokio_connect::connect).await
    }

    #[cfg(test)]
    async fn connect_socks5_tcp_with<S, C, F>(
        &self,
        proxy_target: std::net::SocketAddr,
        connect: C,
    ) -> Result<S, EncryptedDnsError>
    where
        S: super::connection::TcpClientStream,
        C: FnMut(std::net::SocketAddr) -> F,
        F: std::future::Future<Output = std::io::Result<S>>,
    {
        socks5::connect_socks5_tcp_with(self.inner, self.ranked_bootstrap_ips(), true, proxy_target, connect).await
    }
}

#[cfg(test)]
mod tests {
    use std::net::{IpAddr, Ipv4Addr, SocketAddr};
    use std::sync::Arc;
    use std::sync::atomic::{AtomicUsize, Ordering};
    use std::time::Duration;

    use rustls::ServerConfig;
    use rustls::pki_types::{CertificateDer, PrivateKeyDer, PrivatePkcs8KeyDer};
    use tokio::io::{AsyncReadExt, AsyncWriteExt};
    use tokio_rustls::TlsAcceptor;

    use super::*;
    use crate::types::{
        BoxedDnsTcpStream, EncryptedDnsConnectHooks, EncryptedDnsEndpoint, EncryptedDnsProtocol,
        EncryptedDnsSocks5Credentials,
    };

    fn turmoil_test_endpoint(host: &str, port: u16, bootstrap_ips: Vec<IpAddr>) -> EncryptedDnsEndpoint {
        EncryptedDnsEndpoint {
            protocol: EncryptedDnsProtocol::Dot,
            resolver_id: Some("turmoil".to_string()),
            host: host.to_string(),
            port,
            tls_server_name: Some(host.to_string()),
            bootstrap_ips,
            doh_url: None,
            dnscrypt_provider_name: None,
            dnscrypt_public_key: None,
            odoh: None,
        }
    }

    fn turmoil_doh_endpoint(port: u16, bootstrap_ips: Vec<IpAddr>) -> EncryptedDnsEndpoint {
        EncryptedDnsEndpoint {
            protocol: EncryptedDnsProtocol::Doh,
            resolver_id: Some("turmoil".to_string()),
            host: "fixture.test".to_string(),
            port,
            tls_server_name: Some("fixture.test".to_string()),
            bootstrap_ips,
            doh_url: Some(format!("https://fixture.test:{port}/dns-query")),
            dnscrypt_provider_name: None,
            dnscrypt_public_key: None,
            odoh: None,
        }
    }

    #[test]
    fn turmoil_doh_uses_async_direct_tcp_connector_for_relay_stream() -> turmoil::Result {
        let certificate = rcgen::generate_simple_self_signed(vec!["fixture.test".to_string()]).expect("certificate");
        let certificate_der: CertificateDer<'static> = certificate.cert.der().clone();
        let key_der = PrivateKeyDer::Pkcs8(PrivatePkcs8KeyDer::from(certificate.signing_key.serialize_der()));
        let server_config = Arc::new(
            ServerConfig::builder_with_provider(rustls::crypto::aws_lc_rs::default_provider().into())
                .with_safe_default_protocol_versions()
                .expect("aws-lc-rs provider supports default TLS versions")
                .with_no_client_auth()
                .with_single_cert(vec![certificate_der.clone()], key_der)
                .expect("server config"),
        );
        let relay_connects = Arc::new(AtomicUsize::new(0));
        let mut sim = turmoil::Builder::new().build();

        let doh_config = server_config.clone();
        sim.host("doh", move || {
            let doh_config = doh_config.clone();
            async move {
                let listener = turmoil::net::TcpListener::bind((IpAddr::V4(Ipv4Addr::UNSPECIFIED), 443)).await?;
                let (stream, _) = listener.accept().await?;
                let acceptor = TlsAcceptor::from(doh_config);
                let mut stream = acceptor.accept(stream).await?;
                let mut request = Vec::new();
                loop {
                    let mut byte = [0u8; 1];
                    stream.read_exact(&mut byte).await?;
                    request.push(byte[0]);
                    if request.ends_with(b"\r\n\r\n") {
                        break;
                    }
                }
                let head = String::from_utf8_lossy(&request).to_ascii_lowercase();
                let length: usize = head
                    .lines()
                    .find_map(|line| line.strip_prefix("content-length:"))
                    .and_then(|value| value.trim().parse().ok())
                    .expect("request content-length");
                let mut query = vec![0u8; length];
                stream.read_exact(&mut query).await?;
                // Hand-written reply: echoes the query ID and question, QR=1, no answers.
                let mut reply =
                    b"\x00\x00\x81\x80\x00\x01\x00\x00\x00\x00\x00\x00\x01a\x04test\x00\x00\x01\x00\x01".to_vec();
                reply[..2].copy_from_slice(&query[..2]);
                let head = format!(
                    "HTTP/1.1 200 OK\r\ncontent-type: application/dns-message\r\ncontent-length: {}\r\n\r\n",
                    reply.len()
                );
                stream.write_all(head.as_bytes()).await?;
                stream.write_all(&reply).await?;
                stream.shutdown().await?;
                Ok(())
            }
        });

        let client_connects = relay_connects.clone();
        sim.client("client", async move {
            let doh_ip = turmoil::lookup("doh");
            let assert_connects = client_connects.clone();
            let resolver = EncryptedDnsResolver::with_extra_tls_roots_and_connect_hooks(
                turmoil_doh_endpoint(443, vec![doh_ip]),
                EncryptedDnsTransport::Direct,
                Duration::from_millis(500),
                vec![certificate_der],
                EncryptedDnsConnectHooks::new().require_direct_tcp_connector().with_direct_tcp_connector(
                    move |target, _timeout| {
                        let client_connects = client_connects.clone();
                        async move {
                            client_connects.fetch_add(1, Ordering::Relaxed);
                            let stream = turmoil::net::TcpStream::connect(target).await?;
                            Ok(Box::new(stream) as BoxedDnsTcpStream)
                        }
                    },
                ),
            )
            .expect("resolver builds");

            // Hand-written A query for a.test, ID 0x1234.
            let query = b"\x12\x34\x01\x00\x00\x01\x00\x00\x00\x00\x00\x00\x01a\x04test\x00\x00\x01\x00\x01";
            let response = resolver.exchange(query).await.expect("DoH response over relay connector");
            assert_eq!(&response[..4], b"\x12\x34\x81\x80");
            assert_eq!(assert_connects.load(Ordering::Relaxed), 1, "DoH must dial once through the relay connector");
            Ok(())
        });

        sim.run()
    }

    #[test]
    fn turmoil_doh_required_connector_fails_closed_when_relay_down() -> turmoil::Result {
        let certificate = rcgen::generate_simple_self_signed(vec!["fixture.test".to_string()]).expect("certificate");
        let certificate_der: CertificateDer<'static> = certificate.cert.der().clone();
        let relay_connects = Arc::new(AtomicUsize::new(0));
        let mut sim = turmoil::Builder::new().build();

        sim.host("doh", || async move {
            let _listener = turmoil::net::TcpListener::bind((IpAddr::V4(Ipv4Addr::UNSPECIFIED), 443)).await?;
            tokio::time::sleep(Duration::from_secs(1)).await;
            Ok(())
        });

        let client_connects = relay_connects.clone();
        sim.client("client", async move {
            let doh_ip = turmoil::lookup("doh");
            let assert_connects = client_connects.clone();
            let resolver = EncryptedDnsResolver::with_extra_tls_roots_and_connect_hooks(
                turmoil_doh_endpoint(443, vec![doh_ip]),
                EncryptedDnsTransport::Direct,
                Duration::from_millis(100),
                vec![certificate_der],
                EncryptedDnsConnectHooks::new().require_direct_tcp_connector().with_direct_tcp_connector(
                    move |_target, _timeout| {
                        let client_connects = client_connects.clone();
                        async move {
                            client_connects.fetch_add(1, Ordering::Relaxed);
                            Err::<BoxedDnsTcpStream, _>(std::io::Error::new(
                                std::io::ErrorKind::NotConnected,
                                "relay connector is down",
                            ))
                        }
                    },
                ),
            )
            .expect("resolver builds");

            let err = resolver.exchange(b"relay-query").await.expect_err("down relay connector must fail closed");
            assert!(err.to_string().contains("relay connector is down"), "unexpected error: {err}");
            assert_eq!(assert_connects.load(Ordering::Relaxed), 1, "resolver must try only the relay connector");
            Ok(())
        });

        sim.run()
    }

    #[tokio::test]
    async fn required_direct_tcp_connector_without_hook_fails_before_direct_tcp() {
        let resolver = EncryptedDnsResolver::with_timeout_and_connect_hooks(
            turmoil_doh_endpoint(443, vec![IpAddr::V4(Ipv4Addr::LOCALHOST)]),
            EncryptedDnsTransport::Direct,
            Duration::from_millis(50),
            EncryptedDnsConnectHooks::new().require_direct_tcp_connector(),
        )
        .expect("resolver builds");

        let err = resolver.exchange(b"relay-query").await.expect_err("missing relay connector must fail closed");
        assert!(err.to_string().contains("direct TCP connector is required"), "unexpected error: {err}");
    }

    #[test]
    fn turmoil_direct_tcp_falls_back_after_partitioned_bootstrap() -> turmoil::Result {
        let mut sim = turmoil::Builder::new().build();

        sim.host("primary", || async move {
            let _listener = turmoil::net::TcpListener::bind((IpAddr::V4(Ipv4Addr::UNSPECIFIED), 853)).await?;
            tokio::time::sleep(Duration::from_secs(1)).await;
            Ok(())
        });

        sim.host("secondary", || async move {
            let listener = turmoil::net::TcpListener::bind((IpAddr::V4(Ipv4Addr::UNSPECIFIED), 853)).await?;
            let (mut stream, _) = listener.accept().await?;
            stream.write_all(b"ok").await?;
            Ok(())
        });

        sim.client("client", async move {
            turmoil::partition("client", "primary");

            let resolver = EncryptedDnsResolver::with_timeout(
                turmoil_test_endpoint(
                    "fixture.test",
                    853,
                    vec![turmoil::lookup("primary"), turmoil::lookup("secondary")],
                ),
                EncryptedDnsTransport::Direct,
                Duration::from_millis(100),
            )
            .expect("resolver builds");

            let mut stream = resolver
                .dialer()
                .connect_direct_tcp_with(turmoil::net::TcpStream::connect)
                .await
                .expect("resolver should fall back to the second bootstrap address");

            let mut buf = [0u8; 2];
            stream.read_exact(&mut buf).await.expect("secondary server reply");
            assert_eq!(&buf, b"ok");
            Ok(())
        });

        sim.run()
    }

    #[test]
    fn turmoil_socks5_handshake_timeout_is_deterministic() -> turmoil::Result {
        let mut sim = turmoil::Builder::new().build();

        sim.host("proxy", || async move {
            let listener = turmoil::net::TcpListener::bind((IpAddr::V4(Ipv4Addr::UNSPECIFIED), 1080)).await?;
            // Accept and stay silent well past the resolver timeout, so only a
            // timer on method negotiation can end the client's wait in time.
            let (_stream, _) = listener.accept().await?;
            tokio::time::sleep(Duration::from_secs(5)).await;
            Ok(())
        });

        sim.client("client", async move {
            let proxy_ip = turmoil::lookup("proxy");
            let resolver = EncryptedDnsResolver::with_timeout(
                turmoil_test_endpoint("fixture.test", 853, vec![IpAddr::V4(Ipv4Addr::new(198, 18, 0, 30))]),
                EncryptedDnsTransport::Socks5 { host: proxy_ip.to_string(), port: 1080, credentials: None },
                // Long enough for the TCP connect under turmoil's 0-100 ms message latency.
                Duration::from_millis(500),
            )
            .expect("resolver builds");

            let started = tokio::time::Instant::now();
            let err = resolver
                .dialer()
                .connect_socks5_tcp_with(SocketAddr::new(proxy_ip, 1080), turmoil::net::TcpStream::connect)
                .await
                .expect_err("stalled SOCKS5 proxy should time out");
            assert!(started.elapsed() < Duration::from_secs(2), "timed out only after {:?}", started.elapsed());

            match err {
                EncryptedDnsError::Socks5(message) => {
                    assert!(message.contains("timed out"), "expected a timeout error, got: {message}");
                }
                other => panic!("expected SOCKS5 timeout, got {other:?}"),
            }
            Ok(())
        });

        sim.run()
    }

    #[test]
    fn turmoil_socks5_uses_bootstrap_ips_and_retries_failed_targets() -> turmoil::Result {
        let first_bootstrap = IpAddr::V4(Ipv4Addr::new(198, 18, 0, 30));
        let second_bootstrap = IpAddr::V4(Ipv4Addr::new(198, 18, 0, 31));
        let mut sim = turmoil::Builder::new().build();

        sim.host("proxy", move || async move {
            let listener = turmoil::net::TcpListener::bind((IpAddr::V4(Ipv4Addr::UNSPECIFIED), 1080)).await?;
            for (expected_ip, reply) in [(first_bootstrap, 4), (second_bootstrap, 0)] {
                let (mut stream, _) = listener.accept().await?;

                let mut greeting = [0u8; 3];
                stream.read_exact(&mut greeting).await?;
                assert_eq!(greeting, [5, 1, 0]);
                stream.write_all(&[5, 0]).await?;

                let mut request = [0u8; 10];
                stream.read_exact(&mut request).await?;
                assert_eq!(&request[..4], &[5, 1, 0, 1]);
                let expected_octets = match expected_ip {
                    IpAddr::V4(ip) => ip.octets(),
                    IpAddr::V6(_) => unreachable!("test bootstrap addresses are IPv4"),
                };
                assert_eq!(&request[4..8], &expected_octets);
                assert_eq!(u16::from_be_bytes([request[8], request[9]]), 853);

                stream.write_all(&[5, reply, 0, 1, 127, 0, 0, 1, 0, 0]).await?;
            }
            Ok(())
        });

        sim.client("client", async move {
            let proxy_ip = turmoil::lookup("proxy");
            let resolver = EncryptedDnsResolver::with_timeout(
                turmoil_test_endpoint("fixture.test", 853, vec![first_bootstrap, second_bootstrap]),
                EncryptedDnsTransport::Socks5 { host: proxy_ip.to_string(), port: 1080, credentials: None },
                // One deadline bounds the whole SOCKS5 negotiation; each message
                // has turmoil's random 0-100 ms latency.
                Duration::from_secs(2),
            )
            .expect("resolver builds");

            resolver
                .dialer()
                .connect_socks5_tcp_with(SocketAddr::new(proxy_ip, 1080), turmoil::net::TcpStream::connect)
                .await
                .expect("second bootstrap target should connect");
            Ok(())
        });

        sim.run()
    }

    #[test]
    fn turmoil_socks5_connection_authenticates_with_configured_credentials() -> turmoil::Result {
        const USERNAME: &str = "resolver-fixture";
        const PASSWORD: &str = "resolver-secret";
        let mut sim = turmoil::Builder::new().build();

        sim.host("proxy", || async move {
            let listener = turmoil::net::TcpListener::bind((IpAddr::V4(Ipv4Addr::UNSPECIFIED), 1080)).await?;
            let (mut stream, _) = listener.accept().await?;

            let mut greeting = [0u8; 2];
            stream.read_exact(&mut greeting).await?;
            assert_eq!(greeting[0], 5);
            let mut methods = vec![0u8; usize::from(greeting[1])];
            stream.read_exact(&mut methods).await?;
            assert!(methods.contains(&2), "client must advertise username/password authentication");
            stream.write_all(&[5, 2]).await?;

            let mut auth_header = [0u8; 2];
            stream.read_exact(&mut auth_header).await?;
            assert_eq!(auth_header[0], 1);
            let mut username = vec![0u8; usize::from(auth_header[1])];
            stream.read_exact(&mut username).await?;
            let mut password_len = [0u8; 1];
            stream.read_exact(&mut password_len).await?;
            let mut password = vec![0u8; usize::from(password_len[0])];
            stream.read_exact(&mut password).await?;
            assert_eq!(username, USERNAME.as_bytes());
            assert_eq!(password, PASSWORD.as_bytes());
            stream.write_all(&[1, 0]).await?;

            let mut request_header = [0u8; 5];
            stream.read_exact(&mut request_header).await?;
            assert_eq!(&request_header[..4], &[5, 1, 0, 3]);
            let mut request_tail = vec![0u8; usize::from(request_header[4]) + 2];
            stream.read_exact(&mut request_tail).await?;
            stream.write_all(&[5, 0, 0, 1, 127, 0, 0, 1, 0, 0]).await?;
            Ok(())
        });

        sim.client("client", async move {
            let proxy_ip = turmoil::lookup("proxy");
            let resolver = EncryptedDnsResolver::with_timeout(
                turmoil_test_endpoint("fixture.test", 853, Vec::new()),
                EncryptedDnsTransport::Socks5 {
                    host: proxy_ip.to_string(),
                    port: 1080,
                    credentials: Some(EncryptedDnsSocks5Credentials {
                        username: USERNAME.to_string(),
                        password: PASSWORD.to_string(),
                    }),
                },
                // One deadline bounds the whole SOCKS5 negotiation; each message
                // has turmoil's random 0-100 ms latency.
                Duration::from_secs(2),
            )
            .expect("resolver builds");

            resolver
                .dialer()
                .connect_socks5_tcp_with(SocketAddr::new(proxy_ip, 1080), turmoil::net::TcpStream::connect)
                .await
                .expect("authenticated SOCKS5 connection");
            Ok(())
        });

        sim.run()
    }
}
