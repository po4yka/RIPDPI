use crate::strategy_evolver::{StrategyEvolver, StrategyExperiment};

impl StrategyEvolver {
    pub(in crate::strategy_evolver) fn expired_experiment_age_ms(&self, now_ms: u64) -> Option<u64> {
        self.current_experiment.as_ref()?.expired_age(now_ms, self.experiment_ttl_ms)
    }

    pub(in crate::strategy_evolver) fn drop_expired_experiment(&mut self, now_ms: u64) {
        let Some(elapsed_ms) = self.expired_experiment_age_ms(now_ms) else {
            return;
        };

        let dropped = self.current_experiment.take();
        tracing::debug!(
            combo = ?dropped.map(|attempt| attempt.combo),
            elapsed_ms,
            ttl_ms = self.experiment_ttl_ms,
            "strategy evolution dropped experiment due to TTL expiry",
        );
    }

    pub fn experiment_expired(&self, experiment: &StrategyExperiment) -> bool {
        experiment.expired_age(self.monotonic_now_ms(), self.experiment_ttl_ms).is_some()
    }

    pub fn note_experiment_answered(&self, experiment: &mut StrategyExperiment) {
        experiment.note_answered(self.monotonic_now_ms());
    }
}
