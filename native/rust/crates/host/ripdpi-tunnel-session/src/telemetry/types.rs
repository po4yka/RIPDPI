use ripdpi_quality::ConnectionQualitySnapshot;
use ripdpi_telemetry::LatencyDistributions;
use serde::Serialize;

#[allow(clippy::trivially_copy_pass_by_ref)] // serde's skip predicate receives a field reference.
const fn is_zero(value: &u64) -> bool {
    *value == 0
}

pub(crate) use super::event::NativeRuntimeEvent;

#[derive(Debug, Clone, Serialize)]
#[serde(rename_all = "camelCase")]
pub(crate) struct TunnelStatsSnapshot {
    pub(crate) tx_packets: u64,
    pub(crate) tx_bytes: u64,
    pub(crate) rx_packets: u64,
    pub(crate) rx_bytes: u64,
}

impl From<(u64, u64, u64, u64)> for TunnelStatsSnapshot {
    fn from((tx_packets, tx_bytes, rx_packets, rx_bytes): (u64, u64, u64, u64)) -> Self {
        Self { tx_packets, tx_bytes, rx_packets, rx_bytes }
    }
}

/// Runtime-telemetry payload schema version emitted on every snapshot.
pub(crate) const SNAPSHOT_SCHEMA_VERSION: u32 = 3;

#[derive(Debug, Clone, Serialize)]
#[serde(rename_all = "camelCase")]
pub(crate) struct NativeRuntimeSnapshot {
    pub(crate) source: String,
    pub(crate) schema_version: u32,
    pub(crate) state: String,
    pub(crate) health: String,
    pub(crate) active_sessions: u64,
    pub(crate) total_sessions: u64,
    pub(crate) total_errors: u64,
    pub(crate) route_changes: u64,
    pub(crate) last_route_group: Option<i32>,
    pub(crate) listener_address: Option<String>,
    pub(crate) upstream_address: Option<String>,
    pub(crate) resolver_id: Option<String>,
    pub(crate) resolver_protocol: Option<String>,
    pub(crate) resolver_endpoint: Option<String>,
    pub(crate) resolver_latency_ms: Option<u64>,
    pub(crate) resolver_latency_avg_ms: Option<u64>,
    pub(crate) resolver_fallback_active: bool,
    pub(crate) resolver_fallback_reason: Option<String>,
    pub(crate) relay_dns_route: Option<String>,
    pub(crate) relay_dns_fail_closed: bool,
    #[serde(skip_serializing_if = "Option::is_none")]
    pub(crate) dht_trigger_observations: Option<u64>,
    #[serde(skip_serializing_if = "Option::is_none")]
    pub(crate) last_dht_trigger_endpoint: Option<String>,
    #[serde(skip_serializing_if = "Option::is_none")]
    pub(crate) last_dht_trigger_at: Option<u64>,
    pub(crate) network_handover_class: Option<String>,
    pub(crate) strategy_pack_id: Option<String>,
    pub(crate) strategy_pack_version: Option<String>,
    pub(crate) tls_profile_id: Option<String>,
    pub(crate) tls_profile_catalog_version: Option<String>,
    pub(crate) morph_policy_id: Option<String>,
    pub(crate) quic_migration_status: Option<String>,
    pub(crate) quic_migration_reason: Option<String>,
    pub(crate) pt_runtime_kind: Option<String>,
    pub(crate) pt_runtime_state: Option<String>,
    pub(crate) confirm_good_dpi_eligible: bool,
    pub(crate) confirm_good_dpi_evidence: Option<()>,
    pub(crate) last_target: Option<String>,
    pub(crate) last_host: Option<String>,
    pub(crate) last_error: Option<String>,
    pub(crate) dns_queries_total: u64,
    pub(crate) dns_cache_hits: u64,
    pub(crate) dns_cache_misses: u64,
    pub(crate) dns_failures_total: u64,
    #[serde(skip_serializing_if = "is_zero")]
    pub(crate) dns_resolver_failures_total: u64,
    pub(crate) split_dns_proxy_decisions: u64,
    pub(crate) split_dns_direct_fallback_decisions: u64,
    pub(crate) split_dns_block_decisions: u64,
    #[serde(skip_serializing_if = "is_zero")]
    pub(crate) direct_dns_successes: u64,
    #[serde(skip_serializing_if = "is_zero")]
    pub(crate) direct_dns_stale_responses: u64,
    pub(crate) last_split_dns_coverage_reason: Option<String>,
    pub(crate) last_dns_host: Option<String>,
    pub(crate) last_dns_error: Option<String>,
    pub(crate) tunnel_stats: TunnelStatsSnapshot,
    pub(crate) native_events: Vec<NativeRuntimeEvent>,
    #[serde(skip_serializing_if = "Option::is_none")]
    pub(crate) latency_distributions: Option<LatencyDistributions>,
    #[serde(skip_serializing_if = "Option::is_none")]
    pub(crate) connection_quality: Option<ConnectionQualitySnapshot>,
    pub(crate) captured_at: u64,
}
