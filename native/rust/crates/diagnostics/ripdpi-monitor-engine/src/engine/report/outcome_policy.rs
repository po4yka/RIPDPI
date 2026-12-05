use crate::types::ScanPathMode;

#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub(crate) enum ProbeOutcomeBucket {
    Healthy,
    Attention,
    Failed,
    Inconclusive,
}

#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub(crate) struct ProbeOutcomeClassification {
    pub(crate) bucket: ProbeOutcomeBucket,
    pub(crate) event_level: &'static str,
    pub(crate) healthy_enough_for_summary: bool,
}

pub(crate) fn classify_probe_outcome(
    probe_type: &str,
    path_mode: &ScanPathMode,
    outcome: &str,
) -> ProbeOutcomeClassification {
    let bucket = probe_outcome_bucket(probe_type, path_mode, outcome);
    let default_level = match bucket {
        ProbeOutcomeBucket::Healthy => "info",
        ProbeOutcomeBucket::Failed => "error",
        ProbeOutcomeBucket::Attention | ProbeOutcomeBucket::Inconclusive => "warn",
    };
    ProbeOutcomeClassification {
        bucket,
        event_level: event_level_override(probe_type, outcome).unwrap_or(default_level),
        healthy_enough_for_summary: matches!(bucket, ProbeOutcomeBucket::Healthy),
    }
}

pub(crate) fn event_level_for_outcome(probe_type: &str, path_mode: &ScanPathMode, outcome: &str) -> &'static str {
    classify_probe_outcome(probe_type, path_mode, outcome).event_level
}

/// Some "failed" outcomes represent expected censorship/policy **findings**
/// rather than infrastructure faults. Logging them at ERROR makes logcat look
/// like the app is crashing; they belong at WARN. Returns `Some("warn")` for
/// those cases, `None` otherwise.
fn event_level_override(probe_type: &str, outcome: &str) -> Option<&'static str> {
    match (probe_type, outcome) {
        (
            "dns_integrity",
            "dns_sinkhole_substitution"
            | "dns_nxdomain_mismatch"
            | "dns_system_resolution_failed"
            | "dns_suspicious_divergence",
        )
        | ("domain_reachability", "tls_cert_invalid" | "http_blockpage")
        | ("service_reachability", "service_blocked")
        | ("circumvention_reachability", "circumvention_blocked")
        | ("telegram_availability", "blocked")
        | ("strategy_http", "http_blockpage")
        | ("strategy_https", "tls_cert_invalid")
        | ("strategy_failure_classification", "http_blockpage" | "dns_tampering" | "dns_resolution_failure") => {
            Some("warn")
        }
        _ => None,
    }
}

