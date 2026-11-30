use std::io::{self, Write};
use std::net::TcpStream;

use crate::types::OutboundSendError;

use super::errors::strategy_execution_error;

#[derive(Debug)]
/// A write failed after the socket accepted the reported bytes.
pub struct WriteProgressError {
    pub written: usize,
    pub source: io::Error,
}

impl std::fmt::Display for WriteProgressError {
    fn fmt(&self, formatter: &mut std::fmt::Formatter<'_>) -> std::fmt::Result {
        write!(formatter, "{} after {} committed bytes", self.source, self.written)
    }
}

impl std::error::Error for WriteProgressError {
    fn source(&self) -> Option<&(dyn std::error::Error + 'static)> {
        Some(&self.source)
    }
}

pub(crate) fn write_payload_progress(stream: &TcpStream, bytes: &[u8]) -> Result<(), WriteProgressError> {
    let mut stream = stream;
    let mut written = 0usize;
    while written < bytes.len() {
        match stream.write(&bytes[written..]) {
            Ok(0) => {
                return Err(WriteProgressError {
                    written,
                    source: io::Error::new(io::ErrorKind::WriteZero, "partial tcp payload write"),
                });
            }
            Ok(chunk) => {
                written += chunk;
            }
            Err(err) if err.kind() == io::ErrorKind::Interrupted => continue,
            Err(err) => {
                return Err(WriteProgressError { written, source: err });
            }
        }
    }
    Ok(())
}

pub(crate) fn write_transport_payload(stream: &mut TcpStream, bytes: &[u8]) -> Result<usize, OutboundSendError> {
    write_payload_progress(stream, bytes)
        .map(|()| bytes.len())
        .map_err(|progress| OutboundSendError::transport_with_progress(progress.source, progress.written))
}

pub(crate) fn write_strategy_payload_named(
    stream: &mut TcpStream,
    bytes: &[u8],
    action: &'static str,
    strategy_family: &'static str,
    fallback: Option<&'static str>,
    bytes_committed: usize,
) -> Result<usize, OutboundSendError> {
    write_payload_progress(stream, bytes).map(|()| bytes_committed + bytes.len()).map_err(|progress| {
        strategy_execution_error(action, strategy_family, fallback, bytes_committed + progress.written, progress.source)
    })
}

pub(crate) fn strategy_result<T>(
    result: io::Result<T>,
    action: &'static str,
    strategy_family: &'static str,
    fallback: Option<&'static str>,
    bytes_committed: usize,
) -> Result<T, OutboundSendError> {
    result.map_err(|source| {
        let written = source
            .get_ref()
            .and_then(|error| error.downcast_ref::<WriteProgressError>())
            .map_or(0, |progress| progress.written);
        strategy_execution_error(action, strategy_family, fallback, bytes_committed.saturating_add(written), source)
    })
}

#[cfg(test)]
mod tests {
    use super::*;
    use std::io::{Read, Write};
    use std::net::{TcpListener, TcpStream};

    #[test]
    fn strategy_error_keeps_known_committed_bytes_without_retry_errno() {
        let listener = TcpListener::bind("127.0.0.1:0").expect("listener");
        let mut writer = TcpStream::connect(listener.local_addr().expect("address")).expect("writer");
        let (mut reader, _) = listener.accept().expect("reader");
        writer.write_all(b"abc").expect("partial payload");
        let source = io::Error::new(
            io::ErrorKind::BrokenPipe,
            WriteProgressError { written: 3, source: io::Error::from_raw_os_error(libc::EPIPE) },
        );
        let error = strategy_result::<()>(Err(source), "send_fake", "fakeddisorder", None, 7)
            .expect_err("send failed after committing bytes")
            .with_possible_payload_commit();
        assert!(error.payload_commit_uncertain());
        let mut received = [0; 3];
        reader.read_exact(&mut received).expect("peer payload");
        assert_eq!(&received, b"abc");
        assert_eq!(error.bytes_committed(), 10);
        assert_eq!(error.source_error().kind(), io::ErrorKind::BrokenPipe);
        assert_eq!(error.source_error().raw_os_error(), None);
    }
}
