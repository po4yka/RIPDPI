use std::collections::HashMap;
use std::net::SocketAddr;
use std::sync::Arc;
use std::time::Duration;

use tokio_util::sync::CancellationToken;
use tracing::debug;

use super::remote_errors::PendingErrors;
use crate::session::udp::{UdpMemoryBudget, UdpSessionEvent};
use crate::session::{Auth, ProxyUpstream, UdpSession};

use super::super::super::packet::build_udp_response_fragments;
use super::super::association_state::{OutboundDatagram, touch_udp_activity, udp_association_is_idle};
use super::super::event_handling::UdpEvent;
use super::replies::{destination_for_target, remember_destination};

mod selection;
use selection::{UdpWork, next_udp_work};

pub(super) struct UdpWorkerConfig {
    pub(super) proxy_addr: ProxyUpstream,
    pub(super) auth: Auth,
    pub(super) protect_path: Option<String>,
    pub(super) src: SocketAddr,
    pub(super) association_id: u64,
    pub(super) idle_timeout: Duration,
    pub(super) connect_timeout: Duration,
    pub(super) memory_budget: UdpMemoryBudget,
}

/// Runs the SOCKS5 UDP ASSOCIATE setup, bounded by `connect_timeout` and `cancel`. Returns
/// `Ok(None)` when cancelled.
///
/// # Cancel safety:
///
/// cancel-safe: setup owns its pending sockets. Cancellation or timeout drops
/// the future and closes any partial control connection and relay socket.
async fn connect_session(
    proxy_addr: &ProxyUpstream,
    auth: &Auth,
    protect_path: Option<&str>,
    memory_budget: &UdpMemoryBudget,
    connect_timeout: Duration,
    cancel: &CancellationToken,
) -> std::io::Result<Option<UdpSession>> {
    let setup = UdpSession::connect_with_memory_budget(proxy_addr, auth.clone(), protect_path, memory_budget.clone());
    tokio::select! {
        biased;
        _ = cancel.cancelled() => Ok(None),
        result = tokio::time::timeout(connect_timeout, setup) => match result {
            Ok(session) => session.map(Some),
            Err(_) => Err(std::io::Error::new(
                std::io::ErrorKind::TimedOut,
                format!("SOCKS5 UDP ASSOCIATE setup timed out after {connect_timeout:?}"),
            )),
        },
    }
}

/// Sends `event` to the io loop unless `cancel` fires first, so a worker never waits on a full
/// channel that the stopping loop no longer drains. Returns whether the event was sent.
///
/// # Cancel safety
///
/// cancel-safe: `mpsc::Sender::send` is cancel-safe; an unsent event is dropped, and after
/// cancellation the loop removes the association itself.
async fn send_event(udp_tx: &tokio::sync::mpsc::Sender<UdpEvent>, cancel: &CancellationToken, event: UdpEvent) -> bool {
    tokio::select! {
        biased;
        _ = cancel.cancelled() => false,
        sent = udp_tx.send(event) => sent.is_ok(),
    }
}

