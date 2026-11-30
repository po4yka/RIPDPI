use std::io;
use std::net::SocketAddr;
use std::sync::Arc;
use std::time::{Duration, Instant};

use rustls::ClientConfig;
use tokio::time::{Instant as Deadline, timeout};

use super::EncryptedDnsResolver;
use crate::types::{
    DoqErrorKind, EncryptedDnsConnectHooks, EncryptedDnsEndpoint, EncryptedDnsError, EncryptedDnsTransport,
};

mod errors;
use errors::{connection_error, read_error, read_exact_error, write_error};

/// How long after a failed connect (every bootstrap IP) further queries fail without retrying.
/// Short, so a recovered upstream is retried soon, but long enough to cover a queued burst.
const DOQ_CONNECT_FAILURE_BACKOFF: Duration = Duration::from_secs(2);
const DOQ_REQUEST_CANCELLED: quinn::VarInt = quinn::VarInt::from_u32(3);
const DOQ_STREAM_RECEIVE_WINDOW: u32 = 2 + 65_535;

#[derive(Debug)]
pub(crate) struct DoqState {
    pub(crate) runtime: tokio::runtime::Id,
    pub(crate) endpoint: quinn::Endpoint,
    pub(crate) connection: Option<quinn::Connection>,
    pub(crate) connect_failed_at: Option<tokio::time::Instant>,
}

struct DoqQueryStreams {
    send: quinn::SendStream,
    recv: quinn::RecvStream,
    complete: bool,
}

impl Drop for DoqQueryStreams {
    fn drop(&mut self) {
        if !self.complete {
            let _ = self.send.reset(DOQ_REQUEST_CANCELLED);
            let _ = self.recv.stop(DOQ_REQUEST_CANCELLED);
        }
    }
}

impl EncryptedDnsResolver {
    /// # Cancel safety:
    /// cancel-safe: dropping the query releases its dedicated QUIC streams; other queries use separate streams.
    pub(super) async fn exchange_doq(
        &self,
        query_bytes: &[u8],
        deadline: Option<Deadline>,
    ) -> Result<Vec<u8>, EncryptedDnsError> {
        let len_prefix = doq_length_prefix(query_bytes.len())?;
        if !matches!(self.inner.transport, EncryptedDnsTransport::Direct) {
            return Err(EncryptedDnsError::Request(
                "DoQ is not supported over SOCKS5 transport (SOCKS5 is TCP-only)".to_string(),
            ));
        }
        let (conn, reused) = self.get_or_connect_doq(deadline).await?;
        match self.exchange_doq_on(&conn, query_bytes, len_prefix, deadline).await {
            // A cached connection can die unnoticed, for example while no runtime drove it between
            // blocking calls. Retry once; the lost connection is closed, so this connects afresh.
            Err(_)
                if (deadline.is_none() || reused)
                    && conn.close_reason().is_some_and(|reason| reason != quinn::ConnectionError::LocallyClosed) =>
            {
                let (conn, _) = self.get_or_connect_doq(deadline).await?;
                self.exchange_doq_on(&conn, query_bytes, len_prefix, deadline).await
            }
            result => result,
        }
    }

    /// # Cancel safety:
    /// cancel-safe: dropping the query cancels its dedicated streams; the connection stays usable.
    async fn exchange_doq_on(
        &self,
        conn: &quinn::Connection,
        query_bytes: &[u8],
        len_prefix: [u8; 2],
        deadline: Option<Deadline>,
    ) -> Result<Vec<u8>, EncryptedDnsError> {
        let budget = deadline.map_or(self.inner.timeout, |end| end.saturating_duration_since(Deadline::now()));
        timeout(budget, exchange_doq_query(conn.clone(), query_bytes, len_prefix))
            .await
            .map_err(|_| DoqErrorKind::QueryTimeout.error("DoQ query timeout"))?
    }

