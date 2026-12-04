mod counters;
mod dht;
mod dns;
mod observer;
mod snapshot;
mod time;

use std::collections::VecDeque;
use std::sync::atomic::{AtomicBool, AtomicU64};
use std::sync::{Arc, Mutex};

pub use snapshot::DnsStatsSnapshot;
pub use snapshot::TunForwardingEvidenceSnapshot;

#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub(crate) enum SplitDnsDecisionKind {
    ProxyEncrypted,
    /// A direct-plane query answered with SERVFAIL (no underlay lease, or the underlay
    /// exchange failed); it never falls back to the proxy plane.
    DirectFailClosed,
    Block,
}

#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub(crate) enum TunFault {
    ReadError,
    WriteError,
    ParseFailure,
    PolicyDrop,
    InterceptorDrop,
    QueueDrop,
}

#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub(crate) enum DirectDnsOutcome {
    Answered,
    Stale,
}

/// Observation emitted on every SOCKS5-connect attempt.
///
/// `rtt_ms` is wall-clock time from the start of `socks5::connect` to either
/// its successful return or the error arm. Cancel-safety: callers must
/// measure with `Instant::now()` BEFORE any `.await` and emit synchronously
/// after the await resolves; never put an `.await` between the `Instant`
/// capture and the observer invocation.
#[derive(Debug, Clone, Copy)]
pub struct TcpConnectObservation {
    pub rtt_ms: u64,
    pub succeeded: bool,
}

/// Synchronous packet-flow observer. Invoked once per packet at the
/// TUN drain (inbound from kernel -> userspace) and TUN flush
/// (outbound from userspace -> kernel) boundaries of `io_loop_task`.
///
/// MUST be synchronous (no `.await`, no I/O) -- the io_loop hot path
/// invokes this on every packet. The PCAP capture-set implementation
/// in `ripdpi-tunnel-session` uses a lock-free `ArrayQueue::push` that
/// returns immediately when the queue is full.
///
/// Cancel-safety: synchronous, no `.await` between invocations and
/// continuation. Cannot introduce cancel-safety issues into
/// `io_loop_task`.
pub trait PacketObserver: Send + Sync {
    /// Called when a packet was read from the TUN (inbound to the
    /// userspace TCP/UDP stack).
    fn on_inbound(&self, packet: &[u8]);

    /// Called when a packet is about to be written to the TUN
    /// (outbound from the userspace stack back to the kernel).
    fn on_outbound(&self, packet: &[u8]);
}

/// Per-tunnel traffic and DNS counters.
///
/// Atomic counters use `Relaxed` ordering because the values are read only for
/// reporting; string fields are protected by `Mutex` for best-effort snapshots.
#[derive(Default)]
pub struct Stats {
    pub tun: TunCounters,
    pub dns: DnsStats,
    pub dht: DhtTriggers,
    pub packets: PacketTap,
    pub callbacks: TelemetryCallbacks,
}

#[derive(Default)]
pub struct TunCounters {
    pub(crate) socks_payload_returns: AtomicU64,
    pub tx_packets: AtomicU64,
    pub tx_bytes: AtomicU64,
    pub rx_packets: AtomicU64,
    pub rx_bytes: AtomicU64,
    pub tun_read_errors: AtomicU64,
    pub tun_write_errors: AtomicU64,
    pub tun_parse_failures: AtomicU64,
    pub tun_policy_drops: AtomicU64,
    pub tun_interceptor_drops: AtomicU64,
    pub tun_queue_drops: AtomicU64,
    pub first_tun_write_at_epoch_ms: AtomicU64,
    pub last_tun_write_at_epoch_ms: AtomicU64,
    /// ICMPv4/ICMPv6 packets classified at the TUN ingress boundary before
    /// UID-policy admission or drop.
    pub icmp_ingress_packets: AtomicU64,
}

