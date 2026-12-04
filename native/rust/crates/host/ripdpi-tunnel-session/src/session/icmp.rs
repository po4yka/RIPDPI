use super::registry::lookup_tunnel_session;
use super::stats::{icmp_ingress_packets_for_state, saturate_u64_to_i64};
use super::{SessionError, TunnelSessionId};

pub fn session_icmp_ingress_packets(handle: TunnelSessionId) -> Result<i64, SessionError> {
    let session = lookup_tunnel_session(handle).map_err(SessionError::invalid_argument)?;
    let state = session.state.lock().unwrap_or_else(std::sync::PoisonError::into_inner);
    Ok(saturate_u64_to_i64(icmp_ingress_packets_for_state(&state)))
}