    /// Returns the cached connection, or connects on an endpoint driven by the current runtime.
    ///
    /// # Cancel safety:
    /// cancel-safe except for fairness: a dropped waiter loses its lock queue position.
    /// A dropped handshake releases the guard and pending handle before publication.
    /// Outcomes already observed for earlier addresses remain recorded.
    async fn get_or_connect_doq(
        &self,
        deadline: Option<Deadline>,
    ) -> Result<(quinn::Connection, bool), EncryptedDnsError> {
        let runtime = tokio::runtime::Handle::current().id();
        // Held across the connect, so a burst of queries waits for one handshake instead of starting many.
        let mut guard = self.inner.doq.lock().await;
        let state = match guard.take() {
            Some(state) if state.runtime == runtime => guard.insert(state),
            // None yet, or its drivers live on another runtime that may be gone.
            _ => guard.insert(DoqState {
                runtime,
                endpoint: build_doq_endpoint_for_endpoint(
                    &self.inner.endpoint,
                    &self.inner.connect_hooks,
                    &self.inner.dot_tls_config,
                )?,
                connection: None,
                connect_failed_at: None,
            }),
        };
        if let Some(conn) = state.connection.as_ref()
            && conn.close_reason().is_none()
        {
            return Ok((conn.clone(), true));
        }
        state.connection = None;
        if state.connect_failed_at.is_some_and(|failed_at| failed_at.elapsed() < DOQ_CONNECT_FAILURE_BACKOFF) {
            return Err(DoqErrorKind::Connect.error("DoQ connect failed moments ago; backing off"));
        }
        let server_name = self.inner.endpoint.tls_server_name.as_deref().unwrap_or(&self.inner.endpoint.host);
        let bootstrap_ips = self.inner.health.as_ref().map_or_else(
            || self.inner.endpoint.bootstrap_ips.clone(),
            |health| {
                health.rank_bootstrap_ips_in_scope(
                    &self.inner.network_scope,
                    &self.inner.endpoint.bootstrap_ips,
                    self.inner.endpoint.port,
                    true,
                )
            },
        );
        if bootstrap_ips.is_empty() {
            return Err(EncryptedDnsError::MissingBootstrapIps);
        }

        let mut last_error = None;
        let count = bootstrap_ips.len();
        for (index, ip) in bootstrap_ips.into_iter().enumerate() {
            // Socket setup can be synchronous, so check the deadline before starting a dial.
            if deadline.is_some_and(|end| end <= Deadline::now()) {
                return Err(DoqErrorKind::ConnectTimeout.error("DoQ connect timeout"));
            }
            let started = Instant::now();
            let addr = SocketAddr::new(ip, self.inner.endpoint.port);
            // A synchronous connect error is a local setup error, not a network outcome: keep it out of health.
            let connecting = match state.endpoint.connect(addr, server_name) {
                Ok(connecting) => connecting,
                Err(error) => {
                    last_error = Some(DoqErrorKind::Setup.error(format!("DoQ connect: {error}")));
                    continue;
                }
            };
            let budget = deadline.map_or(self.inner.timeout, |end| {
                // Keep a share of the remaining time for each address and one for the query.
                let shares = u32::try_from(count - index + 1).unwrap_or(u32::MAX);
                end.saturating_duration_since(Deadline::now()) / shares
            });
            let result = timeout(budget, connecting)
                .await
                .map_err(|_| DoqErrorKind::ConnectTimeout.error("DoQ connect timeout"))
                .and_then(|connected| {
                    connected.map_err(|error| connection_error(DoqErrorKind::Connect, "DoQ handshake", error))
                });
            let success = result.is_ok();
            if let Some(health) = &self.inner.health {
                let latency_ms = started.elapsed().as_millis().try_into().unwrap_or(u64::MAX);
                health.record_bootstrap_outcome_in_scope(
                    &self.inner.network_scope,
                    ip,
                    self.inner.endpoint.port,
                    true,
                    success,
                    latency_ms,
                );
            }
            match result {
                Ok(conn) => {
                    state.connection = Some(conn.clone());
                    state.connect_failed_at = None;
                    return Ok((conn, false));
                }
                Err(error) => last_error = Some(error),
            }
        }

        state.connect_failed_at = Some(tokio::time::Instant::now());
        Err(last_error.unwrap_or(EncryptedDnsError::MissingBootstrapIps))
    }
}

fn doq_length_prefix(message_len: usize) -> Result<[u8; 2], EncryptedDnsError> {
    if message_len < 12 {
        return Err(EncryptedDnsError::DnsParse("DoQ query is shorter than a DNS header".to_string()));
    }
    let length = u16::try_from(message_len).map_err(|_| EncryptedDnsError::DnsMessageTooLarge {
        transport: "DoQ",
        size: message_len,
        max: usize::from(u16::MAX),
    })?;
    Ok(length.to_be_bytes())
}

