mod failure;

use std::sync::Arc;

use rustls::client::danger::ServerCertVerifier;

use crate::candidates::StrategyCandidateSpec;
use crate::execution::{DefaultStrategyLaneExecutor, StrategyLaneExecutor};
use crate::types::{DomainTarget, ProbeResult, StrategyProbeProgressLane};

use super::super::super::super::runtime::{ExecutionPlan, ExecutionRuntime, RunnerArtifacts};
use super::super::support::{publish_strategy_probe_candidate_started, strategy_probe_live_progress_with_targets};

pub(super) struct BaselineRun<'a> {
    pub(super) spec: &'a StrategyCandidateSpec,
    pub(super) results: Vec<ProbeResult>,
    pub(super) hostfake_family_succeeded: bool,
}

pub(super) fn run_baseline_candidate<'a>(
    lane_executor: &DefaultStrategyLaneExecutor,
    phase: &'static str,
    plan: &ExecutionPlan,
    runtime: &mut ExecutionRuntime,
    domain_targets: &[DomainTarget],
    tcp_specs: &'a [StrategyCandidateSpec],
    tls_verifier: Option<&Arc<dyn ServerCertVerifier>>,
) -> Option<BaselineRun<'a>> {
    let strategy_plan = plan.strategy.as_ref().expect("strategy plan");
    let baseline_spec = tcp_specs.first().expect("tcp candidate");
    publish_strategy_probe_candidate_started(
        runtime,
        plan,
        phase,
        StrategyProbeProgressLane::Tcp,
        1,
        plan.strategy_candidate_steps().0,
        baseline_spec.id,
        baseline_spec.label,
        format!("Testing TCP candidate {}", baseline_spec.label),
    );
    let baseline_execution = lane_executor.execute_tcp_candidate(
        baseline_spec,
        domain_targets,
        strategy_plan.runtime_context.as_ref(),
        strategy_plan.probe_seed,
        tls_verifier,
        plan.request.diagnostic_tls_keylog_path.as_deref(),
        &runtime.budget.cancellation_handle(),
    );
    if baseline_execution.cancelled {
        return None;
    }

    let baseline_results =
        failure::classify_baseline(plan, runtime, phase, baseline_spec.label, baseline_execution.results.clone());
    let summary = baseline_execution.summary;
    let hostfake_family_succeeded = summary.family == "hostfake" && summary.succeeded_targets == summary.total_targets;
    let outcome = summary.outcome.clone();
    let progress = strategy_probe_live_progress_with_targets(
        StrategyProbeProgressLane::Tcp,
        1,
        plan.strategy_candidate_steps().0,
        baseline_spec.id,
        baseline_spec.label,
        summary.succeeded_targets,
        summary.total_targets,
    );
    runtime.strategy.tcp_candidates.push(summary);
    runtime.record_step(
        plan,
        phase,
        format!("Tested {}", baseline_spec.label),
        Some(baseline_spec.label.to_string()),
        Some(outcome),
        Some(progress),
        RunnerArtifacts::from_results(
            baseline_results,
            "strategy_probe",
            if runtime.strategy.baseline_failure.is_some() { "warn" } else { "info" },
            format!("Testing TCP candidate {}", baseline_spec.label),
        ),
    );

    Some(BaselineRun { spec: baseline_spec, results: baseline_execution.results, hostfake_family_succeeded })
}