fn probe_outcome_bucket(probe_type: &str, path_mode: &ScanPathMode, outcome: &str) -> ProbeOutcomeBucket {
    match probe_type {
        "quic_version_v1"
        | "quic_version_v2"
        | "quic_version_comparison"
        | "quic_version_residual"
        | "quic_version_matrix" => match outcome {
            "quic_version_test_answered" => ProbeOutcomeBucket::Healthy,
            "quic_version_test_not_answered"
            | "quic_version_difference_observed"
            | "quic_version_residual_suspected" => ProbeOutcomeBucket::Attention,
            _ => ProbeOutcomeBucket::Inconclusive,
        },
        "tls_hop_comparison" => match outcome {
            "tls_matrix_all_ok" => ProbeOutcomeBucket::Healthy,
            "tls_hop_divergence" | "tls_matrix_address_pattern" | "tls_matrix_name_pattern" => {
                ProbeOutcomeBucket::Attention
            }
            _ => ProbeOutcomeBucket::Inconclusive,
        },
        "pmtu" => match outcome {
            "pmtu_observed" => ProbeOutcomeBucket::Healthy,
            _ => ProbeOutcomeBucket::Inconclusive,
        },
        "http3" => match outcome {
            "http3_complete" => ProbeOutcomeBucket::Healthy,
            "http3_http_error" | "http3_incomplete" | "http3_unavailable" => ProbeOutcomeBucket::Attention,
            _ => ProbeOutcomeBucket::Inconclusive,
        },
        "ip_family" => match outcome {
            "ip_family_reachable" => ProbeOutcomeBucket::Healthy,
            "ip_family_unavailable" => ProbeOutcomeBucket::Attention,
            _ => ProbeOutcomeBucket::Inconclusive,
        },
        "selective_availability" | "selective_availability_summary" => match outcome {
            "matrix_target_available" | "matrix_available" => ProbeOutcomeBucket::Healthy,
            "matrix_unavailable" => ProbeOutcomeBucket::Failed,
            "matrix_target_transport_failed" | "matrix_selective" | "matrix_mixed" => ProbeOutcomeBucket::Attention,
            _ => ProbeOutcomeBucket::Inconclusive,
        },
        "network_environment" => match outcome {
            "network_available" => ProbeOutcomeBucket::Healthy,
            "network_unavailable" => ProbeOutcomeBucket::Failed,
            "vpn_tunnel_down" => ProbeOutcomeBucket::Attention,
            _ => legacy_outcome_bucket(outcome),
        },
        "dns_integrity" => match outcome {
            "dns_match" => ProbeOutcomeBucket::Healthy,
            "dns_expected_mismatch" | "dns_compatible_divergence" | "dns_suspicious_divergence" => {
                ProbeOutcomeBucket::Attention
            }
            "udp_timeout_transient" | "udp_plain_dns_unstable" => ProbeOutcomeBucket::Inconclusive,
            "udp_blocked" if matches!(path_mode, ScanPathMode::RawPath) => ProbeOutcomeBucket::Attention,
            "udp_blocked" => ProbeOutcomeBucket::Inconclusive,
            "udp_skipped_or_blocked" if matches!(path_mode, ScanPathMode::InPath) => ProbeOutcomeBucket::Attention,
            "udp_skipped_or_blocked" => ProbeOutcomeBucket::Inconclusive,
            "dns_sinkhole_substitution" | "dns_nxdomain_mismatch" | "dns_system_resolution_failed" => {
                ProbeOutcomeBucket::Failed
            }
            // No usable answer is no evidence of interference (see the runner's DNS classifier).
            "dns_unavailable" | "dns_oracle_unavailable" => ProbeOutcomeBucket::Inconclusive,
            _ => legacy_outcome_bucket(outcome),
        },
        "domain_reachability" => match outcome {
            "tls_ok" => ProbeOutcomeBucket::Healthy,
            "tls_version_split" | "tls_ech_only" | "tls_retry_only" | "tls_handshake_only" | "http_ok" => {
                ProbeOutcomeBucket::Attention
            }
            "tls_cert_invalid" | "tls_post_handshake_stall" | "http_blockpage" | "unreachable" => {
                ProbeOutcomeBucket::Failed
            }
            _ => legacy_outcome_bucket(outcome),
        },
        "tcp_fat_header" => match outcome {
            "tcp_fat_header_ok" | "tcp_ok" | "fat_ok" | "whitelist_sni_ok" => ProbeOutcomeBucket::Healthy,
            "tcp_16kb_blocked" | "tcp_freeze_after_threshold" => ProbeOutcomeBucket::Attention,
            "tcp_connect_failed" => ProbeOutcomeBucket::Inconclusive,
            "tcp_reset" | "tcp_timeout" | "tls_handshake_failed" => ProbeOutcomeBucket::Attention,
            "whitelist_sni_failed" => ProbeOutcomeBucket::Failed,
            _ => legacy_outcome_bucket(outcome),
        },
        "quic_reachability" | "strategy_quic" => match outcome {
            "quic_initial_response" | "quic_response" => ProbeOutcomeBucket::Healthy,
            "quic_empty" | "quic_error" => ProbeOutcomeBucket::Failed,
            "quic_initial_ack"
            | "quic_initial_other"
            | "quic_initial_close"
            | "quic_retry"
            | "quic_version_negotiation"
            | "quic_timeout"
            | "quic_invalid_response" => ProbeOutcomeBucket::Attention,
            _ => ProbeOutcomeBucket::Inconclusive,
        },
        "service_reachability" => match outcome {
            "service_ok" => ProbeOutcomeBucket::Healthy,
            "service_partial" => ProbeOutcomeBucket::Attention,
            "service_blocked" => ProbeOutcomeBucket::Failed,
            _ => legacy_outcome_bucket(outcome),
        },
        "circumvention_reachability" => match outcome {
            "circumvention_ok" => ProbeOutcomeBucket::Healthy,
            "circumvention_degraded" => ProbeOutcomeBucket::Attention,
            "circumvention_blocked" => ProbeOutcomeBucket::Failed,
            _ => legacy_outcome_bucket(outcome),
        },
        "telegram_availability" => match outcome {
            "ok" => ProbeOutcomeBucket::Healthy,
            "slow" | "partial" => ProbeOutcomeBucket::Attention,
            "blocked" | "error" => ProbeOutcomeBucket::Failed,
            _ => legacy_outcome_bucket(outcome),
        },
        "throughput_window" => match outcome {
            "throughput_measured" | "verified_download_complete" | "verified_upload_complete" => {
                ProbeOutcomeBucket::Healthy
            }
            "ech_transfer_comparison_recorded" | "http3_transfer_comparison_recorded" => ProbeOutcomeBucket::Attention,
            "throughput_inconclusive"
            | "verified_download_inconclusive"
            | "verified_upload_inconclusive"
            | "ech_transfer_comparison_inconclusive"
            | "http3_transfer_comparison_inconclusive" => ProbeOutcomeBucket::Inconclusive,
            "throughput_failed"
            | "verified_download_timeout"
            | "verified_download_early_eof"
            | "verified_download_hash_mismatch"
            | "verified_download_size_mismatch"
            | "verified_download_failed"
            | "verified_upload_timeout"
            | "verified_upload_early_eof"
            | "verified_upload_hash_mismatch"
            | "verified_upload_size_mismatch"
            | "verified_upload_failed" => ProbeOutcomeBucket::Failed,
            _ => legacy_outcome_bucket(outcome),
        },
        "strategy_http" => match outcome {
            "http_ok" => ProbeOutcomeBucket::Healthy,
            "http_redirect" => ProbeOutcomeBucket::Attention,
            "http_blockpage" | "http_unreachable" => ProbeOutcomeBucket::Failed,
            _ => legacy_outcome_bucket(outcome),
        },
        "strategy_https" => match outcome {
            "tls_ok" => ProbeOutcomeBucket::Healthy,
            "tls_version_split" | "tls_ech_only" | "tls_handshake_only" => ProbeOutcomeBucket::Attention,
            "tls_cert_invalid" | "tls_handshake_failed" | "tls_post_handshake_stall" => ProbeOutcomeBucket::Failed,
            _ => legacy_outcome_bucket(outcome),
        },
        "strategy_failure_classification" => match outcome {
            "confirm_good_dpi_suspected" => ProbeOutcomeBucket::Attention,
            "unknown"
            | "dns_tampering"
            | "dns_resolution_failure"
            | "tcp_reset"
            | "silent_drop"
            | "tls_alert"
            | "http_blockpage"
            | "quic_breakage"
            | "redirect"
            | "tls_handshake_failure"
            | "connect_failure"
            | "connection_freeze"
            | "ip_block_suspect"
            | "shadowtls_version_mismatch"
            | "strategy_execution_failure"
            | "tuic_version_unsupported"
            | "masque_h3_tcp_unsupported" => ProbeOutcomeBucket::Failed,
            _ => ProbeOutcomeBucket::Inconclusive,
        },
        _ => legacy_outcome_bucket(outcome),
    }
}

