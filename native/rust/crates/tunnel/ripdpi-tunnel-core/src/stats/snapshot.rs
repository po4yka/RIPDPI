use std::sync::atomic::Ordering;

use super::time;
use super::{DnsStats, TunCounters};

#[derive(Debug, Clone, Default, PartialEq, Eq)]
pub struct DnsStatsSnapshot {
    pub dns_queries_total: u64,
    pub dns_cache_hits: u64,
    pub dns_cache_misses: u64,
    pub dns_failures_total: u64,
    pub dns_resolver_failures_total: u64,
    pub split_dns_proxy_decisions: u64,
    pub split_dns_direct_fallback_decisions: u64,
    pub split_dns_block_decisions: u64,
    pub direct_dns_successes: u64,
    pub direct_dns_stale_responses: u64,
    pub last_split_dns_coverage_reason: Option<String>,
    pub last_dns_host: Option<String>,
    pub last_dns_error: Option<String>,
    pub last_host: Option<String>,
    pub resolver_endpoint: Option<String>,
    pub resolver_latency_ms: Option<u64>,
    pub resolver_latency_avg_ms: Option<u64>,
    pub resolver_fallback_active: bool,
    pub resolver_fallback_reason: Option<String>,
    pub dht_trigger_observations: u64,
    pub last_dht_trigger_endpoint: Option<String>,
    pub last_dht_trigger_at_ms: Option<u64>,
}

#[derive(Debug, Clone, Default, PartialEq, Eq)]
pub struct TunForwardingEvidenceSnapshot {
    pub socks_payload_returns: u64,
    pub tun_read_packets: u64,
    pub tun_read_bytes: u64,
    pub tun_write_packets: u64,
    pub tun_write_bytes: u64,
    pub tun_read_errors: u64,
    pub tun_write_errors: u64,
    pub tun_parse_failures: u64,
    pub tun_policy_drops: u64,
    pub tun_interceptor_drops: u64,
    pub tun_queue_drops: u64,
    pub first_tun_write_at_epoch_ms: Option<u64>,
    pub last_tun_write_at_epoch_ms: Option<u64>,
}

impl TunCounters {
    pub fn forwarding_evidence(&self) -> TunForwardingEvidenceSnapshot {
        // Ordering: most fields are independent best-effort telemetry values.
        // `tun_write_packets` is loaded with Acquire because
        // `record_write` publishes first/last TUN-write timestamps
        // before incrementing it with Release.
        let tun_write_packets = self.rx_packets.load(Ordering::Acquire);
        let first_tun_write_at_epoch_ms = time::non_zero_u64(self.first_tun_write_at_epoch_ms.load(Ordering::Acquire));
        let last_tun_write_at_epoch_ms = time::non_zero_u64(self.last_tun_write_at_epoch_ms.load(Ordering::Acquire));
        TunForwardingEvidenceSnapshot {
            socks_payload_returns: self.socks_payload_returns.load(Ordering::Relaxed),
            tun_read_packets: self.tx_packets.load(Ordering::Relaxed),
            tun_read_bytes: self.tx_bytes.load(Ordering::Relaxed),
            tun_write_packets,
            tun_write_bytes: self.rx_bytes.load(Ordering::Relaxed),
            tun_read_errors: self.tun_read_errors.load(Ordering::Relaxed),
            tun_write_errors: self.tun_write_errors.load(Ordering::Relaxed),
            tun_parse_failures: self.tun_parse_failures.load(Ordering::Relaxed),
            tun_policy_drops: self.tun_policy_drops.load(Ordering::Relaxed),
            tun_interceptor_drops: self.tun_interceptor_drops.load(Ordering::Relaxed),
            tun_queue_drops: self.tun_queue_drops.load(Ordering::Relaxed),
            first_tun_write_at_epoch_ms,
            last_tun_write_at_epoch_ms,
        }
    }
}

impl DnsStats {
    pub(super) fn snapshot(&self) -> DnsStatsSnapshot {
        DnsStatsSnapshot {
            dns_queries_total: self.dns_queries_total.load(Ordering::Relaxed),
            dns_cache_hits: self.dns_cache_hits.load(Ordering::Relaxed),
            dns_cache_misses: self.dns_cache_misses.load(Ordering::Relaxed),
            dns_failures_total: self.dns_failures_total.load(Ordering::Relaxed),
            dns_resolver_failures_total: self.dns_resolver_failures_total.load(Ordering::Relaxed),
            split_dns_proxy_decisions: self.split_dns_proxy_decisions.load(Ordering::Relaxed),
            split_dns_direct_fallback_decisions: self.split_dns_direct_fallback_decisions.load(Ordering::Relaxed),
            split_dns_block_decisions: self.split_dns_block_decisions.load(Ordering::Relaxed),
            direct_dns_successes: self.direct_dns_successes.load(Ordering::Relaxed),
            direct_dns_stale_responses: self.direct_dns_stale_responses.load(Ordering::Relaxed),
            last_split_dns_coverage_reason: cloned_mutex_value(&self.last_split_dns_coverage_reason),
            last_dns_host: cloned_mutex_value(&self.last_dns_host),
            last_dns_error: cloned_mutex_value(&self.last_dns_error),
            last_host: cloned_mutex_value(&self.last_host),
            resolver_endpoint: cloned_mutex_value(&self.resolver_endpoint),
            resolver_latency_ms: copied_mutex_value(&self.resolver_latency_ms),
            resolver_latency_avg_ms: self.resolver_latency_average(),
            resolver_fallback_active: self.resolver_fallback_active.load(Ordering::Relaxed) != 0,
            resolver_fallback_reason: cloned_mutex_value(&self.resolver_fallback_reason),
            dht_trigger_observations: 0,
            last_dht_trigger_endpoint: None,
            last_dht_trigger_at_ms: None,
        }
    }

    fn resolver_latency_average(&self) -> Option<u64> {
        self.resolver_latency_window.lock().ok().and_then(|guard| {
            if guard.is_empty() { None } else { Some(guard.iter().sum::<u64>() / guard.len() as u64) }
        })
    }
}

fn cloned_mutex_value(target: &std::sync::Mutex<Option<String>>) -> Option<String> {
    target.lock().ok().and_then(|guard| guard.clone())
}

fn copied_mutex_value(target: &std::sync::Mutex<Option<u64>>) -> Option<u64> {
    target.lock().ok().and_then(|guard| *guard)
}
