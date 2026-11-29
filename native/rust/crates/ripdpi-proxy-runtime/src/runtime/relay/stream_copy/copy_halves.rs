use crate::sync::{Arc, Mutex};
use ripdpi_proxy_runtime_adapter::model::tcp_rotation::CircularTcpRotationController;
use ripdpi_ws_transport_port::ClientStream;
use std::io::{self, Read, Write};
use std::net::{Shutdown, TcpStream};
use std::sync::atomic::{AtomicBool, Ordering};
use std::time::Instant;

use super::super::super::desync::{DesyncSendRequest, OutboundSendError};
use super::super::super::failure::RuntimeFreezeStallPoint;
use super::super::super::listeners::close_rejected_client;
use super::super::super::state::RuntimeState;
use super::super::half_close::{HalfCloseLinger, RelayActivity, RelayIdleEnd};
use super::super::platform as relay_platform;
use super::super::session::{FirstResponseOutcome, RelaySharedSession};
use super::RELAY_IDLE_TIMEOUT;
use super::RelayOutboundContext;
use super::freeze::FreezeDetector;
use super::observers::{observe_rotation_inbound_chunk, observe_rotation_transport_failure};

fn retire_local_observation(
    state: &RuntimeState,
    session: &RelaySharedSession,
    rotation: Option<&Arc<Mutex<CircularTcpRotationController>>>,
) -> io::Result<()> {
    if let Some(rotation) = rotation {
        rotation.lock().map_err(|_| io::Error::other("rotation mutex poisoned"))?.observe_round_inconclusive();
    }
    session.finish_first_response(FirstResponseOutcome::Neutral)?;
    session.finish_evolution_response(state, false)
}

/// Shared state of one relay that both halves read: whether the other half finished, the
/// traffic clock for the both-directions idle deadline, and the stall point once the inbound
/// half declared the relay frozen.
pub(super) struct RelayHalfSignals {
    pub(super) peer_done: Arc<AtomicBool>,
    pub(super) activity: Arc<RelayActivity>,
    pub(super) freeze: Arc<Mutex<Option<RuntimeFreezeStallPoint>>>,
}

#[cfg(test)]
impl RelayHalfSignals {
    pub(super) fn for_test(peer_done: bool) -> Self {
        Self {
            peer_done: Arc::new(AtomicBool::new(peer_done)),
            activity: Arc::new(RelayActivity::new(Instant::now())),
            freeze: Arc::new(Mutex::new(None)),
        }
    }
}

