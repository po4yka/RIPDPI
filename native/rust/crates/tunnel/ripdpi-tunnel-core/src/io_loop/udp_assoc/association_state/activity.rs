use std::sync::OnceLock;
use std::sync::atomic::{AtomicU64, Ordering};
use std::time::{Duration, Instant};

static ACTIVITY_ORIGIN: OnceLock<Instant> = OnceLock::new();

pub(in crate::io_loop::udp_assoc) struct ActivityClock(AtomicU64);

impl ActivityClock {
    pub(in crate::io_loop::udp_assoc) fn now() -> u64 {
        ACTIVITY_ORIGIN.get_or_init(Instant::now).elapsed().as_millis() as u64
    }

    pub(in crate::io_loop::udp_assoc) fn new() -> Self {
        Self::at(Self::now())
    }

    pub(in crate::io_loop::udp_assoc) fn at(now: u64) -> Self {
        Self(AtomicU64::new(now))
    }

    pub(in crate::io_loop::udp_assoc) fn last(&self) -> u64 {
        // Ordering: Relaxed -- timestamp staleness of <1ms is acceptable; no happens-before needed.
        self.0.load(Ordering::Relaxed)
    }

    #[cfg(test)]
    pub(in crate::io_loop::udp_assoc) fn set(&self, now: u64) {
        self.0.store(now, Ordering::Relaxed);
    }

    pub(in crate::io_loop::udp_assoc) fn touch(&self) {
        self.touch_at(Self::now());
    }

    pub(in crate::io_loop::udp_assoc) fn touch_at(&self, now: u64) {
        // Ordering: Relaxed -- timestamp staleness of <1ms is acceptable; no happens-before needed.
        self.0.fetch_max(now, Ordering::Relaxed);
    }

    pub(in crate::io_loop::udp_assoc) fn is_idle(&self, idle_timeout: Duration) -> bool {
        self.is_idle_at(idle_timeout, Self::now())
    }

    pub(in crate::io_loop::udp_assoc) fn is_idle_at(&self, idle_timeout: Duration, now: u64) -> bool {
        now.saturating_sub(self.last()) >= idle_timeout.as_millis() as u64
    }
}
