use std::collections::HashSet;
use std::hash::{BuildHasher, Hash, Hasher};

use crate::sync::{Arc, AtomicUsize, Ordering};
use crate::{SameSniProfileCaps, SameSniProfileGuard, SameSniProfileLimiter};
use ripdpi_proxy_runtime_adapter::model::proxy_config::ProxyRuntimeContext;
use ripdpi_session_limit::{ExitIpSessionCaps, ExitIpSessionGuard, ExitIpSessionLimiter};
use std::io;
use std::net::{IpAddr, SocketAddr};

const EXIT_SESSION_TRANSPORT_TCP: &str = "tcp";

#[derive(Clone)]
pub(crate) struct LimitsContext {
    exit_ip_session_limiter: ExitIpSessionLimiter,
    same_sni_profile_limiter: SameSniProfileLimiter,
    #[allow(
        dead_code,
        reason = "owned-stack connectors use the learned profile key; browser pass-through routes intentionally use the fallback key"
    )]
    selected_tls_profile: String,
    candidate_refusal_trials: std::sync::Arc<CandidateRefusalTrials>,
}

impl LimitsContext {
    pub(crate) fn new(runtime_context: Option<&ProxyRuntimeContext>) -> Self {
        let policy = runtime_context.and_then(|context| context.connection_concurrency.as_ref());
        let selected_tls_profile =
            policy.map_or_else(|| "unknown".to_string(), |policy| policy.selected_profile_id.clone());
        let same_sni_caps = policy.map_or_else(SameSniProfileCaps::default, |policy| {
            policy.per_profile_caps.iter().fold(SameSniProfileCaps::default(), |caps, (profile, cap)| {
                caps.with_profile(profile, usize::from(*cap))
            })
        });
        Self {
            exit_ip_session_limiter: ExitIpSessionLimiter::new(ExitIpSessionCaps::default()),
            same_sni_profile_limiter: SameSniProfileLimiter::new(same_sni_caps),
            selected_tls_profile,
            candidate_refusal_trials: std::sync::Arc::new(CandidateRefusalTrials::default()),
        }
    }
}

impl LimitsContext {
    pub(crate) fn try_acquire_exit_session(&self, exit_ip: IpAddr) -> Option<ExitIpSessionGuard> {
        self.exit_ip_session_limiter.try_acquire(exit_ip, EXIT_SESSION_TRANSPORT_TCP)
    }

    #[allow(
        dead_code,
        reason = "owned-stack connectors use this entry point; browser pass-through routes intentionally retain the fallback cap"
    )]
    pub(crate) fn try_acquire_owned_sni_session(&self, sni: &str) -> Option<SameSniProfileGuard> {
        self.same_sni_profile_limiter.try_acquire(sni, &self.selected_tls_profile)
    }

    pub(crate) fn try_acquire_pass_through_sni_session(&self, sni: &str) -> Option<SameSniProfileGuard> {
        self.same_sni_profile_limiter.try_acquire(sni, "pass-through")
    }

    #[cfg(test)]
    pub(crate) fn active_exit_sessions(&self, exit_ip: IpAddr) -> usize {
        self.exit_ip_session_limiter.active(exit_ip, EXIT_SESSION_TRANSPORT_TCP)
    }

    pub(crate) fn note_candidate_upstream_connect_failed(
        &self,
        addr: SocketAddr,
        logical_target: Option<&str>,
        kind: io::ErrorKind,
    ) {
        if kind == io::ErrorKind::ConnectionRefused {
            self.candidate_refusal_trials.note_connection_refused(addr, logical_target);
        }
    }

    pub(crate) fn candidate_refusal_counters(&self) -> CandidateRefusalCounters {
        self.candidate_refusal_trials.counters()
    }
}

struct CandidateRefusalTrials {
    connection_refused_count: AtomicUsize,
    duplicate_refusal_count: AtomicUsize,
    aliases: std::sync::Mutex<HashSet<u64>>,
    hasher: std::hash::RandomState,
}

#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub(crate) struct CandidateRefusalCounters {
    pub(crate) connection_refused_count: usize,
    pub(crate) duplicate_refusal_count: usize,
}

impl Default for CandidateRefusalTrials {
    fn default() -> Self {
        Self {
            connection_refused_count: AtomicUsize::new(0),
            duplicate_refusal_count: AtomicUsize::new(0),
            aliases: std::sync::Mutex::new(HashSet::new()),
            hasher: std::hash::RandomState::new(),
        }
    }
}

impl CandidateRefusalTrials {
    fn note_connection_refused(&self, target: SocketAddr, logical_target: Option<&str>) {
        // Ordering: this is a diagnostic total only; it publishes no associated data.
        self.connection_refused_count.fetch_add(1, Ordering::Relaxed);
        let mut alias = self.hasher.build_hasher();
        match logical_target.map(str::trim).filter(|host| !host.is_empty()) {
            Some(host) => {
                host.to_ascii_lowercase().hash(&mut alias);
                target.port().hash(&mut alias);
            }
            None => target.hash(&mut alias),
        }
        let alias = alias.finish();
        let duplicate = !self.aliases.lock().unwrap_or_else(std::sync::PoisonError::into_inner).insert(alias);
        if duplicate {
            // Ordering: this is a diagnostic total only; aliases are serialized by the mutex above.
            self.duplicate_refusal_count.fetch_add(1, Ordering::Relaxed);
        }
    }

    fn counters(&self) -> CandidateRefusalCounters {
        // Ordering: independent diagnostic snapshots need atomicity, not a cross-field total order.
        CandidateRefusalCounters {
            connection_refused_count: self.connection_refused_count.load(Ordering::Relaxed),
            duplicate_refusal_count: self.duplicate_refusal_count.load(Ordering::Relaxed),
        }
    }
}

pub(crate) struct ClientSlotGuard {
    active: Arc<AtomicUsize>,
}

impl ClientSlotGuard {
    pub(crate) fn acquire(active: Arc<AtomicUsize>, limit: usize) -> Option<Self> {
        loop {
            let current = active.load(Ordering::Relaxed);
            if current >= limit {
                return None;
            }
            if active.compare_exchange(current, current + 1, Ordering::AcqRel, Ordering::Relaxed).is_ok() {
                return Some(Self { active });
            }
        }
    }
}

impl Drop for ClientSlotGuard {
    fn drop(&mut self) {
        self.active.fetch_sub(1, Ordering::AcqRel);
    }
}
