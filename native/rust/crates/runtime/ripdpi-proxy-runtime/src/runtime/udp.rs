mod client_receive;
mod feedback;
mod flow;
mod flow_selection;
mod remote_feedback;
mod session;
mod sockets;
mod upstream_pump;
mod upstream_send;
mod upstream_socks;

#[cfg(all(test, not(feature = "loom")))]
mod tests;

use std::collections::HashMap;
use std::io;
use std::net::{IpAddr, SocketAddr};
use std::thread;
use std::time::{Duration, Instant};

use crate::sync::{Arc, AtomicBool, Ordering};
use ripdpi_proxy_runtime_adapter::model::runtime_api::AttemptCorrelationId;

use self::client_receive::{UdpClientReceiveConfig, receive_and_forward_udp_client_packet};
use self::flow::{UdpFlowActivationState, UdpFlowExpirySchedule, UdpFlowKey};
use self::flow_selection::expire_udp_flows;
pub(crate) use self::sockets::{ClientDatagrams, UNIX_CLIENT_ADDR, build_udp_relay_sockets};
use self::upstream_pump::{UdpUpstreamPollScratch, pump_udp_upstream_responses};
use super::state::RuntimeState;
use crate::runtime::state::learning::notes::emit_due_direct_path_learning_timeouts;

#[cfg(test)]
pub(crate) fn encode_socks5_udp_packet(target: SocketAddr, payload: &[u8]) -> Vec<u8> {
    RuntimeState::encode_socks5_udp_packet(target, payload)
}

pub(crate) fn encode_socks5_udp_packet_with_resolved_host_into(
    out: &mut Vec<u8>,
    target: SocketAddr,
    host: &str,
    payload: &[u8],
) {
    RuntimeState::encode_socks5_udp_packet_with_resolved_host_into(out, target, host, payload);
}

#[cfg(test)]
pub(crate) fn parse_socks5_udp_packet<'a>(packet: &'a [u8], state: &RuntimeState) -> Option<(SocketAddr, &'a [u8])> {
    state.parse_socks5_udp_packet(packet, |host, socket_type| state.resolve_proxy_name(host, socket_type))
}

fn parse_socks5_udp_packet_with_host<'a>(
    packet: &'a [u8],
    state: &RuntimeState,
    should_cancel: &dyn Fn() -> bool,
) -> Option<ripdpi_proxy_runtime_adapter::model::session::ParsedSocks5UdpPacket<'a>> {
    state.parse_socks5_udp_packet_with_host(packet, |host, _socket_type| {
        state.resolve_udp_name_with_cancel(host, should_cancel)
    })
}

pub(super) fn udp_associate_loop(
    client_relay: impl ClientDatagrams,
    control_peer_ip: IpAddr,
    requested_udp_source: SocketAddr,
    protect_path: Option<String>,
    state: RuntimeState,
    running: Arc<AtomicBool>,
    attempt_token: Option<AttemptCorrelationId>,
    feedback_nonce: Option<remote_feedback::Nonce>,
) -> io::Result<()> {
    // Every exit, including an error or a panic, tells the SOCKS5 control loop to close the
    // TCP connection, so the client does not keep sending into a dead relay port.
    let _stop_control = StopControlOnExit(running.clone());
    let mut udp_client_addr = None;
    let mut client_buffer = [0u8; 65_535];
    let mut upstream_buffer = [0u8; 65_535];
    let mut encode_buffer: Vec<u8> = Vec::with_capacity(65_535 + 24);
    let mut flow_state = HashMap::<UdpFlowKey, UdpFlowActivationState>::new();
    let mut expiry_schedule = UdpFlowExpirySchedule::default();
    let mut expired_flow_keys = Vec::new();
    let mut upstream_poll_scratch = UdpUpstreamPollScratch::default();
    let flow_limit = state.udp_flow_limit();
    let feedback_budget = remote_feedback::new_budget();
    let mut last_feedback_id = 0;
    let mut quic_hellos = ripdpi_proxy_runtime_adapter::udp_desync::QuicClientHelloTracker::default();

    while running.load(Ordering::Relaxed) && !state.shutdown_requested() {
        emit_due_direct_path_learning_timeouts(&state)?;
        flow_state
            .retain(|_, entry| entry.upstream_socks.as_ref().is_none_or(upstream_socks::UpstreamUdpSocks::is_open));
        let now = Instant::now();
        quic_hellos.expire(now);
        if expiry_schedule.is_due(now) {
            expire_udp_flows(&state, &mut flow_state, protect_path.as_deref(), now, &mut expired_flow_keys)?;
            expiry_schedule.refresh(flow_state.values().map(|entry| entry.last_used));
        }
        let mut made_progress = receive_and_forward_udp_client_packet(
            &client_relay,
            &mut client_buffer,
            &mut udp_client_addr,
            UdpClientReceiveConfig {
                running: running.clone(),
                control_peer_ip,
                requested_udp_source,
                flow_limit,
                feedback_nonce: feedback_nonce.as_ref(),
                quic_hellos: &mut quic_hellos,
                feedback_budget: feedback_budget.clone(),
                last_feedback_id: &mut last_feedback_id,
            },
            &mut flow_state,
            &state,
            protect_path.as_deref(),
            attempt_token.as_ref(),
        )?;
        if !running.load(Ordering::Relaxed) || state.shutdown_requested() {
            break;
        }

        if expiry_schedule.next_deadline().is_none() && !flow_state.is_empty() {
            // A new flow starts at the current time, so while a deadline is
            // cached it cannot expire earlier than that deadline. The only
            // transition that needs scheduling is empty to non-empty. Refreshes
            // can make a cached deadline stale-early, never stale-late; the due
            // scan then corrects it.
            expiry_schedule.refresh(flow_state.values().map(|entry| entry.last_used));
        }

        made_progress |= pump_udp_upstream_responses(
            &state,
            &client_relay,
            &mut upstream_buffer,
            &mut encode_buffer,
            &mut flow_state,
            &mut upstream_poll_scratch,
            protect_path.as_deref(),
            feedback_nonce.as_ref(),
        )?;

        if !made_progress {
            thread::sleep(Duration::from_millis(10));
        }
    }

    Ok(())
}

struct StopControlOnExit(Arc<AtomicBool>);

impl Drop for StopControlOnExit {
    fn drop(&mut self) {
        self.0.store(false, Ordering::Relaxed);
    }
}
