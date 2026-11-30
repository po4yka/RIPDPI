use std::sync::Arc;

use rustls::client::danger::ServerCertVerifier;

use super::super::plan::ExecutionPlan;
use super::super::state::ExecutionRuntime;
use super::recording::{CollectedStageOutcome, record_steps};
use super::{ExecutionStageRunner, RunnerOutcome};

pub(super) fn run<Runner: ExecutionStageRunner + ?Sized>(
    runner: &Runner,
    plan: &ExecutionPlan,
    runtime: &mut ExecutionRuntime,
    tls_verifier: Option<&Arc<dyn ServerCertVerifier>>,
) -> RunnerOutcome {
    let deadline = runtime.stage_deadline().or_else(|| runtime.scan_deadline());
    let collected = ripdpi_diagnostics_contracts::util::with_scan_io_deadline(deadline, || {
        runner.run_collecting(plan, runtime.cancel_token(), tls_verifier)
    });
    record_collected_outcome(plan, runtime, collected)
}

fn record_collected_outcome(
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
