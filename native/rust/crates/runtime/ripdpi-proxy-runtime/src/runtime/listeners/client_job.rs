use ripdpi_proxy_runtime_adapter::model::runtime_api::RuntimeTelemetryEvent;
use ripdpi_ws_transport_port::ClientStream;
use std::io;
use std::net::Shutdown;

use crate::runtime::state::{ClientSlotGuard, RuntimeState};

pub(crate) struct ClientJob {
    pub(crate) client: ClientStream,
    pub(crate) state: RuntimeState,
    pub(crate) slot: ClientSlotGuard,
}

pub(crate) fn process_client_job(job: ClientJob) {
    let ClientJob { client, state, slot } = job;
    let _slot = slot;
    let _active_client = match state.register_active_client_socket(&client) {
        Ok(guard) => guard,
        Err(err) => {
            state.emit(RuntimeTelemetryEvent::ClientError(&err));
            state.emit(RuntimeTelemetryEvent::ClientFinished);
            let _ = client.shutdown(Shutdown::Both);
            return;
        }
    };
    let result = super::super::handshake::handle_client(client, &state);
    if let Err(err) = &result {
        let shutting_down = state.shutdown_requested();
        if shutting_down && is_connection_closed_error(err) {
            tracing::trace!(io_error_kind = ?err.kind(), os_error_code = err.raw_os_error(), "ripdpi client error during shutdown (expected)");
        } else if is_connection_closed_error(err) {
            if state.has_embedded_control() {
                tracing::trace!(io_error_kind = ?err.kind(), os_error_code = err.raw_os_error(), "ripdpi client disconnected");
            } else {
                tracing::debug!(io_error_kind = ?err.kind(), os_error_code = err.raw_os_error(), "ripdpi client disconnected");
            }
        } else if is_connection_timeout_error(err) {
            tracing::warn!(io_error_kind = ?err.kind(), os_error_code = err.raw_os_error(), "ripdpi client timeout");
        } else {
            tracing::error!(io_error_kind = ?err.kind(), os_error_code = err.raw_os_error(), "ripdpi client error");
        }
        if counts_as_client_error(shutting_down, err) {
            state.emit(RuntimeTelemetryEvent::ClientError(err));
        }
    }
    state.emit(RuntimeTelemetryEvent::ClientFinished);
}

/// Returns `true` for I/O errors that are expected when the proxy shuts down
/// while clients still have active connections (e.g. ECONNRESET, EPIPE).
fn is_connection_closed_error(err: &io::Error) -> bool {
    matches!(
        err.kind(),
        io::ErrorKind::ConnectionReset
            | io::ErrorKind::ConnectionAborted
            | io::ErrorKind::BrokenPipe
            | io::ErrorKind::UnexpectedEof
            | io::ErrorKind::NotConnected
    )
}

/// A closed or aborted connection during shutdown (including a connect refused because
/// the runtime stopped) is the stop itself, not a client or network failure.
fn counts_as_client_error(shutting_down: bool, err: &io::Error) -> bool {
    !(shutting_down && is_connection_closed_error(err))
}

/// Returns `true` for I/O errors that indicate a connection timed out.
fn is_connection_timeout_error(err: &io::Error) -> bool {
    matches!(err.kind(), io::ErrorKind::TimedOut)
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn closed_error_classifier_covers_expected_disconnect_kinds() {
        for kind in [
            io::ErrorKind::ConnectionReset,
            io::ErrorKind::ConnectionAborted,
            io::ErrorKind::BrokenPipe,
            io::ErrorKind::UnexpectedEof,
            io::ErrorKind::NotConnected,
        ] {
            let err = io::Error::new(kind, "closed");
            assert!(is_connection_closed_error(&err), "{kind:?} should be treated as closed");
            assert!(!is_connection_timeout_error(&err), "{kind:?} should not be treated as timeout");
        }
    }

    #[test]
    fn shutdown_aborts_are_not_client_errors() {
        let aborted = io::Error::new(io::ErrorKind::ConnectionAborted, "proxy runtime is shutting down");
        let refused = io::Error::new(io::ErrorKind::ConnectionRefused, "refused");

        assert!(!counts_as_client_error(true, &aborted));
        assert!(counts_as_client_error(false, &aborted), "an abort while running is still an error");
        assert!(counts_as_client_error(true, &refused), "a real failure during shutdown still counts");
    }

    #[test]
    fn timeout_error_classifier_is_narrow() {
        let timeout = io::Error::new(io::ErrorKind::TimedOut, "timeout");
        let refused = io::Error::new(io::ErrorKind::ConnectionRefused, "refused");

        assert!(is_connection_timeout_error(&timeout));
        assert!(!is_connection_closed_error(&timeout));
        assert!(!is_connection_timeout_error(&refused));
        assert!(!is_connection_closed_error(&refused));
    }
}