fn legacy_outcome_bucket(outcome: &str) -> ProbeOutcomeBucket {
    match outcome {
        "ok" | "success" | "completed" | "reachable" | "allowed" => ProbeOutcomeBucket::Healthy,
        "partial" | "mixed" | "timeout" | "slow" | "stalled" => ProbeOutcomeBucket::Attention,
        "failed" | "blocked" | "error" | "reset" | "unreachable" | "dns_blocked" | "substituted" => {
            ProbeOutcomeBucket::Failed
        }
        "skipped" | "not_applicable" => ProbeOutcomeBucket::Inconclusive,
        _ => ProbeOutcomeBucket::Inconclusive,
    }
}

#[cfg(test)]
mod tests {
    use std::fs;

    use golden_test_support::repo_root;
    use serde::Deserialize;

    use super::*;

    #[test]
    fn classify_probe_outcome_marks_expected_health_buckets() {
        assert_eq!(
            classify_probe_outcome("network_environment", &ScanPathMode::RawPath, "network_available").bucket,
            ProbeOutcomeBucket::Healthy,
        );
        assert_eq!(
            classify_probe_outcome("network_environment", &ScanPathMode::RawPath, "vpn_tunnel_down").bucket,
            ProbeOutcomeBucket::Attention,
        );
        assert_eq!(
            classify_probe_outcome("dns_integrity", &ScanPathMode::RawPath, "dns_match").bucket,
            ProbeOutcomeBucket::Healthy,
        );
        assert_eq!(
            classify_probe_outcome("dns_integrity", &ScanPathMode::RawPath, "dns_expected_mismatch").bucket,
            ProbeOutcomeBucket::Attention,
        );
        assert_eq!(
            classify_probe_outcome("dns_integrity", &ScanPathMode::RawPath, "udp_timeout_transient").bucket,
            ProbeOutcomeBucket::Inconclusive,
        );
        assert_eq!(
            classify_probe_outcome("dns_integrity", &ScanPathMode::RawPath, "udp_plain_dns_unstable").bucket,
            ProbeOutcomeBucket::Inconclusive,
        );
        assert_eq!(
            classify_probe_outcome("dns_integrity", &ScanPathMode::RawPath, "udp_blocked").bucket,
            ProbeOutcomeBucket::Attention,
        );
        assert_eq!(
            classify_probe_outcome("dns_integrity", &ScanPathMode::InPath, "udp_skipped_or_blocked").bucket,
            ProbeOutcomeBucket::Attention,
        );
        assert_eq!(
            classify_probe_outcome("dns_integrity", &ScanPathMode::RawPath, "dns_oracle_unavailable").bucket,
            ProbeOutcomeBucket::Inconclusive,
        );
        assert_eq!(
            classify_probe_outcome("dns_integrity", &ScanPathMode::RawPath, "udp_timeout_transient").bucket,
            ProbeOutcomeBucket::Inconclusive,
        );
        assert_eq!(
            classify_probe_outcome("tcp_fat_header", &ScanPathMode::RawPath, "whitelist_sni_ok").bucket,
            ProbeOutcomeBucket::Healthy,
        );
        assert_eq!(
            classify_probe_outcome("tcp_fat_header", &ScanPathMode::RawPath, "whitelist_sni_failed").bucket,
            ProbeOutcomeBucket::Failed,
        );
    }

