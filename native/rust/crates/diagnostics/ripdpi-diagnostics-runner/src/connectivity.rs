mod pmtu;
mod quic_version;
mod tls_hop;
pub use pmtu::run_pmtu_probe;
pub use quic_version::{QUIC_VERSION_EVIDENCE_KEY, run_quic_version_matrix_probe};
pub use tls_hop::{TLS_HOP_EVIDENCE_KEY, TLS_HOP_LOCAL_KEY, run_tls_hop_comparison};
mod http3;
pub use http3::run_http3_probe;
mod ip_family;
pub use endpoint::{run_selective_matrix_attempt, run_strategy_control_transfer};
pub use ip_family::run_ip_family_probes;
pub(crate) mod adapters;
mod endpoint;
mod probes;
mod report;
mod trigger_fuzzing;

use std::sync::{Arc, Mutex};

use ripdpi_proxy_config::ProxyLogContext;

pub use crate::probe_context::{ContextDnsResolvers, PolicyApprovedEncryptedDnsEndpoint, ProbeExecutionContext};
use crate::types::SharedState;
use crate::types::*;
pub use probes::{
    VolumeLegObservation, VolumeStatus, append_volume_details, apply_volume_verdict, run_tls_volume_leg,
    volume_leg_applies, volume_leg_for,
};
pub use probes::{
    classify_dns_latency_quality, is_dns_injection_suspected, run_circumvention_probe, run_dns_probe,
    run_dns_probe_with_context, run_domain_probe, run_domain_probe_with_key_log, run_quic_probe, run_service_probe,
    run_tcp_probe, run_tcp_probe_with_cancel, run_throughput_probe, run_throughput_probe_with_progress,
};
pub use report::{
    append_tls_attempt_details, append_tls_comparison_details, build_network_environment_probe,
    select_tls_report_attempt, summarize_probe_event,
};

/// Stores progress and returns whether this session transition was accepted.
/// A terminal session has a single, irreversible progress transition.
pub fn set_progress(shared: &Arc<Mutex<SharedState>>, progress: ScanProgress) -> bool {
    let mut guard = shared.lock().unwrap_or_else(std::sync::PoisonError::into_inner);
    if guard.terminal_session_id.as_deref() == Some(progress.session_id.as_str()) {
        return false;
    }
    if progress.is_finished {
        guard.terminal_session_id = Some(progress.session_id.clone());
    }
    guard.progress = Some(progress);
    true
}

pub fn set_report(shared: &Arc<Mutex<SharedState>>, report: ScanReport) {
    let mut guard = shared.lock().unwrap_or_else(std::sync::PoisonError::into_inner);
    guard.report = Some(report);
}

fn scan_path_mode_label(path_mode: &ScanPathMode) -> &'static str {
    match path_mode {
        ScanPathMode::RawPath => "RAW_PATH",
        ScanPathMode::InPath => "IN_PATH",
    }
}

fn emit_diagnostics_event(
    log_context: Option<&ProxyLogContext>,
    session_id: &str,
    profile_id: &str,
    path_mode: &ScanPathMode,
    source: &str,
    level: &str,
    message: &str,
) {
    let runtime_id = log_context.and_then(|context| context.runtime_id.as_deref()).unwrap_or("");
    let mode = log_context.and_then(|context| context.mode.as_deref()).unwrap_or("");
    let policy_signature = log_context.and_then(|context| context.policy_signature.as_deref()).unwrap_or("");
    let fingerprint_hash = log_context.and_then(|context| context.fingerprint_hash.as_deref()).unwrap_or("");
    let diagnostics_session_id =
        log_context.and_then(|context| context.diagnostics_session_id.as_deref()).unwrap_or(session_id);

    match level.trim().to_ascii_lowercase().as_str() {
        "trace" => tracing::trace!(
            ring = "diagnostics",
            subsystem = "diagnostics",
            session = session_id,
            profile = profile_id,
            path_mode = scan_path_mode_label(path_mode),
            source,
            runtime_id,
            mode,
            policy_signature,
            fingerprint_hash,
            diagnostics_session_id,
            "{message}"
        ),
        "debug" => tracing::debug!(
            ring = "diagnostics",
            subsystem = "diagnostics",
            session = session_id,
            profile = profile_id,
            path_mode = scan_path_mode_label(path_mode),
            source,
            runtime_id,
            mode,
            policy_signature,
            fingerprint_hash,
            diagnostics_session_id,
            "{message}"
        ),
        "warn" | "warning" => tracing::warn!(
            ring = "diagnostics",
            subsystem = "diagnostics",
            session = session_id,
            profile = profile_id,
            path_mode = scan_path_mode_label(path_mode),
            source,
            runtime_id,
            mode,
            policy_signature,
            fingerprint_hash,
            diagnostics_session_id,
            "{message}"
        ),
        "error" => tracing::error!(
            ring = "diagnostics",
            subsystem = "diagnostics",
            session = session_id,
            profile = profile_id,
            path_mode = scan_path_mode_label(path_mode),
            source,
            runtime_id,
            mode,
            policy_signature,
            fingerprint_hash,
            diagnostics_session_id,
            "{message}"
        ),
        _ => tracing::info!(
            ring = "diagnostics",
            subsystem = "diagnostics",
            session = session_id,
            profile = profile_id,
            path_mode = scan_path_mode_label(path_mode),
            source,
            runtime_id,
            mode,
            policy_signature,
            fingerprint_hash,
            diagnostics_session_id,
            "{message}"
        ),
    }
}