pub struct DnsStats {
    pub dns_queries_total: AtomicU64,
    pub dns_cache_hits: AtomicU64,
    pub dns_cache_misses: AtomicU64,
    pub dns_failures_total: AtomicU64,
    pub(crate) dns_resolver_failures_total: AtomicU64,
    pub split_dns_proxy_decisions: AtomicU64,
    /// Counts [`SplitDnsDecisionKind::DirectFailClosed`]: fail-closed SERVFAILs, not proxy fallbacks.
    /// The exported name is kept for the telemetry contract.
    pub split_dns_direct_fallback_decisions: AtomicU64,
    pub split_dns_block_decisions: AtomicU64,
    direct_dns_successes: AtomicU64,
    direct_dns_stale_responses: AtomicU64,
    pub last_split_dns_coverage_reason: Mutex<Option<String>>,
    pub last_dns_host: Mutex<Option<String>>,
    pub last_dns_error: Mutex<Option<String>>,
    pub last_host: Mutex<Option<String>>,
    pub resolver_endpoint: Mutex<Option<String>>,
    pub resolver_latency_ms: Mutex<Option<u64>>,
    pub resolver_latency_window: Mutex<VecDeque<u64>>,
    pub resolver_fallback_active: AtomicU64,
    pub resolver_fallback_reason: Mutex<Option<String>>,
}

#[derive(Default)]
pub struct DhtTriggers {
    pub dht_trigger_observations: AtomicU64,
    pub last_dht_trigger_endpoint: Mutex<Option<String>>,
    pub last_dht_trigger_at_ms: AtomicU64,
}

#[derive(Default)]
pub struct PacketTap {
    /// Optional synchronous packet observer. Invoked on every packet
    /// at the TUN drain (inbound) and TUN flush (outbound) boundaries
    /// of `io_loop_task`. Wired from the JNI layer in
    /// `ripdpi-tunnel-session` to feed `PcapCaptureSet`.
    ///
    /// The per-packet hot path (`on_inbound` /
    /// `on_outbound`) gates this `Mutex` behind
    /// [`Self::packet_observer_present`] so the common (no PCAP capture
    /// active) case takes NO lock per packet -- only a `Relaxed` atomic
    /// load. The lock is acquired only when an observer is actually
    /// installed.
    pub packet_observer: Mutex<Option<Arc<dyn PacketObserver>>>,
    /// Fast-path presence flag for [`Self::packet_observer`]. Set to
    /// `true` while holding the `packet_observer` lock whenever an
    /// observer is installed, cleared when removed. The per-packet
    /// notify helpers check this atomic FIRST and skip the `Mutex`
    /// lock entirely when it reads `false` -- the overwhelmingly
    /// common case on the io_loop hot path.
    ///
    /// `Relaxed` ordering is sufficient: the flag is a hint, never a
    /// gate for data published through other memory. When it transitions
    /// `false -> true` the `PacketTap::set` writer also publishes the
    /// `Arc` under the `Mutex`, whose `lock()` provides the acquire/release
    /// happens-before edge for the observer pointer itself. A momentarily
    /// stale `false` read simply drops one packet from the capture (which
    /// `PcapCaptureSet` already tolerates via its lossy `ArrayQueue`); a
    /// stale `true` read just takes the lock and re-checks the `Option`.
    pub packet_observer_present: AtomicBool,
}

#[derive(Default)]
pub struct TelemetryCallbacks {
    /// Optional callback invoked with the latency (ms) on each successful DNS
    /// resolution. Kept in an `Arc<dyn Fn>` so callers can cheaply clone a
    /// handle and share it with external histogram state without requiring
    /// ripdpi-tunnel-core to depend on any telemetry crate.
    pub dns_latency_observer: Mutex<Option<Arc<dyn Fn(u64) + Send + Sync>>>,
    /// Optional callback invoked on every SOCKS5-connect attempt (both
    /// success and failure). Kept in an `Arc<dyn Fn>` for the same reason
    /// as `dns_latency_observer`: ripdpi-tunnel-core stays observer-pattern-
    /// agnostic and does not depend on any telemetry/quality crate.
    pub quality_observer: Mutex<Option<Arc<dyn Fn(TcpConnectObservation) + Send + Sync>>>,
    /// Optional callback invoked every `LOSS_EMIT_INTERVAL` loop iterations
    /// with the current TCP-retransmit-derived loss percentage (0.0..=100.0).
    /// Kept in an `Arc<dyn Fn>` for the same reason as other observers:
    /// ripdpi-tunnel-core stays observer-pattern-agnostic.
    pub loss_observer: Mutex<Option<Arc<dyn Fn(f32) + Send + Sync>>>,
}