    #[test]
    fn classify_probe_outcome_returns_inconclusive_for_unknown_token() {
        assert_eq!(
            classify_probe_outcome("domain_reachability", &ScanPathMode::RawPath, "tls_experimental").bucket,
            ProbeOutcomeBucket::Inconclusive,
        );
    }

    #[test]
    fn dns_divergence_classification_is_attention() {
        let classification =
            classify_probe_outcome("dns_integrity", &ScanPathMode::RawPath, "dns_compatible_divergence");
        assert_eq!(classification.bucket, ProbeOutcomeBucket::Attention);
        assert_eq!(classification.event_level, "warn");
    }

    #[test]
    fn event_level_is_warn_for_censorship_findings() {
        for (probe, outcome, bucket) in [
            ("dns_integrity", "dns_sinkhole_substitution", ProbeOutcomeBucket::Failed),
            ("dns_integrity", "dns_nxdomain_mismatch", ProbeOutcomeBucket::Failed),
            ("dns_integrity", "dns_system_resolution_failed", ProbeOutcomeBucket::Failed),
            ("dns_integrity", "dns_suspicious_divergence", ProbeOutcomeBucket::Attention),
            ("domain_reachability", "tls_cert_invalid", ProbeOutcomeBucket::Failed),
            ("domain_reachability", "http_blockpage", ProbeOutcomeBucket::Failed),
            ("service_reachability", "service_blocked", ProbeOutcomeBucket::Failed),
            ("circumvention_reachability", "circumvention_blocked", ProbeOutcomeBucket::Failed),
            ("telegram_availability", "blocked", ProbeOutcomeBucket::Failed),
            ("strategy_failure_classification", "dns_resolution_failure", ProbeOutcomeBucket::Failed),
        ] {
            let c = classify_probe_outcome(probe, &ScanPathMode::RawPath, outcome);
            assert_eq!(c.bucket, bucket, "{probe}/{outcome} should keep its expected bucket");
            assert_eq!(c.event_level, "warn", "{probe}/{outcome} should log at warn");
        }
    }

