pub(super) struct AuditSignals {
    pub(super) no_winner: bool,
    pub(super) dns_tampering_with_fallback: bool,
    pub(super) weak_winner_coverage: bool,
    pub(super) low_tcp_execution: bool,
    pub(super) low_quic_execution: bool,
    pub(super) narrow_tcp_margin: bool,
    pub(super) narrow_quic_margin: bool,
    pub(super) all_tcp_tied: bool,
    pub(super) all_quic_tied: bool,
}

mod build;

pub(super) use build::build_audit_confidence;
