use std::future::Future;
use std::io;
use std::pin::Pin;
use std::sync::Arc;
use std::sync::atomic::{AtomicBool, Ordering};
use std::task::{Context, Poll, ready};
use std::time::Duration;

use bytes::Bytes;
use http_body_util::BodyExt;
use hyper::StatusCode;
use rand::{Rng, RngExt};
use tokio::io::{AsyncRead, AsyncReadExt, AsyncWrite, AsyncWriteExt, DuplexStream, ReadBuf};
use tokio::sync::{OwnedSemaphorePermit, mpsc, oneshot, watch};
use tokio::task::{AbortHandle, JoinHandle};

use ripdpi_vless::addons::VlessFlow;
use ripdpi_vless::wire::{ResponseHeaderStream, VlessCommand};

use crate::config::{XhttpMode, XhttpProtocolMode, normalize_path};
use crate::h2_body::{ChannelBody, build_get_request, build_packet_request, build_post_request};
use crate::pool::PooledConnection;

mod packet_up;

const STREAM_BUFFER_SIZE: usize = 64 * 1024;
const BODY_CHUNK_SIZE: usize = 16 * 1024;
pub(crate) const HEADER_PADDING_MIN: usize = 100;
pub(crate) const HEADER_PADDING_MAX: usize = 1000;

pub struct XhttpStream {
    reader: ResponseHeaderStream<DuplexStream>,
    /// Set before an HTTP request or body failure closes its local pipes.
    stream_failed: Arc<AtomicBool>,
    writer: DuplexStream,
    _tasks: OpenStreamTaskGuard,
    _permit: OwnedSemaphorePermit,
    _carrier: ActiveCarrier,
    _upload_carrier: Option<(OwnedSemaphorePermit, ActiveCarrier)>,
    /// Fires when the upload leg has every accepted byte; see `poll_shutdown`.
    upload_flushed: Option<oneshot::Receiver<()>>,
    flush_deadline: Option<Pin<Box<tokio::time::Sleep>>>,
    /// The first shutdown outcome, returned again by every later call.
    shutdown_result: Option<Result<(), (io::ErrorKind, &'static str)>>,
}

/// Upper bound for `poll_shutdown` to wait for buffered upload bytes.
const UPLOAD_FLUSH_TIMEOUT: Duration = Duration::from_secs(30);

fn stream_reset() -> io::Error {
    io::Error::new(io::ErrorKind::ConnectionReset, "xHTTP stream was reset")
}

impl AsyncRead for XhttpStream {
    fn poll_read(mut self: Pin<&mut Self>, cx: &mut Context<'_>, buf: &mut ReadBuf<'_>) -> Poll<io::Result<()>> {
        let filled_before = buf.filled().len();
        let wants_data = buf.remaining() > 0;
        ready!(Pin::new(&mut self.reader).poll_read(cx, buf))?;
        // Failure is published before pipe closure, so failed requests cannot become clean EOF.
        if wants_data && buf.filled().len() == filled_before && self.stream_failed.load(Ordering::Acquire) {
            return Poll::Ready(Err(io::Error::new(io::ErrorKind::ConnectionReset, "xHTTP stream was reset")));
        }
        Poll::Ready(Ok(()))
    }
}

impl AsyncWrite for XhttpStream {
    fn poll_write(mut self: Pin<&mut Self>, cx: &mut Context<'_>, buf: &[u8]) -> Poll<Result<usize, io::Error>> {
        if self.stream_failed.load(Ordering::Acquire) {
            return Poll::Ready(Err(stream_reset()));
        }
        let result = ready!(Pin::new(&mut self.writer).poll_write(cx, buf));
        // A writer parked on a full pipe wakes when a failed upload drops it.
        Poll::Ready(
            result.map_err(|error| if self.stream_failed.load(Ordering::Acquire) { stream_reset() } else { error }),
        )
    }

    fn poll_flush(mut self: Pin<&mut Self>, cx: &mut Context<'_>) -> Poll<Result<(), io::Error>> {
        if self.stream_failed.load(Ordering::Acquire) {
            return Poll::Ready(Err(io::Error::new(io::ErrorKind::ConnectionReset, "xHTTP stream was reset")));
        }
        Pin::new(&mut self.writer).poll_flush(cx)
    }

