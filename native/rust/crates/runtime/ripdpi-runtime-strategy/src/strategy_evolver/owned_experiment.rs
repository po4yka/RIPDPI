use ripdpi_desync::AdaptivePlannerHints;

use super::types::StrategyFamily;
use super::{LearningContext, LearningTransportKind, StrategyCombo};

/// A selected combo with the context and clock of its own outbound attempt.
/// This value is consumed once by feedback, or dropped without a reward.
#[derive(Debug)]
pub struct StrategyExperiment {
    pub(super) combo: StrategyCombo,
    pub(super) context: LearningContext,
    pub(super) family: StrategyFamily,
    pub(super) started_ms: u64,
    // The TTL bounds the wait for an answer. A relay can report its outcome much later.
    answered_ms: Option<u64>,
}

impl StrategyExperiment {
    pub(super) fn new(combo: StrategyCombo, context: LearningContext, started_ms: u64) -> Self {
        Self { family: combo.family(), combo, context, started_ms, answered_ms: None }
    }

    pub(super) fn expired_age(&self, now_ms: u64, ttl_ms: u64) -> Option<u64> {
        let elapsed = self.answered_ms.unwrap_or(now_ms).saturating_sub(self.started_ms);
        (ttl_ms != 0 && elapsed >= ttl_ms).then_some(elapsed)
    }

    pub(super) fn note_answered(&mut self, now_ms: u64) {
        self.answered_ms.get_or_insert(now_ms);
    }

    /// Planner hints selected for this attempt.
    pub fn hints(&self) -> AdaptivePlannerHints {
        self.combo.to_hints()
    }

    /// Continuations retain the first send's classification. Their network,
    /// capabilities and transport must still match.
    pub fn matches_continuation(&self, mut current: LearningContext) -> bool {
        if (self.context.transport == LearningTransportKind::Tcp) != (current.transport == LearningTransportKind::Tcp) {
            return false;
        }
        current.target_bucket = self.context.target_bucket;
        current.alpn_class = self.context.alpn_class;
        current.ech_capable = self.context.ech_capable;
        current.transport = self.context.transport;
        current == self.context
    }

    /// The learning context which selected this attempt.
    pub fn context(&self) -> &LearningContext {
        &self.context
    }
}
