use std::collections::BTreeMap;
use std::time::Instant;

use crate::engine::runtime::{ExecutionPlan, ExecutionRuntime, ExecutionStageId, ExecutionStageRunner};

pub(super) fn stage_budget_deadline(
    plan: &ExecutionPlan,
    runners: &BTreeMap<ExecutionStageId, Box<dyn ExecutionStageRunner + Send + Sync>>,
    current_stage: &ExecutionStageId,
    runtime: &ExecutionRuntime,
) -> Option<Instant> {
    let global_deadline = runtime.budget.scan_deadline()?;
    let remaining_stages = plan
        .stage_order
        .iter()
        .skip_while(|stage| *stage != current_stage)
        .filter(|stage| runners.get(*stage).is_some_and(|runner| runner.total_steps(plan) > 0))
        .count();
    let now = Instant::now();
    let remaining = global_deadline.checked_duration_since(now)?;
    let stage_count = u32::try_from(remaining_stages.max(1)).unwrap_or(u32::MAX);
    Some(now + remaining / stage_count)
}