impl Default for DnsStats {
    fn default() -> Self {
        Self {
            dns_queries_total: AtomicU64::new(0),
            dns_cache_hits: AtomicU64::new(0),
            dns_cache_misses: AtomicU64::new(0),
            dns_failures_total: AtomicU64::new(0),
            dns_resolver_failures_total: AtomicU64::new(0),
            split_dns_proxy_decisions: AtomicU64::new(0),
            split_dns_direct_fallback_decisions: AtomicU64::new(0),
            split_dns_block_decisions: AtomicU64::new(0),
            direct_dns_successes: AtomicU64::new(0),
            direct_dns_stale_responses: AtomicU64::new(0),
            last_split_dns_coverage_reason: Mutex::new(None),
            last_dns_host: Mutex::new(None),
            last_dns_error: Mutex::new(None),
            last_host: Mutex::new(None),
            resolver_endpoint: Mutex::new(None),
            resolver_latency_ms: Mutex::new(None),
            resolver_latency_window: Mutex::new(VecDeque::with_capacity(dns::RESOLVER_LATENCY_WINDOW_CAPACITY)),
            resolver_fallback_active: AtomicU64::new(0),
            resolver_fallback_reason: Mutex::new(None),
        }
    }
}

impl Stats {
    pub fn new() -> Self {
        Self::default()
    }

    pub fn record_dns_success(
        &self,
        host: &str,
        cache_hits: u64,
        cache_misses: u64,
        resolver_endpoint: Option<&str>,
        resolver_latency_ms: Option<u64>,
    ) {
        self.dns.record_success(host, cache_hits, cache_misses, resolver_endpoint, resolver_latency_ms);
        if let Some(latency_ms) = resolver_latency_ms {
            self.callbacks.notify_dns_latency(latency_ms);
        }
    }

    pub fn dns_snapshot(&self) -> DnsStatsSnapshot {
        let mut snapshot = self.dns.snapshot();
        self.dht.fill_snapshot(&mut snapshot);
        snapshot
    }
}

impl TunCounters {
    pub(crate) fn record_read(&self, bytes: usize) {
        // Ordering: packet/byte totals are independent telemetry counters.
        self.tx_packets.fetch_add(1, std::sync::atomic::Ordering::Relaxed);
        self.tx_bytes.fetch_add(bytes as u64, std::sync::atomic::Ordering::Relaxed);
    }

    pub(crate) fn record_write(&self, bytes: usize) {
        // Ordering: write packet count is the publish point for the timestamp
        // fields. Snapshot readers load it with Acquire, which preserves the
        // `count > 0 => first/last timestamp present` invariant without adding
        // a hot-path mutex. Byte totals remain independent telemetry counters.
        let now = time::now_ms();
        let _ = self.first_tun_write_at_epoch_ms.compare_exchange(
            0,
            now,
            std::sync::atomic::Ordering::Release,
            std::sync::atomic::Ordering::Relaxed,
        );
        self.last_tun_write_at_epoch_ms.fetch_max(now, std::sync::atomic::Ordering::Release);
        self.rx_bytes.fetch_add(bytes as u64, std::sync::atomic::Ordering::Relaxed);
        self.rx_packets.fetch_add(1, std::sync::atomic::Ordering::Release);
    }

    pub(crate) fn record_fault(&self, fault: TunFault) {
        let counter = match fault {
            TunFault::ReadError => &self.tun_read_errors,
            TunFault::WriteError => &self.tun_write_errors,
            TunFault::ParseFailure => &self.tun_parse_failures,
            TunFault::PolicyDrop => &self.tun_policy_drops,
            TunFault::InterceptorDrop => &self.tun_interceptor_drops,
            TunFault::QueueDrop => &self.tun_queue_drops,
        };
        // Ordering: independent telemetry counter, no synchronization needed.
        counter.fetch_add(1, std::sync::atomic::Ordering::Relaxed);
    }

    pub(crate) fn record_icmp_ingress(&self) {
        // Ordering: independent telemetry counter, no synchronization needed.
        self.icmp_ingress_packets.fetch_add(1, std::sync::atomic::Ordering::Relaxed);
    }

    pub(crate) fn record_socks_payload_return(&self) {
        // Ordering: independent telemetry counter, no synchronization needed.
        self.socks_payload_returns.fetch_add(1, std::sync::atomic::Ordering::Relaxed);
    }

    pub fn icmp_ingress_packets(&self) -> u64 {
        self.icmp_ingress_packets.load(std::sync::atomic::Ordering::Relaxed)
    }
}