    /// Waits, at most [`UPLOAD_FLUSH_TIMEOUT`], until the upload leg holds no
    /// accepted byte. For packet-up every byte was in a POST answered with 200.
    /// For stream-up and stream-one every byte and the request end were handed
    /// to the H2 request; dropping the stream after a successful shutdown keeps
    /// that request open until the peer ends its response or the same timeout
    /// passes, so H2 does not cancel frames still queued. Neither proves that
    /// the peer application read the bytes.
    fn poll_shutdown(mut self: Pin<&mut Self>, cx: &mut Context<'_>) -> Poll<Result<(), io::Error>> {
        let this = &mut *self;
        if let Some(result) = this.shutdown_result {
            return Poll::Ready(result.map_err(|(kind, message)| io::Error::new(kind, message)));
        }
        let result = ready!(this.poll_shutdown_once(cx));
        this.upload_flushed = None;
        this.flush_deadline = None;
        this.shutdown_result = Some(result);
        Poll::Ready(result.map_err(|(kind, message)| io::Error::new(kind, message)))
    }
}

impl XhttpStream {
    fn poll_shutdown_once(&mut self, cx: &mut Context<'_>) -> Poll<Result<(), (io::ErrorKind, &'static str)>> {
        const RESET: (io::ErrorKind, &str) = (io::ErrorKind::ConnectionReset, "xHTTP stream was reset");
        if self.stream_failed.load(Ordering::Acquire) {
            return Poll::Ready(Err(RESET));
        }
        if ready!(Pin::new(&mut self.writer).poll_shutdown(cx)).is_err() {
            return Poll::Ready(Err(RESET));
        }
        let Some(flushed) = self.upload_flushed.as_mut() else {
            return Poll::Ready(Ok(()));
        };
        match Pin::new(flushed).poll(cx) {
            Poll::Ready(Ok(())) => Poll::Ready(Ok(())),
            // The upload leg ended without delivering everything.
            Poll::Ready(Err(_)) => Poll::Ready(Err(RESET)),
            Poll::Pending => {
                let deadline =
                    self.flush_deadline.get_or_insert_with(|| Box::pin(tokio::time::sleep(UPLOAD_FLUSH_TIMEOUT)));
                ready!(deadline.as_mut().poll(cx));
                Poll::Ready(Err((io::ErrorKind::TimedOut, "xHTTP upload flush timed out")))
            }
        }
    }
}

trait StreamMetadata {
    fn request_path(&self) -> String;
    fn host_header(&self) -> String;
    fn uuid(&self) -> &[u8; 16];
    fn flow(&self) -> VlessFlow;
    fn protocol_mode(&self) -> XhttpProtocolMode;
    fn base_path(&self) -> &str;
}

impl StreamMetadata for XhttpMode {
    /// Per-request path. Stream-up and packet-up embed a fresh random session
    /// id; stream-one uses the bare configured path (xray-core sets
    /// `sessionId = ""` for stream-one in `dialer.go`).
    fn request_path(&self) -> String {
        match self.protocol_mode() {
            XhttpProtocolMode::StreamUp | XhttpProtocolMode::PacketUp => {
                stream_up_path(self.base_path(), &random_session_id())
            }
            XhttpProtocolMode::StreamOne => stream_one_path(self.base_path()),
        }
    }

    fn host_header(&self) -> String {
        match self {
            Self::Reality(config) => config.host.clone().unwrap_or_else(|| config.vless.server_name.clone()),
            Self::Tls(config) => config.host.clone().unwrap_or_else(|| config.server_name.clone()),
        }
    }

    fn uuid(&self) -> &[u8; 16] {
        match self {
            Self::Reality(config) => &config.vless.uuid,
            Self::Tls(config) => &config.uuid,
        }
    }

    fn flow(&self) -> VlessFlow {
        match self {
            // Reality-tunneled xHTTP reuses the inner VLESS profile's
            // flow so the server-side selection stays consistent with
            // direct VLESS+Reality connections.
            Self::Reality(config) => config.vless.flow,
            Self::Tls(config) => config.flow,
        }
    }

    fn protocol_mode(&self) -> XhttpProtocolMode {
        match self {
            Self::Reality(config) => config.protocol_mode,
            Self::Tls(config) => config.protocol_mode,
        }
    }

    fn base_path(&self) -> &str {
        match self {
            Self::Reality(config) => &config.path,
            Self::Tls(config) => &config.path,
        }
    }
}

impl XhttpMode {
    /// The VLESS request that opens a TCP stream to `target`.
    pub(crate) fn tcp_request(&self, target: &str) -> io::Result<Vec<u8>> {
        Ok(ripdpi_vless::wire::encode_request(self.uuid(), self.flow().as_addons_bytes(), target)?)
    }

    /// Xray's XUDP request: the VLESS `Mux` command without a destination.
    /// Vision cannot run over xHTTP, so only the empty flow is accepted.
    pub(crate) fn xudp_request(&self) -> io::Result<Vec<u8>> {
        if self.flow() != VlessFlow::None {
            return Err(io::Error::new(io::ErrorKind::Unsupported, "VLESS xHTTP does not support XTLS Vision flow"));
        }
        Ok(ripdpi_vless::wire::encode_command_request(self.uuid(), &[], VlessCommand::Mux, None)?)
    }
}

impl XhttpStream {
    /// # Cancel safety:
    /// conditionally cancel-safe: request and write awaits can expose a partial
    /// HTTP request to the server. The permit and partial pumps are released;
    /// active streams retain the carrier, which retires when they finish.
    pub(crate) async fn open(
        carrier: &Arc<PooledConnection>,
        mode: &XhttpMode,
        request: &[u8],
        permit: OwnedSemaphorePermit,
        upload: Option<(Arc<PooledConnection>, OwnedSemaphorePermit)>,
    ) -> io::Result<XhttpStream> {
        let mut pending = PendingStreamCarrier(Some(carrier));
        let result = match mode.protocol_mode() {
            XhttpProtocolMode::StreamUp | XhttpProtocolMode::PacketUp => {
                Self::open_stream_up(carrier, mode, request, permit, upload).await
            }
            XhttpProtocolMode::StreamOne => Self::open_stream_one(carrier, mode, request, permit).await,
        };
        carrier.opening_finished(false);
        pending.0 = None;
        result
    }

