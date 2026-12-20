#![forbid(unsafe_code)]

use std::collections::BTreeMap;
use std::future::Future;
use std::io;
use std::net::SocketAddr;
use std::os::fd::AsRawFd;
use std::sync::Arc;
use std::time::Duration;

use boring::ssl::SslVersion;
use bytes::Bytes;
use http::header::HOST;
use http::{Method, Request};
use http_body_util::{BodyExt, Full};
use hyper::client::conn::http1;
use hyper_util::rt::TokioIo;
use ripdpi_http1_framing::authority_header_value;
use ripdpi_native_protect::ProtectCallback;
use ripdpi_tls_profiles::configure_builder;
use serde::Deserialize;
use tokio::io::{AsyncReadExt, AsyncWriteExt};
use tokio::net::{TcpSocket, TcpStream, lookup_host};
use url::Url;

const HTTP11_ALPN: &[u8] = b"\x08http/1.1";
const CHROME_STABLE_PROFILE: &str = "chrome_stable";
const MAX_PROVISIONING_RESPONSE_BODY_BYTES: usize = 1024 * 1024;
const WARP_PROVISIONING_TIMEOUT: Duration = Duration::from_secs(60);
const WARP_CONNECT_TIMEOUT: Duration = Duration::from_secs(10);

#[derive(Debug, Deserialize)]
pub struct ProvisioningRequest {
    pub method: String,
    pub url: String,
    #[serde(default)]
    pub headers: BTreeMap<String, String>,
    #[serde(default)]
    pub body: Option<String>,
    #[serde(default)]
    pub proxy: Option<ProvisioningProxy>,
}

#[derive(Debug, Deserialize)]
pub struct ProvisioningProxy {
    pub host: String,
    pub port: u16,
}

#[derive(Debug)]
pub struct ProvisioningResponse {
    pub status_code: u16,
    pub body: String,
}

/// # Cancel safety:
/// NOT cancel-safe: cancellation or the 60-second timeout drops the connected socket and HTTP driver
/// together. A remote registration or refresh can still take effect. The outcome is unknown.
/// Do not retry automatically.
pub async fn execute(
    request: ProvisioningRequest,
    protector: Arc<dyn ProtectCallback>,
) -> io::Result<ProvisioningResponse> {
    run_with_provisioning_timeout(exchange(request, protector), WARP_PROVISIONING_TIMEOUT).await
}

/// # Cancel safety:
/// NOT cancel-safe: expiry drops the supplied future without reversing remote effects.
async fn run_with_provisioning_timeout<F, T>(future: F, timeout_duration: Duration) -> io::Result<T>
where
    F: Future<Output = io::Result<T>>,
{
    tokio::time::timeout(timeout_duration, future)
        .await
        .map_err(|_| io::Error::new(io::ErrorKind::TimedOut, "WARP provisioning request timed out"))?
}

/// # Cancel safety:
/// NOT cancel-safe: the caller cannot infer server-side rollback from a timeout.
async fn exchange(
    request: ProvisioningRequest,
    protector: Arc<dyn ProtectCallback>,
) -> io::Result<ProvisioningResponse> {
    let parsed = Url::parse(&request.url)
        .map_err(|error| io::Error::new(io::ErrorKind::InvalidInput, format!("invalid URL: {error}")))?;
    let http_host = parsed
        .host_str()
        .ok_or_else(|| io::Error::new(io::ErrorKind::InvalidInput, "WARP provisioning URL has no host"))?;
    let host = ripdpi_tls_profiles::normalize_server_name(http_host)
        .map_err(|error| io::Error::new(io::ErrorKind::InvalidInput, error))?;
    let port = parsed.port_or_known_default().unwrap_or(443);
    let path = parsed.path().to_string();
    let query_suffix = parsed.query().map_or_default(|query| format!("?{query}"));
    let target_path = format!("{path}{query_suffix}");

    let tcp = connect_transport(&host, port, request.proxy.as_ref(), protector).await?;
    tcp.set_nodelay(true)?;

    let mut connector =
        configure_builder(CHROME_STABLE_PROFILE).map_err(|error| io::Error::other(format!("TLS profile: {error}")))?;
    connector
        .set_min_proto_version(Some(SslVersion::TLS1_2))
        .map_err(|error| io::Error::other(format!("TLS min version: {error}")))?;
    connector
        .set_max_proto_version(Some(SslVersion::TLS1_2))
        .map_err(|error| io::Error::other(format!("TLS max version: {error}")))?;
    connector.set_alpn_protos(HTTP11_ALPN).map_err(|error| io::Error::other(format!("TLS ALPN: {error}")))?;

    let ssl = connector.build().configure().map_err(|error| io::Error::other(format!("TLS configure: {error}")))?;
    let tls = tokio_boring::connect(ssl, &host, tcp)
        .await
        .map_err(|error| io::Error::new(io::ErrorKind::ConnectionRefused, format!("TLS handshake failed: {error}")))?;

    let method = Method::from_bytes(request.method.as_bytes())
        .map_err(|error| io::Error::new(io::ErrorKind::InvalidInput, format!("invalid method: {error}")))?;
    let body = Bytes::from(request.body.unwrap_or_default());
    let mut builder = Request::builder().method(method).uri(target_path);
    let mut has_host_header = false;
    for (name, value) in request.headers {
        if name.eq_ignore_ascii_case(HOST.as_str()) {
            has_host_header = true;
        }
        builder = builder.header(name.as_str(), value.as_str());
    }
    if !has_host_header {
        builder = builder.header(HOST, authority_header_value(http_host, port, true));
    }
    let request = builder
        .body(Full::new(body))
        .map_err(|error| io::Error::new(io::ErrorKind::InvalidInput, format!("invalid request body: {error}")))?;

    send_http(tls, request).await
}

