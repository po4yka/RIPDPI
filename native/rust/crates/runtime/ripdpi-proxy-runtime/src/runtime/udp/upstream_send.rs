use std::io;
use std::time::Instant;

use ripdpi_proxy_runtime_adapter::udp_desync::UdpDesyncAction;

use super::flow::UdpFlowActivationState;
use crate::runtime::state::RuntimeState;

#[cfg(test)]
pub(super) fn send_udp_flow_payload(
    state: &RuntimeState,
    entry: &mut UdpFlowActivationState,
    payload: &[u8],
    now: Instant,
    protect_path: Option<&str>,
) -> io::Result<()> {
    send_udp_flow_payload_with_host(state, entry, payload, now, protect_path, None, None)
}

pub(super) fn send_udp_flow_payload_with_host(
    state: &RuntimeState,
    entry: &mut UdpFlowActivationState,
    payload: &[u8],
    now: Instant,
    protect_path: Option<&str>,
    hello: Option<&ripdpi_proxy_runtime_adapter::udp_desync::QuicClientHello>,
    packet_host: Option<&str>,
) -> io::Result<()> {
    ensure_udp_flow_active(state, entry)?;
    entry.last_used = now;
    entry.payload.clear();
    entry.payload.extend_from_slice(payload);
    let progress = entry.session.observe_datagram_outbound(payload);
    let context = entry.session.prepare_initial(payload, !entry.answered, hello);
    entry.awaiting_response = !entry.answered && entry.session.feedback_is_eligible();
    let lua_host = packet_host
        .or_else(|| if payload.first().is_some_and(|byte| byte & 0xc0 == 0xc0) { None } else { entry.host.as_deref() });
    if let Some(flow) = &entry.lua_flow
        && let Some(plan) =
            flow.plan_udp(entry.upstream.local_addr()?, entry.current_target, payload, lua_host, hello)?
    {
        state.control.adaptive().discard_evolver_attempt(entry.evolution_attempt);
        entry.remote_feedback.poison();
        ensure_udp_flow_active(state, entry)?;
        let outcome = RuntimeState::execute_lua_udp_plan(
            &entry.upstream,
            entry.current_target,
            entry.packet_settings,
            entry.socks_framed(),
            &plan,
        );
        let outcome = match outcome {
            Ok(outcome) => outcome,
            Err(error) => {
                if error.outcome.real_writes_committed > 0 {
                    entry.session.register_sent_initial(context);
                }
                return Err(error.into_io_error());
            }
        };
        if outcome.real_writes_committed > 0 {
            entry.session.register_sent_initial(context);
        }
        entry.awaiting_response =
            !entry.answered && entry.session.feedback_is_eligible() && outcome.real_writes_committed > 0;
        return Ok(());
    }
    let had_evolution_attempt = entry.evolution_attempt.is_some();
    let plan = state.plan_udp_flow_actions(
        entry.route.group_index,
        payload,
        progress,
        entry.host.as_deref(),
        entry.current_target,
        entry.packet_settings.default_ttl,
        entry.evolution_attempt,
    )?;
    entry.evolution_attempt = plan.evolution_attempt;
    let actions = plan.actions;
    if !feedback_safe_actions(&actions, payload) {
        entry.remote_feedback.poison();
    }
    ensure_udp_flow_active(state, entry)?;
    let outcome = match RuntimeState::execute_udp_desync_actions(
        &entry.upstream,
        entry.current_target,
        entry.packet_settings,
        protect_path,
        entry.socks_framed(),
        &actions,
        payload,
    ) {
        Ok(outcome) => outcome,
        Err(error) => {
            if error.outcome.real_writes_committed > 0 {
                entry.session.register_sent_initial(context);
            }
            entry.remote_feedback.execution_failed(error.outcome.real_writes_committed);
            state.control.adaptive().discard_evolver_attempt(entry.evolution_attempt);
            state.record_udp_desync_failure_evidence(
                entry.attempt_token.as_ref(),
                entry.execution_family,
                error.outcome,
            );
            return Err(error.into_io_error());
        }
    };
    if outcome.real_writes_committed == 0
        || outcome.payload_bytes_committed == 0
        || outcome.fallback_reason.is_some()
        || (!had_evolution_attempt && outcome.technique_actions_completed == 0)
    {
        state.control.adaptive().discard_evolver_attempt(entry.evolution_attempt);
    }
    if outcome.real_writes_committed > 0 {
        entry.session.register_sent_initial(context);
    }
    entry.awaiting_response =
        !entry.answered && entry.session.feedback_is_eligible() && outcome.real_writes_committed > 0;
    if !entry.awaiting_response {
        state.control.adaptive().discard_evolver_attempt(entry.evolution_attempt);
    }
    entry.remote_feedback.record_send(payload);
    state.record_udp_desync_execution_evidence(entry.attempt_token.as_ref(), entry.execution_family, outcome);
    Ok(())
}

fn feedback_safe_actions(actions: &[UdpDesyncAction], payload: &[u8]) -> bool {
    let mut writes = 0;
    for action in actions {
        match action {
            UdpDesyncAction::Write(bytes) if bytes == payload => writes += 1,
            UdpDesyncAction::SetTtl(_) | UdpDesyncAction::Delay(_) | UdpDesyncAction::RestoreDefaultTtl => {}
            _ => return false,
        }
    }
    writes == 1
}

pub(super) fn ensure_udp_flow_active(state: &RuntimeState, entry: &UdpFlowActivationState) -> io::Result<()> {
    if !entry.is_active(state) {
        return Err(io::Error::new(io::ErrorKind::ConnectionAborted, "UDP association control closed"));
    }
    Ok(())
}

#[cfg(all(test, not(feature = "loom")))]
mod tests {
    #[test]
    fn only_one_unmodified_datagram_is_eligible_for_remote_error_correlation() {
        use super::{UdpDesyncAction as Action, feedback_safe_actions};
        let write = || Action::Write(b"payload".to_vec());
        assert!(feedback_safe_actions(&[write()], b"payload"));
        assert!(feedback_safe_actions(&[Action::SetTtl(10), write(), Action::Delay(0)], b"payload"));
        assert!(!feedback_safe_actions(&[], b"payload"));
        assert!(!feedback_safe_actions(&[write(), write()], b"payload"));
        assert!(!feedback_safe_actions(&[Action::Write(b"fake".to_vec()), write()], b"payload"));
        assert!(!feedback_safe_actions(&[Action::Write(b"replacement".to_vec())], b"payload"));
    }
}