    /// # Cancel safety:
    /// cancel-safe: task guards, request futures and permits own partial state;
    /// the peer can observe a partial request before cancellation.
    ///
    /// `stream-up` wire shape: one GET (download) + one streaming POST
    /// (upload), session id embedded in the URL path. Matches xray-core's
    /// `dialer.go` stream-up branch.
    async fn open_stream_up(
        carrier: &Arc<PooledConnection>,
        mode: &XhttpMode,
        request: &[u8],
        permit: OwnedSemaphorePermit,
        upload: Option<(Arc<PooledConnection>, OwnedSemaphorePermit)>,
    ) -> io::Result<XhttpStream> {
        let stream_path = mode.request_path();
        let host_header = mode.host_header();
        // Xray carries request padding only in the Referer query and draws it
        // per request; X-Padding is a response header.
        let get_request = build_get_request(&stream_path, &host_header, &referer_padding(&host_header, &stream_path))?;
        // Submit each GET/POST pair in order so concurrent GETs cannot consume every peer stream.
        let mut submission = carrier.lock_submission().await;
        if carrier.active_at_peer_capacity() {
            // Another opening learned the peer SETTINGS after our permit was reserved.
            return Err(io::ErrorKind::WouldBlock.into());
        }
        let get_response = submission.submit(get_request).await.map_err(|error| {
            io::Error::new(io::ErrorKind::ConnectionRefused, format!("xHTTP GET request failed: {error}"))
        })?;
        if get_response.status() != StatusCode::OK {
            return Err(io::Error::new(
                io::ErrorKind::ConnectionRefused,
                format!("xHTTP GET rejected: {}", get_response.status()),
            ));
        }

        // Receiving the GET response ensures Hyper has processed the peer's initial SETTINGS.
        if upload.is_none() {
            carrier.check_stream_up_capacity().await?;
            if carrier.active_at_peer_capacity() {
                return Err(io::ErrorKind::WouldBlock.into());
            }
        }
        let upload_carrier = upload.map(|(carrier, permit)| (permit, ActiveCarrier::new(carrier)));
        if mode.protocol_mode() == XhttpProtocolMode::PacketUp {
            // The upload task submits POSTs through its own sender clone, so it
            // never waits for this lock while another session opens.
            let post_sender = match &upload_carrier {
                Some((_, split)) => split.0.clone_sender().await,
                None => submission.clone_sender(),
            };
            drop(submission);
            return Self::finish_packet_up(
                carrier,
                get_response,
                stream_path,
                host_header,
                request,
                permit,
                upload_carrier,
                post_sender,
            )
            .await;
        }
        let (outgoing_tx, outgoing_rx) = mpsc::channel::<io::Result<Bytes>>(64);
        let (upload_started, admitted) = tokio::sync::oneshot::channel();
        let (upload_ended, upload_flushed) = oneshot::channel();
        let body_ended = Arc::new(AtomicBool::new(false));
        let post_request = build_post_request(
            &stream_path,
            &host_header,
            &referer_padding(&host_header, &stream_path),
            ChannelBody::new(outgoing_rx)
                .with_start_notice(upload_started)
                .with_end_notice(upload_ended, Arc::clone(&body_ended)),
        )?;
        let (mut user_upload, transport_upload) = tokio::io::duplex(STREAM_BUFFER_SIZE);
        let mut open_tasks = OpenStreamTaskGuard::new();
        let upload = spawn_upload_pump(transport_upload, outgoing_tx);
        let abort_upload = upload.abort_handle();
        open_tasks.push(upload);
        user_upload.write_all(request).await?;

        let (transport_download, user_download) = tokio::io::duplex(STREAM_BUFFER_SIZE);

        let stream_failed = Arc::new(AtomicBool::new(false));
        let download = spawn_download_pump(
            get_response.into_body(),
            transport_download,
            Arc::clone(&stream_failed),
            "xHTTP GET stream failed",
            None,
        );
        let abort_download = download.abort_handle();
        open_tasks.push(download);
        // Request submission is synchronous; upload response headers may wait for application payload.
        let response = match &upload_carrier {
            Some((_, split)) => split.0.lock_submission().await.submit(post_request),
            None => submission.submit(post_request),
        };
        let dropped = open_tasks.dropped();
        open_tasks.linger(
            spawn_upload_response(response, Arc::clone(&stream_failed), abort_upload, abort_download, dropped),
            body_ended,
        );

        // Hyper polls the upload body after H2 admits the stream. Its response headers
        // may depend on application bytes which the caller can only send after open.
        admitted.await.map_err(|_| io::Error::other("xHTTP upload closed before admission"))?;

        // xray-core buffers the VLESS response header until the first
        // downstream payload. Return the writable stream immediately and
        // strip that header lazily on the caller's first read.
        let stream = XhttpStream {
            reader: ResponseHeaderStream::new(user_download),
            stream_failed,
            writer: user_upload,
            _tasks: open_tasks,
            _permit: permit,
            _carrier: ActiveCarrier::new(Arc::clone(carrier)),
            _upload_carrier: upload_carrier,
            upload_flushed: Some(upload_flushed),
            flush_deadline: None,
            shutdown_result: None,
        };
        drop(submission);
        Ok(stream)
    }

    /// # Cancel safety:
    /// cancel-safe: the task guard and permits own partial state; the GET is
    /// reset when its response is dropped.
    ///
    /// `packet-up` after the accepted GET: the VLESS request goes into the
    /// upload pipe and becomes the first bytes of POST seq 0.
    async fn finish_packet_up(
        carrier: &Arc<PooledConnection>,
        get_response: hyper::Response<hyper::body::Incoming>,
        session_path: String,
        host_header: String,
        request: &[u8],
        permit: OwnedSemaphorePermit,
        upload_carrier: Option<(OwnedSemaphorePermit, ActiveCarrier)>,
        post_sender: hyper::client::conn::http2::SendRequest<crate::h2_body::XhttpBody>,
    ) -> io::Result<XhttpStream> {
        let post_carrier =
            upload_carrier.as_ref().map_or_else(|| Arc::clone(carrier), |(_, split)| Arc::clone(&split.0));
        let (mut user_upload, transport_upload) = tokio::io::duplex(packet_up::UPLOAD_PIPE_BYTES);
        let (upload_ended, upload_flushed) = oneshot::channel();
        user_upload.write_all(request).await?;
        let (transport_download, user_download) = tokio::io::duplex(STREAM_BUFFER_SIZE);
        let stream_failed = Arc::new(AtomicBool::new(false));
        let mut open_tasks = OpenStreamTaskGuard::new();
        let download = spawn_download_pump(
            get_response.into_body(),
            transport_download,
            Arc::clone(&stream_failed),
            "xHTTP GET stream failed",
            None,
        );
        let abort_download = download.abort_handle();
        open_tasks.push(download);
        open_tasks.push(packet_up::spawn_upload(
            transport_upload,
            post_carrier,
            post_sender,
            move |seq, body| {
                let path = stream_up_path(&session_path, &seq.to_string());
                build_packet_request(&path, &host_header, &referer_padding(&host_header, &path), body)
            },
            Arc::clone(&stream_failed),
            abort_download,
            upload_ended,
        ));
        Ok(XhttpStream {
            reader: ResponseHeaderStream::new(user_download),
            stream_failed,
            writer: user_upload,
            _tasks: open_tasks,
            _permit: permit,
            _carrier: ActiveCarrier::new(Arc::clone(carrier)),
            _upload_carrier: upload_carrier,
            upload_flushed: Some(upload_flushed),
            flush_deadline: None,
            shutdown_result: None,
        })
    }