/// # Cancel safety:
/// NOT cancel-safe: dropping the HTTP driver closes its stream but cannot undo a sent request.
async fn send_http(
    stream: impl tokio::io::AsyncRead + tokio::io::AsyncWrite + Unpin,
    request: Request<Full<Bytes>>,
) -> io::Result<ProvisioningResponse> {
    let (mut sender, connection) = http1::handshake(TokioIo::new(stream))
        .await
        .map_err(|error| io::Error::new(io::ErrorKind::ConnectionAborted, format!("HTTP handshake failed: {error}")))?;

    let response = async {
        let response = sender
            .send_request(request)
            .await
            .map_err(|error| io::Error::new(io::ErrorKind::ConnectionAborted, format!("request failed: {error}")))?;
        let status_code = response.status().as_u16();
        let body = collect_response_body(response.into_body(), MAX_PROVISIONING_RESPONSE_BODY_BYTES).await?;
        Ok(ProvisioningResponse { status_code, body })
    };
    tokio::pin!(response);
    tokio::select! {
        result = &mut response => result,
        _ = connection => response.await,
    }
}

/// # Cancel safety:
/// cancel-safe: dropping the body discards partial bytes and releases the stream.
async fn collect_response_body<B>(mut body: B, max_bytes: usize) -> io::Result<String>
where
    B: hyper::body::Body<Data = Bytes> + Unpin,
    B::Error: std::fmt::Display,
{
    if body.size_hint().upper().is_some_and(|upper| usize::try_from(upper).map_or(true, |upper| upper > max_bytes)) {
        return Err(provisioning_response_body_too_large(max_bytes));
    }

    let mut bytes = Vec::new();
    while let Some(frame) = body.frame().await {
        let frame = frame.map_err(|error| {
            io::Error::new(io::ErrorKind::ConnectionAborted, format!("response body failed: {error}"))
        })?;
        let Ok(data) = frame.into_data() else {
            continue;
        };
        let new_len =
            bytes.len().checked_add(data.len()).ok_or_else(|| provisioning_response_body_too_large(max_bytes))?;
        if new_len > max_bytes {
            return Err(provisioning_response_body_too_large(max_bytes));
        }
        bytes.extend_from_slice(&data);
    }

    String::from_utf8(bytes)
        .map_err(|error| io::Error::new(io::ErrorKind::InvalidData, format!("response body was not UTF-8: {error}")))
}

fn provisioning_response_body_too_large(max_bytes: usize) -> io::Error {
    io::Error::new(io::ErrorKind::InvalidData, format!("WARP provisioning response body exceeds {max_bytes} bytes"))
}

/// # Cancel safety:
/// cancel-safe: a partial SOCKS exchange owns its stream and drops it on cancellation.
async fn connect_transport(
    host: &str,
    port: u16,
    proxy: Option<&ProvisioningProxy>,
    protector: Arc<dyn ProtectCallback>,
) -> io::Result<TcpStream> {
    match proxy {
        Some(proxy) => {
            let mut stream = connect_protected(proxy.host.as_str(), proxy.port, protector).await?;
            socks5_handshake_no_auth(&mut stream).await?;
            socks5_connect_domain(&mut stream, host, port).await?;
            Ok(stream)
        }
        None => connect_protected(host, port, protector).await,
    }
}

