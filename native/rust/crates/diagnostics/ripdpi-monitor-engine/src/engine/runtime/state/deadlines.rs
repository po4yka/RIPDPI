use std::sync::Arc;
use std::sync::atomic::{AtomicBool, Ordering};
use std::time::Instant;

pub(in crate::engine) struct ScanBudget {
    cancel: Arc<AtomicBool>,
    scan_deadline: Option<Instant>,
    stage_deadline: Option<Instant>,
}

impl ScanBudget {
    pub(super) fn new(cancel: Arc<AtomicBool>, scan_deadline: Option<Instant>) -> Self {
        Self { cancel, scan_deadline, stage_deadline: None }
    }

    pub(in crate::engine) fn is_cancelled(&self) -> bool {
        self.cancel.load(Ordering::Acquire)
    }

    pub(in crate::engine) fn cancellation_handle(&self) -> Arc<AtomicBool> {
        Arc::clone(&self.cancel)
    }

    pub(in crate::engine) fn is_past_deadline(&self) -> bool {
        self.scan_deadline.is_some_and(|d| Instant::now() >= d)
    }

    pub(in crate::engine) fn scan_deadline(&self) -> Option<Instant> {
        self.scan_deadline
    }

    pub(in crate::engine) fn effective_deadline(&self) -> Option<Instant> {
        self.scan_deadline.into_iter().chain(self.stage_deadline).min()
    }

    pub(in crate::engine) fn stage_interrupted(&self) -> bool {
        self.is_cancelled() || self.effective_deadline().is_some_and(|deadline| Instant::now() >= deadline)
    }

    pub(in crate::engine) fn stage_budget_exhausted(&self) -> bool {
        let now = Instant::now();
        !self.is_cancelled()
            && self.stage_deadline.is_some_and(|deadline| now >= deadline)
            && self.scan_deadline.is_none_or(|deadline| now < deadline)
    }

    pub(super) fn replace_stage(&mut self, deadline: Option<Instant>) -> Option<Instant> {
        std::mem::replace(&mut self.stage_deadline, deadline)
    }
}