    /// # Cancel safety:
    /// cancel-safe: task guards, request futures and permits own partial state;
    /// the peer can observe a partial request before cancellation.
    ///
    /// `stream-one` wire shape: one bidirectional HTTP/2 request — the
    /// request body carries the upload stream, the response body carries
    /// the download stream, no session id is embedded in the URL.
    /// Matches xray-core's `dialer.go` stream-one branch (upstream
    /// default for REALITY without `downloadSettings`).
    async fn open_stream_one(
        carrier: &Arc<PooledConnection>,
        mode: &XhttpMode,
        request: &[u8],
        permit: OwnedSemaphorePermit,
    ) -> io::Result<XhttpStream> {
        let stream_path = mode.request_path();
        let host_header = mode.host_header();
        let referer = referer_padding(&host_header, &stream_path);

        let (outgoing_tx, outgoing_rx) = mpsc::channel::<io::Result<Bytes>>(64);
        let (upload_ended, upload_flushed) = oneshot::channel();
        let body_ended = Arc::new(AtomicBool::new(false));
        let post_request = build_post_request(
            &stream_path,
            &host_header,
            &referer,
            ChannelBody::new(outgoing_rx).with_end_notice(upload_ended, Arc::clone(&body_ended)),
        )?;
        let (mut user_upload, transport_upload) = tokio::io::duplex(STREAM_BUFFER_SIZE);
        let mut open_tasks = OpenStreamTaskGuard::new();
        open_tasks.push(spawn_upload_pump(transport_upload, outgoing_tx));
        user_upload.write_all(request).await?;

        let post_response = carrier.send_request(post_request).await.map_err(|error| {
            io::Error::new(io::ErrorKind::ConnectionRefused, format!("xHTTP stream-one request failed: {error}"))
        })?;
        if !post_response.status().is_success() {
            return Err(io::Error::new(
                io::ErrorKind::ConnectionRefused,
                format!("xHTTP stream-one rejected: {}", post_response.status()),
            ));
        }

        let (transport_download, user_download) = tokio::io::duplex(STREAM_BUFFER_SIZE);

        let stream_failed = Arc::new(AtomicBool::new(false));
        // The response body holds the request open, so it lingers after a clean shutdown.
        let dropped = open_tasks.dropped();
        open_tasks.linger(
            spawn_download_pump(
                post_response.into_body(),
                transport_download,
                Arc::clone(&stream_failed),
                "xHTTP stream-one body failed",
                Some(dropped),
            ),
            body_ended,
        );

        let stream = XhttpStream {
            reader: ResponseHeaderStream::new(user_download),
            stream_failed,
            writer: user_upload,
            _tasks: open_tasks,
            _permit: permit,
            _carrier: ActiveCarrier::new(Arc::clone(carrier)),
            _upload_carrier: None,
            upload_flushed: Some(upload_flushed),
            flush_deadline: None,
            shutdown_result: None,
        };
        Ok(stream)
    }
}

struct ActiveCarrier(Arc<PooledConnection>);

impl ActiveCarrier {
    fn new(connection: Arc<PooledConnection>) -> Self {
        connection.stream_started();
        Self(connection)
    }
}

impl Drop for ActiveCarrier {
    fn drop(&mut self) {
        self.0.stream_finished();
    }
}

// A cancelled opening may indicate a blackhole. Keep active streams working
// and retire the carrier when its last active stream finishes.
struct PendingStreamCarrier<'a>(Option<&'a Arc<PooledConnection>>);

impl Drop for PendingStreamCarrier<'_> {
    fn drop(&mut self) {
        if let Some(connection) = self.0.take() {
            connection.opening_finished(true);
        }
    }
}

// Drop order: the Drop body aborts the tasks first; the `dropped` sender drops after it, which wakes every detached upload task so it stops within the flush timeout.
struct OpenStreamTaskGuard {
    handles: Vec<JoinHandle<()>>,
    /// Tasks that hold an upload request open. They are detached instead of
    /// aborted once their request body has ended, so H2 sends the queued frames.
    lingering: Vec<(JoinHandle<()>, Arc<AtomicBool>)>,
    /// Closed on drop; a detached task then finishes within [`UPLOAD_FLUSH_TIMEOUT`].
    dropped: watch::Sender<()>,
}

impl OpenStreamTaskGuard {
    fn new() -> Self {
        Self { handles: Vec::new(), lingering: Vec::new(), dropped: watch::channel(()).0 }
    }

    fn push(&mut self, handle: JoinHandle<()>) {
        self.handles.push(handle);
    }

    fn linger(&mut self, handle: JoinHandle<()>, body_ended: Arc<AtomicBool>) {
        self.lingering.push((handle, body_ended));
    }

    fn dropped(&self) -> watch::Receiver<()> {
        self.dropped.subscribe()
    }
}

impl Drop for OpenStreamTaskGuard {
    fn drop(&mut self) {
        for handle in &self.handles {
            handle.abort();
        }
        for (handle, body_ended) in &self.lingering {
            if !body_ended.load(Ordering::Acquire) {
                handle.abort();
            }
        }
    }
}

