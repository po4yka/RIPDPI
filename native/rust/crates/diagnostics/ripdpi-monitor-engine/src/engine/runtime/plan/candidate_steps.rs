use crate::types::ProbeResult;

use super::ExecutionPlan;
use super::strategy::StrategyReportInput;

impl ExecutionPlan {
    pub(in crate::engine) fn strategy_candidate_steps(&self) -> (usize, usize) {
        self.strategy.as_ref().map_or((0, 0), |strategy| strategy.candidate_steps(&self.request))
    }

    pub(in crate::engine) fn strategy_report_input<'a>(
        &'a self,
        results: &'a [ProbeResult],
    ) -> Option<StrategyReportInput<'a>> {
        self.strategy.as_ref().map(|strategy| StrategyReportInput {
            strategy,
            request: &self.request,
            transport: &self.transport,
            results,
            planned_candidates: strategy.candidate_steps(&self.request),
        })
    }
}
