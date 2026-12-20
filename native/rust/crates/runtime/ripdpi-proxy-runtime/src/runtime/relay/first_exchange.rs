use ripdpi_ws_transport_port::ClientStream;
use std::io::{self, Read};
use std::net::{SocketAddr, TcpStream};
use std::time::Instant;

#[cfg(test)]
use crate::runtime::state::model::config::{
    FirstResponseSettings, first_response_timeout as projected_first_response_timeout,
    first_response_timeout_count_limit,
};
use crate::runtime::state::model::payload::RuntimeFirstResponseBoundaryTracker;

use super::super::routing::{classify_response_failure, note_block_signal_for_failure};
use super::super::state::RuntimeState;
use super::platform as relay_platform;
use crate::runtime::state::model::failure::RuntimeClassifiedFailure;

#[cfg(test)]
mod http_response_tests;
mod readiness;
#[cfg(test)]
mod tests;
#[cfg(test)]
mod tls_alert_tests;

use readiness::{Readiness, wait_for_readiness};

pub(super) enum FirstResponse {
    Forward(Vec<u8>, Option<u8>),
    Neutral(Vec<u8>),
    Failure { failure: RuntimeClassifiedFailure, response_bytes: Option<Vec<u8>> },
    NoData,
    Continuation(Box<FirstResponseReader>),
}

pub(super) trait ResponseOwner {
    fn response_owner_revoked(&self) -> io::Result<bool>;
}

pub(super) struct PendingFirstResponse {
    pub(super) reader: FirstResponseReader,
    pub(super) target: SocketAddr,
    pub(super) host: Option<String>,
    pub(super) original_request: Vec<u8>,
    pub(super) tls_send_start: Option<Instant>,
}

pub(super) struct FirstResponseReader {
    collected: Vec<u8>,
    chunk: Vec<u8>,
    tls_partial: RuntimeFirstResponseBoundaryTracker,
    timeout_count: i32,
    observed_server_ttl: Option<u8>,
    deadline: Option<Instant>,
    response_owner: Option<Box<dyn ResponseOwner + Send>>,
}

impl FirstResponseReader {
    pub(super) fn new(state: &RuntimeState, request: &[u8]) -> Self {
        let tls_partial = state.relay.first_response_boundary_tracker(request);
        let timeout = [state.relay.first_response_timeout(&tls_partial), tls_partial.inspection_timeout()]
            .into_iter()
            .flatten()
            .min();
        let deadline = timeout.map(|timeout| Instant::now() + timeout);
        Self {
            collected: Vec::new(),
            chunk: vec![0u8; state.relay.first_response_buffer_size()],
            tls_partial,
            timeout_count: 0,
            observed_server_ttl: None,
            deadline,
            response_owner: None,
        }
    }

    /// The relay revokes this owner before it closes upstream after a client read error.
    /// An ordinary client write FIN does not revoke the response owner.
    pub(super) fn watch_response_owner(&mut self, owner: impl ResponseOwner + Send + 'static) {
        self.response_owner = Some(Box::new(owner));
    }

    fn response_owner_revoked(&self) -> io::Result<bool> {
        self.response_owner.as_ref().map_or(Ok(false), |owner| owner.response_owner_revoked())
    }

    fn finish_collected(
        self,
        state: &RuntimeState,
        target: SocketAddr,
        request: &[u8],
        host: Option<&str>,
        inconclusive: bool,
    ) -> FirstResponse {
        // Limits discard body evidence, but complete HTTP headers remain independent evidence.
        let failure = if !inconclusive || self.tls_partial.inspecting_http() {
            self.tls_partial
                .classification_bytes(&self.collected, !inconclusive)
                .and_then(|bytes| classify_response_failure(state, target, request, bytes, host))
        } else {
            None
        };
        if let Some(failure) = failure {
            FirstResponse::Failure { failure, response_bytes: Some(self.collected) }
        } else if inconclusive
            || self.tls_partial.neutral_http()
            || ripdpi_proxy_runtime_adapter::failure::is_tls_closure_response(&self.collected)
            || self.tls_partial.invalid_alert(&self.collected)
        {
            FirstResponse::Neutral(self.collected)
        } else {
            FirstResponse::Forward(self.collected, self.observed_server_ttl)
        }
    }

