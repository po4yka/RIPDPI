use ripdpi_failure_classifier::BlockSignal;

use crate::runtime_policy::types::LearnedHostRecord;
use crate::runtime_policy::{BLOCK_CONFIRMATION_WINDOW_MS, BLOCKED_HOST_TTL_MS, RuntimePolicy};

impl LearnedHostRecord {
    pub(super) fn ensure_host_order(&mut self, group_index: usize) {
        if !self.preferred_groups.contains(&group_index) {
            self.preferred_groups.push(group_index);
        }
    }

    pub(super) fn promote_group(&mut self, group_index: usize) {
        self.preferred_groups.retain(|current| *current != group_index);
        self.preferred_groups.insert(0, group_index);
    }

    pub(super) fn host_has_active_penalty(&self, now_ms: u64) -> bool {
        self.group_stats.values().any(|stats| stats.penalty_until_ms > now_ms)
    }

    pub(in crate::runtime_policy) fn host_has_active_block(&self, now_ms: u64) -> bool {
        self.blocked_until_ms.is_some_and(|value| value > now_ms)
    }

    pub(in crate::runtime_policy) fn record_has_learned_winner(&self) -> bool {
        self.group_stats.values().any(|stats| stats.success_count > 0)
    }

    pub(in crate::runtime_policy) fn host_penalty_active_for_group(&self, group_index: usize, now_ms: u64) -> bool {
        self.group_stats.get(&group_index).is_some_and(|stats| stats.penalty_until_ms > now_ms)
    }

    pub(super) fn refresh_block_metadata(&mut self, now_ms: u64, signal: BlockSignal, provider: Option<String>) {
        self.blocked_until_ms = Some(now_ms.saturating_add(BLOCKED_HOST_TTL_MS));
        self.last_blocked_at_ms = Some(now_ms);
        self.last_block_signal = Some(signal);
        self.last_block_provider = provider;
        self.updated_at_ms = now_ms;
    }

    pub(super) fn prune_expired_host_state(&mut self, now_ms: u64) {
        if self.blocked_until_ms.is_some_and(|value| value <= now_ms) {
            self.blocked_until_ms = None;
            self.last_blocked_at_ms = None;
            self.last_block_signal = None;
            self.last_block_provider = None;
        }
    }

    pub(super) fn host_record_has_persisted_state(&self) -> bool {
        !self.preferred_groups.is_empty()
            || !self.group_stats.is_empty()
            || self.blocked_until_ms.is_some()
            || self.last_blocked_at_ms.is_some()
    }
}

impl RuntimePolicy {
    pub(super) fn prune_expired_autolearn_state(&mut self, now_ms: u64) {
        for hosts in self.learned_hosts_by_scope.values_mut() {
            hosts.retain(|_, record| {
                record.prune_expired_host_state(now_ms);
                record.host_record_has_persisted_state()
            });
        }
        for pending in self.pending_blocked_hosts_by_scope.values_mut() {
            pending.retain(|_, record| {
                record.first_detected_at_ms != 0
                    && now_ms.saturating_sub(record.first_detected_at_ms) <= BLOCK_CONFIRMATION_WINDOW_MS
            });
        }
    }
}
