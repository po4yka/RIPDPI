use std::sync::Arc;

use crate::state::RelayMuxState;
use crate::{RelayPoolConfig, RelaySession};

pub(crate) fn prune_expired_session<S>(state: &mut RelayMuxState<S>, config: &RelayPoolConfig)
where
    S: RelaySession,
{
    // A closed carrier is dropped at once, even while leases are active: those
    // leases keep their own `Arc`, and new opens must not reuse it.
    let should_evict = state.cached_session.as_ref().is_some_and(|cached| {
        cached.session.is_closed() || (cached.active_leases == 0 && cached.idle_since.elapsed() >= config.idle_timeout)
    });
    if should_evict {
        state.cached_session = None;
        state.evictions += 1;
    } else if state.cached_session.as_ref().is_some_and(|cached| cached.budget_exhausted(&config.carrier_budget)) {
        retire_cached_session(state);
    }
}

/// Stop leasing the cached carrier. Active leases keep their own `Arc` and
/// drain; the next open creates a fresh carrier.
pub(crate) fn retire_cached_session<S>(state: &mut RelayMuxState<S>) -> bool
where
    S: RelaySession,
{
    let retired = state.cached_session.take().is_some();
    if retired {
        state.rotations += 1;
    }
    retired
}

pub(crate) fn invalidate_cached_session<S>(state: &mut RelayMuxState<S>, session: &Arc<S>)
where
    S: RelaySession,
{
    if state.cached_session.as_ref().is_some_and(|cached| Arc::ptr_eq(&cached.session, session)) {
        state.cached_session = None;
        state.evictions += 1;
    }
}
