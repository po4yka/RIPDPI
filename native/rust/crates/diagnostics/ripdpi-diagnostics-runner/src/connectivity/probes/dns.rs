use std::collections::BTreeSet;
use std::sync::atomic::{AtomicBool, Ordering};

use crate::connectivity::adapters::dns::{
    classify_udp_dns_error, resolve_via_encrypted_dns_with_observations, resolve_via_udp_with_observations,
};
use crate::connectivity::adapters::dns_oracle::{DnsOracleConfig, DnsOracleResponse, evaluate_dns_oracles};
use crate::connectivity::adapters::transport::TransportConfig;
use crate::probe_context::ProbeExecutionContext;
use crate::types::{DnsTarget, ProbeDetail, ProbeResult, ScanPathMode};
use ripdpi_diagnostics_classification::classification::diagnosis::is_suspected_dns_tampering_outcome;
use ripdpi_diagnostics_contracts::util::DEFAULT_DNS_SERVER;

use super::super::trigger_fuzzing::append_dns_trigger_fuzzing_details;

mod classification;
mod details;
mod evidence;
mod response_analysis;

use classification::{append_dns_classifier_details, classify_dns_probe_outcome, oracle_result_for_probe};
use details::{DnsProbeDetailInputs, append_injection_profile_details, build_dns_probe_details};
use evidence::encrypted_response_evidence;
use response_analysis::{append_record_comparison_details, append_udp_response_analysis};

/// Classify DNS latency into a human-readable quality tier.
///
/// Thresholds:
/// - UDP > 3000ms => "throttled"
/// - encrypted < 100ms => "fast"
/// - encrypted 100..=500ms => "normal"
/// - encrypted > 500ms => "slow"
/// - parse failure => "unknown"
pub fn classify_dns_latency_quality(udp_latency_ms: &str, encrypted_latency_ms: &str) -> String {
    let udp: u64 = udp_latency_ms.parse().unwrap_or(0);
    let encrypted: u64 = encrypted_latency_ms.parse().unwrap_or(0);
    if udp > 3000 {
        return "throttled".to_string();
    }
    if encrypted == 0 && udp == 0 {
        return "unknown".to_string();
    }
    // When UDP is suspiciously fast relative to encrypted, flag as injected.
    if udp > 0 {
        let ratio = (encrypted as f64) / (udp as f64);
        if ratio >= 20.0 {
            return "injected".to_string();
        }
    }
    match encrypted {
        0..=99 => "fast".to_string(),
        100..=500 => "normal".to_string(),
        _ => "slow".to_string(),
    }
}

/// Returns `true` when the UDP DNS response arrived suspiciously fast (<=5ms)
/// while the encrypted resolver returned different answers -- a strong signal
/// of in-path DNS injection (e.g., middlebox DPI equipment racing forged responses).
pub fn is_dns_injection_suspected(udp_latency_ms: &str, outcome: &str) -> bool {
    let udp: u64 = udp_latency_ms.parse().unwrap_or(u64::MAX);
    udp <= 5 && is_suspected_dns_tampering_outcome(outcome)
}

pub fn run_dns_probe(target: &DnsTarget, transport: &TransportConfig, path_mode: &ScanPathMode) -> ProbeResult {
    let context = ProbeExecutionContext::default();
    let cancel = AtomicBool::new(false);
    run_dns_probe_with_context(target, transport, &context, path_mode, &cancel)
}

