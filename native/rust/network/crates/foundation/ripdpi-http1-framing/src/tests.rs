use bytes::Bytes;
use http_body_util::{BodyExt, Empty};
use hyper_util::rt::TokioIo;
use tokio::io::{AsyncReadExt, AsyncWriteExt, DuplexStream};

use super::ResponseFramingGuard;

/// # Cancel safety:
/// cancel-safe: the test owns the peer stream.
async fn read_request(peer: &mut DuplexStream) {
    let mut request = Vec::new();
    while !request.ends_with(b"\r\n\r\n") {
        request.push(peer.read_u8().await.expect("request byte"));
    }
}

/// # Cancel safety:
/// cancel-safe: the test owns both ends of the connection.
async fn exchange(responses: &[&'static [u8]]) -> Vec<Option<Bytes>> {
    let (client, mut peer) = tokio::io::duplex(4096);
    let server = async move {
        for response in responses {
            read_request(&mut peer).await;
            peer.write_all(response).await.expect("response");
        }
    };
    let client = async move {
        let (mut sender, connection) =
            hyper::client::conn::http1::handshake(ResponseFramingGuard::new(TokioIo::new(client))).await.unwrap();
        tokio::spawn(connection);
        let mut bodies = Vec::new();
        for _ in responses {
            let request = http::Request::builder().uri("/").body(Empty::<Bytes>::new()).unwrap();
            let body = match sender.send_request(request).await {
                Ok(response) => response.into_body().collect().await.ok().map(http_body_util::Collected::to_bytes),
                Err(_) => None,
            };
            let failed = body.is_none();
            bodies.push(body);
            if failed {
                break;
            }
        }
        bodies
    };
    let ((), bodies) = tokio::join!(server, client);
    bodies
}

#[tokio::test]
/// # Cancel safety:
/// cancel-safe: the helper owns all connection state.
async fn each_response_head_on_a_reused_connection_is_checked() {
    let chunked = &b"HTTP/1.1 200 OK\r\nTransfer-Encoding: chunked\r\n\r\n3\r\nabc\r\n0\r\n\r\n"[..];
    let sized = &b"HTTP/1.1 103 Early Hints\r\n\r\nHTTP/1.1 200 OK\r\nContent-Length: 2\r\n\r\nok"[..];
    let ambiguous =
        &b"HTTP/1.1 200 OK\r\nContent-Length: 3\r\nTransfer-Encoding: chunked\r\n\r\n3\r\nabc\r\n0\r\n\r\n"[..];
    let ok = |body: &'static [u8]| Some(Bytes::from_static(body));
    assert_eq!(exchange(&[chunked, sized, ambiguous]).await, [ok(b"abc"), ok(b"ok"), None]);
}

#[tokio::test]
/// # Cancel safety:
/// cancel-safe: the helper owns all connection state.
async fn ambiguous_head_after_an_informational_head_is_rejected() {
    let response =
        &b"HTTP/1.1 100 Continue\r\n\r\nHTTP/1.1 200 OK\r\ntransfer-encoding: chunked\r\ncontent-length: 3\r\n\r\n3\r\nabc\r\n0\r\n\r\n"[..];
    assert_eq!(exchange(&[response]).await, [None]);
}

struct Script {
    reads: std::collections::VecDeque<&'static [u8]>,
}

impl hyper::rt::Read for Script {
    fn poll_read(
        mut self: std::pin::Pin<&mut Self>,
        _: &mut std::task::Context<'_>,
        mut buf: hyper::rt::ReadBufCursor<'_>,
    ) -> std::task::Poll<std::io::Result<()>> {
        buf.put_slice(self.reads.pop_front().unwrap_or_default());
        std::task::Poll::Ready(Ok(()))
    }
}

impl hyper::rt::Write for Script {
    fn poll_write(
        self: std::pin::Pin<&mut Self>,
        _: &mut std::task::Context<'_>,
        _: &[u8],
    ) -> std::task::Poll<std::io::Result<usize>> {
        std::task::Poll::Pending
    }

    fn poll_flush(
        self: std::pin::Pin<&mut Self>,
        _: &mut std::task::Context<'_>,
    ) -> std::task::Poll<std::io::Result<()>> {
        std::task::Poll::Ready(Ok(()))
    }

    fn poll_shutdown(
        self: std::pin::Pin<&mut Self>,
        _: &mut std::task::Context<'_>,
    ) -> std::task::Poll<std::io::Result<()>> {
        std::task::Poll::Ready(Ok(()))
    }
}

fn run(reads: [&'static [u8]; 2]) -> std::io::Result<()> {
    use hyper::rt::{Read, Write};
    let mut guard = ResponseFramingGuard::new(Script { reads: reads.into() });
    let mut context = std::task::Context::from_waker(std::task::Waker::noop());
    let mut storage = [0; 256];
    let mut read = |guard: &mut ResponseFramingGuard<Script>| match std::pin::Pin::new(guard)
        .poll_read(&mut context, hyper::rt::ReadBuf::new(&mut storage).unfilled())
    {
        std::task::Poll::Ready(result) => result,
        std::task::Poll::Pending => unreachable!("the script never blocks a read"),
    };
    read(&mut guard)?;
    assert!(
        std::pin::Pin::new(&mut guard)
            .poll_write(&mut std::task::Context::from_waker(std::task::Waker::noop()), b"next")
            .is_pending()
    );
    read(&mut guard)
}

#[test]
fn a_blocked_write_rearms_the_check_for_the_next_head() {
    let first = &b"HTTP/1.1 200 OK\r\nContent-Length: 0\r\n\r\n"[..];
    let ambiguous = &b"HTTP/1.1 200 OK\r\nContent-Length: 3\r\nTransfer-Encoding: chunked\r\n\r\n"[..];
    assert_eq!(run([first, ambiguous]).expect_err("ambiguous head").kind(), std::io::ErrorKind::InvalidData);
}

#[test]
fn body_bytes_after_an_early_response_pass_through() {
    let early = &b"HTTP/1.1 413 Content Too Large\r\nContent-Length: 8\r\n\r\n"[..];
    assert!(run([early, b"denied\r\n"]).is_ok());
}
