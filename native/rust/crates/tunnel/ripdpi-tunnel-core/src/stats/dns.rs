use std::sync::atomic::Ordering;

use super::DnsStats;

pub(crate) const RESOLVER_LATENCY_WINDOW_CAPACITY: usize = 32;

impl DnsStats {
    pub(super) fn record_success(
        &self,
        host: &str,
        cache_hits: u64,
        cache_misses: u64,
        resolver_endpoint: Option<&str>,
        resolver_latency_ms: Option<u64>,
    ) {
        self.dns_queries_total.fetch_add(1, Ordering::Relaxed);
        self.dns_cache_hits.fetch_add(cache_hits, Ordering::Relaxed);
        self.dns_cache_misses.fetch_add(cache_misses, Ordering::Relaxed);
        set_optional_string(&self.last_dns_host, Some(host));
        set_optional_string(&self.last_dns_error, None);
        set_optional_string(&self.resolver_endpoint, resolver_endpoint);
        set_optional_u64(&self.resolver_latency_ms, resolver_latency_ms);

        if let Some(latency_ms) = resolver_latency_ms {
            self.record_resolver_latency(latency_ms);
        }
    }

    pub fn record_failure(&self, host: Option<&str>, error: &str, resolver_endpoint: Option<&str>) {
        self.dns_queries_total.fetch_add(1, Ordering::Relaxed);
        self.dns_failures_total.fetch_add(1, Ordering::Relaxed);
        if host.is_some() {
            set_optional_string(&self.last_dns_host, host);
        }
        set_optional_string(&self.last_dns_error, Some(error));
        set_optional_string(&self.resolver_endpoint, resolver_endpoint);
    }

    pub fn record_last_host(&self, host: Option<&str>) {
        set_optional_string(&self.last_host, host);
    }

    pub fn configure_resolver_fallback(&self, active: bool, reason: Option<&str>) {
        self.resolver_fallback_active.store(u64::from(active), Ordering::Relaxed);
        set_optional_string(&self.resolver_fallback_reason, reason);
    }

    fn record_resolver_latency(&self, latency_ms: u64) {
        if let Ok(mut guard) = self.resolver_latency_window.lock() {
            if guard.len() >= RESOLVER_LATENCY_WINDOW_CAPACITY {
                guard.pop_front();
            }
            guard.push_back(latency_ms);
        }
    }
}

fn set_optional_string(target: &std::sync::Mutex<Option<String>>, value: Option<&str>) {
    if let Ok(mut guard) = target.lock() {
        *guard = value.map(ToString::to_string);
    }
}

fn set_optional_u64(target: &std::sync::Mutex<Option<u64>>, value: Option<u64>) {
    if let Ok(mut guard) = target.lock() {
        *guard = value;
    }
}
