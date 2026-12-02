use crate::connectivity::run_selective_matrix_attempt;
use crate::engine::runtime::{
    CollectedStageOutcome, CollectedStep, ExecutionPlan, ExecutionStageId, ExecutionStageRunner, RunnerArtifacts,
};
use crate::types::{ProbeDetail, ProbeResult, SelectiveMatrixConfig, SelectiveMatrixTarget};
use crate::util::{active_scan_io_deadline, with_scan_io_deadline};
use rustls::client::danger::ServerCertVerifier;
use std::collections::BTreeSet;
use std::sync::Arc;
use std::sync::atomic::AtomicBool;
use std::time::{Duration, Instant};

pub(in crate::engine::runners) struct SelectiveMatrixRunner;
impl ExecutionStageRunner for SelectiveMatrixRunner {
    fn id(&self) -> ExecutionStageId {
        ExecutionStageId::SelectiveAvailability
    }
    fn phase(&self) -> &'static str {
        "selective_availability"
    }
    fn total_steps(&self, plan: &ExecutionPlan) -> usize {
        plan.request.selective_matrix.as_ref().map_or(0, |c| c.targets.len() * c.repetitions + 1)
    }
    fn run_collecting(
        &self,
        plan: &ExecutionPlan,
        cancel: &AtomicBool,
        verifier: Option<&Arc<dyn ServerCertVerifier>>,
    ) -> CollectedStageOutcome {
        let Some(config) = &plan.request.selective_matrix else {
            return CollectedStageOutcome::Completed(vec![]);
        };
        let own_deadline = Instant::now() + Duration::from_secs(120);
        let deadline = active_scan_io_deadline().map_or(own_deadline, |outer| outer.min(own_deadline));
        with_scan_io_deadline(Some(deadline), || {
            let mut results = Vec::new();
            // Each round visits every cohort before a repeat of the same target.
            let mut targets = Vec::new();
            let cohorts = ["declared_available", "domestic", "global", "user"];
            for index in 0..config.targets.len() {
                for cohort in cohorts {
                    if let Some(target) = config.targets.iter().filter(|t| t.cohort == cohort).nth(index) {
                        targets.push(target);
                    }
                }
            }
            if config.validate().is_ok() {
                'rounds: for attempt in 1..=config.repetitions {
                    for target in &targets {
                        if super::interrupted(cancel) {
                            break 'rounds;
                        }
                        let result =
                            run_selective_matrix_attempt(config, target, attempt, &plan.transport, cancel, verifier);
                        results.push(result);
                    }
                }
            }
            let summary = summarize(config, &mut results);
            let steps = results.into_iter().chain([summary]).map(|result| step(plan, result)).collect();
            if super::interrupted(cancel) {
                CollectedStageOutcome::Cancelled(steps)
            } else {
                CollectedStageOutcome::Completed(steps)
            }
        })
    }
}
fn step(plan: &ExecutionPlan, result: ProbeResult) -> CollectedStep {
    CollectedStep {
        phase: "selective_availability",
        latest_probe_target: Some(result.target.clone()),
        message: result.target.clone(),
        latest_probe_outcome: Some(result.outcome.clone()),
        artifacts: RunnerArtifacts::from_probe(result, "selective_availability", &plan.request.path_mode),
    }
}
fn detail<'a>(result: &'a ProbeResult, key: &str) -> &'a str {
    result.details.iter().find(|d| d.key == key).map_or("", |d| d.value.as_str())
}
fn observed(result: &ProbeResult) -> bool {
    !matches!(result.outcome.as_str(), "matrix_target_invalid" | "matrix_target_cancelled")
}
fn independent(left: &SelectiveMatrixTarget, right: &SelectiveMatrixTarget) -> bool {
    let left_group = left.infrastructure_group.trim();
    let right_group = right.infrastructure_group.trim();
    !left_group.is_empty()
        && !right_group.is_empty()
        && !left_group.eq_ignore_ascii_case(right_group)
        && (left.destination_asn.is_none() || left.destination_asn != right.destination_asn)
}