/// # Cancel safety:
/// cancel-safe: the worker can only return a protected socket. Only the caller can connect it.
async fn connect_protected(host: &str, port: u16, protector: Arc<dyn ProtectCallback>) -> io::Result<TcpStream> {
    let mut last_err =
        io::Error::new(io::ErrorKind::AddrNotAvailable, format!("no addresses resolved for {host}:{port}"));
    for addr in lookup_host((host, port)).await? {
        let socket = match addr {
            SocketAddr::V4(_) => TcpSocket::new_v4(),
            SocketAddr::V6(_) => TcpSocket::new_v6(),
        };
        let socket = match socket {
            Ok(socket) => socket,
            Err(error) => {
                last_err = error;
                continue;
            }
        };
        let callback = Arc::clone(&protector);
        let socket = tokio::task::spawn_blocking(move || {
            callback.protect(socket.as_raw_fd())?;
            Ok::<_, io::Error>(socket)
        })
        .await
        .map_err(io::Error::other)??;
        match tokio::time::timeout(WARP_CONNECT_TIMEOUT, socket.connect(addr)).await {
            Ok(Ok(stream)) => return Ok(stream),
            Ok(Err(error)) => last_err = error,
            Err(_) => last_err = io::Error::new(io::ErrorKind::TimedOut, "connection timed out"),
        }
    }
    Err(last_err)
}

/// # Cancel safety:
/// NOT cancel-safe: discard the stream if interrupted after a partial SOCKS greeting.
async fn socks5_handshake_no_auth(stream: &mut TcpStream) -> io::Result<()> {
    stream.write_all(&[0x05, 0x01, 0x00]).await?;
    let mut response = [0u8; 2];
    stream.read_exact(&mut response).await?;
    if response != [0x05, 0x00] {
        return Err(io::Error::new(
            io::ErrorKind::PermissionDenied,
            format!("SOCKS5 handshake rejected method {response:?}"),
        ));
    }
    Ok(())
}

/// # Cancel safety:
/// NOT cancel-safe: discard the stream on a partial SOCKS request or reply.
async fn socks5_connect_domain(stream: &mut TcpStream, host: &str, port: u16) -> io::Result<()> {
    let host_len =
        u8::try_from(host.len()).map_err(|_| io::Error::new(io::ErrorKind::InvalidInput, "SOCKS5 host is too long"))?;
    let mut request = Vec::with_capacity(7 + host.len());
    request.extend_from_slice(&[0x05, 0x01, 0x00, 0x03, host_len]);
    request.extend_from_slice(host.as_bytes());
    request.extend_from_slice(&port.to_be_bytes());
    stream.write_all(&request).await?;

    let mut header = [0u8; 4];
    stream.read_exact(&mut header).await?;
    if header[1] != 0x00 {
        return Err(io::Error::new(
            io::ErrorKind::ConnectionRefused,
            format!("SOCKS5 CONNECT failed with REP={:#04x}", header[1]),
        ));
    }
    match header[3] {
        0x01 => {
            let mut rest = [0u8; 6];
            stream.read_exact(&mut rest).await?;
        }
        0x04 => {
            let mut rest = [0u8; 18];
            stream.read_exact(&mut rest).await?;
        }
        0x03 => {
            let mut length = [0u8; 1];
            stream.read_exact(&mut length).await?;
            let mut rest = vec![0u8; usize::from(length[0]) + 2];
            stream.read_exact(&mut rest).await?;
        }
        atyp => {
            return Err(io::Error::new(
                io::ErrorKind::InvalidData,
                format!("SOCKS5 CONNECT returned invalid ATYP={atyp:#04x}"),
            ));
        }
    }
    Ok(())
}

#[cfg(test)]
mod tests {
    use std::collections::VecDeque;
    use std::pin::Pin;
    use std::sync::atomic::{AtomicUsize, Ordering};
    use std::task::{Context, Poll};

    use hyper::body::{Body, Frame, SizeHint};

    use super::*;

    struct Reject;