pub fn run_dns_probe_with_context(
    target: &DnsTarget,
    transport: &TransportConfig,
    context: &ProbeExecutionContext,
    path_mode: &ScanPathMode,
    cancel: &AtomicBool,
) -> ProbeResult {
    let udp_server = target.udp_server.clone().unwrap_or_else(|| DEFAULT_DNS_SERVER.to_string());
    let resolvers = match context.resolvers_for_dns_target(target) {
        Ok(value) => value,
        Err(err) => return dns_probe_unavailable_result(target, err),
    };
    let udp_resolution = resolve_via_udp_with_observations(&target.domain, &udp_server, transport);
    let udp_latency_ms = udp_resolution.latency_ms.to_string();
    let mut response_evidence = Vec::new();
    let oracle_assessment = evaluate_dns_oracles(
        resolvers.primary.clone(),
        &resolvers.fallback,
        2,
        DnsOracleConfig::default(),
        || cancel.load(Ordering::Acquire),
        |endpoint, _| {
            let (result, raw_response, facts) =
                resolve_via_encrypted_dns_with_observations(&target.domain, endpoint.clone(), transport);
            response_evidence.push((endpoint.clone(), facts, raw_response.clone()));
            result.map(|addresses| DnsOracleResponse { addresses, raw_response })
        },
        |answer| answer.addresses.clone(),
    );
    let encrypted_evidence = encrypted_response_evidence(&resolvers.primary, &oracle_assessment, &response_evidence);
    let encrypted_response = encrypted_evidence.response;
    let encrypted_result = oracle_result_for_probe(&oracle_assessment);
    let raw_encrypted_response =
        oracle_assessment.selected.as_ref().and_then(|selected| selected.value.raw_response.clone());
    let encrypted_latency_ms = encrypted_evidence.latency_ms.to_string();

    let expected: BTreeSet<String> = target.expected_ips.iter().cloned().collect();
    let mut outcome = classify_dns_probe_outcome(
        &udp_resolution.result,
        &encrypted_result,
        path_mode,
        &expected,
        udp_resolution.error_kind.as_deref(),
        udp_resolution.attempt_count,
        udp_resolution.retry_recovered,
    );
    if matches!(
        udp_resolution.response.outcome,
        ripdpi_diagnostics_contracts::types::DnsResponseOutcome::Nodata
            | ripdpi_diagnostics_contracts::types::DnsResponseOutcome::Servfail
            | ripdpi_diagnostics_contracts::types::DnsResponseOutcome::Refused
            | ripdpi_diagnostics_contracts::types::DnsResponseOutcome::OtherRcode
            | ripdpi_diagnostics_contracts::types::DnsResponseOutcome::Truncated
            | ripdpi_diagnostics_contracts::types::DnsResponseOutcome::Malformed
            | ripdpi_diagnostics_contracts::types::DnsResponseOutcome::NotObserved
    ) {
        outcome = "dns_unavailable".to_string();
    }
    let injection_suspected = is_dns_injection_suspected(&udp_latency_ms, &outcome);
    let encrypted_endpoint = encrypted_evidence.endpoint;
    let encrypted_addresses = match &encrypted_result {
        Ok(addresses) if !addresses.is_empty() => addresses.join("|"),
        Ok(_) => "[]".to_string(),
        Err(err) => err.clone(),
    };

    let mut result = ProbeResult {
        probe_type: "dns_integrity".to_string(),
        target: target.domain.clone(),
        outcome,
        details: build_dns_probe_details(DnsProbeDetailInputs {
            udp_server: &udp_server,
            udp_result: &udp_resolution.result,
            udp_latency_ms: &udp_latency_ms,
            udp_attempt_count: udp_resolution.attempt_count,
            udp_success_count: udp_resolution.success_count,
            udp_error_kind: udp_resolution.error_kind.as_deref(),
            udp_retry_recovered: udp_resolution.retry_recovered,
            udp_cache_hit: udp_resolution.cache_hit,
            encrypted_endpoint,
            encrypted_response_role: encrypted_evidence.role,
            encrypted_result: &encrypted_result,
            encrypted_addresses: &encrypted_addresses,
            encrypted_latency_ms: &encrypted_latency_ms,
            injection_suspected,
            expected: &expected,
            oracle_assessment: &oracle_assessment,
        }),
    };
    for (key, facts) in
        [("udpDnsResponse", Some(&udp_resolution.response)), ("encryptedDnsResponse", encrypted_response)]
    {
        if let Some(facts) = facts
            && let Some(value) = facts.to_detail_json()
        {
            result.details.push(ProbeDetail { key: key.to_string(), value });
        }
    }
    for (index, (endpoint, facts, _)) in response_evidence.iter().enumerate() {
        result.details.push(ProbeDetail {
            key: format!("encryptedDnsAttempt{index}ResolverId"),
            value: endpoint.resolver_id.as_deref().unwrap_or(&endpoint.host).to_string(),
        });
        if let Some(value) = facts.to_detail_json() {
            result.details.push(ProbeDetail { key: format!("encryptedDnsAttempt{index}Response"), value });
        }
    }
    // After a user cancel only the observations already made are reported;
    // the HTTPS-RR lookup and the fuzz queries below are more network round trips.
    if cancel.load(Ordering::Acquire) {
        return result;
    }
    append_dns_classifier_details(
        &mut result,
        &target.domain,
        &udp_resolution.result,
        &encrypted_result,
        encrypted_endpoint,
        transport,
        &oracle_assessment,
    );
    result.details.extend(oracle_assessment.detail_entries());

    if is_suspected_dns_tampering_outcome(result.outcome.as_str()) {
        append_injection_profile_details(
            &mut result,
            &udp_resolution.result,
            &encrypted_result,
            &udp_latency_ms,
            &encrypted_latency_ms,
        );
    }

    if let Some(raw) = udp_resolution.raw_response.as_deref() {
        append_udp_response_analysis(&mut result, raw);
    }

    if let (Some(udp_raw), Some(enc_raw)) = (udp_resolution.raw_response.as_deref(), raw_encrypted_response.as_deref())
    {
        append_record_comparison_details(&mut result, udp_raw, enc_raw);
    }

    if should_run_dns_trigger_fuzzing(result.outcome.as_str()) {
        append_dns_trigger_fuzzing_details(
            &mut result.details,
            target,
            transport,
            result.outcome.as_str(),
            &|variant, attempts| classify_fuzz_variant(variant, attempts, &encrypted_result, path_mode, &expected),
        );
    }

    result
}

