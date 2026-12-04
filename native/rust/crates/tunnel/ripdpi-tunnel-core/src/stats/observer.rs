use std::sync::Arc;
use std::sync::atomic::Ordering;

use super::{PacketObserver, PacketTap, TcpConnectObservation, TelemetryCallbacks};

impl TelemetryCallbacks {
    pub fn set_dns_latency_observer(&self, observer: Arc<dyn Fn(u64) + Send + Sync>) {
        if let Ok(mut guard) = self.dns_latency_observer.lock() {
            *guard = Some(observer);
        }
    }

    pub(super) fn notify_dns_latency(&self, latency_ms: u64) {
        // Issue #29 reentrancy fix: clone the Arc inside the lock, release
        // the lock, THEN invoke the observer. Holding the
        // `dns_latency_observer` Mutex across the user callback would
        // deadlock if the callback re-entered `set_dns_latency_observer`
        // (or any future `self.*` API that also locks this mutex).
        // The Arc clone is one atomic refcount bump; the lock window is
        // therefore O(1) and bounded.
        let observer = match self.dns_latency_observer.lock() {
            Ok(guard) => guard.as_ref().map(Arc::clone),
            Err(_) => None,
        };
        if let Some(observer) = observer {
            observer(latency_ms);
        }
    }

    pub fn set_quality_observer(&self, observer: Arc<dyn Fn(TcpConnectObservation) + Send + Sync>) {
        if let Ok(mut guard) = self.quality_observer.lock() {
            *guard = Some(observer);
        }
    }

    pub(crate) fn emit_tcp_connect(&self, obs: TcpConnectObservation) {
        // Same reentrancy-safety contract as `notify_dns_latency`: clone the
        // Arc inside the lock, release the lock, THEN invoke the observer.
        let observer = match self.quality_observer.lock() {
            Ok(guard) => guard.as_ref().map(Arc::clone),
            Err(_) => None,
        };
        if let Some(observer) = observer {
            observer(obs);
        }
    }

    pub fn set_loss_observer(&self, observer: Arc<dyn Fn(f32) + Send + Sync>) {
        if let Ok(mut guard) = self.loss_observer.lock() {
            *guard = Some(observer);
        }
    }

    pub(crate) fn emit_loss_pct(&self, loss_pct: f32) {
        // Same reentrancy-safety contract as `notify_dns_latency`: clone the
        // Arc inside the lock, release the lock, THEN invoke the observer.
        let observer = match self.loss_observer.lock() {
            Ok(guard) => guard.as_ref().map(Arc::clone),
            Err(_) => None,
        };
        if let Some(observer) = observer {
            observer(loss_pct);
        }
    }
}

impl PacketTap {
    pub fn set(&self, observer: Arc<dyn PacketObserver>) {
        if let Ok(mut guard) = self.packet_observer.lock() {
            *guard = Some(observer);
            // Publish the fast-path presence flag while STILL holding the
            // lock, so a concurrent notify that observes `true` and then
            // takes the lock is guaranteed to see the installed `Arc`
            // (the lock's release/acquire provides the happens-before edge).
            // `Relaxed` on the flag itself is sufficient -- it is only a
            // hint that gates whether the lock is taken at all.
            self.packet_observer_present.store(true, Ordering::Relaxed);
        }
    }

    pub fn clear(&self) {
        if let Ok(mut guard) = self.packet_observer.lock() {
            *guard = None;
            // Ordering: the mutex publishes removal of the observer; this flag is only a fast-path hint for readers that subsequently acquire the same mutex.
            self.packet_observer_present.store(false, Ordering::Relaxed);
        }
    }

    pub(crate) fn on_inbound(&self, packet: &[u8]) {
        // Fast path: when no PCAP observer is installed (the overwhelmingly
        // common case), a single `Relaxed` atomic load lets us skip the
        // `Mutex` lock entirely on the per-packet io_loop hot path. Only when
        // an observer is present do we pay for the lock.
        if !self.packet_observer_present.load(Ordering::Relaxed) {
            return;
        }
        // Same reentrancy-safety contract as `notify_dns_latency`: clone the
        // Arc inside the lock, release the lock, THEN invoke the observer.
        // The Arc clone is one atomic refcount bump; the lock window is
        // therefore O(1) and bounded.
        let observer = match self.packet_observer.lock() {
            Ok(guard) => guard.as_ref().map(Arc::clone),
            Err(_) => None,
        };
        if let Some(observer) = observer {
            observer.on_inbound(packet);
        }
    }

    pub(crate) fn on_outbound(&self, packet: &[u8]) {
        // Same fast-path gate as `on_inbound`: skip the lock when
        // no observer is installed.
        if !self.packet_observer_present.load(Ordering::Relaxed) {
            return;
        }
        // Same reentrancy-safety contract as `on_inbound`.
        let observer = match self.packet_observer.lock() {
            Ok(guard) => guard.as_ref().map(Arc::clone),
            Err(_) => None,
        };
        if let Some(observer) = observer {
            observer.on_outbound(packet);
        }
    }
}

#[cfg(test)]
mod tests {
    use std::sync::atomic::{AtomicU64, Ordering};

    use super::*;

    /// Regression test for issue #29 (callback reentrancy). The
    /// observer's body invokes `set_dns_latency_observer` to
    /// replace itself; this is the canonical reentrancy pattern
    /// that would deadlock if `notify_dns_latency` held the lock
    /// across the callback. The test must complete (no deadlock)
    /// and the replacement observer must be installed.
    #[test]
    fn dns_latency_observer_reentry_does_not_deadlock() {
        let stats = TelemetryCallbacks::default();
        let stats_outer = Arc::new(stats);
        let replacement_count = Arc::new(AtomicU64::new(0));

        // First observer: when fired, replaces itself with a second
        // observer that simply counts invocations. The replacement
        // must succeed without deadlock.
        let stats_for_cb = Arc::clone(&stats_outer);
        let counter_for_cb = Arc::clone(&replacement_count);
        let first_observer: Arc<dyn Fn(u64) + Send + Sync> = Arc::new(move |_latency| {
            // Build the replacement observer.
            let counter_for_replacement = Arc::clone(&counter_for_cb);
            let replacement: Arc<dyn Fn(u64) + Send + Sync> = Arc::new(move |_| {
                counter_for_replacement.fetch_add(1, Ordering::Relaxed);
            });
            // Re-entry: install the replacement WHILE inside the
            // first observer's invocation. Pre-fix, this would
            // deadlock on stats.dns_latency_observer Mutex.
            stats_for_cb.set_dns_latency_observer(replacement);
        });

        stats_outer.set_dns_latency_observer(first_observer);
        stats_outer.notify_dns_latency(42);
        // After the first notify, the first observer fired AND
        // replaced itself with the counting observer.
        // Second notify should hit the replacement.
        stats_outer.notify_dns_latency(99);
        assert_eq!(replacement_count.load(Ordering::Relaxed), 1);
    }
}