impl DnsStats {
    pub(crate) fn record_split_decision(&self, kind: SplitDnsDecisionKind, reason: Option<&str>) {
        let counter = match kind {
            SplitDnsDecisionKind::ProxyEncrypted => &self.split_dns_proxy_decisions,
            SplitDnsDecisionKind::DirectFailClosed => &self.split_dns_direct_fallback_decisions,
            SplitDnsDecisionKind::Block => {
                self.dns_queries_total.fetch_add(1, std::sync::atomic::Ordering::Relaxed);
                &self.split_dns_block_decisions
            }
        };
        counter.fetch_add(1, std::sync::atomic::Ordering::Relaxed);
        if let (Some(reason), Ok(mut target)) = (reason, self.last_split_dns_coverage_reason.lock()) {
            *target = Some(reason.to_string());
        }
    }

    pub(crate) fn record_resolver_failure(&self) {
        self.dns_resolver_failures_total.fetch_add(1, std::sync::atomic::Ordering::Relaxed);
    }

    pub(crate) fn record_response_failure(&self, error: &str) {
        self.dns_failures_total.fetch_add(1, std::sync::atomic::Ordering::Relaxed);
        if let Ok(mut target) = self.last_dns_error.lock() {
            *target = Some(error.to_string());
        }
    }

    pub(crate) fn record_direct_outcome(&self, outcome: DirectDnsOutcome) {
        let counter = match outcome {
            DirectDnsOutcome::Answered => &self.direct_dns_successes,
            DirectDnsOutcome::Stale => &self.direct_dns_stale_responses,
        };
        counter.fetch_add(1, std::sync::atomic::Ordering::Relaxed);
    }

    #[cfg(test)]
    pub(crate) fn direct_dns_outcomes(&self) -> (u64, u64) {
        (
            self.direct_dns_successes.load(std::sync::atomic::Ordering::Relaxed),
            self.direct_dns_stale_responses.load(std::sync::atomic::Ordering::Relaxed),
        )
    }
}

#[cfg(test)]
mod tests {
    use std::net::{IpAddr, Ipv4Addr, SocketAddr};
    use std::sync::atomic::{AtomicUsize, Ordering};
    use std::sync::{Arc, Mutex};

    use super::{DnsStatsSnapshot, PacketObserver, Stats};

    #[test]
    fn u08_stats_counters_increment() {
        let stats = Stats::new();

        stats.tun.tx_packets.fetch_add(1, Ordering::Relaxed);
        stats.tun.tx_bytes.fetch_add(100, Ordering::Relaxed);
        stats.tun.tx_packets.fetch_add(1, Ordering::Relaxed);
        stats.tun.tx_bytes.fetch_add(200, Ordering::Relaxed);
        stats.tun.rx_packets.fetch_add(1, Ordering::Relaxed);
        stats.tun.rx_bytes.fetch_add(150, Ordering::Relaxed);

        let (tx_pkts, tx_bytes, rx_pkts, rx_bytes) = stats.tun.totals();
        assert_eq!(tx_pkts, 2);
        assert_eq!(tx_bytes, 300);
        assert_eq!(rx_pkts, 1);
        assert_eq!(rx_bytes, 150);
    }

    #[test]
    fn stats_start_at_zero() {
        let stats = Stats::new();
        assert_eq!(stats.tun.totals(), (0, 0, 0, 0));
        assert_eq!(stats.dns_snapshot(), DnsStatsSnapshot::default());
        assert_eq!(stats.tun.forwarding_evidence(), super::TunForwardingEvidenceSnapshot::default());
    }

    #[test]
    fn tun_forwarding_evidence_records_counts_drops_and_tun_write_times() {
        let stats = Stats::new();

        stats.tun.record_read(64);
        stats.tun.record_fault(super::TunFault::ReadError);
        stats.tun.record_fault(super::TunFault::ParseFailure);
        stats.tun.record_fault(super::TunFault::PolicyDrop);
        stats.tun.record_fault(super::TunFault::InterceptorDrop);
        stats.tun.record_fault(super::TunFault::QueueDrop);
        stats.tun.record_fault(super::TunFault::WriteError);
        stats.tun.record_write(48);
        stats.tun.record_write(52);

        let snapshot = stats.tun.forwarding_evidence();
        assert_eq!(snapshot.tun_read_packets, 1);
        assert_eq!(snapshot.tun_read_bytes, 64);
        assert_eq!(snapshot.tun_write_packets, 2);
        assert_eq!(snapshot.tun_write_bytes, 100);
        assert_eq!(snapshot.tun_read_errors, 1);
        assert_eq!(snapshot.tun_write_errors, 1);
        assert_eq!(snapshot.tun_parse_failures, 1);
        assert_eq!(snapshot.tun_policy_drops, 1);
        assert_eq!(snapshot.tun_interceptor_drops, 1);
        assert_eq!(snapshot.tun_queue_drops, 1);
        assert!(snapshot.first_tun_write_at_epoch_ms.is_some());
        assert!(snapshot.last_tun_write_at_epoch_ms >= snapshot.first_tun_write_at_epoch_ms);
    }