#[allow(clippy::too_many_arguments)]
pub(super) fn copy_inbound_half(
    reader: &mut TcpStream,
    writer: &mut ClientStream,
    state: &RuntimeState,
    session: RelaySharedSession,
    remembered_host: Arc<Mutex<Option<String>>>,
    rotation: Option<Arc<Mutex<CircularTcpRotationController>>>,
    signals: RelayHalfSignals,
    detector: &mut FreezeDetector,
) -> io::Result<()> {
    let (mut buffer, target) = ([0u8; 16_384], reader.peer_addr().ok());
    let mut linger = HalfCloseLinger::default();
    if let Some(window) = detector.window() {
        // Wake once per freeze window so a fully stalled stream is checked on time.
        let _ = reader.set_read_timeout(Some(window.min(RELAY_IDLE_TIMEOUT)));
    }
    loop {
        let read_result = reader.read(&mut buffer);
        if state.shutdown_requested() {
            retire_local_observation(state, &session, rotation.as_ref())?;
            return Err(io::Error::new(io::ErrorKind::Interrupted, "proxy stopped during relay"));
        }
        match read_result {
            Ok(0) => {
                observe_rotation_transport_failure(
                    state,
                    target,
                    &remembered_host,
                    rotation.as_ref(),
                    reader,
                    io::Error::new(io::ErrorKind::UnexpectedEof, "upstream closed before first response"),
                );
                break;
            }
            Ok(n) => {
                session.observe_inbound_payload(&buffer[..n]);
                if rotation.is_some() && session.rotation_eligible() {
                    observe_rotation_inbound_chunk(
                        state,
                        target,
                        &remembered_host,
                        rotation.as_ref(),
                        reader,
                        &buffer[..n],
                    );
                }
                if let Err(err) = writer.write_all(&buffer[..n]) {
                    retire_local_observation(state, &session, rotation.as_ref())?;
                    return Err(err);
                }
                state.note_application_traffic(0, n as u64);
                linger.on_data();
                let now = Instant::now();
                signals.activity.touch(now);
                detector.record_bytes(&buffer[..n]);
                if let Some(stall) = detector.check(now, || relay_platform::relay_tcp_ack_progress(reader)) {
                    return abort_frozen_client(reader, writer, &signals, Some(stall));
                }
            }
            Err(err) if matches!(err.kind(), io::ErrorKind::WouldBlock | io::ErrorKind::TimedOut) => {
                let now = Instant::now();
                let upload = relay_platform::relay_tcp_ack_progress(reader);
                if let Some(stall) = detector.check(now, || upload) {
                    return abort_frozen_client(reader, writer, &signals, Some(stall));
                }
                let in_flight = detector.download_expected() || upload.is_some_and(|ack| ack.unacked_segments > 0);
                signals.activity.set_data_in_flight(in_flight);
                match signals.activity.expired(now) {
                    Some(RelayIdleEnd::Stalled) => {
                        retire_local_observation(state, &session, rotation.as_ref())?;
                        return abort_frozen_client(reader, writer, &signals, None);
                    }
                    Some(RelayIdleEnd::Idle) => {
                        retire_local_observation(state, &session, rotation.as_ref())?;
                        break;
                    }
                    None => {}
                }
                if linger.expired(&signals.peer_done, now) {
                    retire_local_observation(state, &session, rotation.as_ref())?;
                    break;
                }
                continue;
            }
            Err(err) => {
                observe_rotation_transport_failure(
                    state,
                    target,
                    &remembered_host,
                    rotation.as_ref(),
                    reader,
                    io::Error::new(err.kind(), err.to_string()),
                );
                return Err(err);
            }
        }
    }
    signals.peer_done.store(true, Ordering::Release);
    let _ = writer.shutdown(Shutdown::Write);
    let _ = reader.shutdown(Shutdown::Read);
    Ok(())
}

/// Ends a stalled relay with an RST to the client: a FIN would make a truncated
/// response look complete. Shutting the client read side wakes the outbound half without a FIN,
/// and shutting the dead upstream wakes an outbound write that the peer never acknowledges;
/// the zero linger turns the final close into the reset. A detected freeze records its stall
/// point for the relay result.
fn abort_frozen_client(
    upstream: &TcpStream,
    writer: &ClientStream,
    signals: &RelayHalfSignals,
    stall: Option<RuntimeFreezeStallPoint>,
) -> io::Result<()> {
    if let Some(stall) = stall {
        *signals.freeze.lock().map_err(|_| io::Error::other("freeze mutex poisoned"))? = Some(stall);
    }
    signals.peer_done.store(true, Ordering::Release);
    close_rejected_client(writer);
    let _ = writer.shutdown(Shutdown::Read);
    let _ = upstream.shutdown(Shutdown::Both);
    Ok(())
}

