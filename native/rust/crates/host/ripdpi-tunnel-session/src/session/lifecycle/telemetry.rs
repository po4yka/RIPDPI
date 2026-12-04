use std::sync::Arc;

use ripdpi_quality::QualitySample;
use ripdpi_tunnel_core::{Stats, TcpConnectObservation};

use crate::telemetry::TunnelTelemetryState;

pub(crate) fn wire_session_telemetry(stats: &Arc<Stats>, telemetry: &Arc<TunnelTelemetryState>) {
    let dns_histogram = telemetry.dns_histogram.clone();
    stats.callbacks.set_dns_latency_observer(Arc::new(move |ms| dns_histogram.record(ms)));

    let quality_window = telemetry.quality_window.clone();
    stats.callbacks.set_quality_observer(Arc::new(move |obs: TcpConnectObservation| {
        quality_window.record(QualitySample { rtt_ms: obs.rtt_ms, succeeded: obs.succeeded, loss_pct: 0.0 });
    }));

    let quality_window_for_loss = telemetry.quality_window.clone();
    stats.callbacks.set_loss_observer(Arc::new(move |loss_pct| {
        quality_window_for_loss.record_loss(loss_pct);
    }));
}
