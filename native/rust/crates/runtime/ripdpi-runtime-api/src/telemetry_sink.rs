//! Contract port — **stable** public API.
//!
//! [`RuntimeTelemetrySink`] is implemented outside this crate (by the CLI, the
//! Android telemetry adapter, and test harnesses) and consumed by the runtime
//! through a trait object, so the runtime never depends on a concrete
//! telemetry backend. The `ClassifiedFailure` parameter is reused from
//! `ripdpi-failure-classifier` by design — see the crate-level docs.
//!
//! [`RuntimeTelemetryEvent`] is `#[non_exhaustive]`, so adding a new
//! observation point here is a non-breaking change for existing sinks.

use std::io;
use std::net::SocketAddr;

use ripdpi_failure_classifier::ClassifiedFailure;
use ripdpi_runtime_decision_ports::snapshots::RuntimeDecisionSnapshot;

#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub enum ListenerAddress {
    Tcp(SocketAddr),
    Unix,
}

impl std::fmt::Display for ListenerAddress {
    fn fmt(&self, f: &mut std::fmt::Formatter<'_>) -> std::fmt::Result {
        match self {
            Self::Tcp(addr) => addr.fmt(f),
            Self::Unix => f.write_str("unix"),
        }
    }
}

/// One observation from a running proxy, handed to
/// [`RuntimeTelemetrySink::on_event`]. Each variant names one observation
/// point; a sink matches the variants it cares about and ignores the rest.
#[derive(Debug, Clone, Copy)]
#[non_exhaustive]
pub enum RuntimeTelemetryEvent<'a> {
    ListenerStarted {
        bind_addr: ListenerAddress,
        max_clients: usize,
        group_count: usize,
    },
    ListenerStopped,
    ClientAccepted,
    ClientFinished,
    ClientError(&'a io::Error),
    ClientSlotExhausted,
    RouteSelected {
        target: SocketAddr,
        group_index: usize,
        host: Option<&'a str>,
        phase: &'static str,
    },
    FailureClassified {
        target: SocketAddr,
        failure: &'a ClassifiedFailure,
        host: Option<&'a str>,
    },
    UpstreamConnected {
        upstream_addr: SocketAddr,
        rtt_ms: Option<u64>,
    },
    /// An upstream TCP connect attempt **failed**.
    ///
    /// `rtt_ms` is the wall-clock time from connect-start to the error arm
    /// (i.e. `Instant::now().duration_since(started).as_millis()` measured at
    /// the producer site); `kind` is the [`io::ErrorKind`] that classified
    /// the failure. The sink does NOT receive the underlying `io::Error`
    /// itself — only the categorical kind — so that no host / address /
    /// errno-string leaks into sinks that re-emit at lower trust levels.
    ///
    /// Cancel-safety: the caller emits synchronously between `Instant::now()`
    /// capture and the error return — no `.await` is interposed.
    UpstreamConnectFailed {
        addr: SocketAddr,
        rtt_ms: u64,
        kind: io::ErrorKind,
    },
    /// An outbound TCP socket has been created for the proxy data plane,
    /// before any connect/protect outcome is known.
    ///
    /// The sink receives no fd, endpoint, host, or raw error details. Consumers
    /// that need owner-specific evidence count this as a socket-creation
    /// attempt boundary only.
    UpstreamSocketCreated,
    /// The proxy data plane is about to ask the platform protect layer to
    /// protect a newly-created outbound TCP socket.
    ///
    /// This event intentionally carries no fd/path/endpoint. It is emitted only
    /// when the proxy owner passed a protect path and therefore requested
    /// protection for that socket.
    UpstreamProtectAttempted,
    /// The proxy data plane's requested socket protection succeeded.
    UpstreamProtectSucceeded,
    /// Requested socket protection was denied by policy/permission.
    UpstreamProtectRejected,
    /// Requested socket protection failed for an operational reason other
    /// than policy rejection.
    UpstreamProtectError,
    /// Application payload bytes from the accepted client have been
    /// committed to the upstream TCP socket.
    ///
    /// Counts exclude SOCKS/HTTP proxy handshake bytes and upstream-SOCKS
    /// control handshake bytes. They include exactly the byte count the desync
    /// sender reports as committed to the real upstream write path; fake/desync
    /// overhead is excluded when the sender can distinguish it.
    UpstreamApplicationBytesForwarded {
        bytes: u64,
        epoch_ms: u64,
    },
    /// Application payload for user-visible traffic totals, TCP and UDP:
    /// `sent` went to the upstream and `received` went to the client.
    ApplicationTraffic {
        sent: u64,
        received: u64,
    },
    /// The first upstream response was received for a TLS connection,
    /// measuring the round-trip for the ClientHello -> ServerHello exchange.
    /// Only emitted when the first outbound request starts with a TLS record byte (0x16).
    TlsHandshakeCompleted {
        target: SocketAddr,
        latency_ms: u64,
    },
    RouteAdvanced {
        target: SocketAddr,
        from_group: usize,
        to_group: usize,
        trigger: u32,
        host: Option<&'a str>,
    },
    AdaptiveOverride {
        target: SocketAddr,
        group_index: usize,
        trigger_mask: u32,
        failure_class: &'static str,
        host: Option<&'a str>,
        reason: &'static str,
    },
    RetryPaced {
        target: SocketAddr,
        group_index: usize,
        reason: &'static str,
        backoff_ms: u64,
    },
    MorphHintApplied {
        target: SocketAddr,
        policy_id: &'a str,
        family: &'a str,
    },
    MorphRollback {
        target: SocketAddr,
        policy_id: &'a str,
        reason: &'a str,
    },
    HostAutolearnState {
        enabled: bool,
        learned_host_count: usize,
        penalized_host_count: usize,
        blocked_host_count: usize,
        last_block_signal: Option<&'a str>,
        last_block_provider: Option<&'a str>,
    },
    HostAutolearnEvent {
        action: &'static str,
        host: Option<&'a str>,
        group_index: Option<usize>,
    },
    /// A connection target is identified as a known Telegram DC.
    /// Fired for all Telegram IP connections, regardless of WS tunnel config.
    TelegramDcDetected {
        target: SocketAddr,
        dc: u8,
    },
    /// The runtime escalates from desync to WS tunnel (fallback mode).
    WsTunnelEscalation {
        target: SocketAddr,
        dc: u8,
        success: bool,
    },
    /// A WS-tunnel handshake succeeded with the fake-SNI cover active (TLS
    /// certificate verification disabled). Fires only on the fake-SNI path,
    /// so the cumulative counter is a deploy-time signal that insecure-SNI
    /// connections are actually being established.
    WsTunnelFakeSniActive {
        target: SocketAddr,
        dc: u8,
    },
    QuicMigrationStatus {
        target: SocketAddr,
        status: &'static str,
        reason: &'static str,
    },
    DirectPathLearningSignal {
        authority: &'a str,
        ip_set_digest: &'a str,
        event: &'static str,
        strategy_family: Option<&'a str>,
        app_scope: Option<&'a str>,
    },
    /// Emitted once per runtime construction with the
    /// [`RuntimeDecisionSnapshot`] the `RuntimeDecisionEngine` produced
    /// from the current config / context / network-scope inputs. Sinks may
    /// project it into structured telemetry, dump for debug, or ignore.
    ///
    /// No `schemaVersion` is bumped: the snapshot is the runtime's
    /// per-feature view of `ProxyRuntimeContext` (whose wire shape is
    /// owned by `ripdpi-proxy-config`) and carries no schema-versioned
    /// fields of its own.
    RuntimeDecisionSnapshot(&'a RuntimeDecisionSnapshot),
}

/// Per-event telemetry port for a running proxy.
///
/// The runtime reports every observation through [`Self::on_event`]; see the
/// module docs for the stability contract.
pub trait RuntimeTelemetrySink: Send + Sync {
    fn on_event(&self, event: RuntimeTelemetryEvent<'_>);
}
