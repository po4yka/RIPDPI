use ripdpi_tunnel_core::DnsStatsSnapshot;

use super::registry::{TunnelSessionState, lookup_tunnel_session};
use super::{SessionError, TunnelSessionId};

/// Saturate a `u64` to `i64::MAX` so Java `long` values never wrap negative.
pub(super) fn saturate_u64_to_i64(v: u64) -> i64 {
    if v > i64::MAX as u64 { i64::MAX } else { v as i64 }
}

pub fn session_stats(handle: TunnelSessionId) -> Result<[i64; 4], SessionError> {
    let session = lookup_tunnel_session(handle).map_err(SessionError::invalid_argument)?;
    let snapshot = {
        let state = session.state.lock().unwrap_or_else(std::sync::PoisonError::into_inner);
        stats_snapshots_for_state(&state).0
    };
    Ok([
        saturate_u64_to_i64(snapshot.0),
        saturate_u64_to_i64(snapshot.1),
        saturate_u64_to_i64(snapshot.2),
        saturate_u64_to_i64(snapshot.3),
    ])
}

pub(crate) fn stats_snapshots_for_state(state: &TunnelSessionState) -> ((u64, u64, u64, u64), DnsStatsSnapshot) {
    match state {
        TunnelSessionState::Ready
        | TunnelSessionState::Starting { .. }
        | TunnelSessionState::CleanupPending { .. }
        | TunnelSessionState::Destroyed => ((0, 0, 0, 0), DnsStatsSnapshot::default()),
        TunnelSessionState::Running { stats, .. } => (stats.tun.totals(), stats.dns_snapshot()),
    }
}

pub(crate) fn icmp_ingress_packets_for_state(state: &TunnelSessionState) -> u64 {
    match state {
        TunnelSessionState::Running { stats, .. } => stats.tun.icmp_ingress_packets(),
        _ => 0,
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    use golden_test_support::assert_contract_fixture;
    use serde_json::json;

    /// Field names and their indices in the JNI `jlongArray` returned by `jniGetStats`.
    /// This ordering is a binary contract between Rust and Kotlin.
    const STATS_FIELD_NAMES: [&str; 4] = ["txPackets", "txBytes", "rxPackets", "rxBytes"];

    #[test]
    fn tunnel_stats_layout_matches_contract_fixture() {
        let mut indices = serde_json::Map::new();
        for (i, name) in STATS_FIELD_NAMES.iter().enumerate() {
            indices.insert(name.to_string(), json!(i));
        }

        let layout = json!({
            "arrayLength": STATS_FIELD_NAMES.len(),
            "indices": indices,
        });

        let actual = serde_json::to_string_pretty(&layout).expect("serialize layout");
        assert_contract_fixture("tunnel_stats_layout.json", &actual);
    }

    #[test]
    fn saturation_caps_at_i64_max() {
        assert_eq!(saturate_u64_to_i64(0), 0);
        assert_eq!(saturate_u64_to_i64(100), 100);
        assert_eq!(saturate_u64_to_i64(i64::MAX as u64), i64::MAX);
        assert_eq!(saturate_u64_to_i64(u64::MAX), i64::MAX);
    }
}
