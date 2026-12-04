use std::sync::Arc;
use std::sync::atomic::{AtomicU64, Ordering};
use std::time::{Duration, Instant};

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
    session: Arc<S>,
    idle_since: Instant,
    active_leases: usize,
    created_at: Instant,
    leases_opened: u64,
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

    pub(crate) fn reserve_lease(&mut self) -> (Arc<S>, Arc<AtomicU64>) {
        self.active_leases += 1;
        self.leases_opened = self.leases_opened.saturating_add(1);
        (Arc::clone(&self.session), Arc::clone(&self.bytes))
    }

    pub(crate) fn release_lease(&mut self) {
        self.active_leases = self.active_leases.saturating_sub(1);
        if self.active_leases == 0 {
            self.idle_since = Instant::now();
        }
    }

    pub(crate) fn holds(&self, session: &Arc<S>) -> bool {
        Arc::ptr_eq(&self.session, session)
    }

    pub(crate) fn is_idle(&self) -> bool {
        self.active_leases == 0
    }

    pub(crate) fn is_expired(&self, idle_timeout: Duration) -> bool {
        self.session.is_closed() || (self.is_idle() && self.idle_since.elapsed() >= idle_timeout)
    }

    pub(crate) fn budget_exhausted(&self, budget: &CarrierBudget) -> bool {
        budget.max_bytes.is_some_and(|max| self.bytes.load(Ordering::Relaxed) >= max)
            || budget.max_leases.is_some_and(|max| self.leases_opened >= max)
            || budget.max_age.is_some_and(|max| self.created_at.elapsed() >= max)
    }
}
