use ripdpi_proxy_config::{ProxyRuntimeContext, ProxyUiConfig};

use crate::candidates::StrategyProbeSuite;
use crate::engine::runtime::state::StrategyExecutionState;
use crate::transport::TransportConfig;
use crate::types::{ProbeResult, ScanRequest, StrategyProbeReport};
use crate::util::STRATEGY_PROBE_SUITE_FULL_MATRIX_V1;

pub(in crate::engine) struct StrategyReportInput<'a> {
    pub(in crate::engine) strategy: &'a StrategyExecutionPlan,
    pub(in crate::engine) request: &'a ScanRequest,
    pub(in crate::engine) transport: &'a TransportConfig,
    pub(in crate::engine) results: &'a [ProbeResult],
    pub(in crate::engine) planned_candidates: (usize, usize),
}

#[derive(Clone, Copy)]
pub(in crate::engine) struct StrategyReportBuilders {
    pub(in crate::engine) checkpoint:
        fn(&StrategyReportInput<'_>, &StrategyExecutionState) -> Option<StrategyProbeReport>,
    pub(in crate::engine) prepare: fn(&StrategyReportInput<'_>, &mut StrategyExecutionState) -> bool,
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
    pub(in crate::engine) fn candidate_steps(&self, request: &ScanRequest) -> (usize, usize) {
        let cap = self.max_candidates.unwrap_or(usize::MAX);
        (
            if request.domain_targets.is_empty() { 0 } else { self.suite.tcp_candidates.len().min(cap) },
            if request.quic_targets.is_empty() { 0 } else { self.suite.quic_candidates.len().min(cap) },
        )
    }

    pub(in crate::engine) fn is_exhaustive(&self) -> bool {
        self.suite_id == STRATEGY_PROBE_SUITE_FULL_MATRIX_V1 && self.max_candidates.is_none()
    }
}