    impl ProtectCallback for Reject {
        fn protect(&self, _fd: std::os::fd::RawFd) -> io::Result<()> {
            Err(io::Error::new(io::ErrorKind::PermissionDenied, "protection denied"))
        }
    }

    /// # Cancel safety:
    /// cancel-safe: the local listener is released on drop.
    #[tokio::test]
    async fn rejected_socket_cannot_connect_to_origin_or_proxy() {
        let listener = std::net::TcpListener::bind("127.0.0.1:0").expect("bind");
        listener.set_nonblocking(true).expect("nonblocking");
        let addr = listener.local_addr().expect("listener address");
        let proxy = ProvisioningProxy { host: addr.ip().to_string(), port: addr.port() };
        for route in [None, Some(&proxy)] {
            let error = connect_transport(&proxy.host, proxy.port, route, Arc::new(Reject)).await.expect_err("denied");
            assert_eq!(error.kind(), io::ErrorKind::PermissionDenied);
            assert_eq!(listener.accept().expect_err("no connection").kind(), io::ErrorKind::WouldBlock);
        }
    }

    struct Allow;

    impl ProtectCallback for Allow {
        fn protect(&self, _fd: std::os::fd::RawFd) -> io::Result<()> {
            Ok(())
        }
    }

    /// # Cancel safety:
    /// cancel-safe: the test owns both ends of the local socket.
    #[tokio::test]
    async fn cancellation_closes_pending_proxy_connection() {
        let listener = tokio::net::TcpListener::bind("127.0.0.1:0").await.expect("bind");
        let addr = listener.local_addr().expect("listener address");
        let proxy = ProvisioningProxy { host: addr.ip().to_string(), port: addr.port() };
        let receive_greeting = async {
            let (mut peer, _) = listener.accept().await.expect("accept");
            let mut greeting = [0; 3];
            peer.read_exact(&mut greeting).await.expect("SOCKS greeting");
            assert_eq!(greeting, [5, 1, 0]);
            peer
        };
        let mut peer = tokio::select! {
            peer = receive_greeting => peer,
            result = connect_transport("origin.invalid", 443, Some(&proxy), Arc::new(Allow)) => {
                panic!("unexpected handshake result: {result:?}");
            },
            () = tokio::time::sleep(Duration::from_secs(3)) => panic!("missing SOCKS greeting"),
        };
        let bytes = tokio::time::timeout(Duration::from_secs(3), peer.read(&mut [0]))
            .await
            .expect("socket closed on cancellation")
            .expect("read");
        assert_eq!(bytes, 0);
    }

    /// # Cancel safety:
    /// cancel-safe: the test owns both ends of the in-memory HTTP stream.
    #[tokio::test]
    async fn closing_connection_preserves_complete_body_and_rejects_truncation() {
        use tokio::io::{AsyncBufReadExt, BufReader};

        for (body, complete) in [("hello", true), ("hel", false)] {
            let (client, server) = tokio::io::duplex(1024);
            let request = Request::get("/register")
                .header(HOST, "origin.invalid")
                .body(Full::new(Bytes::new()))
                .expect("request");
            let respond = async move {
                let mut reader = BufReader::new(server);
                let mut line = String::new();
                reader.read_line(&mut line).await.expect("request line");
                assert_eq!(line, "GET /register HTTP/1.1\r\n");
                while line != "\r\n" {
                    line.clear();
                    assert_ne!(reader.read_line(&mut line).await.expect("request header"), 0);
                }
                let reply = format!("HTTP/1.1 201 Created\r\nConnection: close\r\nContent-Length: 5\r\n\r\n{body}");
                reader.into_inner().write_all(reply.as_bytes()).await.expect("reply");
            };
            let (response, ()) = tokio::time::timeout(Duration::from_secs(3), async {
                tokio::join!(send_http(client, request), respond)
            })
            .await
            .expect("HTTP driver must finish on peer close");
            if complete {
                let response = response.expect("complete response");
                assert_eq!(response.status_code, 201);
                assert_eq!(response.body, "hello");
            } else {
                assert_eq!(response.expect_err("partial response").kind(), io::ErrorKind::ConnectionAborted);
            }
        }
    }

    struct TestBody {
        frames: VecDeque<Bytes>,
        upper: Option<u64>,
        poll_count: Arc<AtomicUsize>,
    }

    impl TestBody {
        fn new(frames: impl IntoIterator<Item = Bytes>, upper: Option<u64>, poll_count: Arc<AtomicUsize>) -> Self {
            Self { frames: frames.into_iter().collect(), upper, poll_count }
        }
    }