    #[test]
    fn tun_write_timestamp_snapshot_invariant_survives_concurrent_polling() {
        let stats = Arc::new(Stats::new());
        let writer_stats = Arc::clone(&stats);
        let writer = std::thread::spawn(move || {
            for _ in 0..10_000 {
                writer_stats.tun.record_write(1);
            }
        });

        while !writer.is_finished() {
            let snapshot = stats.tun.forwarding_evidence();
            if snapshot.tun_write_packets > 0 {
                let first =
                    snapshot.first_tun_write_at_epoch_ms.expect("write count publishes first TUN-write timestamp");
                let last = snapshot.last_tun_write_at_epoch_ms.expect("write count publishes last TUN-write timestamp");
                assert!(last >= first, "last TUN-write timestamp must be nondecreasing");
            }
            std::thread::yield_now();
        }
        writer.join().expect("writer thread");

        let snapshot = stats.tun.forwarding_evidence();
        assert_eq!(snapshot.tun_write_packets, 10_000);
        let first = snapshot.first_tun_write_at_epoch_ms.expect("first TUN-write timestamp");
        let last = snapshot.last_tun_write_at_epoch_ms.expect("last TUN-write timestamp");
        assert!(last >= first);
    }

    #[test]
    fn dns_stats_record_success_and_failure() {
        let stats = Stats::new();
        stats.record_dns_success("fixture.test", 1, 2, Some("https://dns.example/dns-query"), Some(42));
        stats.dns.record_last_host(Some("fixture.test"));
        stats.dns.record_failure(Some("fixture.test"), "boom", Some("https://dns.example/dns-query"));
        stats.dns.configure_resolver_fallback(true, Some("temporary override"));

        let snapshot = stats.dns_snapshot();
        assert_eq!(snapshot.dns_queries_total, 2);
        assert_eq!(snapshot.dns_cache_hits, 1);
        assert_eq!(snapshot.dns_cache_misses, 2);
        assert_eq!(snapshot.dns_failures_total, 1);
        assert_eq!(snapshot.last_dns_host.as_deref(), Some("fixture.test"));
        assert_eq!(snapshot.last_dns_error.as_deref(), Some("boom"));
        assert_eq!(snapshot.last_host.as_deref(), Some("fixture.test"));
        assert_eq!(snapshot.resolver_endpoint.as_deref(), Some("https://dns.example/dns-query"));
        assert_eq!(snapshot.resolver_latency_ms, Some(42));
        assert_eq!(snapshot.resolver_latency_avg_ms, Some(42));
        assert!(snapshot.resolver_fallback_active);
        assert_eq!(snapshot.resolver_fallback_reason.as_deref(), Some("temporary override"));
    }

    #[test]
    fn split_dns_decisions_have_redacted_bounded_counters() {
        let stats = Stats::new();
        stats.dns.record_split_decision(super::SplitDnsDecisionKind::ProxyEncrypted, None);
        stats.dns.record_split_decision(super::SplitDnsDecisionKind::DirectFailClosed, Some("direct_plane_unbound"));
        stats.dns.record_split_decision(super::SplitDnsDecisionKind::Block, None);

        let snapshot = stats.dns_snapshot();
        assert_eq!(snapshot.split_dns_proxy_decisions, 1);
        assert_eq!(snapshot.split_dns_direct_fallback_decisions, 1);
        assert_eq!(snapshot.split_dns_block_decisions, 1);
        assert_eq!(snapshot.dns_queries_total, 1, "only local BLOCK counts immediately");
        assert_eq!(snapshot.last_split_dns_coverage_reason.as_deref(), Some("direct_plane_unbound"));
    }

