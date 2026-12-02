use super::RuntimeState;
use ripdpi_proxy_runtime_adapter::model::proxy_config::network_snapshot_identity;
use std::collections::VecDeque;
use std::net::SocketAddr;
use std::sync::atomic::{AtomicBool, AtomicU64, Ordering};
use std::sync::{Arc, MutexGuard, PoisonError, Weak};
use std::time::{Duration, Instant};

const NETWORK_ALIVE: Duration = Duration::from_secs(60);
const PAUSE: Duration = Duration::from_secs(300);
const MAX_TARGETS: usize = 256;

#[derive(Clone, Eq, PartialEq)]
struct Target {
    host: String,
    port: u16,
}

impl Target {
    fn new(address: SocketAddr, name: Option<&str>) -> Self {
        let host = name
            .map(|s| s.trim_end_matches('.'))
            .filter(|s| !s.is_empty())
            .map_or_else(|| address.ip().to_canonical().to_string(), str::to_ascii_lowercase);
        Self { host, port: address.port() }
    }
}

enum Silence {
    Once,
    PausedUntil(Instant),
}

pub(in crate::runtime) struct ReplyClock {
    first: Instant,
    elapsed_ns: AtomicU64,
}

impl ReplyClock {
    fn new(first: Instant) -> Self {
        Self { first, elapsed_ns: AtomicU64::new(0) }
    }

    fn touch(&self, now: Instant) {
        let nanos = u64::try_from(now.saturating_duration_since(self.first).as_nanos()).unwrap_or(u64::MAX);
        self.elapsed_ns.fetch_max(nanos, Ordering::Relaxed);
    }

    fn last(&self) -> Instant {
        self.first + Duration::from_nanos(self.elapsed_ns.load(Ordering::Relaxed))
    }
}

#[derive(Default)]
pub(super) struct RetryHistory {
    network: Option<String>,
    generation: u64,
    targets: VecDeque<(Target, Silence)>,
    replies: Vec<(Target, Arc<ReplyClock>)>,
}

impl RetryHistory {
    fn select_network(&mut self, network: Option<String>) {
        if self.network != network {
            *self = Self { network, generation: self.generation.wrapping_add(1), ..Self::default() };
        }
    }

    fn paused(&self, target: &Target, now: Instant) -> bool {
        self.targets
            .iter()
            .any(|(key, state)| key == target && matches!(state, Silence::PausedUntil(end) if now < *end))
    }

    fn timeout(&mut self, target: &Target, now: Instant) {
        if self.paused(target, now) {
            return;
        }
        let previous = self.targets.iter().position(|(key, _)| key == target).and_then(|i| self.targets.remove(i));
        let other_replied = self
            .replies
            .iter()
            .any(|(key, clock)| key.host != target.host && now.saturating_duration_since(clock.last()) < NETWORK_ALIVE);
        let state = if matches!(previous, Some((_, Silence::Once))) && other_replied {
            Silence::PausedUntil(now + PAUSE)
        } else {
            Silence::Once
        };
        if self.targets.len() == MAX_TARGETS {
            self.targets.pop_front();
        }
        self.targets.push_back((target.clone(), state));
        if let Some((_, clock)) = self.replies.iter_mut().find(|(key, _)| key == target) {
            *clock = Arc::new(ReplyClock::new(clock.last()));
        }
    }

    fn reply(&mut self, target: &Target, now: Instant) -> Weak<ReplyClock> {
        self.targets.retain(|(key, _)| key != target);
        if let Some((_, clock)) = self.replies.iter().find(|(key, _)| key == target) {
            clock.touch(now);
            return Arc::downgrade(clock);
        }
        if self.replies.len() == MAX_TARGETS {
            let oldest = self.replies.iter().enumerate().min_by_key(|(_, (_, clock))| clock.last()).map(|(i, _)| i);
            if let Some(index) = oldest {
                self.replies.swap_remove(index);
            }
        }
        let clock = Arc::new(ReplyClock::new(now));
        let witness = Arc::downgrade(&clock);
        self.replies.push((target.clone(), clock));
        witness
    }
}

pub(super) struct RetrySeries {
    target: Target,
    generation: u64,
    manual: bool,
    timeout: AtomicBool,
    received_bytes: AtomicBool,
}

impl RuntimeState {
    fn retry_history(&self) -> MutexGuard<'_, RetryHistory> {
        let mut history = self.silent_targets.lock().unwrap_or_else(PoisonError::into_inner);
        history.select_network(self.current_network_snapshot().as_ref().map(network_snapshot_identity));
        history
    }

    pub(in crate::runtime) fn for_retry_series(&self, address: SocketAddr, host: Option<&str>, manual: bool) -> Self {
        let series = RetrySeries {
            target: Target::new(address, host),
            generation: self.retry_history().generation,
            manual,
            timeout: AtomicBool::default(),
            received_bytes: AtomicBool::default(),
        };
        Self { retry_series: Some(Arc::new(series)), ..self.clone() }
    }

    pub(in crate::runtime) fn automatic_retries_paused(&self) -> bool {
        self.retry_series.as_ref().is_some_and(|series| {
            if series.manual {
                return false;
            }
            let history = self.retry_history();
            series.generation == history.generation && history.paused(&series.target, Instant::now())
        })
    }

    pub(in crate::runtime) fn note_upstream_timeout(&self, timed_out: bool) {
        if let Some(series) = &self.retry_series {
            series.timeout.store(timed_out, Ordering::Relaxed);
        }
    }

    pub(in crate::runtime) fn note_upstream_bytes(&self) {
        if let Some(series) = &self.retry_series {
            series.received_bytes.store(true, Ordering::Relaxed);
        }
    }

    pub(in crate::runtime) fn note_target_reply(&self, witness: &mut Weak<ReplyClock>) {
        let Some(series) = &self.retry_series else { return };
        let now = Instant::now();
        if let Some(clock) = witness.upgrade() {
            clock.touch(now);
            return;
        }
        self.note_upstream_bytes();
        let mut history = self.retry_history();
        if series.generation == history.generation {
            *witness = history.reply(&series.target, now);
        }
    }

    pub(in crate::runtime) fn finish_retry_series(&self) {
        let Some(series) = &self.retry_series else { return };
        if series.timeout.load(Ordering::Relaxed)
            && !series.received_bytes.load(Ordering::Relaxed)
            && !self.shutdown_requested()
        {
            let mut history = self.retry_history();
            if series.generation == history.generation {
                history.timeout(&series.target, Instant::now());
            }
        }
    }
}

#[cfg(test)]
mod tests;
