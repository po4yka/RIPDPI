//! [`QualityWindowSink`] — producer-side feeder for the process-wide TCP-proxy
//! connection-quality window.
//!
//! This sink turns `ripdpi-proxy-runtime` connect success and failure events
//! into [`QualitySample`]s recorded into a [`QualityWindow`].
//!
//! Sized scope: this slice only wires the producer side. The window
//! snapshot is not yet projected into the proxy `NativeRuntimeSnapshot` —
//! the consumer side is a follow-up slice analogous to the
//! `connectionQuality` field already present in the warp/relay adapters
//! (where the field is `skip_serializing_if = Option::is_none` so an
//! un-installed window remains a no-op on the wire).
//!
//! Why this crate hosts the sink: it already owns the proxy
//! `RuntimeTelemetrySink` ([`ProxyTelemetryState`]), and
//! `ripdpi-android-proxy-adapter` installs both at the
//! `ripdpi-proxy-runtime` startup site. Hosting it in `ripdpi-relay-core` /
//! `ripdpi-warp-core` would push those crates past their
//! `DEPENDENCY_HUB_LIMITS` ceiling and violate their dependency boundary.
//!
//! Composition: [`CompositeProxyTelemetrySink`] wraps the pre-existing
//! [`ProxyTelemetryState`] and the new [`QualityWindowSink`], forwarding
//! every `RuntimeTelemetrySink` callback to both. `EmbeddedProxyControl`
//! only accepts one sink, so composition lives at the call-site rather
//! than the API.

use std::sync::Arc;

use std::sync::LazyLock;

use crate::ProxyTelemetryState;
use ripdpi_quality::{QualitySample, QualityWindow, TransportKind};
use ripdpi_runtime_api::{RuntimeTelemetryEvent, RuntimeTelemetrySink};

/// Process-wide TCP-proxy connection-quality window.
///
/// One window per process is intentional: the rolling histograms aggregate
/// across every proxy session for the MeasurementStrip's "instant 60s" /
/// "series 15min" views. Per-session windows would not survive the session
/// boundary and would defeat the rolling aggregation.
static QUALITY_WINDOW: LazyLock<Arc<QualityWindow>> =
    LazyLock::new(|| Arc::new(QualityWindow::new(TransportKind::TcpProxy)));

/// Returns a clone of the process-wide TCP-proxy `QualityWindow` handle.
///
/// Exposed for future telemetry-snapshot wiring (consumer side); not used
/// by callers today.
#[allow(dead_code)]
pub(crate) fn quality_window() -> Arc<QualityWindow> {
    QUALITY_WINDOW.clone()
}

pub fn serialize_proxy_telemetry<T: serde::Serialize>(snapshot: &T) -> serde_json::Result<String> {
    let mut value = serde_json::to_value(snapshot)?;
    if let Some(quality) = quality_window().snapshot() {
        value["connectionQuality"] = serde_json::to_value(quality)?;
    }
    serde_json::to_string(&value)
}

/// `RuntimeTelemetrySink` that converts upstream-connect events from
/// `ripdpi-proxy-runtime` into [`QualitySample`]s in the process-wide
/// [`QualityWindow`].
///
/// Only two hooks are overridden; every other callback inherits the trait's
/// empty default body so this sink is composable with a primary observer
/// without double-recording unrelated events.
///
/// # Cancel safety
///
/// Both overridden methods are synchronous and contain no `.await`.
/// [`QualityWindow::record`] is itself lock-bounded and synchronous, so a
/// cancellation at any caller site loses at most one sample.
pub(crate) struct QualityWindowSink {
    window: Arc<QualityWindow>,
}

impl QualityWindowSink {
    pub(crate) fn new() -> Self {
        Self { window: QUALITY_WINDOW.clone() }
    }

    /// Test-only constructor that takes an explicit window handle so
    /// parallel tests do not pollute the shared process-wide static.
    #[cfg(test)]
    pub(crate) fn with_window(window: Arc<QualityWindow>) -> Self {
        Self { window }
    }
}

impl RuntimeTelemetrySink for QualityWindowSink {
    fn on_event(&self, event: RuntimeTelemetryEvent<'_>) {
        match event {
            // Success path: only record when the producer measured an RTT.
            // `rtt_ms == None` means the connect path completed without a
            // wall-clock measurement (e.g. cached/synthetic success) — recording
            // those would skew the histogram and the RFC 3550 jitter accumulator.
            RuntimeTelemetryEvent::UpstreamConnected { rtt_ms: Some(rtt_ms), .. } => {
                self.window.record(QualitySample { rtt_ms, succeeded: true, loss_pct: 0.0 });
            }
            RuntimeTelemetryEvent::UpstreamConnectFailed { .. } => {
                // Failure path: increments the loss counter; rtt is undefined for
                // failed connects and is intentionally NOT fed into the histogram.
                self.window.record(QualitySample { rtt_ms: 0, succeeded: false, loss_pct: 0.0 });
            }
            _ => {}
        }
    }
}

/// Composite `RuntimeTelemetrySink` that forwards every callback to two
/// inner sinks: the primary [`ProxyTelemetryState`] (which drives the
/// proxy `NativeRuntimeSnapshot`) and the [`QualityWindowSink`] (which
/// feeds [`QualityWindow`]).
///
/// `EmbeddedProxyControl::new_with_context` only accepts a single
/// `Option<Arc<dyn RuntimeTelemetrySink>>`, so composition at the call
/// site is the minimum-diff way to add a second observer without touching
/// `ripdpi-runtime-api` or `ripdpi-proxy-runtime`.
pub struct CompositeProxyTelemetrySink {
    primary: Arc<ProxyTelemetryState>,
    quality: QualityWindowSink,
}