    #[test]
    fn dht_trigger_stats_record_matching_cidr_destinations() {
        let stats = Stats::new();

        stats.dht.record_destination(SocketAddr::new(IpAddr::V4(Ipv4Addr::new(134, 195, 198, 23)), 6881));
        stats.dht.record_destination(SocketAddr::new(IpAddr::V4(Ipv4Addr::new(62, 210, 12, 77)), 49000));

        let snapshot = stats.dns_snapshot();
        assert_eq!(snapshot.dht_trigger_observations, 2);
        assert_eq!(snapshot.last_dht_trigger_endpoint.as_deref(), Some("62.210.12.77:49000"));
        assert!(snapshot.last_dht_trigger_at_ms.is_some());
    }

    #[test]
    fn dht_trigger_stats_ignore_non_matching_destinations() {
        let stats = Stats::new();

        stats.dht.record_destination(SocketAddr::new(IpAddr::V4(Ipv4Addr::new(8, 8, 8, 8)), 6881));
        stats.dht.record_destination(SocketAddr::new(IpAddr::V6(std::net::Ipv6Addr::LOCALHOST), 6881));

        let snapshot = stats.dns_snapshot();
        assert_eq!(snapshot.dht_trigger_observations, 0);
        assert!(snapshot.last_dht_trigger_endpoint.is_none());
        assert!(snapshot.last_dht_trigger_at_ms.is_none());
    }

    // PacketObserver: synchronous packet-flow observer wired into io_loop
    // drain/flush phases. Tests verify (a) no observer is a safe no-op,
    // (b) installed observer receives every packet, and (c) replacing the
    // observer routes subsequent invocations to the new one.

    struct RecordingObserver(Arc<Mutex<Vec<Vec<u8>>>>);
    impl PacketObserver for RecordingObserver {
        fn on_inbound(&self, packet: &[u8]) {
            self.0.lock().expect("recorder lock").push(packet.to_vec());
        }
        fn on_outbound(&self, _packet: &[u8]) {}
    }

    struct CountingObserver(Arc<AtomicUsize>);
    impl PacketObserver for CountingObserver {
        fn on_inbound(&self, _packet: &[u8]) {
            self.0.fetch_add(1, Ordering::Relaxed);
        }
        fn on_outbound(&self, _packet: &[u8]) {}
    }

    #[test]
    fn no_packet_observer_is_noop() {
        let stats = Stats::default();
        stats.packets.on_inbound(b"hello");
        stats.packets.on_outbound(b"world");
        // No panic, no observer set — fine.
    }

    #[test]
    fn set_packet_observer_then_inbound_is_called() {
        let stats = Stats::default();
        let captured: Arc<Mutex<Vec<Vec<u8>>>> = Arc::new(Mutex::new(Vec::new()));
        stats.packets.set(Arc::new(RecordingObserver(Arc::clone(&captured))));

        stats.packets.on_inbound(b"hello");
        stats.packets.on_inbound(b"world");

        let recorded = captured.lock().expect("recorder lock");
        assert_eq!(recorded.len(), 2);
        assert_eq!(&recorded[0], b"hello");
        assert_eq!(&recorded[1], b"world");
    }

    #[test]
    fn replacing_observer_replaces_callbacks() {
        let stats = Stats::default();
        let count_a = Arc::new(AtomicUsize::new(0));
        let count_b = Arc::new(AtomicUsize::new(0));

        stats.packets.set(Arc::new(CountingObserver(Arc::clone(&count_a))));
        stats.packets.on_inbound(b"a");
        stats.packets.set(Arc::new(CountingObserver(Arc::clone(&count_b))));
        stats.packets.on_inbound(b"b");

        assert_eq!(count_a.load(Ordering::Relaxed), 1);
        assert_eq!(count_b.load(Ordering::Relaxed), 1);
    }

    #[test]
    fn clearing_packet_observer_stops_callbacks() {
        let stats = Stats::default();
        let count = Arc::new(AtomicUsize::new(0));
        stats.packets.set(Arc::new(CountingObserver(Arc::clone(&count))));
        stats.packets.on_inbound(b"before");

        stats.packets.clear();
        stats.packets.on_inbound(b"after");

        assert_eq!(count.load(Ordering::Relaxed), 1);
        assert!(!stats.packets.packet_observer_present.load(Ordering::Relaxed));
    }
}
