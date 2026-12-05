use super::{DiagnosticProfileFamily, ScanKind};

pub const STRATEGY_PROBE_SUITE_QUICK_V1: &str = "quick_v1";
pub const STRATEGY_PROBE_SUITE_FULL_MATRIX_V1: &str = "full_matrix_v1";

pub(crate) fn default_http_path() -> String {
    "/".to_string()
}

pub(crate) fn default_quic_port() -> u16 {
    443
}

pub(crate) fn default_strategy_probe_suite() -> String {
    STRATEGY_PROBE_SUITE_QUICK_V1.to_string()
}

pub(crate) fn default_scan_kind() -> ScanKind {
    ScanKind::Connectivity
}

pub(crate) fn default_diagnostic_profile_family() -> DiagnosticProfileFamily {
    DiagnosticProfileFamily::General
}

pub(crate) fn default_throughput_window_bytes() -> usize {
    8 * 1024 * 1024
}

pub(crate) fn default_throughput_runs() -> usize {
    2
}

pub(crate) fn default_diagnosis_severity() -> String {
    "warning".to_string()
}

pub(crate) fn default_telegram_dc_port() -> u16 {
    443
}

pub(crate) fn default_telegram_stall_timeout_ms() -> u64 {
    3_000
}

pub(crate) fn default_telegram_total_timeout_ms() -> u64 {
    10_000
}

pub(crate) fn default_telegram_upload_size() -> usize {
    10_485_760
}