impl CompositeProxyTelemetrySink {
    pub fn new(primary: Arc<ProxyTelemetryState>) -> Self {
        Self { primary, quality: QualityWindowSink::new() }
    }

    /// Test-only constructor that injects a private `QualityWindow` so
    /// tests do not race on the shared process-wide static.
    #[cfg(test)]
    pub(crate) fn with_quality_window(primary: Arc<ProxyTelemetryState>, window: Arc<QualityWindow>) -> Self {
        Self { primary, quality: QualityWindowSink::with_window(window) }
    }
}

impl RuntimeTelemetrySink for CompositeProxyTelemetrySink {
    fn on_event(&self, event: RuntimeTelemetryEvent<'_>) {
        self.primary.on_event(event);
        self.quality.on_event(event);
    }
}

#[cfg(test)]
mod tests {
    use super::*;
    use crate::ProxyTelemetryState;
    use serde_json::Value;
    use std::io;
    use std::net::{IpAddr, Ipv4Addr, SocketAddr};

    fn test_observer() -> Arc<ProxyTelemetryState> {
        Arc::new(ProxyTelemetryState::new(None))
    }

    // Each test owns its own `QualityWindow` so cargo's default parallel
    // test runner does not race them on the process-wide static. The
    // production wiring still uses `QualityWindowSink::new()` which binds
    // to `QUALITY_WINDOW`.

    #[test]
    fn quality_window_sink_records_successful_connect_with_rtt() {
        let window = Arc::new(QualityWindow::new(TransportKind::TcpProxy));
        let sink = QualityWindowSink::with_window(window.clone());

        let addr = SocketAddr::new(IpAddr::V4(Ipv4Addr::LOCALHOST), 443);
        sink.on_event(RuntimeTelemetryEvent::UpstreamConnected { upstream_addr: addr, rtt_ms: Some(42) });

        let snapshot = window.snapshot().expect("snapshot present after record");
        assert_eq!(snapshot.sample_count, 1, "successful connect with rtt counts as one sample");
        assert!(snapshot.rtt_p50_ms > 0, "p50 should reflect the recorded sample");
        assert!((snapshot.loss_pct - 0.0).abs() < f32::EPSILON, "no failures recorded yet");
    }

    #[test]
    fn quality_window_sink_skips_successful_connect_without_rtt() {
        let window = Arc::new(QualityWindow::new(TransportKind::TcpProxy));
        let sink = QualityWindowSink::with_window(window.clone());

        let addr = SocketAddr::new(IpAddr::V4(Ipv4Addr::LOCALHOST), 443);
        sink.on_event(RuntimeTelemetryEvent::UpstreamConnected { upstream_addr: addr, rtt_ms: None });

        // No sample recorded -> snapshot remains None.
        assert!(window.snapshot().is_none(), "rtt-less success must not produce a sample");
    }

    #[test]
    fn quality_window_sink_records_failed_connect_as_loss() {
        let window = Arc::new(QualityWindow::new(TransportKind::TcpProxy));
        let sink = QualityWindowSink::with_window(window.clone());

        let addr = SocketAddr::new(IpAddr::V4(Ipv4Addr::LOCALHOST), 443);
        sink.on_event(RuntimeTelemetryEvent::UpstreamConnectFailed {
            addr,
            rtt_ms: 1_500,
            kind: io::ErrorKind::ConnectionRefused,
        });

        let snapshot = window.snapshot().expect("snapshot present after failure");
        assert_eq!(snapshot.sample_count, 0, "failed connect must not enter the histogram");
        assert!((snapshot.loss_pct - 100.0).abs() < f32::EPSILON, "single failure is 100% loss");
    }

    #[test]
    fn composite_sink_forwards_connect_events_to_quality_window() {
        let window = Arc::new(QualityWindow::new(TransportKind::TcpProxy));
        let composite = CompositeProxyTelemetrySink::with_quality_window(test_observer(), window.clone());

        let addr = SocketAddr::new(IpAddr::V4(Ipv4Addr::LOCALHOST), 443);
        composite.on_event(RuntimeTelemetryEvent::UpstreamConnected { upstream_addr: addr, rtt_ms: Some(17) });
        composite.on_event(RuntimeTelemetryEvent::UpstreamConnectFailed {
            addr,
            rtt_ms: 500,
            kind: io::ErrorKind::TimedOut,
        });

        let snapshot = window.snapshot().expect("snapshot present after composite");
        assert_eq!(snapshot.sample_count, 1, "one successful rtt sample landed in the histogram");
        assert!(snapshot.loss_pct > 0.0, "one failure recorded as loss");
    }

    #[test]
    fn quality_window_accessor_returns_global_static() {
        // Sanity guard for the `quality_window()` accessor: production
        // call sites must reach the same handle as `QualityWindowSink::new()`.
        let a = quality_window();
        let b = quality_window();
        assert!(Arc::ptr_eq(&a, &b), "quality_window() must return the shared static handle");
    }

    #[test]
    fn proxy_telemetry_serialization_projects_quality_window() {
        quality_window().reset();
        quality_window().record(QualitySample { rtt_ms: 42, succeeded: true, loss_pct: 0.0 });

        let json = serialize_proxy_telemetry(&serde_json::json!({"source": "proxy"})).expect("serialize telemetry");
        let value: Value = serde_json::from_str(&json).expect("valid json");

        assert_eq!(value["connectionQuality"]["transportKind"], "tcp_proxy");
        assert_eq!(value["connectionQuality"]["sampleCount"], 1);
        assert_eq!(value["connectionQuality"]["rttP50Ms"], 42);
        quality_window().reset();
    }
}