pub(super) fn spawn_udp_worker(
    config: UdpWorkerConfig,
    mut outbound_rx: tokio::sync::mpsc::Receiver<OutboundDatagram>,
    last_activity: Arc<std::sync::atomic::AtomicU64>,
    cancel: CancellationToken,
    udp_tx: tokio::sync::mpsc::Sender<UdpEvent>,
) -> tokio::task::JoinHandle<()> {
    tokio::spawn(async move {
        let UdpWorkerConfig {
            proxy_addr,
            auth,
            protect_path,
            src,
            association_id,
            idle_timeout,
            connect_timeout,
            memory_budget,
        } = config;
        // Setup runs in this worker, so it never stalls the single TUN/smoltcp owner task. A proxy
        // that accepts but never answers is bounded by the connect timeout, and eviction or shutdown
        // stops it through `cancel`.
        let mut session = match connect_session(
            &proxy_addr,
            &auth,
            protect_path.as_deref(),
            &memory_budget,
            connect_timeout,
            &cancel,
        )
        .await
        {
            Ok(Some(session)) => session.with_recv_timeout(idle_timeout),
            Ok(None) => {
                send_event(&udp_tx, &cancel, UdpEvent::Closed { src, association_id }).await;
                return;
            }
            Err(err) => {
                debug!(association_id, io_error_kind = ?err.kind(), os_error_code = err.raw_os_error(), "UDP association failed during setup");
                let event = if matches!(
                    err.kind(),
                    std::io::ErrorKind::ConnectionRefused
                        | std::io::ErrorKind::NotConnected
                        | std::io::ErrorKind::NetworkUnreachable
                        | std::io::ErrorKind::HostUnreachable
                        | std::io::ErrorKind::ConnectionReset
                        | std::io::ErrorKind::ConnectionAborted
                        | std::io::ErrorKind::BrokenPipe
                ) {
                    UdpEvent::SetupFailed { src, association_id }
                } else {
                    UdpEvent::Closed { src, association_id }
                };
                send_event(&udp_tx, &cancel, event).await;
                return;
            }
        };
        let mut pending_errors = PendingErrors::default();
        let mut next_datagram_id = 1u64;
        let mut response_sources = HashMap::new();
        let mut prefer_receive = true;

        loop {
            if cancel.is_cancelled() {
                break;
            }
            let expiry = pending_errors.next_expiry();
            // Cancel safety: the selector consumes only the winning complete datagram; expiry consumes no socket data.
            let work = tokio::select! {
                biased;
                _ = cancel.cancelled() => None,
                _ = tokio::time::sleep_until(expiry.unwrap_or_else(tokio::time::Instant::now)), if expiry.is_some() => {
                    pending_errors.expire();
                    continue;
                }
                work = next_udp_work(&session, &mut outbound_rx, &cancel, &mut prefer_receive) => work,
            };
            let Some(work) = work else { break };
            prefer_receive = matches!(&work, UdpWork::Outbound(_));
            match work {
                UdpWork::Outbound(outbound) => {
                    let Some(mut outbound) = outbound else { break };
                    if !remember_destination(&mut response_sources, &outbound.destination) {
                        continue;
                    }
                    let id = next_datagram_id;
                    let Some(next) = next_datagram_id.checked_add(1) else { break };
                    next_datagram_id = next;
                    outbound.destination.touch();
                    touch_udp_activity(&last_activity);
                    // send_to is message-atomic and cancel-safe. The explicit
                    // cancellation arm keeps shutdown bounded if the socket is
                    // not currently writable.
                    let sent = tokio::select! {
                        biased;
                        _ = cancel.cancelled() => break,
                        result = session.send_tagged(&outbound.destination.target, &outbound.payload, id) => result,
                    };
                    if let Err(err) = sent {
                        if ripdpi_runtime_platform::socket::OsError::of(&err)
                            == Some(ripdpi_runtime_platform::socket::OsError::MessageTooLong)
                        {
                            continue;
                        }
                        debug!(association_id, io_error_kind = ?err.kind(), os_error_code = err.raw_os_error(), "UDP association send failed");
                        pending_errors.clear();
                        // One reconnect, with the same bounds as the first setup.
                        session = match connect_session(
                            &proxy_addr,
                            &auth,
                            protect_path.as_deref(),
                            &memory_budget,
                            connect_timeout,
                            &cancel,
                        )
                        .await
                        {
                            Ok(Some(retry)) => retry.with_recv_timeout(idle_timeout),
                            Ok(None) => break,
                            Err(retry_err) => {
                                debug!(
                                    association_id,
                                    io_error_kind = ?retry_err.kind(),
                                    os_error_code = retry_err.raw_os_error(),
                                    "UDP association reconnect failed"
                                );
                                break;
                            }
                        };
                        let retried = tokio::select! {
                            biased;
                            _ = cancel.cancelled() => break,
                            result = session.send_tagged(&outbound.destination.target, &outbound.payload, id) => result,
                        };
                        if let Err(retry_err) = retried {
                            if ripdpi_runtime_platform::socket::OsError::of(&retry_err)
                                == Some(ripdpi_runtime_platform::socket::OsError::MessageTooLong)
                            {
                                continue;
                            }
                            debug!(association_id, io_error_kind = ?retry_err.kind(), os_error_code = retry_err.raw_os_error(), "UDP association retry failed");
                            break;
                        }
                    }
                    if session.has_feedback() {
                        pending_errors.remember(id, outbound.error_context.take());
                    }
                }
                UdpWork::Received(received) => match received {
                    Ok(Some(UdpSessionEvent::RemoteError { id, error })) => {
                        if let Some((registration_id, destination, raw)) = pending_errors.take(id, &error)
                            && !send_event(
                                &udp_tx,
                                &cancel,
                                UdpEvent::RemoteError { src, association_id, registration_id, destination, raw },
                            )
                            .await
                        {
                            break;
                        }
                    }
                    Ok(Some(UdpSessionEvent::Datagram { payload: resp_payload, target: from })) => {
                        let Some(destination) = destination_for_target(&response_sources, from) else {
                            continue;
                        };
                        destination.touch();
                        touch_udp_activity(&last_activity);
                        let mut delivery_failed = false;
                        for raw in build_udp_response_fragments(
                            destination.response_source,
                            src,
                            &resp_payload,
                            memory_budget.tunnel_mtu(),
                        ) {
                            if !send_event(
                                &udp_tx,
                                &cancel,
                                UdpEvent::Packet { src, association_id, destination: destination.clone(), raw },
                            )
                            .await
                            {
                                delivery_failed = true;
                                break;
                            }
                        }
                        if delivery_failed {
                            break;
                        }
                    }
                    Ok(None) => {
                        if cancel.is_cancelled() || udp_association_is_idle(&last_activity, idle_timeout) {
                            break;
                        }
                    }
                    Err(err) => {
                        debug!(association_id, io_error_kind = ?err.kind(), os_error_code = err.raw_os_error(), "UDP association failed");
                        break;
                    }
                },
            }
        }
        send_event(&udp_tx, &cancel, UdpEvent::Closed { src, association_id }).await;
    })
}

#[cfg(test)]
mod datagram_tests;

#[cfg(test)]
mod duplex_tests;
