//! xHTTP-over-Reality loopback fixture.
//!
//! A proxying server for the cross-stack chain tests
//! (`add-protocol-cross-stack-chain-tests-vless-over-xhttp-over-reality`). It
//! emulates the full VLESS-over-xHTTP-over-Reality server stack so the real
//! `ripdpi-xhttp` client (driven through the `ripdpi-relay-core` VLESS-Reality
//! xHTTP backend) can complete a tunnel end to end on loopback:
//!
//! 1. boring `SslAcceptor` Reality TLS handshake with a REALITY-authenticated
//!    temporary certificate (see [`crate::relay::reality_server`]; clients must use
//!    [`crate::reality_fixture_public_key`]); a strict rustls server rejects the
//!    uTLS REALITY ClientHello with `DECODE_ERROR`;
//! 2. an HTTP/2 server with negotiated `h2` ALPN;
//! 3. the xray-core **stream-up** wire shape — a `GET /<path>/<sid>` whose
//!    response body is the download channel, plus a `POST /<path>/<sid>` whose
//!    request body is the upload channel, correlated by the shared URL path;
//! 4. the VLESS handshake carried inside the upload body (request header) and
//!    download body (response header), after which bytes proxy to the request's
//!    target (the fixture's embedded echo); a VLESS `Mux` request instead
//!    carries XUDP datagrams, echoed through a loopback UDP socket.
//!
//! Only stream-up is implemented; test profiles must select that mode explicitly.
//! This is a dev/test fixture, never a production
//! xHTTP server. See `docs/architecture/protocol-loopback-harness-design.md`.

use std::collections::HashMap;
use std::convert::Infallible;
use std::io;
use std::net::{Ipv4Addr, SocketAddr};
use std::sync::{Arc, Mutex};
use std::thread::{self, JoinHandle};

use boring::pkey::{PKey, Private};
use boring::ssl::{AlpnError, SslAcceptor, SslMethod, SslVerifyMode, select_next_proto};
use boring::x509::X509;
use bytes::Bytes;
use http_body_util::combinators::BoxBody;
use http_body_util::{BodyExt, Empty};
use hyper::body::{Body, Frame, Incoming};
use hyper::service::service_fn;
use hyper::{Method, Request, Response, StatusCode};
use hyper_util::rt::{TokioExecutor, TokioIo};
use rcgen::generate_simple_self_signed;
use ripdpi_vless::wire::{ParseRequestError, VlessCommand, encode_response, parse_request_header};
use tokio::io::{AsyncReadExt, AsyncWriteExt};
use tokio::net::{TcpListener, TcpStream};
use tokio::sync::{mpsc, oneshot};
use tokio::task::JoinHandle as TokioJoinHandle;

const SERVER_NAME: &str = "xhttp.fixture.test";
const MAX_REQUEST_HEADER: usize = 1024;
const DOWNLOAD_CHUNK: usize = 16 * 1024;

type SrvBody = BoxBody<Bytes, io::Error>;

/// One side of a not-yet-correlated stream-up pair, keyed by URL path.
enum SessionHalf {
    /// The GET arrived first; holds the download-body sender.
    Download(mpsc::Sender<Result<Bytes, io::Error>>),
    /// The POST arrived first; holds the upload request body.
    Upload { body: Incoming, response_tx: mpsc::Sender<Result<Bytes, io::Error>> },
}

type Sessions = Arc<Mutex<HashMap<String, SessionHalf>>>;

/// A loopback xHTTP-over-Reality server that proxies to the VLESS request target.
// Drop order: shutdown sends before thread join; the Drop body fires the oneshot stop signal before joining the runtime thread, so the server loop observes shutdown and the join does not block.
pub struct XhttpRealityLoopback {
    address: SocketAddr,
    target_address: SocketAddr,
    server_name: &'static str,
    shutdown: Option<oneshot::Sender<()>>,
    thread: Option<JoinHandle<()>>,
}