fn has_independent_pair(targets: &[&SelectiveMatrixTarget]) -> bool {
    targets.iter().enumerate().any(|(i, left)| targets[i + 1..].iter().any(|right| independent(left, right)))
}

fn group_count(targets: &[&SelectiveMatrixTarget]) -> usize {
    targets
        .iter()
        .map(|target| target.infrastructure_group.trim().to_ascii_lowercase())
        .filter(|group| !group.is_empty())
        .collect::<BTreeSet<_>>()
        .len()
}

fn summarize(config: &SelectiveMatrixConfig, results: &mut [ProbeResult]) -> ProbeResult {
    let expected = config.targets.len() * config.repetitions;
    let completed = results.iter().filter(|result| observed(result)).count();
    let complete = config.validate().is_ok() && completed == expected;
    let mut declared = Vec::new();
    let mut comparison = Vec::new();
    let mut healthy = Vec::new();
    let mut failed = Vec::new();
    let mut all_healthy = true;
    let mut all_failed = true;
    let mut unstable_targets = 0;
    for target in &config.targets {
        let mut rows: Vec<_> =
            results.iter_mut().filter(|r| observed(r) && detail(r, "targetId") == target.id).collect();
        let available = rows.len() == config.repetitions && rows.iter().all(|r| r.outcome == "matrix_target_available");
        let transport_failed = rows.len() == config.repetitions
            && rows.iter().all(|r| r.outcome == "matrix_target_transport_failed")
            && rows.windows(2).all(|w| detail(w[0], "failureStage") == detail(w[1], "failureStage"));
        let unstable = rows
            .windows(2)
            .any(|w| w[0].outcome != w[1].outcome || detail(w[0], "failureStage") != detail(w[1], "failureStage"));
        if unstable {
            unstable_targets += 1;
            for row in &mut rows {
                row.details.push(ProbeDetail { key: "targetStability".into(), value: "unstable".into() });
            }
        }
        all_healthy &= available;
        all_failed &= transport_failed;
        match target.cohort.as_str() {
            "declared_available" => {
                declared.push(target);
                if available {
                    healthy.push(target);
                }
            }
            "domestic" | "global" => {
                comparison.push(target);
                if transport_failed {
                    failed.push(target);
                }
            }
            _ => {}
        }
    }
    let ambiguous = results.iter().any(|r| {
        matches!(
            r.outcome.as_str(),
            "matrix_target_http_error" | "matrix_target_body_incomplete" | "matrix_target_tls_error"
        )
    });
    let controls_sufficient = has_independent_pair(&declared) && has_independent_pair(&comparison);
    let outcome = if !complete || config.repetitions < 2 || ambiguous || !controls_sufficient {
        "matrix_inconclusive"
    } else if all_healthy {
        "matrix_available"
    } else if all_failed {
        "matrix_unavailable"
    } else if !healthy.is_empty() && !failed.is_empty() {
        if has_independent_pair(&healthy)
            && has_independent_pair(&failed)
            && healthy.iter().all(|success| failed.iter().all(|failure| independent(success, failure)))
        {
            "matrix_selective"
        } else {
            "matrix_inconclusive"
        }
    } else {
        "matrix_mixed"
    };
    ProbeResult {
        probe_type: "selective_availability_summary".into(),
        target: "Selective availability matrix".into(),
        outcome: outcome.into(),
        details: vec![
            ProbeDetail { key: "catalogVersion".into(), value: config.catalog_version.clone() },
            ProbeDetail { key: "completedAttempts".into(), value: completed.to_string() },
            ProbeDetail { key: "expectedAttempts".into(), value: expected.to_string() },
            ProbeDetail { key: "coverageComplete".into(), value: complete.to_string() },
            ProbeDetail { key: "repetitionsPerTarget".into(), value: config.repetitions.to_string() },
            ProbeDetail { key: "unstableTargets".into(), value: unstable_targets.to_string() },
            ProbeDetail { key: "availableDeclaredGroups".into(), value: group_count(&healthy).to_string() },
            ProbeDetail { key: "failedComparisonGroups".into(), value: group_count(&failed).to_string() },
            ProbeDetail { key: "cause".into(), value: "not_established".into() },
            ProbeDetail { key: "remoteHealth".into(), value: "unknown".into() },
        ],
    }
}

