use std::time::Duration;

#[derive(Debug, Clone, Copy, Default, PartialEq, Eq)]
pub struct CarrierBudget {
    pub max_bytes: Option<u64>,
    pub max_leases: Option<u64>,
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