impl XhttpRealityLoopback {
    /// Start the fixture: an xHTTP/Reality listener plus an embedded TCP echo
    /// upstream (the VLESS request's final target).
    pub async fn start() -> io::Result<Self> {
        let acceptor = Arc::new(build_acceptor()?);
        let (addr_tx, addr_rx) = std::sync::mpsc::channel();
        let (shutdown_tx, shutdown_rx) = oneshot::channel();

        let thread = thread::spawn(move || {
            let runtime =
                tokio::runtime::Builder::new_multi_thread().enable_all().build().expect("build xhttp fixture runtime");
            runtime.block_on(async move {
                let xhttp_listener = TcpListener::bind((Ipv4Addr::LOCALHOST, 0)).await.expect("bind xhttp fixture");
                let echo_listener = TcpListener::bind((Ipv4Addr::LOCALHOST, 0)).await.expect("bind xhttp target echo");
                let xhttp_address = xhttp_listener.local_addr().expect("xhttp fixture local addr");
                let target_address = echo_listener.local_addr().expect("xhttp echo local addr");
                addr_tx.send((xhttp_address, target_address)).ok();
                let echo_task = tokio::spawn(serve_echo(echo_listener));
                tokio::select! {
                    _ = shutdown_rx => {}
                    _ = serve_xhttp(xhttp_listener, acceptor) => {}
                }
                echo_task.abort();
            });
        });

        let (address, target_address) =
            addr_rx.recv().map_err(|error| io::Error::other(format!("fixture failed to start: {error}")))?;
        Ok(Self {
            address,
            target_address,
            server_name: SERVER_NAME,
            shutdown: Some(shutdown_tx),
            thread: Some(thread),
        })
    }

    /// Port of the xHTTP/Reality listener (the backend's `server_port`).
    pub fn port(&self) -> u16 {
        self.address.port()
    }

    /// Port of the embedded TCP echo upstream (the VLESS request's final target).
    pub fn target_port(&self) -> u16 {
        self.target_address.port()
    }

    /// The SNI / `server_name` the backend config should carry (cover cert only).
    pub fn server_name(&self) -> &'static str {
        self.server_name
    }
}

impl Drop for XhttpRealityLoopback {
    fn drop(&mut self) {
        if let Some(shutdown) = self.shutdown.take() {
            shutdown.send(()).ok();
        }
        if let Some(thread) = self.thread.take() {
            thread.join().ok();
        }
    }
}

fn build_acceptor() -> io::Result<SslAcceptor> {
    let certificate = generate_simple_self_signed(vec![SERVER_NAME.to_owned(), "127.0.0.1".to_owned()])
        .map_err(|error| io::Error::other(error.to_string()))?;
    let cert = X509::from_der(certificate.cert.der().as_ref()).map_err(|error| io::Error::other(error.to_string()))?;
    let key: PKey<Private> = PKey::private_key_from_der(&certificate.signing_key.serialize_der())
        .map_err(|error| io::Error::other(error.to_string()))?;
    let mut acceptor =
        SslAcceptor::mozilla_intermediate(SslMethod::tls()).map_err(|error| io::Error::other(error.to_string()))?;
    acceptor.set_certificate(&cert).map_err(|error| io::Error::other(error.to_string()))?;
    acceptor.set_private_key(&key).map_err(|error| io::Error::other(error.to_string()))?;
    crate::relay::reality_server::install_reality_server_auth(&mut acceptor)?;
    acceptor.set_alpn_select_callback(|_, offered| select_next_proto(b"\x02h2", offered).ok_or(AlpnError::ALERT_FATAL));
    acceptor.set_verify(SslVerifyMode::NONE);
    Ok(acceptor.build())
}

async fn serve_echo(listener: TcpListener) {
    loop {
        let Ok((mut socket, _)) = listener.accept().await else {
            break;
        };
        tokio::spawn(async move {
            let (mut reader, mut writer) = socket.split();
            let _ = tokio::io::copy(&mut reader, &mut writer).await;
        });
    }
}

async fn serve_xhttp(listener: TcpListener, acceptor: Arc<SslAcceptor>) {
    loop {
        let Ok((socket, _)) = listener.accept().await else {
            break;
        };
        let _ = socket.set_nodelay(true);
        let acceptor = Arc::clone(&acceptor);
        tokio::spawn(async move {
            let Ok(tls) = tokio_boring::accept(&acceptor, socket).await else {
                return;
            };
            // Each H2 connection gets its own session map; a stream-up pair's GET
            // and POST always arrive on the same connection.
            let sessions: Sessions = Arc::new(Mutex::new(HashMap::new()));
            let service = service_fn(move |request| handle_request(request, Arc::clone(&sessions)));
            let builder = hyper::server::conn::http2::Builder::new(TokioExecutor::new());
            let _ = builder.serve_connection(TokioIo::new(tls), service).await;
        });
    }
}

