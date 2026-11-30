mod confirm_good;
pub(crate) mod defaults;
mod execution_plan;
mod field_failure_stage;
mod observation;
mod request;
mod scan;
mod strategy;
mod target;

pub use confirm_good::*;
pub use execution_plan::*;
pub use field_failure_stage::*;
pub use observation::*;
pub use request::*;
pub use scan::*;
pub use strategy::*;
pub use target::*;

#[derive(Default)]
pub struct SharedState {
    pub progress: Option<ScanProgress>,
    pub report: Option<ScanReport>,
    pub checkpoint_report: Option<ScanReport>,
    pub log_context: Option<ripdpi_proxy_config::ProxyLogContext>,
    /// Current session id after it crosses the terminal publication barrier.
    pub terminal_session_id: Option<String>,
}
