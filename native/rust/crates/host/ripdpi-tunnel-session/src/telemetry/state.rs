use std::sync::Arc;
use std::sync::atomic::{AtomicBool, AtomicU64};

use arc_swap::ArcSwapOption;
use ripdpi_quality::QualityWindow;
use ripdpi_telemetry::LatencyHistogram;

use crate::config::TunnelLogContext;

mod init;

pub(crate) struct TunnelTelemetryState {
    pub(crate) session_id: String,
    pub(crate) log_scope: String,
    pub(crate) log_context: Option<TunnelLogContext>,
    pub(crate) running: AtomicBool,
    pub(crate) total_sessions: AtomicU64,
    pub(crate) total_errors: AtomicU64,
    pub(crate) upstream_address: ArcSwapOption<String>,
    pub(crate) last_error: ArcSwapOption<String>,
    pub(crate) relay_dns_route: ArcSwapOption<String>,
    pub(crate) relay_dns_fail_closed: AtomicBool,
    pub(crate) dns_histogram: LatencyHistogram,
    pub(crate) quality_window: Arc<QualityWindow>,
}

impl TunnelTelemetryState {
    pub(crate) fn log_scope(&self) -> &str {
        &self.log_scope
    }
}
