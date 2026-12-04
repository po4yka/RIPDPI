use std::sync::Arc;
use std::sync::atomic::{AtomicBool, AtomicU64};

use arc_swap::ArcSwapOption;
use ripdpi_quality::QualityWindow;
use ripdpi_telemetry::LatencyHistogram;

use crate::config::TunnelLogContext;

mod event;
mod events;
mod logging;
mod snapshot;
mod state;
#[cfg(test)]
mod tests;
mod time;
mod types;

#[cfg(test)]
pub(crate) use types::NativeRuntimeSnapshot;

pub(crate) struct TunnelTelemetryState {
    session_id: String,
    log_scope: String,
    log_context: Option<TunnelLogContext>,
    running: AtomicBool,
    total_sessions: AtomicU64,
    total_errors: AtomicU64,
    upstream_address: ArcSwapOption<String>,
    last_error: ArcSwapOption<String>,
    relay_dns_route: ArcSwapOption<String>,
    relay_dns_fail_closed: AtomicBool,
    dns_histogram: LatencyHistogram,
    quality_window: Arc<QualityWindow>,
}