    #[test]
    fn dns_unavailable_is_inconclusive_not_interference() {
        for path_mode in [ScanPathMode::RawPath, ScanPathMode::InPath] {
            let c = classify_probe_outcome("dns_integrity", &path_mode, "dns_unavailable");
            assert_eq!(c.bucket, ProbeOutcomeBucket::Inconclusive);
            assert_eq!(c.event_level, "warn");
        }
    }

    #[test]
    fn event_level_stays_error_for_infra_faults() {
        for (probe, outcome) in [
            ("network_environment", "network_unavailable"),
            ("domain_reachability", "unreachable"),
            ("quic_reachability", "quic_error"),
            ("throughput_window", "throughput_failed"),
        ] {
            assert_eq!(
                classify_probe_outcome(probe, &ScanPathMode::RawPath, outcome).event_level,
                "error",
                "{probe}/{outcome} should log at error",
            );
        }
    }

    #[test]
    fn event_level_for_outcome_returns_info_for_success() {
        assert_eq!(event_level_for_outcome("domain_reachability", &ScanPathMode::RawPath, "tls_ok"), "info");
    }

    #[test]
    fn event_level_for_outcome_returns_warn_for_failure() {
        assert_eq!(
            event_level_for_outcome("domain_reachability", &ScanPathMode::RawPath, "tls_handshake_failed"),
            "warn",
        );
    }

    #[test]
    fn fixture_driven_outcome_taxonomy_matches_classifier() {
        let fixture: OutcomeTaxonomyFixture = serde_json::from_str(
            &fs::read_to_string(repo_root().join("diagnostics-contract-fixtures/outcome_taxonomy_current.json"))
                .expect("fixture"),
        )
        .expect("outcome taxonomy");

        assert_eq!(fixture.schema_version, 1);
        for entry in fixture.outcomes {
            let classification = classify_probe_outcome(&entry.probe_type, &entry.path_mode, &entry.outcome);
            assert_eq!(bucket_name(classification.bucket), entry.bucket);
            assert_eq!(ui_tone_name(classification.bucket), entry.ui_tone);
            assert_eq!(classification.event_level, entry.event_level);
            assert_eq!(classification.healthy_enough_for_summary, entry.healthy_enough_for_summary);
        }
    }

    fn bucket_name(bucket: ProbeOutcomeBucket) -> &'static str {
        match bucket {
            ProbeOutcomeBucket::Healthy => "Healthy",
            ProbeOutcomeBucket::Attention => "Attention",
            ProbeOutcomeBucket::Failed => "Failed",
            ProbeOutcomeBucket::Inconclusive => "Inconclusive",
        }
    }

    fn ui_tone_name(bucket: ProbeOutcomeBucket) -> &'static str {
        match bucket {
            ProbeOutcomeBucket::Healthy => "Positive",
            ProbeOutcomeBucket::Attention => "Warning",
            ProbeOutcomeBucket::Failed => "Negative",
            ProbeOutcomeBucket::Inconclusive => "Neutral",
        }
    }

    #[derive(Debug, Deserialize)]
    #[serde(rename_all = "camelCase")]
    struct OutcomeTaxonomyFixture {
        schema_version: u32,
        outcomes: Vec<OutcomeTaxonomyFixtureEntry>,
    }

    #[derive(Debug, Deserialize)]
    #[serde(rename_all = "camelCase")]
    struct OutcomeTaxonomyFixtureEntry {
        probe_type: String,
        path_mode: ScanPathMode,
        outcome: String,
        bucket: String,
        ui_tone: String,
        event_level: String,
        healthy_enough_for_summary: bool,
    }

    #[test]
    fn retired_udp_timeout_transient_token_stays_inconclusive() {
        assert_eq!(
            classify_probe_outcome("dns_integrity", &ScanPathMode::RawPath, "udp_timeout_transient").bucket,
            ProbeOutcomeBucket::Inconclusive,
        );
    }
}