/// # Cancel safety:
/// cancel-safe: owned streams send DOQ_REQUEST_CANCELLED on drop without closing the shared connection.
async fn exchange_doq_query(
    conn: quinn::Connection,
    query_bytes: &[u8],
    len_prefix: [u8; 2],
) -> Result<Vec<u8>, EncryptedDnsError> {
    let (send, recv) = conn.open_bi().await.map_err(|e| connection_error(DoqErrorKind::Exchange, "DoQ open_bi", e))?;
    let mut streams = DoqQueryStreams { send, recv, complete: false };
    let send = &mut streams.send;

    // RFC 9250: DNS wire format with 2-byte length prefix (same as DNS-over-TCP).
    send.write_all(&len_prefix).await.map_err(write_error)?;
    // RFC 9250 section 4.2.1 uses the stream ID to correlate queries, so the DNS ID is zero on the wire.
    send.write_all(&[0, 0]).await.map_err(write_error)?;
    send.write_all(&query_bytes[2..]).await.map_err(write_error)?;
    send.finish().map_err(|e| DoqErrorKind::Exchange.error(format!("DoQ finish: {e}")))?;

    let recv = &mut streams.recv;
    let mut len_buf = [0u8; 2];
    recv.read_exact(&mut len_buf).await.map_err(|e| read_exact_error(&conn, "DoQ read length", e))?;
    let resp_len = u16::from_be_bytes(len_buf) as usize;
    if resp_len < 12 {
        conn.close(2u32.into(), b"DoQ short DNS header");
        return Err(EncryptedDnsError::DnsParse(format!("invalid DoQ response length: {resp_len}")));
    }
    let mut response = vec![0u8; resp_len];
    recv.read_exact(&mut response).await.map_err(|e| read_exact_error(&conn, "DoQ read body", e))?;

    if response[..2] != [0, 0] {
        conn.close(2u32.into(), b"DoQ nonzero DNS ID");
        return Err(EncryptedDnsError::DnsParse("DoQ response has a nonzero DNS ID".to_string()));
    }
    match recv.read_to_end(0).await {
        Ok(_) => {}
        Err(quinn::ReadToEndError::TooLong) => {
            conn.close(2u32.into(), b"DoQ trailing response data");
            return Err(EncryptedDnsError::DnsParse("DoQ response stream has trailing data".to_string()));
        }
        Err(quinn::ReadToEndError::Read(error)) => return Err(read_error("DoQ read FIN", error)),
    }
    response[..2].copy_from_slice(&query_bytes[..2]);
    streams.complete = true;
    // Keepalive first: it is a connection error even in a reply that also fails the match.
    if has_edns_tcp_keepalive(&response) {
        conn.close(2u32.into(), b"DoQ edns-tcp-keepalive");
        return Err(EncryptedDnsError::DnsParse("DoQ response carries edns-tcp-keepalive".to_string()));
    }
    crate::transport::ensure_doq_response_matches_query(query_bytes, &response)?;
    Ok(response)
}

/// RFC 9250 4.3.3: a message with the edns-tcp-keepalive option (RFC 7828, code 11) is a protocol error.
/// A message that does not parse is not treated as one.
fn has_edns_tcp_keepalive(message: &[u8]) -> bool {
    hickory_proto::op::Message::from_vec(message)
        .ok()
        .and_then(|parsed| parsed.edns)
        .is_some_and(|edns| edns.option(hickory_proto::rr::rdata::opt::EdnsCode::Keepalive).is_some())
}

fn build_doq_endpoint_for_endpoint(
    endpoint: &EncryptedDnsEndpoint,
    connect_hooks: &EncryptedDnsConnectHooks,
    dot_tls_config: &ClientConfig,
) -> Result<quinn::Endpoint, EncryptedDnsError> {
    let mut doq_tls = dot_tls_config.clone();
    doq_tls.alpn_protocols = vec![b"doq".to_vec()];
    let mut client_config = quinn::ClientConfig::new(Arc::new(
        quinn::crypto::rustls::QuicClientConfig::try_from(doq_tls)
            .map_err(|err| DoqErrorKind::Setup.error(format!("DoQ TLS config: {err}")))?,
    ));
    let mut transport = quinn::TransportConfig::default();
    transport.pad_to_mtu(true);
    transport.max_concurrent_bidi_streams(0u32.into());
    transport.max_concurrent_uni_streams(0u32.into());
    transport.stream_receive_window(DOQ_STREAM_RECEIVE_WINDOW.into());
    transport.receive_window((DOQ_STREAM_RECEIVE_WINDOW * 16).into());
    client_config.transport_config(Arc::new(transport));
    let mut endpoint = build_doq_endpoint(endpoint, connect_hooks)
        .map_err(|err| DoqErrorKind::Setup.error(format!("DoQ endpoint: {err}")))?;
    endpoint.set_default_client_config(client_config);
    Ok(endpoint)
}

fn build_doq_endpoint(
    endpoint: &EncryptedDnsEndpoint,
    connect_hooks: &EncryptedDnsConnectHooks,
) -> io::Result<quinn::Endpoint> {
    let bind_addr = doq_bind_addr(endpoint)?;
    match bind_doq_endpoint(bind_addr, connect_hooks) {
        // A host without IPv6 sockets still reaches the IPv4 bootstrap IPs; IPv6 ones then fail at connect.
        Err(_) if bind_addr.is_ipv6() && endpoint.bootstrap_ips.iter().any(std::net::IpAddr::is_ipv4) => {
            bind_doq_endpoint(SocketAddr::from((std::net::Ipv4Addr::UNSPECIFIED, 0)), connect_hooks)
        }
        result => result,
    }
}

