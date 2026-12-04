#![forbid(unsafe_code)]

mod adaptive;
mod autolearn;
mod direct_path;
mod events;
mod lifecycle;
mod observer;
mod quality_sink;
mod routing;
mod snapshot;
mod state;
#[cfg(test)]
mod tests;
mod types;
mod util;

pub use observer::ProxyTelemetryObserver;
pub use quality_sink::{CompositeProxyTelemetrySink, serialize_proxy_telemetry};
pub use state::ProxyTelemetryState;

pub fn install_recorder() {
    if !ripdpi_telemetry::recorder::install() {
        tracing::warn!("telemetry recorder was not installed");
    }
}
