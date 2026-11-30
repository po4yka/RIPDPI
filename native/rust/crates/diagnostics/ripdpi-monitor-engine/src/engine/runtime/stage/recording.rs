use super::super::artifacts::RunnerArtifacts;
use super::super::plan::ExecutionPlan;
use super::super::state::ExecutionRuntime;
use crate::types::{ProbeResult, ScanPathMode};

/// A single recorded step collected outside of `ExecutionRuntime`, used by the
/// parallel runner path to accumulate results without shared mutable state.
pub(in crate::engine) struct CollectedStep {
    pub(in crate::engine) phase: &'static str,
    pub(in crate::engine) message: String,
    pub(in crate::engine) latest_probe_target: Option<String>,
    pub(in crate::engine) latest_probe_outcome: Option<String>,
    pub(in crate::engine) artifacts: RunnerArtifacts,
}

impl CollectedStep {
    pub(in crate::engine) fn from_probe(
        phase: &'static str,
        message: String,
        probe: ProbeResult,
        source: &str,
        path_mode: &ScanPathMode,
    ) -> Self {
        Self {
            phase,
            latest_probe_target: Some(message.clone()),
            message,
            latest_probe_outcome: Some(probe.outcome.clone()),
            artifacts: RunnerArtifacts::from_probe(probe, source, path_mode),
        }
    }
}

pub(in crate::engine) enum CollectedStageOutcome {
    Completed(Vec<CollectedStep>),
    Cancelled(Vec<CollectedStep>),
}

pub(in crate::engine) fn record_steps(plan: &ExecutionPlan, runtime: &mut ExecutionRuntime, steps: Vec<CollectedStep>) {
    for step in steps {
        runtime.record_step(
            plan,
            step.phase,
            step.message,
            step.latest_probe_target,
            step.latest_probe_outcome,
            None,
            step.artifacts,
        );
    }
}

impl ExecutionRuntime {
    pub(in crate::engine) fn record_stage_budget_skips(
        &mut self,
        plan: &ExecutionPlan,
        phase: &str,
        stage_id: &str,
        count: usize,
    ) {
        for skipped_index in 1..=count {
            let target = format!("{stage_id} stage budget ({skipped_index}/{count})");
            self.record_step(
                plan,
                phase,
                format!("Skipped {target}: stage budget exhausted"),
                Some(target.clone()),
                Some("skipped_by_stage_budget".to_string()),
                None,
                RunnerArtifacts::from_results(
                    vec![ProbeResult {
                        probe_type: stage_id.to_string(),
                        target,
                        outcome: "skipped_by_stage_budget".to_string(),
                        details: Vec::new(),
                    }],
                    "execution_coordinator",
                    "info",
                    "Stage budget exhausted; continuing with the next configured family".to_string(),
                ),
            );
        }
    }
}
