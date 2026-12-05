use std::io;
use std::net::TcpStream;
use std::time::Duration;

use crate::platform;
use crate::types::OutboundSendError;

use super::errors::strategy_execution_error;
use super::progress::{WriteProgressError, write_payload_progress};
use super::socket_options::send_out_of_band;

#[derive(Debug, Clone, Copy)]
enum Failure {
    Transport,
    Strategy { action: &'static str, family: &'static str, fallback: Option<&'static str> },
}

#[derive(Debug, Clone, Copy)]
pub(crate) struct SendStep {
    failure: Failure,
    committed: usize,
}

impl SendStep {
    pub(crate) const TRANSPORT: Self = Self { failure: Failure::Transport, committed: 0 };

    pub(crate) const fn strategy(
        action: &'static str,
        family: &'static str,
        fallback: Option<&'static str>,
        committed: usize,
    ) -> Self {
        Self { failure: Failure::Strategy { action, family, fallback }, committed }
    }

    pub(crate) const fn committed(self) -> usize {
        self.committed
    }

    pub(crate) fn error(self, source: io::Error) -> OutboundSendError {
        self.failed_after(0, source)
    }

    pub(crate) fn result<T>(self, result: io::Result<T>) -> Result<T, OutboundSendError> {
        result.map_err(|source| match self.failure {
            Failure::Transport => OutboundSendError::transport(source),
            Failure::Strategy { .. } => {
                let written = source
                    .get_ref()
                    .and_then(|error| error.downcast_ref::<WriteProgressError>())
                    .map_or(0, |progress| progress.written);
                self.failed_after(written, source)
            }
        })
    }

    pub(crate) fn write(self, stream: &TcpStream, bytes: &[u8]) -> Result<usize, OutboundSendError> {
        write_payload_progress(stream, bytes)
            .map(|()| self.committed + bytes.len())
            .map_err(|progress| self.failed_after(progress.written, progress.source))
    }

    pub(crate) fn send_oob(
        self,
        writer: &TcpStream,
        prefix: &[u8],
        urgent_byte: u8,
    ) -> Result<usize, OutboundSendError> {
        // The inserted urgent byte is not application data, so it is not counted.
        send_out_of_band(writer, prefix, urgent_byte)
            .map(|()| self.committed + prefix.len())
            .map_err(|progress| self.failed_after(progress.written, progress.source))
    }

    pub(crate) fn await_writable(
        self,
        stream: &TcpStream,
        wait_send: bool,
        await_interval: Duration,
    ) -> Result<(), OutboundSendError> {
        self.result(platform::wait_tcp_stage(stream, wait_send, await_interval))
    }

    pub(crate) fn set_md5sig(self, stream: &TcpStream, key_len: u16) -> Result<(), OutboundSendError> {
        self.result(platform::set_tcp_md5sig(stream, key_len))
    }

    fn failed_after(self, written: usize, source: io::Error) -> OutboundSendError {
        match self.failure {
            Failure::Transport => OutboundSendError::transport_with_progress(source, self.committed + written),
            Failure::Strategy { action, family, fallback } => {
                strategy_execution_error(action, family, fallback, self.committed.saturating_add(written), source)
            }
        }
    }
}
