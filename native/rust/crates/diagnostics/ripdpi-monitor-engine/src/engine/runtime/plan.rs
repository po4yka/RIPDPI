use crate::connectivity::ProbeExecutionContext;
use crate::transport::TransportConfig;
use crate::types::ScanRequest;

mod candidate_steps;
mod in_path_transport;
mod snapshot;
mod stage_id;
mod strategy;

pub(in crate::engine) use in_path_transport::authenticated_in_path_transport_matches;
pub(in crate::engine) use stage_id::ExecutionStageId;
pub(in crate::engine) use strategy::{StrategyExecutionPlan, StrategyReportBuilders, StrategyReportInput};

pub(in crate::engine) struct ExecutionPlan {
    pub(in crate::engine) session_id: String,
    pub(in crate::engine) request: ScanRequest,
    pub(in crate::engine) started_at: u64,
    pub(in crate::engine) total_steps: usize,
    pub(in crate::engine) transport: TransportConfig,
    pub(in crate::engine) probe_context: ProbeExecutionContext,
    pub(in crate::engine) stage_order: Vec<ExecutionStageId>,
    pub(in crate::engine) strategy: Option<StrategyExecutionPlan>,
}
