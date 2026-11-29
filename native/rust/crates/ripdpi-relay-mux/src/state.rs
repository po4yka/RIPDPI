use std::sync::Arc;
use std::sync::atomic::{AtomicU64, Ordering};
use std::time::Instant;

use crate::RelaySession;
use crate::types::CarrierBudget;

pub(crate) struct RelayMuxState<S>
where
    S: RelaySession,
{
    pub(crate) cached_session: Option<CachedSession<S>>,
    pub(crate) active_leases: usize,
    pub(crate) evictions: u64,
    pub(crate) backpressure_events: u64,
    pub(crate) rotations: u64,
}

impl<S> RelayMuxState<S>
where
    S: RelaySession,
{
    pub(crate) fn new() -> Self {
        Self { cached_session: None, active_leases: 0, evictions: 0, backpressure_events: 0, rotations: 0 }
    }
}

pub(crate) struct CachedSession<S>
where
    S: RelaySession,
{
    pub(crate) session: Arc<S>,
    pub(crate) idle_since: Instant,
    pub(crate) active_leases: usize,
    created_at: Instant,
    leases_opened: u64,
    /// Stream bytes moved by leases of this carrier, fed by `MuxStream`.
    bytes: Arc<AtomicU64>,
}

impl<S> CachedSession<S>
where
    S: RelaySession,
{
    pub(crate) fn new(session: Arc<S>) -> Self {
        Self {
            session,
            idle_since: Instant::now(),
            active_leases: 0,
            created_at: Instant::now(),
            leases_opened: 0,
            bytes: Arc::new(AtomicU64::new(0)),
        }
    }

    /// Count one more lease handed out on this carrier and share its byte meter.
    pub(crate) fn reserve_lease(&mut self) -> Arc<AtomicU64> {
        self.active_leases += 1;
        self.leases_opened = self.leases_opened.saturating_add(1);
        Arc::clone(&self.bytes)
    }

    pub(crate) fn budget_exhausted(&self, budget: &CarrierBudget) -> bool {
        budget.max_bytes.is_some_and(|max| self.bytes.load(Ordering::Relaxed) >= max)
            || budget.max_leases.is_some_and(|max| self.leases_opened >= max)
            || budget.max_age.is_some_and(|max| self.created_at.elapsed() >= max)
    }
}
