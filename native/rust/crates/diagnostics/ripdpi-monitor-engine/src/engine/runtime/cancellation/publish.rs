use std::sync::{Arc, Mutex};

use crate::connectivity::{push_event, set_report};
use crate::engine::report::{ReportBuildContext, build_report};
use crate::observations::observation_for_probe;
use crate::types::{
    CandidateRuntimeCleanupReceipt, ProbeResult, ScanCompletionKind, ScanReportDisposition, ScanTerminationReason,
    SharedState,
};

use super::super::plan::ExecutionPlan;
use super::super::state::ExecutionRuntime;
use super::progress;

pub(in crate::engine) fn cancelled_run_summary(has_partial_results: bool) -> &'static str {
    if has_partial_results { "Scan completed with partial results" } else { "Scan cancelled" }
}

pub(in crate::engine) fn publish_cancelled_run(
    plan: &ExecutionPlan,
    shared: &Arc<Mutex<SharedState>>,
    mut runtime: ExecutionRuntime,
    captured_reason: Option<ScanTerminationReason>,
    cleanup_receipt: Option<CandidateRuntimeCleanupReceipt>,
) {
    if runtime.strategy.strategy_probe_report.is_none()
        && let Some(input) = plan.strategy_report_input(&runtime.results)
    {
        (input.strategy.reports.prepare)(&input, &mut runtime.strategy);
    }
    let strategy_probe_report = runtime.strategy.strategy_probe_report.take().map(|mut report| {
        report.completion_kind = crate::types::StrategyProbeCompletionKind::PartialResults;
        report
    });
    let has_partial_results =
        !runtime.results.is_empty() || !runtime.observations.is_empty() || strategy_probe_report.is_some();
    let summary = cancelled_run_summary(has_partial_results).to_string();
    let termination_reason = captured_reason.unwrap_or_else(|| {
        if runtime.budget.is_past_deadline() {
            ScanTerminationReason::DeadlineExceeded
        } else {
            ScanTerminationReason::UserCancelled
        }
    });
    let mut report = build_report(
        ReportBuildContext {
            session_id: plan.session_id.clone(),
            request: plan.request.clone(),
            started_at: plan.started_at,
            execution_plan: Some(plan.snapshot(runtime.stages.snapshots())),
        },
        summary,
        runtime.results,
        runtime.observations,
        strategy_probe_report,
        None,
    );
    report.completion_kind =
        if has_partial_results { ScanCompletionKind::PartialResults } else { ScanCompletionKind::Terminated };
    report.termination_reason = Some(termination_reason);
    report.candidate_runtime_cleanup = cleanup_receipt;
    set_report(shared, report);
    push_event(
        shared,
        &plan.session_id,
        &plan.request.profile_id,
        &plan.request.path_mode,
        "engine",
        "warn",
        "Diagnostics cancelled".to_string(),
    );
    progress::publish_cancelled_progress(plan, shared, runtime.completed_steps);
}

impl ExecutionRuntime {
    pub(in crate::engine) fn publish_partial_run_checkpoint(&self, plan: &ExecutionPlan) {
        self.publish_checkpoint(plan, None);
    }

    pub(in crate::engine) fn publish_probe_checkpoint(&self, plan: &ExecutionPlan, probe: ProbeResult) {
        self.publish_checkpoint(plan, Some(probe));
    }

    fn publish_checkpoint(&self, plan: &ExecutionPlan, probe: Option<ProbeResult>) {
        let strategy_report = plan
            .strategy_report_input(&self.results)
            .and_then(|input| (input.strategy.reports.checkpoint)(&input, &self.strategy));
        if probe.is_none() && self.results.is_empty() && self.observations.is_empty() && strategy_report.is_none() {
            return;
        }

        let mut results = self.results.clone();
        let mut observations = self.observations.clone();
        if let Some(probe) = probe {
            observations.extend(observation_for_probe(&probe));
            results.push(probe);
        }
        let mut report = build_report(
            ReportBuildContext {
                session_id: plan.session_id.clone(),
                request: plan.request.clone(),
                started_at: plan.started_at,
                execution_plan: Some(plan.snapshot(self.stages.snapshots())),
            },
            cancelled_run_summary(true).to_string(),
            results,
            observations,
            strategy_report,
            None,
        );
        report.completion_kind = ScanCompletionKind::PartialResults;
        report.report_disposition = ScanReportDisposition::Checkpoint;
        let mut shared = self.shared.lock().unwrap_or_else(std::sync::PoisonError::into_inner);
        shared.checkpoint_report = Some(report);
    }
}