/// Run `work`; after the stream is dropped, give it at most
/// [`UPLOAD_FLUSH_TIMEOUT`] more.
///
/// # Cancel safety:
/// cancel-safe: it only drops `work`.
async fn bounded_after_drop<T>(work: impl Future<Output = T>, mut dropped: watch::Receiver<()>) -> Option<T> {
    let mut work = std::pin::pin!(work);
    tokio::select! {
        output = &mut work => return Some(output),
        // Err means the guard, and so the stream, was dropped.
        _ = dropped.changed() => {}
    }
    tokio::time::timeout(UPLOAD_FLUSH_TIMEOUT, work).await.ok()
}

fn spawn_upload_pump(
    mut transport_upload: DuplexStream,
    outgoing_tx: mpsc::Sender<io::Result<Bytes>>,
) -> JoinHandle<()> {
    tokio::spawn(async move {
        let mut buffer = vec![0u8; BODY_CHUNK_SIZE];
        loop {
            match transport_upload.read(&mut buffer).await {
                Ok(0) => break,
                Ok(read) => {
                    if outgoing_tx.send(Ok(Bytes::copy_from_slice(&buffer[..read]))).await.is_err() {
                        break;
                    }
                }
                Err(error) => {
                    let _ = outgoing_tx.send(Err(error)).await;
                    break;
                }
            }
        }
    })
}

fn spawn_download_pump<B>(
    mut body: B,
    mut transport_download: DuplexStream,
    stream_failed: Arc<AtomicBool>,
    error_label: &'static str,
    linger: Option<watch::Receiver<()>>,
) -> JoinHandle<()>
where
    B: hyper::body::Body<Data = Bytes> + Send + Unpin + 'static,
    B::Error: std::fmt::Display + Send,
{
    tokio::spawn(async move {
        let pump = async {
            // A lingering pump keeps reading after the reader is gone, so the
            // response stays open until the peer ends it.
            let mut deliver = true;
            while let Some(frame) = body.frame().await {
                let frame = match frame {
                    Ok(frame) => frame,
                    Err(error) => {
                        tracing::debug!(error = %error, "{error_label}");
                        stream_failed.store(true, Ordering::Release);
                        break;
                    }
                };
                if deliver
                    && let Ok(data) = frame.into_data()
                    && transport_download.write_all(&data).await.is_err()
                {
                    if linger.is_none() {
                        break;
                    }
                    deliver = false;
                }
            }
            let _ = transport_download.shutdown().await;
        };
        match linger.clone() {
            Some(dropped) => {
                bounded_after_drop(pump, dropped).await;
            }
            None => pump.await,
        }
    })
}

fn spawn_upload_response(
    response: impl Future<Output = Result<hyper::Response<hyper::body::Incoming>, hyper::Error>> + Send + 'static,
    stream_failed: Arc<AtomicBool>,
    abort_upload: AbortHandle,
    abort_download: AbortHandle,
    dropped: watch::Receiver<()>,
) -> JoinHandle<()> {
    tokio::spawn(async move {
        let outcome = bounded_after_drop(upload_response_failed(response), dropped).await;
        if outcome.unwrap_or(false) {
            // Publish failure before pipe closure wakes a pending read or write.
            stream_failed.store(true, Ordering::Release);
            abort_upload.abort();
            abort_download.abort();
        }
    })
}

/// True when the upload request failed; false when the peer ended it cleanly.
///
/// # Cancel safety:
/// cancel-safe: cancellation drops the response, which resets the request.
async fn upload_response_failed(
    response: impl Future<Output = Result<hyper::Response<hyper::body::Incoming>, hyper::Error>>,
) -> bool {
    {
        match response.await {
            Ok(response) if response.status().is_success() => {
                let mut body = response.into_body();
                loop {
                    match body.frame().await {
                        Some(Err(error)) => {
                            tracing::debug!(error = %error, "xHTTP POST stream failed");
                            break true;
                        }
                        Some(Ok(_)) => {}
                        None => break false,
                    }
                }
            }
            Ok(response) => {
                tracing::debug!(status = %response.status(), "xHTTP POST rejected");
                true
            }
            Err(error) => {
                tracing::debug!(error = %error, "xHTTP POST request failed");
                true
            }
        }
    }
}

pub(crate) fn random_padding_value() -> String {
    // The xHTTP discussion spec calls for a random-looking padding value.
    // Repeating a single ASCII byte is a deterministic byte-run that any
    // entropy-based DPI heuristic flags; use uppercase-hex of random bytes
    // so the resulting string still passes through a URL/Referer header
    // (no escaping needed) while being entropic byte-for-byte.
    let padding_len = rand::rng().random_range(HEADER_PADDING_MIN..=HEADER_PADDING_MAX);
    // Two hex characters per random byte, so generate ceil(len / 2) bytes
    // and truncate.
    let byte_count = padding_len.div_ceil(2);
    let mut bytes = vec![0u8; byte_count];
    rand::rng().fill_bytes(&mut bytes);
    let mut out = String::with_capacity(padding_len);
    for byte in bytes {
        out.push_str(&format!("{byte:02X}"));
        if out.len() >= padding_len {
            break;
        }
    }
    out.truncate(padding_len);
    out
}

/// Split a configured path into its path and query parts. Like xray-core's
/// `GetNormalizedPath`/`GetNormalizedQuery`, the query follows the session
/// segment instead of swallowing it.
fn split_path_query(path: &str) -> (String, &str) {
    let (base, query) = path.split_once('?').unwrap_or((path, ""));
    (normalize_path(base), query)
}

fn with_query(path: String, query: &str) -> String {
    if query.is_empty() { path } else { format!("{path}?{query}") }
}