fn bind_doq_endpoint(bind_addr: SocketAddr, connect_hooks: &EncryptedDnsConnectHooks) -> io::Result<quinn::Endpoint> {
    if let Some(binder) = &connect_hooks.direct_udp_binder {
        let socket = binder(bind_addr)?;
        return quinn::Endpoint::new(quinn::EndpointConfig::default(), None, socket, Arc::new(quinn::TokioRuntime));
    }
    if connect_hooks.requires_direct_udp_binder() {
        return Err(io::Error::new(io::ErrorKind::NotConnected, "direct UDP binder is required"));
    }
    // allow: hook-gated fallback — binds an unprotected UDP socket only when no
    // protected binder is supplied AND none is required (non-VPN / no active TUN
    // context). On Android the integrator supplies a protect()-backed binder and
    // sets require_direct_udp_binder(); see vpnservice-protect-invariant.md.
    quinn::Endpoint::client(bind_addr)
}

fn doq_bind_addr(endpoint: &EncryptedDnsEndpoint) -> io::Result<SocketAddr> {
    if endpoint.bootstrap_ips.is_empty() {
        return Err(io::Error::new(io::ErrorKind::InvalidInput, "DoQ bootstrap requires at least one bootstrap IP"));
    }
    // One dual-stack IPv6 socket reaches every bootstrap IP; an IPv4 socket cannot connect to IPv6.
    let bind_ip = if endpoint.bootstrap_ips.iter().any(std::net::IpAddr::is_ipv6) {
        std::net::IpAddr::V6(std::net::Ipv6Addr::UNSPECIFIED)
    } else {
        std::net::IpAddr::V4(std::net::Ipv4Addr::UNSPECIFIED)
    };
    Ok(SocketAddr::new(bind_ip, 0))
}

#[cfg(test)]
mod tests {
    use std::net::{IpAddr, Ipv4Addr, UdpSocket};
    use std::sync::Arc;
    use std::sync::atomic::{AtomicUsize, Ordering};

    use super::{build_doq_endpoint, doq_length_prefix};
    use crate::types::{EncryptedDnsConnectHooks, EncryptedDnsEndpoint, EncryptedDnsError, EncryptedDnsProtocol};

    fn doq_endpoint() -> EncryptedDnsEndpoint {
        EncryptedDnsEndpoint {
            protocol: EncryptedDnsProtocol::Doq,
            resolver_id: None,
            host: "fixture.test".to_string(),
            port: 853,
            tls_server_name: None,
            bootstrap_ips: vec![IpAddr::V4(Ipv4Addr::new(192, 0, 2, 1))],
            doh_url: None,
            dnscrypt_provider_name: None,
            dnscrypt_public_key: None,
            odoh: None,
        }
    }

    #[test]
    fn build_doq_endpoint_fails_closed_without_binder_when_required() {
        let hooks = EncryptedDnsConnectHooks::new().require_direct_udp_binder();
        let err = build_doq_endpoint(&doq_endpoint(), &hooks)
            .expect_err("a required UDP binder with none supplied must fail closed, not bind unprotected");
        assert_eq!(err.kind(), std::io::ErrorKind::NotConnected);
        assert!(err.to_string().contains("direct UDP binder is required"), "unexpected error: {err}");
    }

    #[tokio::test]
    async fn build_doq_endpoint_uses_provided_binder_when_required() {
        let calls = Arc::new(AtomicUsize::new(0));
        let observed = calls.clone();
        let hooks =
            EncryptedDnsConnectHooks::new().require_direct_udp_binder().with_direct_udp_binder(move |bind_addr| {
                observed.fetch_add(1, Ordering::Relaxed);
                UdpSocket::bind(bind_addr)
            });
        build_doq_endpoint(&doq_endpoint(), &hooks).expect("the protected binder path must build the endpoint");
        assert_eq!(calls.load(Ordering::Relaxed), 1, "the protected binder must be invoked exactly once");
    }

    #[test]
    fn doq_length_prefix_rejects_short_dns_headers() {
        for size in [0, 1, 11] {
            assert!(doq_length_prefix(size).is_err());
        }
    }

    #[test]
    fn doq_length_prefix_rejects_oversized_messages_without_truncation() {
        let size = usize::from(u16::MAX) + 1;
        let error = doq_length_prefix(size).expect_err("oversized DoQ message must fail");
        assert!(matches!(
            error,
            EncryptedDnsError::DnsMessageTooLarge {
                transport: "DoQ",
                size: actual,
                max
            } if actual == size && max == usize::from(u16::MAX)
        ));
    }
}

#[cfg(test)]
#[path = "../../tests/doq_wire.rs"]
mod wire_tests;
