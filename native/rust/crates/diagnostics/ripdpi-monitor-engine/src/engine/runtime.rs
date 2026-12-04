mod artifacts;
mod cancellation;
mod coordinator;
pub(crate) mod panic_recovery;
mod parallel;
mod plan;
mod progress;
mod stage;
mod state;
mod strategy_progress;

pub(super) use artifacts::RunnerArtifacts;
#[cfg(test)]
pub(super) use cancellation::cancelled_run_summary;
pub(super) use cancellation::publish_cancelled_run;
pub(super) use coordinator::ExecutionCoordinator;
pub(super) use plan::{
    ExecutionPlan, ExecutionStageId, StrategyExecutionPlan, StrategyReportBuilders, StrategyReportInput,
    authenticated_in_path_transport_matches,
};
pub(super) use stage::{CollectedStageOutcome, CollectedStep, ExecutionStageRunner, RunnerOutcome};
pub(super) use state::{ExecutionRuntime, StrategyExecutionState};

#[cfg(test)]
mod tests {
    include!("runtime_tests.rs");
}
