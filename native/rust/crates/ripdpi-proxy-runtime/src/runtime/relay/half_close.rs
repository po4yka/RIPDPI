use std::sync::atomic::{AtomicBool, AtomicU64, Ordering};
use std::time::{Duration, Instant};

/// How long one relay direction may stay idle after the other direction has finished.
///
/// A half-closed TCP connection stays usable in the open direction (RFC 9293 section 3.6),
/// so a response that follows a client FIN after a long gap must still reach the client.
/// The linger bounds only a half-closed relay: after the peer EOF, a direction that neither
/// sends nor closes holds its worker and client slot for at most about two idle timeouts.
/// A relay that is silent in both directions while neither side closed is bounded by
/// [`RelayActivity`] instead.
const HALF_CLOSE_LINGER: Duration = Duration::from_secs(60);

/// Silence in both directions that ends a relay while data is in flight: the inbound stream
/// rests inside a TLS record or after a full-size one, or the upstream socket has unacknowledged
/// segments. The freeze detector normally ends such a relay first; this bounds it when the
/// detector is off.
const STALLED_RELAY_DEADLINE: Duration = Duration::from_secs(120);

/// Silence in both directions that ends an idle relay with nothing in flight, such as a pooled
/// keepalive connection. It is longer than common HTTP pool idle times (OkHttp keeps 5 minutes),
/// so only a connection that its owner forgot is closed, and it closes with a FIN.
const IDLE_RELAY_DEADLINE: Duration = Duration::from_secs(600);

/// Tracks the idle time of one relay direction after the other direction reached EOF.
#[derive(Default)]
pub(super) struct HalfCloseLinger {
    idle_since: Option<Instant>,
}

impl HalfCloseLinger {
    /// Records traffic in this direction, which restarts the linger.
    pub(super) fn on_data(&mut self) {
        self.idle_since = None;
    }

    /// Called on a read timeout: true once the other direction has finished and this
    /// direction has been idle for the whole linger since then.
    pub(super) fn expired(&mut self, peer_done: &AtomicBool, now: Instant) -> bool {
        if !peer_done.load(Ordering::Acquire) {
            return false;
        }
        now.saturating_duration_since(*self.idle_since.get_or_insert(now)) >= HALF_CLOSE_LINGER
    }
}

/// How a relay that went silent in both directions ends.
#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub(super) enum RelayIdleEnd {
    /// Data was in flight: the client gets an RST so a truncated stream cannot look complete.
    Stalled,
    /// Nothing was in flight: both sides get a FIN.
    Idle,
}

/// Last traffic in either relay direction, shared by both relay halves.
///
/// Both fields are independent hints read on a read timeout; no other memory is published
/// through them, so `Relaxed` ordering is enough.
pub(super) struct RelayActivity {
    origin: Instant,
    last_activity_ms: AtomicU64,
    data_in_flight: AtomicBool,
}

impl RelayActivity {
    pub(super) fn new(now: Instant) -> Self {
        Self { origin: now, last_activity_ms: AtomicU64::new(0), data_in_flight: AtomicBool::new(false) }
    }

    /// Records traffic in either direction, which restarts both deadlines.
    pub(super) fn touch(&self, now: Instant) {
        let elapsed = now.saturating_duration_since(self.origin).as_millis() as u64;
        self.last_activity_ms.fetch_max(elapsed, Ordering::Relaxed);
    }

    /// Records whether data is in flight, as last seen by the inbound half.
    pub(super) fn set_data_in_flight(&self, in_flight: bool) {
        self.data_in_flight.store(in_flight, Ordering::Relaxed);
    }

    /// Called on a read timeout: how the relay ends once both directions have been silent
    /// past the deadline that applies, or `None` while it may continue.
    pub(super) fn expired(&self, now: Instant) -> Option<RelayIdleEnd> {
        let last = self.origin + Duration::from_millis(self.last_activity_ms.load(Ordering::Relaxed));
        let silent_for = now.saturating_duration_since(last);
        if self.data_in_flight.load(Ordering::Relaxed) {
            (silent_for >= STALLED_RELAY_DEADLINE).then_some(RelayIdleEnd::Stalled)
        } else {
            (silent_for >= IDLE_RELAY_DEADLINE).then_some(RelayIdleEnd::Idle)
        }
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn linger_starts_when_the_peer_finishes_and_restarts_on_data() {
        let peer_done = AtomicBool::new(false);
        let mut linger = HalfCloseLinger::default();
        let start = Instant::now();

        assert!(!linger.expired(&peer_done, start + HALF_CLOSE_LINGER * 2), "both directions still open");
        peer_done.store(true, Ordering::Release);
        assert!(!linger.expired(&peer_done, start), "the linger starts at the first timeout after peer EOF");
        assert!(!linger.expired(&peer_done, start + HALF_CLOSE_LINGER - Duration::from_secs(1)));
        linger.on_data();
        assert!(!linger.expired(&peer_done, start + HALF_CLOSE_LINGER), "data restarts the linger");
        assert!(linger.expired(&peer_done, start + HALF_CLOSE_LINGER * 2));
    }

    #[test]
    fn a_relay_silent_in_both_directions_ends_and_a_stalled_one_ends_sooner() {
        let start = Instant::now();
        let activity = RelayActivity::new(start);
        let traffic = start + Duration::from_secs(30);
        activity.touch(traffic);

        assert_eq!(activity.expired(traffic + STALLED_RELAY_DEADLINE), None, "an idle keepalive is kept");
        assert_eq!(activity.expired(traffic + IDLE_RELAY_DEADLINE), Some(RelayIdleEnd::Idle));

        activity.set_data_in_flight(true);
        assert_eq!(activity.expired(traffic + STALLED_RELAY_DEADLINE - Duration::from_secs(1)), None);
        assert_eq!(activity.expired(traffic + STALLED_RELAY_DEADLINE), Some(RelayIdleEnd::Stalled));

        activity.touch(traffic + STALLED_RELAY_DEADLINE);
        assert_eq!(
            activity.expired(traffic + STALLED_RELAY_DEADLINE * 2 - Duration::from_secs(1)),
            None,
            "traffic restarts the deadline"
        );
        // A late touch from the other half never moves the deadline backwards.
        activity.touch(traffic);
        assert_eq!(activity.expired(traffic + STALLED_RELAY_DEADLINE * 2 - Duration::from_secs(1)), None);
    }
}
