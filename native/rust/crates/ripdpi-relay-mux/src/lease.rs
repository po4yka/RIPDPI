use std::sync::atomic::{AtomicU64, Ordering};
use std::sync::{Arc, Mutex};
use std::time::Instant;

use tokio::sync::OwnedSemaphorePermit;

use crate::RelaySession;
use crate::state::RelayMuxState;

pub(crate) struct LeaseGuard<S>
where
    S: RelaySession,
{
    state: Arc<Mutex<RelayMuxState<S>>>,
    session: Option<Arc<S>>,
    reusable: bool,
    /// Byte meter of the carrier this lease runs on.
    bytes: Arc<AtomicU64>,
    _permit: OwnedSemaphorePermit,
}

impl<S> LeaseGuard<S>
where
    S: RelaySession,
{
    pub(crate) fn new(
        state: Arc<Mutex<RelayMuxState<S>>>,
        session: Arc<S>,
        reusable: bool,
        bytes: Arc<AtomicU64>,
        permit: OwnedSemaphorePermit,
    ) -> Self {
        Self { state, session: Some(session), reusable, bytes, _permit: permit }
    }

    pub(crate) fn record_bytes(&self, count: usize) {
        self.bytes.fetch_add(count as u64, Ordering::Relaxed);
    }
}

impl<S> Drop for LeaseGuard<S>
where
    S: RelaySession,
{
    fn drop(&mut self) {
        // NEVER panic in Drop: a panic during unwinding aborts the process on
        // stable Rust. Lease accounting is advisory throughput bookkeeping, not a
        // security boundary, so a poisoned mutex on release is recovered via
        // `into_inner` rather than panicked. A poisoned counter may be slightly
        // inconsistent; the decrement below is best-effort.
        let mut state = self.state.lock().unwrap_or_else(std::sync::PoisonError::into_inner);
        if state.active_leases > 0 {
            state.active_leases -= 1;
        }
        if self.reusable
            && let (Some(session), Some(cached)) = (&self.session, state.cached_session.as_mut())
            && Arc::ptr_eq(session, &cached.session)
        {
            cached.active_leases = cached.active_leases.saturating_sub(1);
            if cached.active_leases == 0 {
                cached.idle_since = Instant::now();
            }
        }
    }
}
