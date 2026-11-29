use crate::candidates::StrategyCandidateSpec;
use crate::execution::scoring::ProbeSample;
use crate::types::{DomainTarget, ProbeDetail, ProbeResult};

pub(super) fn build_https_sample(
    candidate: &StrategyCandidateSpec,
    target: &DomainTarget,
    outcome: String,
    details: Vec<ProbeDetail>,
    latency_ms: u64,
    volume_verified: bool,
) -> ProbeSample {
    debug_assert!(matches!(
        outcome.as_str(),
        "tls_cert_invalid"
            | "tls_ok"
            | "tls_version_split"
            | "tls_ech_only"
            | "tls_handshake_failed"
            | "tls_handshake_only"
            | "tls_post_handshake_stall"
            | "not_run"
    ));
    ProbeSample {
        result: ProbeResult {
            probe_type: "strategy_https".to_string(),
            target: format!("{} · {}", candidate.label, target.host),
            outcome: outcome.clone(),
            details,
        },
        success: matches!(outcome.as_str(), "tls_ok" | "tls_version_split" | "tls_handshake_only"),
        weight: if outcome == "not_run" { 0 } else { 2 },
        domain: Some(target.host.clone()),
        is_control: target.is_control,
        attempt_token: None,
        quality: match outcome.as_str() {
            "tls_ok" => 4,
            "tls_version_split" if volume_verified => 3,
            "tls_version_split" | "tls_handshake_only" => 2,
            _ => 0,
        },
        latency_ms,
    }
}