pub(crate) fn stream_up_path(path: &str, session_id: &str) -> String {
    let (normalized, query) = split_path_query(path);
    let path = if normalized.ends_with('/') {
        format!("{normalized}{session_id}")
    } else {
        format!("{normalized}/{session_id}")
    };
    with_query(path, query)
}

/// Stream-one URL path: the configured path with a trailing `/` and no
/// session segment. xray-core's `dialer.go` stream-one branch sets
/// `sessionId = ""` and writes the request to `GetNormalizedPath()`, which
/// appends `/` under the default path placement; its hub answers 404 to a
/// path without that prefix.
pub(crate) fn stream_one_path(path: &str) -> String {
    let (normalized, query) = split_path_query(path);
    let path = if normalized.ends_with('/') { normalized } else { format!("{normalized}/") };
    with_query(path, query)
}

/// The Referer query carries only the padding, so a configured query is dropped here.
pub(crate) fn referer_padding(host: &str, path: &str) -> String {
    let (normalized, _) = split_path_query(path);
    let padding = random_padding_value();
    format!("{}?x_padding={padding}", crate::h2_body::request_uri(host, &normalized))
}

fn random_session_id() -> String {
    let mut rng = rand::rng();
    format!("{:016x}{:016x}", rng.random::<u64>(), rng.random::<u64>())
}

#[cfg(test)]
mod tests {
    use std::convert::Infallible;
    use std::future;
    use std::sync::Arc;
    use std::time::Duration;

    use bytes::Bytes;
    use http_body_util::{BodyExt, Full};
    use hyper::service::service_fn;
    use hyper_util::rt::{TokioExecutor, TokioIo};
    use tokio::sync::{Semaphore, oneshot};

    use super::OpenStreamTaskGuard;
    use super::XhttpStream;
    use crate::config::{XhttpMode, XhttpProtocolMode, XhttpTlsConfig};
    use crate::pool::PooledConnection;

    fn tcp_request(mode: &XhttpMode) -> Vec<u8> {
        mode.tcp_request("example.com:443").expect("VLESS request")
    }

    struct DropSignal(Option<oneshot::Sender<()>>);

    impl Drop for DropSignal {
        fn drop(&mut self) {
            if let Some(sender) = self.0.take() {
                let _ = sender.send(());
            }
        }
    }

    #[tokio::test]
    async fn open_stream_task_guard_aborts_pumps_when_stream_open_is_cancelled() {
        let (started_tx, started_rx) = oneshot::channel();
        let (dropped_tx, dropped_rx) = oneshot::channel();
        let handle = tokio::spawn(async move {
            let _drop_signal = DropSignal(Some(dropped_tx));
            let _ = started_tx.send(());
            future::pending::<()>().await;
        });
        let mut guard = OpenStreamTaskGuard::new();
        guard.push(handle);
        started_rx.await.expect("pump task started");

        drop(guard);

        tokio::time::timeout(Duration::from_secs(1), dropped_rx)
            .await
            .expect("cancelled stream open must abort owned xHTTP pump tasks")
            .expect("pump task drop signal");
    }

    /// Request heads as the server saw them, in arrival order.
    ///
    /// # Cancel safety
    ///
    /// cancel-safe: test-owned H2 tasks and duplex streams close on runtime drop.
    async fn received_request_heads(protocol_mode: XhttpProtocolMode) -> Vec<http::request::Parts> {
        let (client_io, server_io) = tokio::io::duplex(64 * 1024);
        let (sender, connection) = hyper::client::conn::http2::handshake(TokioExecutor::new(), TokioIo::new(client_io))
            .await
            .expect("client H2 handshake");
        let driver = tokio::spawn(async move { connection.await.expect("client H2 connection") });
        let (heads_tx, mut heads_rx) = tokio::sync::mpsc::unbounded_channel();
        let server = tokio::spawn(async move {
            let service = service_fn(move |request: hyper::Request<hyper::body::Incoming>| {
                let heads_tx = heads_tx.clone();
                async move {
                    let (head, _body) = request.into_parts();
                    let _ = heads_tx.send(head);
                    Ok::<_, Infallible>(hyper::Response::new(Full::new(Bytes::new())))
                }
            });
            let _ = hyper::server::conn::http2::Builder::new(TokioExecutor::new())
                .serve_connection(TokioIo::new(server_io), service)
                .await;
        });
        let mode = XhttpMode::Tls(
            XhttpTlsConfig::from_strings(
                "192.0.2.1",
                443,
                "example.com",
                "550e8400-e29b-41d4-a716-446655440000",
                "/xhttp",
                "cdn.example.com",
                "chrome_stable",
            )
            .expect("mode")
            .with_protocol_mode(protocol_mode),
        );
        let pooled = Arc::new(PooledConnection::new(sender, 2, Arc::new(tokio::sync::Notify::new())));
        let permit = Arc::new(Semaphore::new(1)).acquire_owned().await.expect("permit");
        assert!(pooled.opening_started());
        let _stream = XhttpStream::open(&pooled, &mode, &tcp_request(&mode), permit, None).await.expect("open stream");
        let expected = match protocol_mode {
            XhttpProtocolMode::StreamUp | XhttpProtocolMode::PacketUp => 2,
            XhttpProtocolMode::StreamOne => 1,
        };
        let mut heads = Vec::new();
        while heads.len() < expected {
            heads.push(heads_rx.recv().await.expect("request head"));
        }
        driver.abort();
        server.abort();
        heads
    }

