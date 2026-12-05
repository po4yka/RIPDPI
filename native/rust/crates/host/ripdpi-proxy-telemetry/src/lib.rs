#![forbid(unsafe_code)]

mod quality_sink;
mod state;
#[cfg(test)]
mod tests;
mod types;
mod util;

pub use quality_sink::{CompositeProxyTelemetrySink, serialize_proxy_telemetry};
pub use state::ProxyTelemetryState;

pub fn install_recorder() {
    if !ripdpi_telemetry::recorder::install() {
        tracing::warn!("telemetry recorder was not installed");
    }
}
