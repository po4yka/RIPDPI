use crate::strategy_evolver::StrategyEvolver;

impl StrategyEvolver {
    pub(in crate::strategy_evolver) fn expired_experiment_age_ms(&self, now_ms: u64) -> Option<u64> {
        self.expired_experiment_age(self.current_experiment_started_ms?, now_ms)
    }

    pub(in crate::strategy_evolver) fn drop_expired_experiment(&mut self, now_ms: u64) {
        let Some(elapsed_ms) = self.expired_experiment_age_ms(now_ms) else {
            return;
        };

        let dropped = self.current_experiment.take();
        self.current_experiment_context = None;
        self.current_experiment_family = None;
        self.current_experiment_started_ms = None;
        tracing::debug!(
            combo = ?dropped,
            elapsed_ms,
            ttl_ms = self.experiment_ttl_ms,
            "strategy evolution dropped experiment due to TTL expiry",
        );
    }
}