    #[tokio::test]
    async fn requests_carry_https_scheme_and_authority_pseudo_headers() {
        for protocol_mode in [XhttpProtocolMode::StreamUp, XhttpProtocolMode::StreamOne, XhttpProtocolMode::PacketUp] {
            for head in received_request_heads(protocol_mode).await {
                assert_eq!(Some("https"), head.uri.scheme_str(), "{protocol_mode:?} {} :scheme", head.method);
                assert_eq!(
                    Some("cdn.example.com"),
                    head.uri.authority().map(http::uri::Authority::as_str),
                    "{protocol_mode:?} {} :authority",
                    head.method
                );
                assert!(!head.headers.contains_key(http::header::HOST), "{protocol_mode:?} sends a Host header");
            }
        }
    }

    /// One data frame, then a stream error such as RST_STREAM.
    struct ResetAfterFirstFrame(Option<Bytes>);

    impl hyper::body::Body for ResetAfterFirstFrame {
        type Data = Bytes;
        type Error = std::io::Error;

        fn poll_frame(
            mut self: std::pin::Pin<&mut Self>,
            _cx: &mut std::task::Context<'_>,
        ) -> std::task::Poll<Option<Result<hyper::body::Frame<Bytes>, std::io::Error>>> {
            std::task::Poll::Ready(Some(match self.0.take() {
                Some(data) => Ok(hyper::body::Frame::data(data)),
                None => Err(std::io::Error::other("stream reset by peer")),
            }))
        }
    }

    #[tokio::test]
    async fn download_reset_surfaces_as_an_error_not_a_clean_eof() {
        let (transport_download, user_download) = tokio::io::duplex(1024);
        let stream_failed = Arc::new(std::sync::atomic::AtomicBool::new(false));
        let pump = super::spawn_download_pump(
            ResetAfterFirstFrame(Some(Bytes::from_static(b"\x00\x00partial"))),
            transport_download,
            Arc::clone(&stream_failed),
            "test download",
            None,
        );
        let (_user_upload, writer) = tokio::io::duplex(1024);
        let permit = Arc::new(Semaphore::new(1)).acquire_owned().await.expect("permit");
        let (client_io, _server_io) = tokio::io::duplex(4096);
        let (sender, _connection) = hyper::client::conn::http2::handshake(
            hyper_util::rt::TokioExecutor::new(),
            hyper_util::rt::TokioIo::new(client_io),
        )
        .await
        .expect("client h2 handshake");
        let carrier = Arc::new(PooledConnection::new(sender, 1, Arc::new(tokio::sync::Notify::new())));
        let mut stream = super::XhttpStream {
            _upload_carrier: None,
            upload_flushed: None,
            flush_deadline: None,
            shutdown_result: None,
            _carrier: super::ActiveCarrier::new(carrier),
            reader: ripdpi_vless::wire::ResponseHeaderStream::new(user_download),
            stream_failed,
            writer,
            _tasks: super::OpenStreamTaskGuard::new(),
            _permit: permit,
        };
        pump.await.expect("download pump");

        let mut received = Vec::new();
        let error = tokio::io::AsyncReadExt::read_to_end(&mut stream, &mut received)
            .await
            .expect_err("a reset download must not read as a complete body");

        assert_eq!(std::io::ErrorKind::ConnectionReset, error.kind());
        assert_eq!(b"partial", received.as_slice());
    }

    #[tokio::test]
    async fn request_padding_rides_only_in_a_fresh_referer_per_request() {
        let heads = received_request_heads(XhttpProtocolMode::StreamUp).await;

        for head in &heads {
            assert!(!head.headers.contains_key("x-padding"), "{} carries an x-padding request header", head.method);
            assert!(head.headers.contains_key(http::header::REFERER), "{} lost its padded Referer", head.method);
        }
        assert_ne!(
            heads[0].headers.get(http::header::REFERER),
            heads[1].headers.get(http::header::REFERER),
            "GET and POST must draw independent padding"
        );
    }

    #[tokio::test]
    /// # Cancel safety
    ///
    /// cancel-safe: test-owned H2 tasks and duplex streams close on runtime drop.
    async fn post_body_starts_before_server_response_in_both_modes() {
        for protocol_mode in [XhttpProtocolMode::StreamUp, XhttpProtocolMode::StreamOne] {
            let (client_io, server_io) = tokio::io::duplex(64 * 1024);
            let (sender, connection) =
                hyper::client::conn::http2::handshake(TokioExecutor::new(), TokioIo::new(client_io))
                    .await
                    .expect("client H2 handshake");
            let driver = tokio::spawn(async move { connection.await.expect("client H2 connection") });
            let server = tokio::spawn(async move {
                let service = service_fn(|request: hyper::Request<hyper::body::Incoming>| async move {
                    if request.method() == hyper::Method::POST {
                        let mut body = request.into_body();
                        let frame = body.frame().await.expect("POST body frame").expect("valid POST frame");
                        assert!(!frame.into_data().expect("POST data frame").is_empty());
                    }
                    Ok::<_, Infallible>(hyper::Response::new(Full::new(Bytes::new())))
                });
                hyper::server::conn::http2::Builder::new(TokioExecutor::new())
                    .serve_connection(TokioIo::new(server_io), service)
                    .await
                    .expect("server H2 connection");
            });
            let mode = XhttpMode::Tls(
                XhttpTlsConfig::from_strings(
                    "example.com",
                    443,
                    "example.com",
                    "550e8400-e29b-41d4-a716-446655440000",
                    "/xhttp",
                    "",
                    "chrome_stable",
                )
                .expect("mode")
                .with_protocol_mode(protocol_mode),
            );
            let pooled = Arc::new(PooledConnection::new(sender, 1, Arc::new(tokio::sync::Notify::new())));
            let permit = Arc::new(Semaphore::new(1)).acquire_owned().await.expect("permit");
            assert!(pooled.opening_started());
            let result = tokio::time::timeout(
                Duration::from_millis(500),
                XhttpStream::open(&pooled, &mode, &tcp_request(&mode), permit, None),
            )
            .await;
            assert!(result.is_ok(), "{protocol_mode:?} waited for a POST response before sending its body");
            result.expect("deadline").expect("open stream");
            driver.abort();
            server.abort();
        }
    }