#[cfg(test)]
mod tests {
    use super::*;
    use crate::types::SelectiveMatrixTarget;
    fn fixture() -> (SelectiveMatrixConfig, Vec<ProbeResult>) {
        let targets = (0..4)
            .map(|i| SelectiveMatrixTarget {
                id: i.to_string(),
                label: i.to_string(),
                url: format!("https://target-{i}.example.com/"),
                cohort: if i < 2 { "declared_available" } else { "global" }.into(),
                infrastructure_group: i.to_string(),
                target_class: Some("cdn".into()),
                destination_asn: Some(13335 + i),
                source_url: String::new(),
                source_date: String::new(),
                last_verified_at: None,
                connect_ips: vec![],
            })
            .collect();
        let config = SelectiveMatrixConfig {
            version: 1,
            catalog_version: "test".into(),
            targets,
            repetitions: 2,
            timeout_ms: 5000,
            max_response_bytes: 1024,
        };
        let rows = config
            .targets
            .iter()
            .flat_map(|target| {
                (0..2).map(move |_| ProbeResult {
                    probe_type: "selective_availability".into(),
                    target: target.label.clone(),
                    outcome: if target.cohort == "declared_available" {
                        "matrix_target_available"
                    } else {
                        "matrix_target_transport_failed"
                    }
                    .into(),
                    details: vec![
                        ProbeDetail { key: "targetId".into(), value: target.id.clone() },
                        ProbeDetail { key: "failureStage".into(), value: "tcp".into() },
                    ],
                })
            })
            .collect();
        (config, rows)
    }
    #[test]
    fn repeated_independent_evidence_supports_selectivity() {
        let (config, mut rows) = fixture();
        assert_eq!(summarize(&config, &mut rows).outcome, "matrix_selective");
    }
    #[test]
    fn one_comparison_provider_or_missing_control_cannot_establish_network_selectivity() {
        let (mut config, mut rows) = fixture();
        config.targets[3].destination_asn = config.targets[2].destination_asn;
        assert_eq!(summarize(&config, &mut rows).outcome, "matrix_inconclusive");

        let (mut config, mut rows) = fixture();
        config.targets[3].infrastructure_group = config.targets[2].infrastructure_group.clone();
        assert_eq!(summarize(&config, &mut rows).outcome, "matrix_inconclusive");

        let (mut config, mut rows) = fixture();
        config.targets.truncate(2);
        assert_eq!(summarize(&config, &mut rows[..4]).outcome, "matrix_inconclusive");

        let (config, mut rows) = fixture();
        for row in &mut rows[6..] {
            row.outcome = "matrix_target_available".into();
        }
        assert_eq!(summarize(&config, &mut rows).outcome, "matrix_inconclusive");
    }