async fn handle_request(request: Request<Incoming>, sessions: Sessions) -> Result<Response<SrvBody>, Infallible> {
    let path = request.uri().path().to_owned();
    match *request.method() {
        // GET: this is the download channel. Create the body sender; if the POST
        // upload already arrived, pair them and start proxying.
        Method::GET => {
            let (down_tx, down_rx) = mpsc::channel::<Result<Bytes, io::Error>>(64);
            let paired_upload = {
                let mut guard = sessions.lock().expect("xhttp sessions");
                match guard.remove(&path) {
                    Some(SessionHalf::Upload { body, response_tx }) => Some((body, response_tx)),
                    Some(other) => {
                        // Duplicate GET for the path: keep the original, reject this.
                        guard.insert(path.clone(), other);
                        return Ok(status_response(StatusCode::CONFLICT));
                    }
                    None => {
                        guard.insert(path.clone(), SessionHalf::Download(down_tx.clone()));
                        None
                    }
                }
            };
            if let Some((upload, upload_response_tx)) = paired_upload {
                spawn_proxy(upload, down_tx, upload_response_tx);
            }
            Ok(ok_streaming_response(down_rx))
        }
        // POST: this is the upload channel. If the GET download already arrived,
        // pair them and start proxying; otherwise stash the upload body.
        Method::POST => {
            let upload = request.into_body();
            let (upload_response_tx, upload_response_rx) = mpsc::channel::<Result<Bytes, io::Error>>(1);
            let paired_download = {
                let mut guard = sessions.lock().expect("xhttp sessions");
                match guard.remove(&path) {
                    Some(SessionHalf::Download(down_tx)) => Some(down_tx),
                    Some(other) => {
                        guard.insert(path.clone(), other);
                        return Ok(status_response(StatusCode::CONFLICT));
                    }
                    None => {
                        guard.insert(
                            path.clone(),
                            SessionHalf::Upload { body: upload, response_tx: upload_response_tx },
                        );
                        return Ok(ok_streaming_response(upload_response_rx));
                    }
                }
            };
            if let Some(down_tx) = paired_download {
                spawn_proxy(upload, down_tx, upload_response_tx);
            }
            Ok(ok_streaming_response(upload_response_rx))
        }
        _ => Ok(status_response(StatusCode::METHOD_NOT_ALLOWED)),
    }
}

/// Pair an upload body with a download sender: read the VLESS request from the
/// upload, ACK with the VLESS response on the download, then proxy both
/// directions to the request's target.
fn spawn_proxy(
    upload: Incoming,
    down_tx: mpsc::Sender<Result<Bytes, io::Error>>,
    upload_response_tx: mpsc::Sender<Result<Bytes, io::Error>>,
) -> TokioJoinHandle<()> {
    tokio::spawn(async move {
        let _upload_response_tx = upload_response_tx;
        let _ = proxy(upload, down_tx).await;
    })
}

async fn proxy(mut upload: Incoming, down_tx: mpsc::Sender<Result<Bytes, io::Error>>) -> io::Result<()> {
    // 1. Read the VLESS request header from the upload body.
    let mut buf = Vec::with_capacity(64);
    let header = loop {
        match parse_request_header(&buf) {
            Ok(header) => break header,
            Err(ParseRequestError::NeedMoreData) => {}
            Err(error) => return Err(io::Error::new(io::ErrorKind::InvalidData, error)),
        }
        if buf.len() >= MAX_REQUEST_HEADER {
            return Err(io::Error::new(io::ErrorKind::InvalidData, "VLESS request header exceeded bound"));
        }
        match upload.frame().await {
            Some(Ok(frame)) => {
                if let Ok(data) = frame.into_data() {
                    buf.extend_from_slice(&data);
                }
            }
            Some(Err(error)) => return Err(io::Error::other(format!("xHTTP upload body error: {error}"))),
            None => return Err(io::Error::new(io::ErrorKind::UnexpectedEof, "EOF before full VLESS request header")),
        }
    };

    // XTLS Vision (and every other VLESS addon) is invalid over an HTTP/2 xHTTP
    // tunnel; xray-core rejects a non-empty flow on a non-raw transport. The
    // request header's addons-length byte (index 17, after version + 16-byte
    // UUID) must therefore be zero. Fail loudly if a regression ships Vision
    // addons over xHTTP so the cross-stack tests catch it on the wire.
    if buf.get(17).copied().unwrap_or(0) != 0 {
        return Err(io::Error::new(
            io::ErrorKind::InvalidData,
            format!("xHTTP VLESS request carried {} addon byte(s); flow must be empty over HTTP/2", buf[17]),
        ));
    }

    // XUDP: the VLESS Mux command without a destination, then XUDP frames on
    // the same H2 bodies (Xray accepts it on any stream transport).
    if header.command == VlessCommand::Mux {
        return serve_xudp(upload, buf.split_off(header.consumed_len), down_tx).await;
    }

    // 2. Connect to the proxy target. xray-core buffers the VLESS response
    // header until the first downstream payload is available, so the fixture
    // must not send an eager ACK that lets clients hide a handshake deadlock.
    let upstream = TcpStream::connect(header.target.as_str()).await?;
    let response_header = encode_response(&[])?;

    let (mut upstream_read, mut upstream_write) = upstream.into_split();

    // Forward any bytes already buffered past the VLESS header.
    let leftover = buf.split_off(header.consumed_len);
    if !leftover.is_empty() {
        upstream_write.write_all(&leftover).await?;
    }

    // 3a. Upload pump: xHTTP upload body -> upstream.
    let upload_pump = tokio::spawn(async move {
        while let Some(frame) = upload.frame().await {
            let Ok(frame) = frame else { break };
            if let Ok(data) = frame.into_data()
                && upstream_write.write_all(&data).await.is_err()
            {
                break;
            }
        }
        let _ = upstream_write.shutdown().await;
    });

    // 3b. Download pump: upstream -> xHTTP download body.
    let mut chunk = vec![0u8; DOWNLOAD_CHUNK];
    let mut first_download = true;
    loop {
        let read = match upstream_read.read(&mut chunk).await {
            Ok(0) | Err(_) => break,
            Ok(read) => read,
        };
        let payload = if first_download {
            first_download = false;
            let mut framed = Vec::with_capacity(response_header.len() + read);
            framed.extend_from_slice(&response_header);
            framed.extend_from_slice(&chunk[..read]);
            Bytes::from(framed)
        } else {
            Bytes::copy_from_slice(&chunk[..read])
        };
        if down_tx.send(Ok(payload)).await.is_err() {
            break;
        }
    }
    upload_pump.abort();
    Ok(())
}