    fn restart_deadline(&mut self, state: &RuntimeState) {
        self.deadline = state.relay.first_response_timeout(&self.tls_partial).map(|timeout| Instant::now() + timeout);
    }
}

pub(super) fn needs_first_exchange(state: &RuntimeState) -> io::Result<bool> {
    state.first_response_exchange_required()
}

impl FirstResponseReader {
    pub(super) fn read_first_response(
        mut self,
        state: &RuntimeState,
        target: SocketAddr,
        host: Option<&str>,
        upstream: &mut TcpStream,
        request: &[u8],
        client: Option<&ClientStream>,
    ) -> io::Result<FirstResponse> {
        let _ = relay_platform::enable_recv_ttl(upstream);

        loop {
            if self.response_owner_revoked()? {
                return Ok(FirstResponse::NoData);
            }
            let readiness = wait_for_readiness(state, client, upstream, self.deadline)?;
            if readiness == Readiness::Client {
                // The outbound copy remains the only owner of continuation bytes.
                return Ok(FirstResponse::Continuation(Box::new(self)));
            }
            let inspection_timeout = readiness == Readiness::Timeout
                && self.tls_partial.inspecting_response(&self.collected)
                && self.tls_partial.waiting_for_response(&self.collected);
            let capacity = if self.tls_partial.inspection_timeout().is_some()
                && (self.collected.is_empty() || self.tls_partial.inspecting_response(&self.collected))
            {
                self.chunk
                    .len()
                    .min(self.tls_partial.inspection_bytes_limit().saturating_sub(self.collected.len()).max(1))
            } else {
                self.chunk.len()
            };
            let read_result = if readiness == Readiness::Timeout {
                Err(io::Error::new(io::ErrorKind::TimedOut, "first response deadline"))
            } else if self.collected.is_empty() {
                relay_platform::read_chunk_with_ttl(upstream, &mut self.chunk[..capacity]).map(|(n, ttl)| {
                    if ttl.is_some() {
                        self.observed_server_ttl = ttl;
                    }
                    n
                })
            } else {
                upstream.read(&mut self.chunk[..capacity])
            };
            if state.control.shutdown_requested() {
                return Err(io::Error::new(io::ErrorKind::Interrupted, "proxy stopped during first response"));
            }
            // A local read shutdown can yield EOF. Check causal ownership before HTTP EOF finalization.
            if self.response_owner_revoked()? {
                return Ok(FirstResponse::NoData);
            }
            let no_reply_timeout = self.collected.is_empty()
                && read_result
                    .as_ref()
                    .is_err_and(|err| matches!(err.kind(), io::ErrorKind::TimedOut | io::ErrorKind::WouldBlock));
            let result = match read_result {
                Ok(0) if self.tls_partial.finish_http_on_eof() => {
                    let expired = self.deadline.is_some_and(|deadline| Instant::now() >= deadline);
                    Ok(self.finish_collected(state, target, request, host, expired))
                }
                Ok(0) => Ok(FirstResponse::Failure {
                    failure: ripdpi_proxy_runtime_adapter::failure::classify_first_response_closed_before_response(),
                    response_bytes: None,
                }),
                Ok(n) => {
                    state.silent_retries.note_upstream_bytes();
                    self.collected.extend_from_slice(&self.chunk[..n]);
                    self.tls_partial.observe(&self.chunk[..n]);

                    let expired = self.tls_partial.inspecting_response(&self.collected)
                        && self.deadline.is_some_and(|deadline| Instant::now() >= deadline);
                    let exhausted = self.tls_partial.inspection_exhausted(&self.collected);
                    if !expired && !exhausted && self.tls_partial.waiting_for_response(&self.collected) {
                        if !self.tls_partial.inspecting_response(&self.collected) {
                            self.restart_deadline(state);
                        }
                        continue;
                    }
                    Ok(self.finish_collected(state, target, request, host, expired || exhausted))
                }
                Err(err) if matches!(err.kind(), io::ErrorKind::WouldBlock | io::ErrorKind::TimedOut) => {
                    if inspection_timeout {
                        Ok(self.finish_collected(state, target, request, host, true))
                    } else if self.tls_partial.inspecting_response(&self.collected) {
                        // A socket I/O timeout is a transport source, not an inspection deadline.
                        let failure = ripdpi_proxy_runtime_adapter::failure::classify_transport_error(
                            ripdpi_proxy_runtime_adapter::failure::FailureStage::FirstResponse,
                            &err,
                        );
                        Ok(FirstResponse::Failure { failure, response_bytes: None })
                    } else if self.tls_partial.waiting_for_tls_record() {
                        self.timeout_count += 1;
                        if self.timeout_count >= state.relay.first_response_timeout_count_limit() {
                            Ok(FirstResponse::Failure {
                                failure:
                                    ripdpi_proxy_runtime_adapter::failure::classify_first_response_partial_tls_timeout(),
                                response_bytes: None,
                            })
                        } else {
                            self.restart_deadline(state);
                            continue;
                        }
                    } else if state.relay.first_response_reports_timeout_failure()
                        // A TFO socket still unconnected here never got a SYN-ACK: report the
                        // silent drop so the no-TFO retry can run.
                        || ripdpi_proxy_runtime_adapter::platform::connect::tcp_fast_open_deferred(upstream)
                    {
                        let failure = ripdpi_proxy_runtime_adapter::failure::classify_transport_error(
                            ripdpi_proxy_runtime_adapter::failure::FailureStage::FirstResponse,
                            &err,
                        );
                        Ok(FirstResponse::Failure { failure, response_bytes: None })
                    } else {
                        Ok(FirstResponse::NoData)
                    }
                }
                Err(err)
                    if matches!(
                        err.kind(),
                        io::ErrorKind::ConnectionReset
                            | io::ErrorKind::ConnectionAborted
                            | io::ErrorKind::BrokenPipe
                            | io::ErrorKind::ConnectionRefused
                            | io::ErrorKind::InvalidInput
                            | io::ErrorKind::TimedOut
                            | io::ErrorKind::HostUnreachable
                    ) =>
                {
                    let failure = ripdpi_proxy_runtime_adapter::failure::classify_transport_error(
                        ripdpi_proxy_runtime_adapter::failure::FailureStage::FirstResponse,
                        &err,
                    );
                    Ok(FirstResponse::Failure { failure, response_bytes: None })
                }
                Err(err) => Err(err),
            };
            if matches!(&result, Ok(FirstResponse::Forward(bytes, _)) if !bytes.is_empty()) {
                state.note_target_reply(&mut std::sync::Weak::new());
            }
            if let Ok(FirstResponse::Failure { failure, .. }) = &result {
                state.silent_retries.note_upstream_timeout(no_reply_timeout);
                // The only block-signal emission for a first-response failure: autolearn confirms a
                // block on two signals, so the failure handlers must not note it again.
                let retransmissions = relay_platform::first_response_tcp_total_retransmissions(upstream).ok().flatten();
                note_block_signal_for_failure(state, host, failure, retransmissions);
            }
            return result;
        }
    }
}

#[cfg(test)]
pub(super) fn first_response_timeout(
    settings: FirstResponseSettings,
    tls_partial: &RuntimeFirstResponseBoundaryTracker,
) -> Option<std::time::Duration> {
    projected_first_response_timeout(settings, tls_partial.active())
}

#[cfg(test)]
pub(super) fn timeout_count_limit(settings: FirstResponseSettings) -> i32 {
    first_response_timeout_count_limit(settings)
}
