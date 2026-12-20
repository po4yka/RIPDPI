use ripdpi_desync::AdaptivePlannerHints;

use crate::strategy_evolver::{LearningContext, StrategyEvolver, StrategyExperiment};

impl StrategyEvolver {
    /// Returns unexpired pending experiment hints without mutating state.
    pub fn peek_hints(&self) -> Option<AdaptivePlannerHints> {
        if !self.enabled || self.expired_experiment_age_ms(self.monotonic_now_ms()).is_some() {
            return None;
        }
        self.current_experiment.as_ref().map(StrategyExperiment::hints)
    }

    /// Returns adaptive hints if the evolver wants to override the default planner.
    ///
    /// When `Some` is returned, the caller should use these hints **instead of**
    /// per-flow adaptive hints from [`crate::adaptive_tuning::AdaptivePlannerResolver`].
    pub fn suggest_hints(&mut self) -> Option<AdaptivePlannerHints> {
        if !self.enabled {
            return None;
        }

        let now_ms = self.monotonic_now_ms();
        self.drop_expired_experiment(now_ms);

        if let Some(ref attempt) = self.current_experiment {
            let hints = attempt.hints();
            tracing::debug!(
                combo = ?attempt.combo,
                hints = ?hints,
                "strategy evolution reused pending combo, overriding per-flow adaptive tuning",
            );
            return Some(hints);
        }

        let attempt = self.choose_experiment(now_ms);
        let hints = attempt.hints();
        self.current_experiment = Some(attempt);
        Some(hints)
    }

    /// Select an independent experiment without retaining a session-wide slot.
    pub fn start_experiment(&mut self, context: LearningContext) -> Option<StrategyExperiment> {
        self.set_learning_context(context);
        self.current_experiment = None;
        self.enabled.then(|| self.choose_experiment(self.monotonic_now_ms()))
    }

    fn choose_experiment(&mut self, now_ms: u64) -> StrategyExperiment {
        let combo = self.select_next_combo(now_ms);
        tracing::debug!(
            combo = ?combo,
            hints = ?combo.to_hints(),
            context = ?self.current_learning_context,
            "strategy evolution selected combo, overriding per-flow adaptive tuning",
        );
        StrategyExperiment::new(combo, self.current_learning_context.clone(), now_ms)
    }
}
