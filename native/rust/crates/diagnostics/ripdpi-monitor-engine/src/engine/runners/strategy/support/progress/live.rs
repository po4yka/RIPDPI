use crate::engine::runtime::{ExecutionPlan, ExecutionRuntime, RunnerArtifacts};
use crate::types::{StrategyProbeLiveProgress, StrategyProbeProgressLane};

pub(in crate::engine::runners::strategy) fn strategy_probe_live_progress_with_targets(
    lane: StrategyProbeProgressLane,
    candidate_index: usize,
    candidate_total: usize,
    candidate_id: &str,
    candidate_label: &str,
    succeeded_targets: usize,
    total_targets: usize,
) -> StrategyProbeLiveProgress {
    StrategyProbeLiveProgress {
        lane,
        candidate_index,
        candidate_total,
        candidate_id: candidate_id.to_string(),
        candidate_label: candidate_label.to_string(),
        succeeded_targets,
        total_targets,
    }
}

#[expect(clippy::too_many_arguments, reason = "candidate progress events carry the full probe identity")]
pub(in crate::engine::runners::strategy) fn publish_strategy_probe_candidate_started(
    runtime: &ExecutionRuntime,
    plan: &ExecutionPlan,
    phase: &str,
    lane: StrategyProbeProgressLane,
    candidate_index: usize,
    candidate_total: usize,
    candidate_id: &str,
    candidate_label: &str,
    message: String,
) {
    runtime.publish_progress(
        plan,
        phase,
        runtime.completed_steps,
        message,
        Some(candidate_label.to_string()),
        None,
        Some(strategy_probe_live_progress_with_targets(
            lane,
            candidate_index,
            candidate_total,
            candidate_id,
            candidate_label,
            0,
            0,
        )),
    );
}

#[expect(clippy::too_many_arguments, reason = "candidate progress events carry the full probe identity")]
pub(in crate::engine::runners::strategy) fn record_skipped_strategy_probe_candidate(
    runtime: &mut ExecutionRuntime,
    plan: &ExecutionPlan,
    phase: &str,
    lane: StrategyProbeProgressLane,
    candidate_index: usize,
    candidate_total: usize,
    candidate_id: &str,
    candidate_label: &str,
    latest_probe_outcome: Option<String>,
    message: String,
) {
    runtime.record_step(
        plan,
        phase,
        message,
        Some(candidate_label.to_string()),
        latest_probe_outcome,
        Some(strategy_probe_live_progress_with_targets(
            lane,
            candidate_index,
            candidate_total,
            candidate_id,
            candidate_label,
            0,
            0,
        )),
        RunnerArtifacts::empty(),
    );
}
