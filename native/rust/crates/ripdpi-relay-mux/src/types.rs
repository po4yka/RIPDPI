use std::time::Duration;

/// Limits after which the pool retires its cached carrier: it gets no new
/// leases, new leases go to a fresh carrier, and existing leases drain on the
/// old one. Rotating ahead of a suspected per-connection volume or packet
/// counter on the path keeps one long carrier from freezing every stream on it.
/// A `None` limit is not enforced; the default enforces none.
#[derive(Debug, Clone, Copy, Default, PartialEq, Eq)]
pub struct CarrierBudget {
    /// Stream bytes, both directions, moved over leases of the carrier.
    pub max_bytes: Option<u64>,
    /// Leases handed out on the carrier over its lifetime.
    pub max_leases: Option<u64>,
    /// Time since the carrier was created.
    pub max_age: Option<Duration>,
}

#[derive(Debug, Clone, Copy)]
pub struct RelayPoolConfig {
    pub max_active_leases: usize,
    pub idle_timeout: Duration,
    /// A separate cap for datagram leases, for carriers whose datagrams do not
    /// use the stream budget (VLESS XUDP beside a yamux carrier). `None` counts
    /// datagram leases against `max_active_leases`.
    pub max_active_datagram_leases: Option<usize>,
    pub carrier_budget: CarrierBudget,
}

impl Default for RelayPoolConfig {
    fn default() -> Self {
        Self {
            max_active_leases: 64,
            idle_timeout: Duration::from_secs(30),
            max_active_datagram_leases: None,
            carrier_budget: CarrierBudget::default(),
        }
    }
}

#[derive(Debug, Clone, Copy)]
pub struct RelayPoolHealth {
    pub idle_streams: usize,
    pub busy_streams: usize,
    pub evictions: u64,
    pub idle_timeout: Duration,
    pub backpressure_events: u64,
    /// Carriers retired by their budget or by [`crate::RelayMux::retire_carrier`].
    pub rotations: u64,
}

impl Default for RelayPoolHealth {
    fn default() -> Self {
        Self {
            idle_streams: 0,
            busy_streams: 0,
            evictions: 0,
            idle_timeout: Duration::from_secs(30),
            backpressure_events: 0,
            rotations: 0,
        }
    }
}
