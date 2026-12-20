use super::{ExecutionRuntime, Instant};

impl ExecutionRuntime {
    pub(in crate::engine) fn is_past_deadline(&self) -> bool {
        self.scan_deadline.is_some_and(|d| Instant::now() >= d)
    }

    pub(in crate::engine) fn scan_deadline(&self) -> Option<Instant> {
        self.scan_deadline
    }

    pub(in crate::engine) fn with_stage_budget<T>(
        &mut self,
        deadline: Option<Instant>,
        run: impl FnOnce(&mut Self) -> T,
    ) -> T {
        struct Budget<'a> {
            runtime: &'a mut ExecutionRuntime,
            previous: Option<Instant>,
        }

        impl Drop for Budget<'_> {
            fn drop(&mut self) {
                self.runtime.stage_deadline = self.previous;
            }
        }

        let previous = std::mem::replace(&mut self.stage_deadline, deadline);
        let budget = Budget { runtime: self, previous };
        run(budget.runtime)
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
}