    #[test]
    fn unknown_asns_require_distinct_nonempty_infrastructure_names() {
        let (mut config, mut rows) = fixture();
        for target in &mut config.targets {
            target.destination_asn = None;
            target.target_class = None;
        }
        assert_eq!(summarize(&config, &mut rows).outcome, "matrix_selective");
        config.targets[2].infrastructure_group = "CDN".into();
        for alias in [" cdn ", "   "] {
            config.targets[3].infrastructure_group = alias.into();
            assert_eq!(summarize(&config, &mut rows).outcome, "matrix_inconclusive");
        }
    }
    #[test]
    fn missing_attempts_server_errors_and_shared_infrastructure_do_not() {
        let (mut config, mut rows) = fixture();
        assert_eq!(summarize(&config, &mut rows[..7]).outcome, "matrix_inconclusive");
        rows[7].outcome = "matrix_target_http_error".into();
        assert_eq!(summarize(&config, &mut rows).outcome, "matrix_inconclusive");
        rows[7].outcome = "matrix_target_transport_failed".into();
        config.targets[3].infrastructure_group = "0".into();
        assert_eq!(summarize(&config, &mut rows).outcome, "matrix_inconclusive");
    }
    #[test]
    fn repeated_tls_blackholes_are_transport_failures_not_cancellation() {
        use std::io::{Read, Write};
        use std::net::{Ipv4Addr, TcpListener};
        let listener = TcpListener::bind((Ipv4Addr::LOCALHOST, 0)).unwrap();
        let port = listener.local_addr().unwrap().port();
        let server = std::thread::spawn(move || {
            for _ in 0..4 {
                let (mut socket, _) = listener.accept().unwrap();
                socket.set_read_timeout(Some(Duration::from_secs(1))).unwrap();
                let mut greeting = [0; 2];
                socket.read_exact(&mut greeting).unwrap();
                let mut methods = vec![0; greeting[1] as usize];
                socket.read_exact(&mut methods).unwrap();
                socket.write_all(&[5, 0]).unwrap();
                let mut request = [0; 10];
                socket.read_exact(&mut request).unwrap();
                assert_eq!(request[3], 1);
                socket.write_all(&[5, 0, 0, 1, 127, 0, 0, 1, 0, 1]).unwrap();
                let mut hello = [0; 1];
                socket.read_exact(&mut hello).unwrap();
                std::thread::sleep(Duration::from_millis(110));
            }
        });
        let (mut config, mut rows) = fixture();
        config.timeout_ms = 100;
        rows.retain(|r| detail(r, "targetId") == "0" || detail(r, "targetId") == "1");
        for target in &mut config.targets {
            target.connect_ips = vec!["8.8.8.8".into()];
        }
        let transport = crate::transport::TransportConfig::Socks5 { host: "127.0.0.1".into(), port, credentials: None };
        let started = Instant::now();
        for target in &config.targets[2..] {
            for attempt in 1..=2 {
                let row =
                    run_selective_matrix_attempt(&config, target, attempt, &transport, &AtomicBool::new(false), None);
                assert_eq!(row.outcome, "matrix_target_transport_failed", "{:?}", row.details);
                rows.push(row);
            }
        }
        assert!(started.elapsed() >= Duration::from_millis(350));
        assert!(started.elapsed() < Duration::from_secs(2));
        assert_eq!(summarize(&config, &mut rows).outcome, "matrix_selective");
        server.join().unwrap();
    }

    #[test]
    fn repeated_contrast_retains_unstable_targets_and_observed_coverage() {
        let (mut config, mut rows) = fixture();
        let mut extra = config.targets[3].clone();
        extra.id = "4".into();
        extra.url = "https://extra.example.com/".into();
        config.targets.push(extra);
        for outcome in ["matrix_target_available", "matrix_target_transport_failed"] {
            rows.push(ProbeResult {
                probe_type: "selective_availability".into(),
                target: "extra".into(),
                outcome: outcome.into(),
                details: vec![ProbeDetail { key: "targetId".into(), value: "4".into() }],
            });
        }

        let summary = summarize(&config, &mut rows);
        assert_eq!(summary.outcome, "matrix_selective");
        assert_eq!(detail(&summary, "unstableTargets"), "1");
        assert_eq!(detail(&summary, "repetitionsPerTarget"), "2");
        assert_eq!(detail(&summary, "completedAttempts"), "10");
        assert!(rows[..8].iter().all(|row| detail(row, "targetStability").is_empty()));
        assert!(rows[8..].iter().all(|row| detail(row, "targetStability") == "unstable"));

        rows[9].outcome = "matrix_target_cancelled".into();
        // Rebuild the evidence as it would arrive from the attempt runner.
        rows[8].details.retain(|detail| detail.key != "targetStability");
        let partial = summarize(&config, &mut rows);
        assert_eq!(partial.outcome, "matrix_inconclusive");
        assert_eq!(detail(&partial, "unstableTargets"), "0");
        assert_eq!(detail(&partial, "completedAttempts"), "9");
        assert_eq!(detail(&partial, "expectedAttempts"), "10");
    }

    #[test]
    fn all_failed_does_not_claim_selectivity() {
        let (config, mut rows) = fixture();
        for row in &mut rows {
            row.outcome = "matrix_target_transport_failed".into();
        }
        assert_eq!(summarize(&config, &mut rows).outcome, "matrix_unavailable");
    }
}
