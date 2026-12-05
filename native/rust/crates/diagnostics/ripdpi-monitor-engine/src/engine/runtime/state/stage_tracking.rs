use std::time::Instant;

use ripdpi_diagnostics_contracts::types::ExecutionStageSnapshot;

#[derive(Default)]
pub(in crate::engine) struct StageLedger {
    deadline: Option<Instant>,
    active: Option<usize>,
    executions: Vec<ExecutionStageSnapshot>,
}

impl StageLedger {
    pub(in crate::engine) fn begin_stage(&mut self, stage_id: &str, planned_steps: usize) {
        self.executions.push(ExecutionStageSnapshot {
            stage_id: stage_id.to_string(),
            planned_steps,
            executed_steps: 0,
            skipped_by_stage_budget_steps: 0,
            skipped_by_global_deadline_steps: 0,
            candidate_ids_omitted_by_cap: Vec::new(),
        });
        self.active = Some(self.executions.len() - 1);
    }

    pub(in crate::engine) fn finish_stage(&mut self) {
        self.active = None;
    }

    pub(in crate::engine) fn record_global_deadline_stage(&mut self, stage_id: &str, planned_steps: usize) {
        self.executions.push(ExecutionStageSnapshot {
            stage_id: stage_id.to_string(),
            planned_steps,
            executed_steps: 0,
            skipped_by_stage_budget_steps: 0,
            skipped_by_global_deadline_steps: planned_steps,
            candidate_ids_omitted_by_cap: Vec::new(),
        });
    }

    pub(in crate::engine) fn record_active_global_deadline_skips(&mut self, skipped_steps: usize) {
        if let Some(stage) = self.active_stage() {
            stage.skipped_by_global_deadline_steps += skipped_steps;
        }
    }

    pub(in crate::engine) fn record_stage_step(&mut self, skipped_by_stage_budget: bool) {
        if let Some(stage) = self.active_stage() {
            if skipped_by_stage_budget {
                stage.skipped_by_stage_budget_steps += 1;
            } else {
                stage.executed_steps += 1;
            }
        }
    }

    pub(in crate::engine) fn record_candidate_cap_omissions(&mut self, candidate_ids: Vec<String>) {
        if let Some(stage) = self.active_stage() {
            stage.candidate_ids_omitted_by_cap = candidate_ids;
        }
    }

    pub(in crate::engine) fn snapshots(&self) -> Vec<ExecutionStageSnapshot> {
        self.executions.clone()
    }

    pub(in crate::engine) fn set_deadline(&mut self, deadline: Option<Instant>) {
        self.deadline = deadline;
    }

    pub(in crate::engine) fn deadline(&self) -> Option<Instant> {
        self.deadline
    }

    pub(in crate::engine) fn is_past_deadline(&self) -> bool {
        self.deadline.is_some_and(|deadline| Instant::now() >= deadline)
    }

    fn active_stage(&mut self) -> Option<&mut ExecutionStageSnapshot> {
        self.active.and_then(|index| self.executions.get_mut(index))
    }
}