pub(super) fn flush_outbound_payload(
    writer: &mut TcpStream,
    state: &RuntimeState,
    group_index: usize,
    session: &RelaySharedSession,
    remembered_host: &Arc<Mutex<Option<String>>>,
    rotation: Option<&Arc<Mutex<CircularTcpRotationController>>>,
    payload: &[u8],
) -> io::Result<()> {
    let (is_new_round, progress) = session.observe_outbound_payload(payload)?;
    let mut remembered = remembered_host.lock().map_err(|_| io::Error::other("remembered host mutex poisoned"))?;
    if progress.stream_start == 0
        && let Some(host) = state.extract_relay_payload_host(payload)
    {
        *remembered = Some(host);
    }
    let host = remembered.clone();
    drop(remembered);
    let peer_addr = writer.peer_addr()?;
    let group = if let Some(rotation) = rotation.filter(|_| session.rotation_eligible()) {
        let mut rotation = rotation.lock().map_err(|_| io::Error::other("rotation mutex poisoned"))?;
        let retrans_baseline =
            if is_new_round { relay_platform::relay_tcp_total_retransmissions(writer).ok().flatten() } else { None };
        if is_new_round {
            state.start_relay_rotation_round(
                &mut rotation,
                progress,
                payload,
                retrans_baseline,
                host.as_deref(),
                Some(peer_addr),
            );
        } else {
            state.append_relay_rotation_request_chunk(&mut rotation, progress.round, payload);
        }
        Some(rotation.current_send_group())
    } else {
        None
    };
    let mut fake_ttl_attempt = session.begin_fake_ttl_send()?;
    let mut evolution_attempt = session.begin_evolution_send()?;
    let send_result = state.send_tcp_desync_payload(
        writer,
        DesyncSendRequest {
            fake_ttl_attempt: Some(&mut fake_ttl_attempt),
            evolution_attempt: Some(&mut evolution_attempt),
            lua_flow: session.lua_flow.as_deref(),
            group_index,
            group_override: group.as_ref(),
            payload,
            progress: progress.into_adapter(),
            host: host.as_deref(),
            target: peer_addr,
        },
    );
    let _ = session.finish_fake_ttl_send(fake_ttl_attempt)?;
    session.finish_evolution_send(state, evolution_attempt)?;
    state.note_upstream_application_send_result(&send_result);
    let send_outcome = send_result.map_err(OutboundSendError::into_io_error)?;
    state.note_application_traffic(send_outcome.bytes_committed as u64, 0);
    tracing::trace!(
        strategy_family = send_outcome.strategy_family.unwrap_or("plain"),
        bytes_committed = send_outcome.bytes_committed,
        "steady-state outbound payload forwarded"
    );
    Ok(())
}

#[allow(clippy::too_many_arguments)]
pub(super) fn copy_outbound_half(
    mut reader: ClientStream,
    mut writer: TcpStream,
    context: RelayOutboundContext,
    session: RelaySharedSession,
    remembered_host: Arc<Mutex<Option<String>>>,
    rotation: Option<Arc<Mutex<CircularTcpRotationController>>>,
    peer_done: Arc<AtomicBool>,
    activity: Arc<RelayActivity>,
) -> io::Result<()> {
    let mut buffer = [0u8; 16_384];
    let mut linger = HalfCloseLinger::default();
    loop {
        let _ = reader.set_read_timeout(Some(RELAY_IDLE_TIMEOUT));
        let read_result = reader.read(&mut buffer);
        if context.state.shutdown_requested() {
            retire_local_observation(&context.state, &session, rotation.as_ref())?;
            return Err(io::Error::new(io::ErrorKind::Interrupted, "proxy stopped during relay"));
        }
        match read_result {
            Ok(0) => break,
            Ok(n) => {
                flush_outbound_payload(
                    &mut writer,
                    &context.state,
                    context.group_index,
                    &session,
                    &remembered_host,
                    rotation.as_ref(),
                    &buffer[..n],
                )?;
                linger.on_data();
                activity.touch(Instant::now());
            }
            Err(err) if matches!(err.kind(), io::ErrorKind::WouldBlock | io::ErrorKind::TimedOut) => {
                // The inbound half ends a stalled relay with a reset; this half closes an idle one.
                let now = Instant::now();
                if activity.expired(now).is_some() || linger.expired(&peer_done, now) {
                    break;
                }
                continue;
            }
            Err(err) => {
                // The caller closes upstream on this client error; that induced EOF is not a peer failure.
                retire_local_observation(&context.state, &session, rotation.as_ref())?;
                return Err(err);
            }
        }
    }
    peer_done.store(true, Ordering::Release);
    let _ = writer.shutdown(Shutdown::Write);
    let _ = reader.shutdown(Shutdown::Read);
    Ok(())
}
