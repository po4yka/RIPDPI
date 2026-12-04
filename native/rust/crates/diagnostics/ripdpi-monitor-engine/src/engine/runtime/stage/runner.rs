use super::super::plan::ExecutionPlan;
use super::super::state::ExecutionRuntime;
use super::RunnerOutcome;
use super::recording::{CollectedStageOutcome, record_steps};

pub(super) fn record_collected_outcome(
    plan: &ExecutionPlan,
    runtime: &mut ExecutionRuntime,
    outcome: CollectedStageOutcome,
) -> RunnerOutcome {
    match outcome {
        CollectedStageOutcome::Completed(steps) => {
            record_steps(plan, runtime, steps);
            RunnerOutcome::Completed
        }
        CollectedStageOutcome::Cancelled(steps) => {
            record_steps(plan, runtime, steps);
            RunnerOutcome::Cancelled
        }
    }
}
