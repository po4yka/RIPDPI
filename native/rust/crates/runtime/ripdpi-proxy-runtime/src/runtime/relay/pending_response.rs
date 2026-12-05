use ripdpi_proxy_runtime_adapter::model::runtime_api::RuntimeTelemetryEvent;
use ripdpi_ws_transport_port::ClientStream;
use std::io::{self, Write};
use std::net::TcpStream;

use super::super::routing::emit_failure_classified;
use super::super::state::RuntimeState;
use super::first_exchange::{FirstResponse, PendingFirstResponse};
use super::freeze::FreezeDetector;
use super::session::{RelaySharedSession, ResponseVerdict};
use crate::runtime::state::model::failure::{RuntimeFailureAction, RuntimeFailureClass};

pub(super) fn finish_pending_first_response(
    pending: PendingFirstResponse,
    state: &RuntimeState,
    upstream: &mut TcpStream,
    client: &mut ClientStream,
    session: &RelaySharedSession,
    detector: &mut FreezeDetector,
) -> io::Result<()> {
    let mut reader = pending.reader;
    reader.watch_response_owner(session.clone());
    match reader.read_first_response(
        state,
        pending.target,
        pending.host.as_deref(),
        upstream,
        &pending.original_request,
        None,
    )? {
        FirstResponse::Forward(bytes, server_ttl) => {
            if let Some(start) = pending.tls_send_start {
                state.emit(RuntimeTelemetryEvent::TlsHandshakeCompleted {
                    target: pending.target,
                    latency_ms: start.elapsed().as_millis() as u64,
                });
            }
            // A client can send its next request as soon as this response is visible.
            session.finish_response(state, ResponseVerdict::Forwarded { payload: &bytes, server_ttl })?;
            detector.record_bytes(&bytes);
            client.write_all(&bytes)?;
            state.emit(RuntimeTelemetryEvent::ApplicationTraffic { sent: 0, received: bytes.len() as u64 });
            Ok(())
        }
        FirstResponse::Neutral(bytes) => {
            session.finish_response(state, ResponseVerdict::Neutral)?;
            session.observe_retry_response_payload(&bytes)?;
            detector.record_bytes(&bytes);
            client.write_all(&bytes)?;
            state.emit(RuntimeTelemetryEvent::ApplicationTraffic { sent: 0, received: bytes.len() as u64 });
            Ok(())
        }
        FirstResponse::NoData => session.finish_response(state, ResponseVerdict::Neutral),
        FirstResponse::Failure { failure, response_bytes } => {
            session.finish_response(state, ResponseVerdict::Rejected)?;
            // read_first_response already noted this failure's block signal.
            emit_failure_classified(state, pending.target, &failure, pending.host.as_deref());
            if failure.action == RuntimeFailureAction::ResolverOverrideRecommended {
                return Err(io::Error::new(io::ErrorKind::ConnectionReset, failure.evidence.summary));
            }
            if let Some(bytes) = response_bytes {
                session.observe_retry_response_payload(&bytes)?;
                detector.record_bytes(&bytes);
                client.write_all(&bytes)?;
                state.emit(RuntimeTelemetryEvent::ApplicationTraffic { sent: 0, received: bytes.len() as u64 });
                return Ok(());
            }
            if failure.class == RuntimeFailureClass::SilentDrop {
                return Ok(());
            }
            Err(io::Error::new(io::ErrorKind::ConnectionReset, failure.evidence.summary))
        }
        FirstResponse::Continuation(_) => Err(io::Error::other("client continuation has already been handed off")),
    }
}

#[cfg(all(test, not(any(target_os = "linux", target_os = "android"))))]
mod tests;

#[cfg(test)]
mod neutral_tests;