    impl Body for TestBody {
        type Data = Bytes;
        type Error = io::Error;

        fn poll_frame(
            mut self: Pin<&mut Self>,
            _cx: &mut Context<'_>,
        ) -> Poll<Option<Result<Frame<Self::Data>, Self::Error>>> {
            // Ordering: the counter only observes poll frequency; it does not publish or guard data.
            self.poll_count.fetch_add(1, Ordering::Relaxed);
            Poll::Ready(self.frames.pop_front().map(|bytes| Ok(Frame::data(bytes))))
        }

        fn size_hint(&self) -> SizeHint {
            let mut hint = SizeHint::new();
            if let Some(upper) = self.upper {
                hint.set_upper(upper);
            }
            hint
        }
    }

    #[tokio::test]
    async fn known_oversize_body_is_rejected_without_polling() {
        let poll_count = Arc::new(AtomicUsize::new(0));
        let body = TestBody::new([Bytes::from_static(b"oversize")], Some(9), Arc::clone(&poll_count));

        let error = collect_response_body(body, 8).await.expect_err("known oversize body must be rejected");

        assert_eq!(error.kind(), io::ErrorKind::InvalidData);
        assert!(error.to_string().contains("WARP provisioning response body exceeds"));
        // Ordering: the counter is read after the body future completes and is only test instrumentation.
        assert_eq!(poll_count.load(Ordering::Relaxed), 0);
    }

    #[tokio::test]
    async fn unknown_oversize_body_is_rejected_when_crossing_frame_arrives() {
        let poll_count = Arc::new(AtomicUsize::new(0));
        let body =
            TestBody::new([Bytes::from_static(b"12345"), Bytes::from_static(b"6789")], None, Arc::clone(&poll_count));

        let error = collect_response_body(body, 8).await.expect_err("cumulative oversize body must be rejected");

        assert_eq!(error.kind(), io::ErrorKind::InvalidData);
        assert!(error.to_string().contains("WARP provisioning response body exceeds"));
        // Ordering: the counter is read after the body future completes and is only test instrumentation.
        assert_eq!(poll_count.load(Ordering::Relaxed), 2);
    }

    #[tokio::test]
    async fn exact_limit_across_frames_returns_identical_utf8() {
        let poll_count = Arc::new(AtomicUsize::new(0));
        let body = TestBody::new([Bytes::from_static(b"123"), Bytes::from_static(b"45678")], None, poll_count);

        let result = collect_response_body(body, 8).await.expect("exact-limit body must be accepted");

        assert_eq!(result, "12345678");
    }

    #[tokio::test]
    async fn below_limit_invalid_utf8_preserves_invalid_data_error() {
        let poll_count = Arc::new(AtomicUsize::new(0));
        let body = TestBody::new([Bytes::from_static(&[0xff])], None, poll_count);

        let error = collect_response_body(body, 8).await.expect_err("invalid UTF-8 must be rejected");

        assert_eq!(error.kind(), io::ErrorKind::InvalidData);
        assert!(error.to_string().contains("response body was not UTF-8"));
    }

    #[tokio::test]
    async fn provisioning_timeout_returns_ready_value() {
        let result = run_with_provisioning_timeout(
            std::future::ready(Ok::<_, io::Error>(42)),
            std::time::Duration::from_millis(10),
        )
        .await
        .expect("ready provisioning result must be returned");

        assert_eq!(result, 42);
    }

    #[tokio::test]
    async fn provisioning_timeout_preserves_source_error() {
        let error = run_with_provisioning_timeout(
            std::future::ready(Err::<(), _>(io::Error::new(io::ErrorKind::InvalidData, "source error"))),
            std::time::Duration::from_millis(10),
        )
        .await
        .expect_err("source error must be preserved");

        assert_eq!(error.kind(), io::ErrorKind::InvalidData);
        assert_eq!(error.to_string(), "source error");
    }

    #[tokio::test]
    async fn provisioning_timeout_rejects_pending_work() {
        let error = run_with_provisioning_timeout(
            std::future::pending::<io::Result<()>>(),
            std::time::Duration::from_millis(1),
        )
        .await
        .expect_err("pending provisioning work must time out");

        assert_eq!(error.kind(), io::ErrorKind::TimedOut);
        assert!(error.to_string().contains("WARP provisioning request timed out"));
    }
}
