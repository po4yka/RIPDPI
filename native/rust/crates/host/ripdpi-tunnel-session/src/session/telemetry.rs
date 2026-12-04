use crate::config::mapdns_resolver_protocol;

use super::registry::lookup_tunnel_session;
use super::stats::stats_snapshots_for_state;
use super::{SessionError, TunnelSessionId};

pub fn session_telemetry_json(handle: TunnelSessionId) -> Result<String, SessionError> {
    let session = lookup_tunnel_session(handle).map_err(SessionError::invalid_argument)?;
    let (traffic_stats, dns_stats) = {
        let state = session.state.lock().unwrap_or_else(std::sync::PoisonError::into_inner);
        stats_snapshots_for_state(&state)
    };
    let resolver_id = session.config.mapdns.as_ref().and_then(|mapdns| mapdns.resolver_id.clone());
    let resolver_protocol = session.config.mapdns.as_ref().and_then(mapdns_resolver_protocol);
    serde_json::to_string(&session.telemetry.snapshot(traffic_stats, dns_stats, resolver_id, resolver_protocol))
        .map_err(|err| SessionError::Runtime(err.to_string()))
}