/// Bridge the H2 upload/download bodies to a byte stream for the shared XUDP
/// echo loop. The VLESS response header leads the first downlink chunk, as in
/// xray-core.
///
/// # Cancel safety:
/// NOT cancel-safe: dropping it mid-frame abandons the fixture's carrier; the
/// pump tasks end when their H2 body or bridge closes.
async fn serve_xudp(
    mut upload: Incoming,
    leftover: Vec<u8>,
    down_tx: mpsc::Sender<Result<Bytes, io::Error>>,
) -> io::Result<()> {
    let (bridge, carrier) = tokio::io::duplex(DOWNLOAD_CHUNK);
    let (mut bridge_read, mut bridge_write) = tokio::io::split(bridge);
    let upload_pump = tokio::spawn(async move {
        if bridge_write.write_all(&leftover).await.is_err() {
            return;
        }
        while let Some(Ok(frame)) = upload.frame().await {
            if let Ok(data) = frame.into_data()
                && bridge_write.write_all(&data).await.is_err()
            {
                return;
            }
        }
    });
    let download_pump = tokio::spawn(async move {
        let mut pending = encode_response(&[]).unwrap_or_default();
        let mut chunk = vec![0_u8; DOWNLOAD_CHUNK];
        while let Ok(read) = bridge_read.read(&mut chunk).await {
            if read == 0 {
                break;
            }
            pending.extend_from_slice(&chunk[..read]);
            if down_tx.send(Ok(Bytes::from(std::mem::take(&mut pending)))).await.is_err() {
                break;
            }
        }
    });
    let result = crate::relay::vless::serve_xudp_carrier(carrier).await;
    upload_pump.abort();
    download_pump.abort();
    result
}

fn ok_streaming_response(down_rx: mpsc::Receiver<Result<Bytes, io::Error>>) -> Response<SrvBody> {
    Response::builder()
        .status(StatusCode::OK)
        .body(ChannelBody { receiver: down_rx }.boxed())
        .expect("valid xhttp streaming response")
}

fn status_response(status: StatusCode) -> Response<SrvBody> {
    Response::builder()
        .status(status)
        .body(Empty::<Bytes>::new().map_err(|never| match never {}).boxed())
        .expect("valid xhttp status response")
}

/// mpsc-backed HTTP body for the streaming download channel (mirrors the client
/// `ChannelBody` in `ripdpi-xhttp`).
struct ChannelBody {
    receiver: mpsc::Receiver<Result<Bytes, io::Error>>,
}

impl Body for ChannelBody {
    type Data = Bytes;
    type Error = io::Error;

    fn poll_frame(
        mut self: std::pin::Pin<&mut Self>,
        cx: &mut std::task::Context<'_>,
    ) -> std::task::Poll<Option<Result<Frame<Self::Data>, Self::Error>>> {
        match self.receiver.poll_recv(cx) {
            std::task::Poll::Ready(Some(Ok(bytes))) => std::task::Poll::Ready(Some(Ok(Frame::data(bytes)))),
            std::task::Poll::Ready(Some(Err(error))) => std::task::Poll::Ready(Some(Err(error))),
            std::task::Poll::Ready(None) => std::task::Poll::Ready(None),
            std::task::Poll::Pending => std::task::Poll::Pending,
        }
    }
}