fn classify_fuzz_variant(
    variant_result: &Result<Vec<String>, String>,
    attempts: usize,
    encrypted_result: &Result<Vec<String>, String>,
    path_mode: &ScanPathMode,
    expected: &BTreeSet<String>,
) -> String {
    let error_kind = variant_result.as_ref().err().map(|error| classify_udp_dns_error(error));
    classify_dns_probe_outcome(variant_result, encrypted_result, path_mode, expected, error_kind, attempts, false)
}

fn should_run_dns_trigger_fuzzing(outcome: &str) -> bool {
    is_suspected_dns_tampering_outcome(outcome)
}

fn dns_probe_unavailable_result(target: &DnsTarget, err: String) -> ProbeResult {
    ProbeResult {
        probe_type: "dns_integrity".to_string(),
        target: target.domain.clone(),
        outcome: "dns_unavailable".to_string(),
        details: vec![ProbeDetail { key: "encryptedDnsError".to_string(), value: err }],
    }
}

#[cfg(test)]
mod tests {
    use std::sync::Arc;
    use std::sync::atomic::{AtomicBool, AtomicUsize, Ordering};

    use std::collections::BTreeSet;

    use super::classify_dns_latency_quality;
    use super::classify_fuzz_variant;
    use super::run_dns_probe_with_context;
    use crate::connectivity::adapters::transport::direct_transport;
    use crate::probe_context::ProbeExecutionContext;
    use crate::test_fixtures::{HttpTextServer, UdpDnsServer};
    use crate::types::{DnsTarget, ScanPathMode};