    /// XUDP over xHTTP, derived from Xray v26.10.29 (`proxy/vless/encoding`
    /// `EncodeRequestHeader`, `common/xudp` `PacketWriter`): the upload body
    /// carries a destination-less VLESS `Mux` request, then the first XUDP
    /// frame; the download body carries the VLESS response header and XUDP
    /// replies. Holds for both stream modes.
    ///
    /// # Cancel safety
    ///
    /// cancel-safe: test-owned H2 tasks and duplex streams close on runtime drop.
    #[tokio::test]
    async fn xudp_rides_xhttp_bodies_in_both_modes() {
        for protocol_mode in [XhttpProtocolMode::StreamUp, XhttpProtocolMode::StreamOne] {
            let (client_io, server_io) = tokio::io::duplex(64 * 1024);
            let (sender, connection) =
                hyper::client::conn::http2::handshake(TokioExecutor::new(), TokioIo::new(client_io))
                    .await
                    .expect("client H2 handshake");
            let driver = tokio::spawn(async move { connection.await.expect("client H2 connection") });
            let (down_tx, down_rx) = tokio::sync::mpsc::channel::<std::io::Result<Bytes>>(8);
            let download = Arc::new(std::sync::Mutex::new(Some(down_rx)));
            let (upload_tx, mut upload_rx) = tokio::sync::mpsc::unbounded_channel::<Bytes>();
            let server = tokio::spawn(async move {
                let service = service_fn(move |request: hyper::Request<hyper::body::Incoming>| {
                    let download = Arc::clone(&download);
                    let upload_tx = upload_tx.clone();
                    async move {
                        let carries_download =
                            request.method() == hyper::Method::GET || protocol_mode == XhttpProtocolMode::StreamOne;
                        if request.method() == hyper::Method::POST {
                            let mut body = request.into_body();
                            tokio::spawn(async move {
                                while let Some(Ok(frame)) = body.frame().await {
                                    if let Ok(data) = frame.into_data() {
                                        let _ = upload_tx.send(data);
                                    }
                                }
                            });
                        }
                        let receiver = if carries_download {
                            download.lock().expect("download slot").take().expect("one download response")
                        } else {
                            tokio::sync::mpsc::channel(1).1
                        };
                        Ok::<_, Infallible>(hyper::Response::new(crate::h2_body::ChannelBody::new(receiver)))
                    }
                });
                let _ = hyper::server::conn::http2::Builder::new(TokioExecutor::new())
                    .serve_connection(TokioIo::new(server_io), service)
                    .await;
            });
            let mode = XhttpMode::Tls(
                XhttpTlsConfig::from_strings(
                    "192.0.2.1",
                    443,
                    "example.com",
                    "550e8400-e29b-41d4-a716-446655440000",
                    "/xhttp",
                    "",
                    "chrome_stable",
                )
                .expect("mode")
                .with_protocol_mode(protocol_mode),
            );
            let pooled = Arc::new(PooledConnection::new(sender, 1, Arc::new(tokio::sync::Notify::new())));
            let permit = Arc::new(Semaphore::new(1)).acquire_owned().await.expect("permit");
            let request = mode.xudp_request().expect("XUDP request");
            assert!(pooled.opening_started());
            let stream = XhttpStream::open(&pooled, &mode, &request, permit, None).await.expect("open XUDP stream");
            let mut session = ripdpi_vless::VlessXudpSession::new(stream, true).expect("XUDP session");
            session.send_to("192.0.2.7:443", b"ping").await.expect("send XUDP datagram");

            let uuid = [0x55, 0x0e, 0x84, 0x00, 0xe2, 0x9b, 0x41, 0xd4, 0xa7, 0x16, 0x44, 0x66, 0x55, 0x44, 0x00, 0x00];
            let mut expected = vec![0x00];
            expected.extend_from_slice(&uuid);
            // No addons, command Mux, no destination.
            expected.extend_from_slice(&[0x00, 0x03]);
            // Metadata length 20, session 0, New, Data, UDP, port 443, IPv4 192.0.2.7.
            expected.extend_from_slice(&[0x00, 20, 0x00, 0x00, 0x01, 0x01, 0x02, 0x01, 0xbb, 0x01, 192, 0, 2, 7]);
            let global_id_at = expected.len();
            let mut upload = Vec::new();
            while upload.len() < global_id_at + 8 + 2 + 4 {
                upload.extend_from_slice(&upload_rx.recv().await.expect("upload bytes"));
            }
            assert_eq!(&upload[..global_id_at], expected.as_slice(), "{protocol_mode:?} upload prefix");
            assert_eq!(&upload[global_id_at + 8..], &[0x00, 0x04, b'p', b'i', b'n', b'g'], "{protocol_mode:?} payload");

            // VLESS response header, then a Keep frame naming the source.
            let mut reply = vec![0x00, 0x00];
            reply.extend_from_slice(&[0x00, 12, 0x00, 0x00, 0x02, 0x01, 0x02, 0x01, 0xbb, 0x01, 192, 0, 2, 7]);
            reply.extend_from_slice(&[0x00, 0x04, b'p', b'o', b'n', b'g']);
            down_tx.send(Ok(Bytes::from(reply))).await.expect("send downlink");
            let (source, payload) = session.recv_from().await.expect("receive XUDP datagram");
            assert_eq!(("192.0.2.7:443", b"pong".as_slice()), (source.as_str(), payload.as_slice()));
            drop(session);
            driver.abort();
            server.abort();
        }
    }
}

#[cfg(test)]
mod stream_up_tests;

#[cfg(test)]
mod cleanup_tests;

#[cfg(test)]
mod packet_up_tests;

#[cfg(test)]
mod shutdown_tests;
