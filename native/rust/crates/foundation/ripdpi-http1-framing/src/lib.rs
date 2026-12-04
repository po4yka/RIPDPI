#![forbid(unsafe_code)]

mod authority;

use std::io::{self, IoSlice};
use std::pin::Pin;
use std::task::{Context, Poll, ready};

use hyper::rt::{Read, ReadBuf, ReadBufCursor, Write};

pub use authority::authority_header_value;

const MAX_HEAD_BYTES: usize = 1024 * 1024;
const MAX_HEADERS: usize = 128;
const READ_CHUNK_BYTES: usize = 8192;

pub struct ResponseFramingGuard<T> {
    inner: T,
    head: Option<Vec<u8>>,
}

impl<T> ResponseFramingGuard<T> {
    pub fn new(inner: T) -> Self {
        Self { inner, head: Some(Vec::new()) }
    }

    fn inspect(&mut self, bytes: &[u8]) -> io::Result<()> {
        let Some(head) = &mut self.head else { return Ok(()) };
        head.extend_from_slice(bytes);
        while !head.is_empty() {
            let (length, ambiguous, informational) = {
                let mut fields = [httparse::EMPTY_HEADER; MAX_HEADERS];
                let mut response = httparse::Response::new(&mut fields);
                let Ok(status) = response.parse(head) else {
                    self.head = None;
                    return Ok(());
                };
                let httparse::Status::Complete(length) = status else { break };
                let has = |name: &str| response.headers.iter().any(|field| field.name.eq_ignore_ascii_case(name));
                let informational = response.code.is_some_and(|code| (100..200).contains(&code) && code != 101);
                (length, has("content-length") && has("transfer-encoding"), informational)
            };
            if ambiguous {
                return Err(invalid("ambiguous HTTP/1.1 response framing: Content-Length with Transfer-Encoding"));
            }
            if !informational {
                self.head = None;
                return Ok(());
            }
            head.drain(..length);
        }
        if head.len() > MAX_HEAD_BYTES {
            return Err(invalid("HTTP/1.1 response head exceeds maximum size"));
        }
        Ok(())
    }
}

fn invalid(message: &'static str) -> io::Error {
    io::Error::new(io::ErrorKind::InvalidData, message)
}

impl<T: Read + Unpin> Read for ResponseFramingGuard<T> {
    fn poll_read(self: Pin<&mut Self>, cx: &mut Context<'_>, mut buf: ReadBufCursor<'_>) -> Poll<io::Result<()>> {
        let this = self.get_mut();
        if this.head.is_none() {
            return Pin::new(&mut this.inner).poll_read(cx, buf);
        }
        let mut chunk = [0; READ_CHUNK_BYTES];
        let mut read = ReadBuf::new(&mut chunk[..buf.remaining().min(READ_CHUNK_BYTES)]);
        ready!(Pin::new(&mut this.inner).poll_read(cx, read.unfilled()))?;
        this.inspect(read.filled())?;
        buf.put_slice(read.filled());
        Poll::Ready(Ok(()))
    }
}

impl<T> ResponseFramingGuard<T> {
    fn arm(&mut self, writes: bool) {
        if writes && self.head.is_none() {
            self.head = Some(Vec::new());
        }
    }
}

impl<T: Write + Unpin> Write for ResponseFramingGuard<T> {
    fn poll_write(self: Pin<&mut Self>, cx: &mut Context<'_>, bytes: &[u8]) -> Poll<io::Result<usize>> {
        let this = self.get_mut();
        this.arm(!bytes.is_empty());
        Pin::new(&mut this.inner).poll_write(cx, bytes)
    }

    fn poll_write_vectored(
        self: Pin<&mut Self>,
        cx: &mut Context<'_>,
        slices: &[IoSlice<'_>],
    ) -> Poll<io::Result<usize>> {
        let this = self.get_mut();
        this.arm(slices.iter().any(|slice| !slice.is_empty()));
        Pin::new(&mut this.inner).poll_write_vectored(cx, slices)
    }

    fn is_write_vectored(&self) -> bool {
        self.inner.is_write_vectored()
    }

    fn poll_flush(self: Pin<&mut Self>, cx: &mut Context<'_>) -> Poll<io::Result<()>> {
        Pin::new(&mut self.get_mut().inner).poll_flush(cx)
    }

    fn poll_shutdown(self: Pin<&mut Self>, cx: &mut Context<'_>) -> Poll<io::Result<()>> {
        Pin::new(&mut self.get_mut().inner).poll_shutdown(cx)
    }
}

#[cfg(test)]
mod tests;
