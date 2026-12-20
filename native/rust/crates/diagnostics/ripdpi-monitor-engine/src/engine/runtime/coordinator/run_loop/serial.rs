use std::collections::HashSet;
use std::sync::Arc;

use rustls::client::danger::ServerCertVerifier;

use crate::engine::runtime::coordinator::stage_budget::stage_budget_deadline;
use crate::engine::runtime::stage::record_stage_budget_skips;
use crate::engine::runtime::{ExecutionPlan, ExecutionRuntime, ExecutionStageId, RunnerOutcome};

use super::super::ExecutionCoordinator;

impl ExecutionCoordinator {
    pub(super) fn run_serial_stage(
        &self,
        plan: &ExecutionPlan,
        runtime: &mut ExecutionRuntime,
        tls_verifier: Option<&Arc<dyn ServerCertVerifier>>,
        stage_index: usize,
        stage: &ExecutionStageId,
    ) -> RunnerOutcome {
        let Some(runner) = self.runners.get(stage) else {
            return RunnerOutcome::Completed;
        };
        if runtime.budget.is_cancelled() || runtime.budget.is_past_deadline() {
            self.record_deadline_skips(plan, runtime, &plan.stage_order[stage_index..], &HashSet::new());
            runtime.publish_partial_run_checkpoint(plan);
            return RunnerOutcome::Cancelled;
        }
        if runner.total_steps(plan) == 0 {
            return RunnerOutcome::Completed;
        }
        let completed_before_stage = runtime.completed_steps;
        let planned_stage_steps = runner.total_steps(plan);
        runtime.stages.begin_stage(stage.as_str(), planned_stage_steps);
        let deadline = stage_budget_deadline(plan, &self.runners, stage, runtime);
        let (outcome, stage_exhausted) = runtime.with_stage_budget(deadline, |runtime| {
            let outcome = runner.run(plan, runtime, tls_verifier);
            (outcome, runtime.budget.stage_budget_exhausted())
        });
        let outcome = match outcome {
            RunnerOutcome::Cancelled if stage_exhausted => {
                runtime.strategy.stage_interrupted = true;
                record_stage_budget_skips(
                    plan,
                    runtime,
                    runner.phase(),
                    stage.as_str(),
                    planned_stage_steps.saturating_sub(runtime.completed_steps - completed_before_stage),
                );
                RunnerOutcome::Completed
            }
            RunnerOutcome::Cancelled => {
                if runtime.budget.is_past_deadline() && !runtime.budget.is_cancelled() {
                    runtime.stages.record_active_global_deadline_skips(
                        planned_stage_steps.saturating_sub(runtime.completed_steps - completed_before_stage),
                    );
                    self.record_deadline_skips(plan, runtime, &plan.stage_order[stage_index + 1..], &HashSet::new());
                }
                runtime.publish_partial_run_checkpoint(plan);
                RunnerOutcome::Cancelled
            }
            outcome => outcome,
        };
        runtime.stages.finish_stage();
        outcome
    }
}