pub fn push_event(
    shared: &Arc<Mutex<SharedState>>,
    session_id: &str,
    profile_id: &str,
    path_mode: &ScanPathMode,
    source: &str,
    level: &str,
    message: String,
) -> bool {
    // Keep the terminal check and emission under one serialization boundary so
    // a concurrent terminal transition cannot admit a late event.
    let guard = shared.lock().unwrap_or_else(std::sync::PoisonError::into_inner);
    if guard.terminal_session_id.as_deref() == Some(session_id) && message != "Diagnostics finished" {
        return false;
    }
    let log_context = guard.log_context.clone();
    emit_diagnostics_event(log_context.as_ref(), session_id, profile_id, path_mode, source, level, &message);
    true
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn scan_path_mode_label_raw() {
        assert_eq!(scan_path_mode_label(&ScanPathMode::RawPath), "RAW_PATH");
    }

    #[test]
    fn scan_path_mode_label_in() {
        assert_eq!(scan_path_mode_label(&ScanPathMode::InPath), "IN_PATH");
    }

    #[test]
    fn set_progress_stores_value() {
        let shared = Arc::new(Mutex::new(SharedState::default()));
        let progress = ScanProgress {
            session_id: "test".to_string(),
            phase: "running".to_string(),
            completed_steps: 5,
            total_steps: 10,
            message: "halfway".to_string(),
            is_finished: false,
            latest_probe_target: None,
            latest_probe_outcome: None,
            transfer_progress: None,
            strategy_probe_progress: None,
        };
        set_progress(&shared, progress);
        let guard = shared.lock().unwrap();
        let stored = guard.progress.as_ref().expect("progress stored");
        assert_eq!(stored.session_id, "test");
        assert_eq!(stored.completed_steps, 5);
    }

    #[test]
    fn terminal_progress_rejects_late_candidate_progress_for_same_session() {
        let shared = Arc::new(Mutex::new(SharedState::default()));
        let finished = ScanProgress {
            session_id: "session-a".to_string(),
            phase: "finished".to_string(),
            completed_steps: 2,
            total_steps: 2,
            message: "Diagnostics finished".to_string(),
            is_finished: true,
            latest_probe_target: None,
            latest_probe_outcome: None,
            transfer_progress: None,
            strategy_probe_progress: None,
        };
        set_progress(&shared, finished);
        set_progress(
            &shared,
            ScanProgress {
                session_id: "session-a".to_string(),
                phase: "candidate".to_string(),
                completed_steps: 1,
                total_steps: 2,
                message: "upstream connect".to_string(),
                is_finished: false,
                latest_probe_target: None,
                latest_probe_outcome: None,
                transfer_progress: None,
                strategy_probe_progress: None,
            },
        );

        let guard = shared.lock().expect("state");
        assert_eq!(guard.progress.as_ref().expect("terminal progress").phase, "finished");
    }

    #[test]
    fn terminal_event_gate_rejects_upstream_event_after_finished() {
        let shared = Arc::new(Mutex::new(SharedState::default()));
        set_progress(
            &shared,
            ScanProgress {
                session_id: "terminal-session".to_string(),
                phase: "finished".to_string(),
                completed_steps: 1,
                total_steps: 1,
                message: "Diagnostics finished".to_string(),
                is_finished: true,
                latest_probe_target: None,
                latest_probe_outcome: None,
                transfer_progress: None,
                strategy_probe_progress: None,
            },
        );

        assert!(!push_event(
            &shared,
            "terminal-session",
            "profile",
            &ScanPathMode::RawPath,
            "upstream",
            "info",
            "upstream connected".to_string(),
        ));
        assert!(
            !set_progress(
                &shared,
                ScanProgress {
                    session_id: "terminal-session".to_string(),
                    phase: "finished".to_string(),
                    completed_steps: 1,
                    total_steps: 1,
                    message: "Diagnostics finished".to_string(),
                    is_finished: true,
                    latest_probe_target: None,
                    latest_probe_outcome: None,
                    transfer_progress: None,
                    strategy_probe_progress: None,
                },
            ),
            "a session cannot publish a second terminal transition"
        );
    }
}
