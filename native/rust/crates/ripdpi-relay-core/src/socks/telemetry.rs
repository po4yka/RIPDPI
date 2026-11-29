use std::time::Duration;

use crate::telemetry::TcpConnectObservation;

/// Upper bound for one upstream dial through a relay backend.
///
/// Generous enough for QUIC handshakes through censored networks; without it a
/// backend that never completes its handshake would pin an admission permit
/// (max 256) and an fd until runtime shutdown.
pub(crate) const RELAY_CONNECT_DEADLINE: Duration = Duration::from_secs(30);

/// Dial deadline for a Tor connect that must bootstrap the circuit first, which
/// the backend bounds by `ripdpi_tor::DEFAULT_BOOTSTRAP_TIMEOUT` (90 s). The
/// dial deadline must outlast that bound: otherwise it cancels every bootstrap
/// that needs more than 30 s and hides the typed bootstrap timeout. Dials after
/// the bootstrap keep `RELAY_CONNECT_DEADLINE`.
pub(crate) const TOR_RELAY_CONNECT_DEADLINE: Duration = Duration::from_secs(90 + 30);

/// Tear down a relayed TCP session after this much wire silence in both
/// directions. Detection latency is bounded by twice the window.
pub(crate) const RELAY_TCP_IDLE_TIMEOUT: Duration = Duration::from_secs(300);

/// Tear down a relayed TCP session after this much silence while data is
/// pending (a stuck write, or a reply owed on a carrier that was flowing).
/// Detection latency is bounded by twice the window. Idle sessions with nothing
/// pending keep the longer `RELAY_TCP_IDLE_TIMEOUT`.
pub(crate) const RELAY_TCP_STALL_DEADLINE: Duration = Duration::from_secs(30);

/// Tear down a UDP association after this much datagram silence.
pub(crate) const RELAY_UDP_IDLE_TIMEOUT: Duration = Duration::from_secs(300);

/// Bound for one uplink datagram write on a relay carrier. A UDP datagram that
/// cannot be written in this time means the carrier is stalled (for example a
/// blackholed TCP carrier with a full send buffer).
pub(crate) const RELAY_UDP_SEND_DEADLINE: Duration = Duration::from_secs(10);

/// Per-session relay timeout policy, injected so tests can shrink the windows.
#[derive(Clone, Copy)]
pub(crate) struct RelaySessionTimeouts {
    pub connect_deadline: Duration,
    pub tcp_idle: Duration,
    pub tcp_stall: Duration,
    pub udp_idle: Duration,
    pub udp_send: Duration,
}

impl RelaySessionTimeouts {
    pub(crate) fn production() -> Self {
        Self {
            connect_deadline: RELAY_CONNECT_DEADLINE,
            tcp_idle: RELAY_TCP_IDLE_TIMEOUT,
            tcp_stall: RELAY_TCP_STALL_DEADLINE,
            udp_idle: RELAY_UDP_IDLE_TIMEOUT,
            udp_send: RELAY_UDP_SEND_DEADLINE,
        }
    }
}

pub(crate) struct SocksSessionConfig {
    pub(crate) local_socks_host: String,
    pub(crate) backend_kind: String,
    pub(crate) udp_enabled: bool,
    pub(crate) confirm_good_eligible: bool,
    pub(crate) timeouts: RelaySessionTimeouts,
    /// Credentials every client must present; `None` keeps NO-AUTH.
    pub(crate) local_socks_auth: Option<crate::config::LocalSocksAuth>,
}

pub(crate) trait SocksTelemetry {
    fn next_attempt_id(&self) -> u64;

    fn record_target(&self, target: String);

    fn record_handshake_error(&self, error: String);

    /// Per-runtime dial-failure log budget: `Some(suppressed)` when this failure may be
    /// logged. The default logs every failure; `RelayRuntime` rate-limits.
    fn admit_dial_failure_log(&self) -> Option<u64> {
        Some(0)
    }

    fn record_xudp_association_opened(&self) {}

    fn record_xudp_association_closed(&self, _reason: &'static str) {}

    fn record_xudp_uplink(&self, _bytes: usize, _queue_high_water_mark: usize) {}

    fn record_xudp_downlink(&self, _bytes: usize) {}

    fn record_xudp_open_failure(&self) {}

    fn record_xudp_write_failure(&self, _timed_out: bool) {}

    fn record_xudp_read_failure(&self, _timed_out: bool) {}

    /// Fire a quality observation for an upstream TCP connect attempt.
    ///
    /// Default impl is a no-op so existing implementors remain unchanged
    /// until they opt in. `RelayRuntime` overrides this to route into
    /// `RuntimeState::emit_connect_observation`.
    ///
    /// Cancel-safety: synchronous; no `.await` inside.
    fn emit_connect_observation(&self, _obs: TcpConnectObservation) {}

    fn record_confirm_good_passive_stall(
        &self,
        _target: &str,
        _application_bytes_sent: u64,
        _application_response_bytes: u64,
        _profile_catalog_validated: bool,
    ) {
    }
}