    #[test]
    fn cancelled_dns_probe_skips_the_follow_up_lookups() {
        let udp = UdpDnsServer::start("198.51.100.7");
        let doh_requests = Arc::new(AtomicUsize::new(0));
        let counter = doh_requests.clone();
        let doh = HttpTextServer::start(move |_request| {
            counter.fetch_add(1, Ordering::SeqCst);
            b"HTTP/1.1 503 Service Unavailable\r\nContent-Length: 0\r\nConnection: close\r\n\r\n".to_vec()
        });
        let target = DnsTarget {
            domain: "example.test".to_string(),
            udp_server: Some(udp.addr()),
            encrypted_resolver_id: None,
            encrypted_protocol: Some("doh".to_string()),
            encrypted_host: Some("127.0.0.1".to_string()),
            encrypted_port: Some(doh.port()),
            encrypted_tls_server_name: None,
            encrypted_bootstrap_ips: vec!["127.0.0.1".to_string()],
            encrypted_doh_url: Some(format!("http://127.0.0.1:{}/dns-query", doh.port())),
            encrypted_dnscrypt_provider_name: None,
            encrypted_dnscrypt_public_key: None,
            expected_ips: vec![],
        };
        let context = ProbeExecutionContext::default();

        let result = run_dns_probe_with_context(
            &target,
            &direct_transport(),
            &context,
            &ScanPathMode::RawPath,
            &AtomicBool::new(true),
        );

        assert_eq!(doh_requests.load(Ordering::SeqCst), 0, "no encrypted lookup may run after cancel");
        assert!(result.details.iter().all(|detail| detail.key != "dnsClassification"));
    }

    #[test]
    fn dns_latency_quality_throttled_for_slow_udp() {
        assert_eq!(classify_dns_latency_quality("6000", "100"), "throttled");
        assert_eq!(classify_dns_latency_quality("3001", "50"), "throttled");
    }

    #[test]
    fn dns_latency_quality_fast_for_quick_encrypted() {
        assert_eq!(classify_dns_latency_quality("20", "50"), "fast");
        assert_eq!(classify_dns_latency_quality("20", "99"), "fast");
    }

    #[test]
    fn dns_latency_quality_normal_for_moderate() {
        assert_eq!(classify_dns_latency_quality("20", "250"), "normal");
    }

    #[test]
    fn dns_latency_quality_slow_for_high_encrypted() {
        // UDP 50ms, encrypted 600ms => ratio 12 (below injected threshold)
        assert_eq!(classify_dns_latency_quality("50", "600"), "slow");
    }

    #[test]
    fn dns_latency_quality_unknown_for_zero() {
        assert_eq!(classify_dns_latency_quality("0", "0"), "unknown");
    }

    #[test]
    fn dns_latency_quality_injected_for_high_ratio() {
        // UDP 3ms, encrypted 200ms => ratio ~66.7 => "injected"
        assert_eq!(classify_dns_latency_quality("3", "200"), "injected");
        // UDP 5ms, encrypted 100ms => ratio 20.0 => "injected"
        assert_eq!(classify_dns_latency_quality("5", "100"), "injected");
    }

    #[test]
    fn dns_latency_quality_not_injected_below_threshold() {
        // UDP 10ms, encrypted 99ms => ratio 9.9 => "fast" (below 20x)
        assert_eq!(classify_dns_latency_quality("10", "99"), "fast");
    }

    fn classify_variant(variant: Result<Vec<String>, String>) -> String {
        classify_fuzz_variant(
            &variant,
            1,
            &Ok(vec!["104.16.132.229".to_string()]),
            &ScanPathMode::RawPath,
            &BTreeSet::new(),
        )
    }

    #[test]
    fn variant_outcomes_use_the_baseline_vocabulary() {
        assert_eq!(classify_variant(Ok(vec!["104.16.132.230".to_string()])), "dns_match");
        assert_eq!(classify_variant(Ok(vec!["172.67.1.1".to_string()])), "dns_compatible_divergence");
        assert_eq!(classify_variant(Err("Resource temporarily unavailable: timed out".to_string())), "dns_unavailable");
        assert_eq!(classify_variant(Err("dns_nxdomain".to_string())), "dns_nxdomain_mismatch");
    }
}
