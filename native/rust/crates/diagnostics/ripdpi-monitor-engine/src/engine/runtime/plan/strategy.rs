use ripdpi_proxy_config::{ProxyRuntimeContext, ProxyUiConfig};

use crate::candidates::StrategyProbeSuite;
use crate::engine::runtime::state::ExecutionRuntime;
use crate::types::StrategyProbeReport;
use crate::util::STRATEGY_PROBE_SUITE_FULL_MATRIX_V1;

use super::ExecutionPlan;

#[derive(Clone, Copy)]
pub(in crate::engine) struct StrategyReportBuilders {
    pub(in crate::engine) checkpoint: fn(&ExecutionPlan, &ExecutionRuntime) -> Option<StrategyProbeReport>,
    pub(in crate::engine) prepare: fn(&ExecutionPlan, &mut ExecutionRuntime) -> bool,
}

pub(in crate::engine) struct StrategyExecutionPlan {
    pub(in crate::engine) suite_id: String,
    pub(in crate::engine) base_config: ProxyUiConfig,
    pub(in crate::engine) runtime_context: Option<ProxyRuntimeContext>,
    pub(in crate::engine) suite: StrategyProbeSuite,
    pub(in crate::engine) probe_seed: u64,
    pub(in crate::engine) max_candidates: Option<usize>,
    pub(in crate::engine) reports: StrategyReportBuilders,
}

impl StrategyExecutionPlan {
    pub(in crate::engine) fn is_exhaustive(&self) -> bool {
        self.suite_id == STRATEGY_PROBE_SUITE_FULL_MATRIX_V1 && self.max_candidates.is_none()
    }
}
