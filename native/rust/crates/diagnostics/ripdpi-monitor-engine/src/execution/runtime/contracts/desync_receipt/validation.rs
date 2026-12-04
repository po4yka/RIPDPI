use crate::types::{
    StrategyDesyncExecutionReceipt, StrategyExecutionDisposition, StrategyExecutionFamily, StrategyExecutionTransport,
};

pub(super) fn is_valid(receipt: &StrategyDesyncExecutionReceipt) -> bool {
    if receipt.connection_ordinal == 0
        || receipt.completed_actions > receipt.attempted_actions
        || (receipt.real_writes_committed == 0) != (receipt.payload_bytes_committed == 0)
        || receipt.configured_family == Some(StrategyExecutionFamily::Unknown)
        || receipt.effective_family == Some(StrategyExecutionFamily::Unknown)
    {
        return false;
    }
    if receipt.udp_ipv6_extension_profile.is_some()
        && (receipt.transport != StrategyExecutionTransport::Udp
            || receipt.configured_family != Some(StrategyExecutionFamily::QuicIpFragment2))
    {
        return false;
    }
    match receipt.disposition {
        StrategyExecutionDisposition::Applied => valid_applied(receipt),
        StrategyExecutionDisposition::ActivationSkipped | StrategyExecutionDisposition::PlanFailedPlainFallback => {
            receipt.effective_family.is_none()
                && receipt.real_writes_committed <= 1
                && receipt.completed_awaits == 0
                && receipt.terminal_reason.is_none()
        }
        StrategyExecutionDisposition::ExecutionFailed => receipt.terminal_reason.is_some(),
    }
}

fn valid_applied(receipt: &StrategyDesyncExecutionReceipt) -> bool {
    receipt.configured_family.is_some()
        && receipt.effective_family.is_some()
        && receipt.planned_steps > 0
        && receipt.attempted_actions > 0
        && receipt.completed_actions == receipt.attempted_actions
        && receipt.real_writes_committed > 0
        && receipt.payload_bytes_committed > 0
        && receipt.terminal_reason.is_none()
        && valid_family_shape(receipt)
}

fn valid_family_shape(receipt: &StrategyDesyncExecutionReceipt) -> bool {
    match receipt.effective_family {
        Some(StrategyExecutionFamily::Split | StrategyExecutionFamily::TlsRecordSplit) => valid_split_shape(receipt),
        Some(
            StrategyExecutionFamily::QuicBurst
            | StrategyExecutionFamily::QuicSniSplit
            | StrategyExecutionFamily::QuicFakeVersion
            | StrategyExecutionFamily::QuicCryptoSplit
            | StrategyExecutionFamily::QuicPaddingLadder
            | StrategyExecutionFamily::QuicVersionNegotiationDecoy
            | StrategyExecutionFamily::QuicMultiInitialRealistic
            | StrategyExecutionFamily::QuicDummyPrepend
            | StrategyExecutionFamily::QuicIpFragment2,
        ) => {
            receipt.transport == StrategyExecutionTransport::Udp
                && receipt.marker_base.is_none()
                && receipt.resolved_offset.is_none()
                && receipt.completed_awaits == 0
                && !receipt.tls_record_prelude_applied
        }
        _ => true,
    }
}

fn valid_split_shape(receipt: &StrategyDesyncExecutionReceipt) -> bool {
    receipt.transport == StrategyExecutionTransport::Tcp
        && receipt.marker_base.is_some()
        && receipt.resolved_offset.is_some()
        && receipt.attempted_actions >= 3
        && receipt.completed_actions >= 3
        && receipt.real_writes_committed >= 2
        && receipt.completed_awaits >= 1
        && receipt.fallback_reason.is_none()
        && (receipt.effective_family != Some(StrategyExecutionFamily::TlsRecordSplit)
            || (receipt.tls_record_prelude_applied
                && receipt.tls_prelude_configured_count == 1
                && receipt.tls_prelude_applied_count == 1
                && receipt.tls_prelude_kind.is_some()
                && receipt.tls_prelude_marker_base.is_some()
                && receipt.tls_prelude_marker_delta.is_some()
                && receipt.tls_prelude_resolved_offset.is_some()))
}
