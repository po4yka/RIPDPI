use std::sync::atomic::AtomicBool;
use std::sync::{Arc, Mutex};
use std::time::Instant;

mod deadlines;
mod stage_tracking;
mod strategy_state;

use crate::types::{ProbeObservation, ProbeResult, ScanReport, SharedState};
pub(in crate::engine) use stage_tracking::StageLedger;
pub(in crate::engine) use strategy_state::StrategyExecutionState;

pub(in crate::engine) struct ExecutionRuntime {
    pub(in crate::engine) shared: Arc<Mutex<SharedState>>,
    pub(in crate::engine) budget: deadlines::ScanBudget,
    pub(in crate::engine) completed_steps: usize,
    pub(in crate::engine) results: Vec<ProbeResult>,
    pub(in crate::engine) observations: Vec<ProbeObservation>,
    pub(in crate::engine) final_report: Option<ScanReport>,
    pub(in crate::engine) strategy: StrategyExecutionState,
    pub(in crate::engine) stages: StageLedger,
}

impl ExecutionRuntime {
    pub(in crate::engine) fn new(
        shared: Arc<Mutex<SharedState>>,
        cancel: Arc<AtomicBool>,
        scan_deadline: Option<Instant>,
    ) -> Self {
        Self {
            shared,
            budget: deadlines::ScanBudget::new(cancel, scan_deadline),
            completed_steps: 0,
            results: Vec::new(),
            observations: Vec::new(),
            final_report: None,
            strategy: StrategyExecutionState::default(),
            stages: StageLedger::default(),
        }
    }

    pub(in crate::engine) fn finish_with_report(&mut self, report: ScanReport) {
        self.final_report = Some(report);
    }

    pub(in crate::engine) fn with_stage_budget<T>(
        &mut self,
        deadline: Option<Instant>,
        run: impl FnOnce(&mut Self) -> T,
    ) -> T {
        struct Stage<'a>(&'a mut ExecutionRuntime, Option<Instant>);
        impl Drop for Stage<'_> {
            fn drop(&mut self) {
                self.0.budget.replace_stage(self.1);
            }
        }

        let previous = self.budget.replace_stage(deadline);
        let stage = Stage(self, previous);
        run(stage.0)
    }
}
