use std::future::Future;
use std::sync::atomic::{AtomicU64, Ordering};
use std::sync::{MutexGuard, PoisonError};

use bytes::Bytes;
use http_body_util::Full;
use hyper::Request;
use hyper_util::rt::{TokioExecutor, TokioIo, TokioTimer};
use reqwest::header::{ACCEPT, CONTENT_TYPE};
use tokio::time::{Instant, timeout_at};
use url::{Position, Url};

use super::DohExchange;
use super::http1_response::read_doh_response;
use super::http1_stream::{exchange_binary_post_over_stream, http_error};
use crate::resolver::state::DohH2Connection;
use crate::transport::{DOH_H2_KEEP_ALIVE_INTERVAL, DOH_H2_KEEP_ALIVE_TIMEOUT};
use crate::types::EncryptedDnsError;

static NEXT_CONNECTION_ID: AtomicU64 = AtomicU64::new(0);

struct DohTarget {
    authority: String,
    uri: String,
}

enum Failure {
    Send(EncryptedDnsError),
    Other(EncryptedDnsError),
}

impl DohExchange<'_> {
    /// # Cancel safety:
    /// cancel-safe: cancellation drops the request; the shared HTTP/2 connection stays valid, and a new one is
    /// stored only after its handshake completes.
    pub(super) async fn exchange_binary_post_h2(
        &self,
        url: &Url,
        body: &[u8],
        content_type: &str,
        accept: &str,
    ) -> Result<Vec<u8>, EncryptedDnsError> {
        let target = DohTarget::new(url)?;
        let total = self.inner.timeout;
        let deadline = Instant::now() + total;
        if let Some(connection) = self.usable_h2_connection(&target) {
            let cached_deadline = deadline.min(Instant::now() + total / 2);
            match within(cached_deadline, exchange_on(&connection, &target, body, content_type, accept)).await {
                Ok(reply) => return Ok(reply),
                Err(Failure::Other(error)) => {
                    self.forget_h2_connection(connection.id);
                    return Err(error);
                }
                Err(Failure::Send(_)) => self.forget_h2_connection(connection.id),
            }
        }
        let opened = within_error(deadline, self.open_h2_connection(url, &target)).await?;
        match opened {
            Opened::Http1(mut stream) => {
                exchange_binary_post_over_stream(&mut stream, url, body, content_type, accept, total).await
            }
            Opened::H2(connection) => {
                match within(deadline, exchange_on(&connection, &target, body, content_type, accept)).await {
                    Ok(reply) => Ok(reply),
                    Err(Failure::Send(error) | Failure::Other(error)) => {
                        self.forget_h2_connection(connection.id);
                        Err(error)
                    }
                }
            }
        }
    }

    /// # Cancel safety:
    /// cancel-safe: the connect lock is released on cancellation, and a connection is stored only after its
    /// handshake completes.
    async fn open_h2_connection(&self, url: &Url, target: &DohTarget) -> Result<Opened, EncryptedDnsError> {
        let _connecting = self.inner.doh_h2_connect.lock().await;
        if let Some(connection) = self.usable_h2_connection(target) {
            return Ok(Opened::H2(connection));
        }
        let tls_stream = self.connect_doh_tls(url).await?;
        if tls_stream.get_ref().1.alpn_protocol() != Some(b"h2".as_slice()) {
            return Ok(Opened::Http1(Box::new(tls_stream)));
        }
        let (sender, connection) = hyper::client::conn::http2::Builder::new(TokioExecutor::new())
            .timer(TokioTimer::new())
            .keep_alive_interval(DOH_H2_KEEP_ALIVE_INTERVAL)
            .keep_alive_timeout(DOH_H2_KEEP_ALIVE_TIMEOUT)
            .keep_alive_while_idle(true)
            .handshake(TokioIo::new(tls_stream))
            .await
            .map_err(http_error)?;
        tokio::spawn(connection);
        let opened = DohH2Connection {
            id: NEXT_CONNECTION_ID.fetch_add(1, Ordering::Relaxed),
            authority: target.authority.clone(),
            runtime: tokio::runtime::Handle::current().id(),
            sender,
        };
        *self.lock_h2_slot() = Some(opened.clone());
        Ok(Opened::H2(opened))
    }

    fn lock_h2_slot(&self) -> MutexGuard<'_, Option<DohH2Connection>> {
        self.inner.doh_h2.lock().unwrap_or_else(PoisonError::into_inner)
    }

    fn usable_h2_connection(&self, target: &DohTarget) -> Option<DohH2Connection> {
        let mut slot = self.lock_h2_slot();
        if slot.as_ref().is_some_and(|connection| connection.sender.is_closed()) {
            *slot = None;
        }
        let runtime = tokio::runtime::Handle::current().id();
        slot.as_ref()
            .filter(|connection| connection.authority == target.authority && connection.runtime == runtime)
            .cloned()
    }

    fn forget_h2_connection(&self, id: u64) {
        let mut slot = self.lock_h2_slot();
        if slot.as_ref().is_some_and(|connection| connection.id == id) {
            *slot = None;
        }
    }
}

enum Opened {
    H2(DohH2Connection),
    Http1(Box<tokio_rustls::client::TlsStream<crate::types::BoxedDnsTcpStream>>),
}

/// # Cancel safety:
/// cancel-safe: cancellation drops the request; the outcome on the server stays unknown.
async fn exchange_on(
    connection: &DohH2Connection,
    target: &DohTarget,
    body: &[u8],
    content_type: &str,
    accept: &str,
) -> Result<Vec<u8>, Failure> {
    let request = Request::post(&target.uri)
        .header(CONTENT_TYPE, content_type)
        .header(ACCEPT, accept)
        .body(Full::new(Bytes::copy_from_slice(body)))
        .map_err(|error| Failure::Other(EncryptedDnsError::Request(error.to_string())))?;
    let response =
        connection.sender.clone().send_request(request).await.map_err(|error| Failure::Send(http_error(error)))?;
    read_doh_response(response, accept).await.map_err(Failure::Other)
}

/// # Cancel safety:
/// cancel-safe: cancellation drops the inner future.
async fn within<T>(deadline: Instant, future: impl Future<Output = Result<T, Failure>>) -> Result<T, Failure> {
    timeout_at(deadline, future)
        .await
        .unwrap_or_else(|_| Err(Failure::Send(EncryptedDnsError::Request("DoH exchange timed out".into()))))
}

/// # Cancel safety:
/// cancel-safe: cancellation drops the inner future.
async fn within_error<T>(
    deadline: Instant,
    future: impl Future<Output = Result<T, EncryptedDnsError>>,
) -> Result<T, EncryptedDnsError> {
    timeout_at(deadline, future)
        .await
        .unwrap_or_else(|_| Err(EncryptedDnsError::Request("DoH exchange timed out".into())))
}

impl DohTarget {
    fn new(url: &Url) -> Result<Self, EncryptedDnsError> {
        if url.host_str().is_none() {
            return Err(EncryptedDnsError::MissingHost);
        }
        let authority = format!("{}://{}", url.scheme(), &url[Position::BeforeHost..Position::AfterPort]);
        let uri = format!("{authority}{}", &url[Position::BeforePath..Position::AfterQuery]);
        Ok(Self { authority, uri })
    }
}
