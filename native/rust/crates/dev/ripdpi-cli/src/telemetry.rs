use std::sync::atomic::{AtomicU64, Ordering};

use ripdpi_runtime_api::{RuntimeTelemetryEvent, RuntimeTelemetrySink};

pub struct TracingTelemetrySink {
    total_sessions: AtomicU64,
    total_errors: AtomicU64,
}

impl TracingTelemetrySink {
    pub fn new() -> Self {
        Self { total_sessions: AtomicU64::new(0), total_errors: AtomicU64::new(0) }
    }

    pub fn print_summary(&self) {
        let sessions = self.total_sessions.load(Ordering::Relaxed);
        let errors = self.total_errors.load(Ordering::Relaxed);
        tracing::info!(sessions, errors, "proxy shutdown complete");
    }
}

impl RuntimeTelemetrySink for TracingTelemetrySink {
    fn on_event(&self, event: RuntimeTelemetryEvent<'_>) {
        match event {
            RuntimeTelemetryEvent::ListenerStarted { bind_addr, max_clients, group_count } => {
                tracing::info!(%bind_addr, max_clients, group_count, "listener started");
            }
            RuntimeTelemetryEvent::ListenerStopped => tracing::info!("listener stopped"),
            RuntimeTelemetryEvent::ClientAccepted => {
                self.total_sessions.fetch_add(1, Ordering::Relaxed);
            }
            RuntimeTelemetryEvent::ClientError(error) => {
                self.total_errors.fetch_add(1, Ordering::Relaxed);
                tracing::warn!(%error, "client error");
            }
            RuntimeTelemetryEvent::RouteSelected { target, group_index, host, phase } => {
                tracing::debug!(%target, group_index, host, phase, "route selected");
            }
            RuntimeTelemetryEvent::FailureClassified { target, failure, host } => {
                self.total_errors.fetch_add(1, Ordering::Relaxed);
                tracing::warn!(%target, class = failure.class.as_str(), host, "failure classified");
            }
            RuntimeTelemetryEvent::RouteAdvanced { target, from_group, to_group, trigger, host } => {
                tracing::info!(%target, from_group, to_group, trigger, host, "route advanced");
            }
            RuntimeTelemetryEvent::HostAutolearnState {
                enabled,
                learned_host_count: learned,
                penalized_host_count: penalized,
                blocked_host_count: blocked,
                last_block_signal,
                last_block_provider,
            } => {
                tracing::debug!(
                    enabled,
                    learned,
                    penalized,
                    blocked,
                    last_block_signal,
                    last_block_provider,
                    "autolearn state"
                );
            }
            RuntimeTelemetryEvent::HostAutolearnEvent { action, host, group_index: group } => {
                tracing::debug!(action, host, group, "autolearn event");
            }
            _ => {}
        }
    }
}
