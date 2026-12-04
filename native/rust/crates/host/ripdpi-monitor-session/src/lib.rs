#![forbid(unsafe_code)]

mod platform_bridge;

use std::sync::Arc;

use ripdpi_monitor_engine::MonitorSession;
use ripdpi_monitor_proxy_runtime::ProductionCandidateRuntimeLauncher;
use ripdpi_ws_tunnel::TelegramWsTransport;

use platform_bridge::NativeLogPlatformBridge;

pub fn new_monitor_session() -> MonitorSession {
    MonitorSession::with_platform_bridge_and_candidate_runtime_launcher(
        Arc::new(NativeLogPlatformBridge),
        Arc::new(ProductionCandidateRuntimeLauncher::new(Arc::new(TelegramWsTransport))),
    )
}
