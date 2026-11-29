use std::sync::Arc;
use std::sync::atomic::{AtomicBool, Ordering};
use std::time::Instant;

use ripdpi_diagnostics_contracts::util::active_scan_io_deadline;
use ripdpi_diagnostics_tls::tls::TlsObservation;
use rustls::client::danger::ServerCertVerifier;

use crate::connectivity::adapters::http::{
    HttpObservation, describe_http_observation, is_blockpage, try_http_request_targets_with_cancel,
};
use crate::connectivity::adapters::tls::{
    ApplicationProtocolPolicy, ProbeStreamOptions, TlsClientProfile, classify_tls_signal,
    tls_key_log_callback_for_path, try_tls_handshake_targets_with_options_and_abort,
};
use crate::connectivity::adapters::transport::{TargetAddress, TransportConfig, domain_connect_targets};
use crate::types::{DomainTarget, ProbeDetail, ProbeResult};

use super::super::report::{append_tls_attempt_details, append_tls_comparison_details, select_tls_report_attempt};
use super::super::trigger_fuzzing::{append_http_trigger_fuzzing_details, append_tls_trigger_fuzzing_details};
use super::support::append_route_details;
use super::volume::{append_volume_details, apply_volume_verdict, run_tls_volume_leg, volume_leg_for};
use ripdpi_diagnostics_fat_header::fat_header::VolumeLegObservation;

pub fn run_domain_probe(
    target: &DomainTarget,
    transport: &TransportConfig,
    tls_verifier: Option<&Arc<dyn ServerCertVerifier>>,
) -> ProbeResult {
    run_domain_probe_with_key_log(target, transport, tls_verifier, None, None)
}

pub fn run_domain_probe_with_key_log(
    target: &DomainTarget,
    transport: &TransportConfig,
    tls_verifier: Option<&Arc<dyn ServerCertVerifier>>,
    keylog_path: Option<&str>,
    cancel: Option<&AtomicBool>,
) -> ProbeResult {
    let key_log = keylog_path.map(tls_key_log_callback_for_path);
    let should_abort = || abort_reason(cancel);
    let options = |profile| ProbeStreamOptions {
        profile,
        application_protocol: ApplicationProtocolPolicy::TemplateDefault,
        certificate_policy: tls_verifier.into(),
        key_log: key_log.as_ref(),
    };
    run_domain_probe_with_tls_probe(
        target,
        transport,
        cancel,
        |connect_targets, port, profile| {
            try_tls_handshake_targets_with_options_and_abort(
                connect_targets,
                port,
                transport,
                &target.host,
                &options(profile),
                &should_abort,
            )
        },
        |connect_targets, port, profile| {
            run_tls_volume_leg(
                connect_targets,
                port,
                transport,
                &target.host,
                &target.http_path,
                profile,
                &options(profile),
                &should_abort,
            )
        },
    )
    .unwrap_or_else(|reason| ProbeResult {
        probe_type: "domain_reachability".to_string(),
        target: target.host.clone(),
        outcome: reason.to_string(),
        details: Vec::new(),
    })
}

fn abort_reason(cancel: Option<&AtomicBool>) -> Option<&'static str> {
    // Acquire observes cancellation published by the scan owner.
    if cancel.is_some_and(|flag| flag.load(Ordering::Acquire)) {
        Some("scan_cancelled")
    } else if active_scan_io_deadline().is_some_and(|deadline| Instant::now() >= deadline) {
        Some("scan_deadline_exceeded")
    } else {
        None
    }
}

fn run_domain_probe_with_tls_probe(
    target: &DomainTarget,
    transport: &TransportConfig,
    cancel: Option<&AtomicBool>,
    mut probe_tls: impl FnMut(&[TargetAddress], u16, TlsClientProfile) -> TlsObservation,
    mut probe_volume: impl FnMut(&[TargetAddress], u16, TlsClientProfile) -> VolumeLegObservation,
) -> Result<ProbeResult, &'static str> {
    let should_abort = || abort_reason(cancel);
    if let Some(reason) = should_abort() {
        return Err(reason);
    }
    let https_port = target.https_port.unwrap_or(443);
    let http_port = target.http_port.unwrap_or(80);
    let connect_targets = domain_connect_targets(target);
    let mut probe_profile = |profile| probe_tls(&connect_targets, https_port, profile);
    let tls13 = probe_profile(TlsClientProfile::Tls13Only);
    let tls12 = probe_profile(TlsClientProfile::Tls12Only);
    let tls_ech = probe_profile(TlsClientProfile::Tls13WithEch);
    let mut http = try_http_request_targets_with_cancel(
        &connect_targets,
        http_port,
        transport,
        &target.host,
        &target.http_path,
        false,
        None,
        cancel,
    );
    if http.error.as_deref().is_some_and(is_administrative_stop) {
        http.status = "not_run".to_string();
    }
    if let Some(reason) = should_abort() {
        let tls_measured = [&tls13, &tls12, &tls_ech].into_iter().any(|attempt| attempt.status != "not_run");
        if !tls_measured && http.status == "not_run" {
            return Err(reason);
        }
    }
    let alt_svc_value = http.response.as_ref().and_then(|r| r.headers.get("alt-svc")).cloned();
    let h3_advertised = alt_svc_value.as_ref().is_some_and(|v| v.contains("h3"));

    let initial_outcome = classify_domain_outcome(&tls13, &tls12, &tls_ech, &http);
    let retry = (initial_outcome == "unreachable" && should_abort().is_none())
        .then(|| probe_profile(TlsClientProfile::Tls13Only));
    let retry_success = retry.as_ref().is_some_and(|attempt| attempt.status == "tls_ok");
    let outcome = if retry_success {
        "tls_retry_only"
    } else if initial_outcome == "unreachable" && should_abort().is_some() {
        "not_run"
    } else {
        initial_outcome
    };
    let (selected_prefix, preferred_tls) = if let Some(retry) = retry.as_ref().filter(|_| retry_success) {
        ("tlsRetry", retry)
    } else {
        select_tls_report_attempt(outcome, &tls13, &tls12, &tls_ech)
    };
    let volume = volume_leg_for(
        outcome,
        tls13.status == "tls_ok",
        tls12.status == "tls_ok",
        should_abort().is_some(),
        |profile| match preferred_tls.connected_addr {
            Some(addr) => probe_volume(&[TargetAddress::Ip(addr.ip())], addr.port(), profile),
            None => probe_volume(&connect_targets, https_port, profile),
        },
    );
    let final_outcome = volume.as_ref().map_or_else(|| outcome.to_string(), |leg| apply_volume_verdict(outcome, leg));
    let tls_signal = match outcome {
        "tls_ech_only" | "tls_retry_only" | "tls_cert_invalid" | "not_run" => outcome,
        _ => classify_tls_signal(&tls13, &tls12),
    };

    let mut result = ProbeResult {
        probe_type: "domain_reachability".to_string(),
        target: target.host.clone(),
        outcome: final_outcome,
        details: vec![
            ProbeDetail { key: "tlsReportedAttempt".to_string(), value: selected_prefix.to_string() },
            ProbeDetail { key: "tlsStatus".to_string(), value: preferred_tls.status.clone() },
            ProbeDetail {
                key: "tlsVersion".to_string(),
                value: preferred_tls.version.clone().unwrap_or_else(|| "unknown".to_string()),
            },
            ProbeDetail {
                key: "tlsError".to_string(),
                value: preferred_tls
                    .error
                    .as_deref()
                    .filter(|error| !is_administrative_stop(error))
                    .unwrap_or("none")
                    .to_string(),
            },
            ProbeDetail {
                key: "tlsFailureStage".to_string(),
                value: preferred_tls.failure_stage.map_or("none", |stage| stage.as_str()).to_string(),
            },
            ProbeDetail { key: "tlsSignal".to_string(), value: tls_signal.to_string() },
            ProbeDetail { key: "httpStatus".to_string(), value: http.status.clone() },
            ProbeDetail { key: "httpStatusCode".to_string(), value: http_status_code(&http.status) },
            ProbeDetail { key: "httpStatusClass".to_string(), value: http_status_class(&http.status) },
            ProbeDetail { key: "httpResponse".to_string(), value: describe_http_observation(&http) },
            ProbeDetail { key: "h3Advertised".to_string(), value: h3_advertised.to_string() },
            ProbeDetail { key: "altSvc".to_string(), value: alt_svc_value.unwrap_or_else(|| "none".to_string()) },
            ProbeDetail { key: "isControl".to_string(), value: target.is_control.to_string() },
            ProbeDetail { key: "probeRetryCount".to_string(), value: usize::from(retry.is_some()).to_string() },
        ],
    };
    if let Some(tier) = target.control_tier.filter(|_| target.is_control) {
        result.details.push(ProbeDetail { key: "controlTier".to_string(), value: tier.wire_name().to_string() });
    }
    for (prefix, attempt) in [("tls13", &tls13), ("tls12", &tls12), ("tlsEch", &tls_ech)] {
        append_tls_attempt_details(&mut result.details, prefix, attempt, transport);
    }
    if let Some(retry) = &retry {
        append_tls_attempt_details(&mut result.details, "tlsRetry", retry, transport);
        result.details.push(ProbeDetail { key: "retryOnlySuccess".to_string(), value: retry_success.to_string() });
    }
    append_tls_comparison_details(&mut result.details, outcome, &tls13, &tls12, transport);
    if let Some(volume) = &volume {
        append_volume_details(&mut result.details, volume);
    }
    let connected_addr = preferred_tls.connected_addr;
    if let Some(addr) = connected_addr {
        result.details.push(ProbeDetail { key: "connectedIp".to_string(), value: addr.ip().to_string() });
    }
    if matches!(transport, TransportConfig::Direct { .. }) {
        // Literal addresses are already resolved. Use the configured pin when no TLS attempt
        // connected. For a hostname report only the peer the actual connection selected.
        let resolved = connected_addr.or_else(|| match connect_targets.first()? {
            TargetAddress::Ip(ip) => Some(std::net::SocketAddr::new(*ip, https_port)),
            TargetAddress::Host(host) => host.parse().ok().map(|ip| std::net::SocketAddr::new(ip, https_port)),
        });
        if let Some(address) = resolved {
            result.details.insert(0, ProbeDetail { key: "resolved".into(), value: address.to_string() });
        }
    }
    append_route_details(&mut result.details, "", preferred_tls.local_addr, preferred_tls.route_report.as_ref());
    if should_abort().is_none() && http.status != "http_ok" {
        append_http_trigger_fuzzing_details(&mut result.details, target, transport, http.status.as_str());
    }
    if should_abort().is_none() && preferred_tls.status != "tls_ok" {
        append_tls_trigger_fuzzing_details(&mut result.details, target, transport, preferred_tls.status.as_str());
    }
    Ok(result)
}

fn is_administrative_stop(error: &str) -> bool {
    matches!(error.strip_prefix("probe_aborted:").unwrap_or(error), "scan_cancelled" | "scan_deadline_exceeded")
}

fn classify_domain_outcome(
    tls13: &TlsObservation,
    tls12: &TlsObservation,
    tls_ech: &TlsObservation,
    http: &HttpObservation,
) -> &'static str {
    let incomplete = |attempt: &TlsObservation| matches!(attempt.status.as_str(), "interrupted" | "not_run");
    if tls13.certificate_anomaly || tls12.certificate_anomaly {
        "tls_cert_invalid"
    } else if tls13.status == "tls_ok" && tls12.status == "tls_ok" {
        "tls_ok"
    } else if tls13.status == "tls_ok" || tls12.status == "tls_ok" {
        if incomplete(tls13) || incomplete(tls12) { "not_run" } else { "tls_version_split" }
    } else if tls_ech.certificate_anomaly {
        "tls_cert_invalid"
    } else if tls_ech.status == "tls_ok" {
        "tls_ech_only"
    } else if is_blockpage(http) {
        "http_blockpage"
    } else if http.status == "http_ok" {
        "http_ok"
    } else if http.status == "not_run" || incomplete(tls13) || incomplete(tls12) || tls_ech.status == "interrupted" {
        "not_run"
    } else {
        "unreachable"
    }
}

fn http_status_code(status: &str) -> String {
    status.strip_prefix("http_status_").unwrap_or("").to_string()
}

fn http_status_class(status: &str) -> String {
    match status.strip_prefix("http_status_").and_then(|value| value.parse::<u16>().ok()) {
        Some(200..=299) => "success".to_string(),
        Some(300..=399) => "redirect".to_string(),
        Some(400..=499) => "client_error".to_string(),
        Some(500..=599) => "server_error".to_string(),
        Some(_) => "nonstandard".to_string(),
        None if status == "http_ok" => "success".to_string(),
        None if status == "http_blockpage" => "blockpage".to_string(),
        None if status == "http_unreachable" => "unreachable".to_string(),
        None if status == "not_run" => "not_run".to_string(),
        None => "unknown".to_string(),
    }
}

#[cfg(test)]
mod tests {
    use super::{http_status_class, http_status_code};
    use crate::types::{DomainTarget, TransportFailureKind};
    use ripdpi_diagnostics_classification::observations::observation_for_probe;
    use ripdpi_diagnostics_tls::tls::{ProbeStreamFailureStage, TlsClientProfile, TlsObservation};

    fn failed_probe() -> TlsObservation {
        TlsObservation {
            status: "tls_handshake_failed".into(),
            version: None,
            negotiated_alpn: None,
            error: Some("connection timed out".into()),
            failure_stage: Some(ProbeStreamFailureStage::TcpConnect),
            failure_duration_ms: Some(100),
            certificate_anomaly: false,
            ech_resolution_detail: None,
            ech_config_source: None,
            ech_status: None,
            ech_initial_attempt: None,
            ech_retry_skipped_reason: None,
            ech_bootstrap_policy: None,
            ech_bootstrap_resolver_id: None,
            ech_outer_extension_policy: None,
            ech_first_flight_plan: None,
            transport_open_ms: None,
            tls_handshake_ms: None,
            cert_chain_length: None,
            certificate_verification: ripdpi_diagnostics_tls::tls::CertificateVerification::NotCompleted,
            cert_issuer: None,
            local_socket_ttl: None,
            ja3_fingerprint: None,
            client_hello_capture: ripdpi_diagnostics_tls::tls::ClientHelloCapture::NotSent,
            tls_alert_code: None,
            tls_alert_description: None,
            tls_server_hello_received: None,
            tls_peer_response_after_client_hello: None,
            connected_addr: None,
            local_addr: None,
            cdn_provider: None,
            route_report: None,
        }
    }

    #[test]
    fn successful_retry_keeps_the_original_tls_failure_evidence() {
        let failure = failed_probe();
        let success = TlsObservation {
            status: "tls_ok".into(),
            version: Some("TLS1.3".into()),
            negotiated_alpn: Some("http/1.1".into()),
            error: None,
            failure_stage: None,
            failure_duration_ms: None,
            connected_addr: Some("127.0.0.2:443".parse().unwrap()),
            ..failure.clone()
        };
        let http_server = crate::test_fixtures::HttpTextServer::start_text("HTTP/1.1 503 Service Unavailable", "busy");
        let target = DomainTarget {
            host: "localhost".into(),
            connect_ip: Some("127.0.0.1".into()),
            connect_ips: vec![],
            https_port: Some(9),
            http_port: Some(http_server.port()),
            http_path: "/".into(),
            is_control: false,
            control_tier: None,
            concurrency_probe: None,
        };
        let mut attempts = 0;
        let result = super::run_domain_probe_with_tls_probe(
            &target,
            &super::TransportConfig::Direct { route_experiment: None },
            None,
            |_, _, _| {
                attempts += 1;
                match attempts {
                    3 => TlsObservation { status: "not_run".into(), ..failure.clone() },
                    4 => success.clone(),
                    _ => failure.clone(),
                }
            },
            |_, _, _| super::VolumeLegObservation::not_run("fixture"),
        )
        .unwrap();
        assert_eq!(attempts, 4);
        assert_eq!(result.outcome, "tls_retry_only");
        let detail = |key: &str| result.details.iter().find(|detail| detail.key == key).unwrap().value.as_str();
        assert_eq!(detail("tlsStatus"), "tls_ok");
        assert_eq!(detail("tlsVersion"), "TLS1.3");
        assert_eq!(detail("tlsError"), "none");
        assert_eq!(detail("tlsFailureStage"), "none");
        assert_eq!(detail("tlsReportedAttempt"), "tlsRetry");
        assert_eq!(detail("tls13Status"), "tls_handshake_failed");
        assert_eq!(detail("tls13Error"), "connection timed out");
        assert_eq!(detail("tlsRetryStatus"), "tls_ok");
        assert_eq!(detail("tlsRetryNegotiatedAlpn"), "http/1.1");
        assert!(!result.details.iter().any(|detail| detail.key == "tls13NegotiatedAlpn"));
        assert_eq!(detail("retryOnlySuccess"), "true");
        assert_eq!(detail("tls12Error"), "connection timed out");
        assert_eq!(detail("connectedIp"), "127.0.0.2");
        let domain = observation_for_probe(&result).unwrap().domain.unwrap();
        assert_eq!(domain.transport_failure, TransportFailureKind::None);
        assert_eq!(domain.tls_error, None);
    }

    #[test]
    fn domain_summary_uses_the_clear_attempt_with_a_measured_peer() {
        let tls13 = TlsObservation {
            error: Some("no addresses".into()),
            failure_stage: Some(ProbeStreamFailureStage::DnsResolution),
            ..failed_probe()
        };
        let tls12 = TlsObservation {
            failure_stage: Some(ProbeStreamFailureStage::TlsHandshake),
            transport_open_ms: Some(1),
            tls_handshake_ms: Some(200),
            tls_server_hello_received: Some(false),
            connected_addr: Some("127.0.0.2:443".parse().unwrap()),
            ..failed_probe()
        };
        let http_server = crate::test_fixtures::HttpTextServer::start_text("HTTP/1.1 200 OK", "ok");
        let target = DomainTarget {
            host: "localhost".into(),
            connect_ip: Some("127.0.0.1".into()),
            connect_ips: Vec::new(),
            https_port: Some(443),
            http_port: Some(http_server.port()),
            http_path: "/".into(),
            is_control: false,
            control_tier: None,
            concurrency_probe: None,
        };
        let result = super::run_domain_probe_with_tls_probe(
            &target,
            &super::TransportConfig::Direct { route_experiment: None },
            None,
            |_, _, profile| match profile {
                TlsClientProfile::Tls13Only => tls13.clone(),
                TlsClientProfile::Tls12Only => tls12.clone(),
                _ => failed_probe(),
            },
            |_, _, _| super::VolumeLegObservation::not_run("fixture"),
        )
        .unwrap();
        let detail = |key: &str| result.details.iter().find(|detail| detail.key == key).unwrap().value.as_str();
        assert_eq!(detail("tlsReportedAttempt"), "tls12");
        assert_eq!(detail("connectedIp"), "127.0.0.2");
        assert_eq!(detail("tlsError"), "connection timed out");
        assert_eq!(detail("tlsFailureStage"), "tls_handshake");
        assert_eq!(detail("tls13Error"), "no addresses");
    }

    #[test]
    fn protocol_version_alert_does_not_convert_a_split_to_tls_ok() {
        let connected_addr = Some("127.0.0.1:443".parse().unwrap());
        let tls13 = TlsObservation {
            status: "tls_ok".into(),
            version: Some("TLS1.3".into()),
            negotiated_alpn: None,
            error: None,
            failure_stage: None,
            failure_duration_ms: None,
            connected_addr,
            ..failed_probe()
        };
        let tls12 = TlsObservation {
            error: Some("received fatal alert: ProtocolVersion".into()),
            failure_stage: Some(ProbeStreamFailureStage::TlsHandshake),
            tls_alert_code: Some(70),
            tls_server_hello_received: Some(false),
            tls_handshake_ms: Some(2),
            connected_addr,
            ..failed_probe()
        };
        let http_server = crate::test_fixtures::HttpTextServer::start_text("HTTP/1.1 200 OK", "ok");
        let target = DomainTarget {
            host: "localhost".into(),
            connect_ip: Some("127.0.0.1".into()),
            connect_ips: vec![],
            https_port: Some(9),
            http_port: Some(http_server.port()),
            http_path: "/".into(),
            is_control: false,
            control_tier: None,
            concurrency_probe: None,
        };
        let result = super::run_domain_probe_with_tls_probe(
            &target,
            &super::TransportConfig::Direct { route_experiment: None },
            None,
            |_, _, profile| match profile {
                TlsClientProfile::Tls13Only => tls13.clone(),
                TlsClientProfile::Tls12Only => tls12.clone(),
                _ => failed_probe(),
            },
            |_, _, _| super::VolumeLegObservation::not_run("fixture"),
        )
        .unwrap();

        assert_eq!(result.outcome, "tls_version_split");
        assert!(!result.details.iter().any(|detail| detail.key == "tls13AlertCode"));
        assert!(
            result
                .details
                .iter()
                .any(|detail| { detail.key == "tlsVersionComparisonScope" && detail.value == "same_peer" })
        );
        assert!(result.details.iter().any(|detail| detail.key == "tls12AlertCode" && detail.value == "70"));
        assert!(result.details.iter().any(|detail| detail.key == "tls12AlertSource" && detail.value == "unknown"));
    }

    #[test]
    fn proxied_domain_does_not_report_a_local_resolver_result() {
        use std::io::{Read, Write};
        use std::net::TcpListener;
        use std::time::Duration;

        use crate::types::DomainTarget;
        use ripdpi_diagnostics_tls::tls::TlsObservation;

        let proxy = TcpListener::bind("127.0.0.1:0").unwrap();
        let transport = super::TransportConfig::Socks5 {
            host: "127.0.0.1".into(),
            port: proxy.local_addr().unwrap().port(),
            credentials: None,
        };
        let target = DomainTarget {
            host: "localhost".into(),
            connect_ip: None,
            connect_ips: Vec::new(),
            https_port: Some(443),
            http_port: Some(80),
            http_path: "/".into(),
            is_control: false,
            control_tier: None,
            concurrency_probe: None,
        };
        proxy.set_nonblocking(true).unwrap();
        std::thread::scope(|scope| {
            scope.spawn(move || {
                let deadline = std::time::Instant::now() + Duration::from_secs(2);
                let mut stream = loop {
                    match proxy.accept() {
                        Ok((stream, _)) => break stream,
                        Err(err) if err.kind() == std::io::ErrorKind::WouldBlock => {
                            assert!(std::time::Instant::now() < deadline, "no SOCKS connection");
                            std::thread::sleep(Duration::from_millis(5));
                        }
                        Err(err) => panic!("SOCKS accept: {err}"),
                    }
                };
                stream.set_nonblocking(false).unwrap();
                stream.set_read_timeout(Some(Duration::from_secs(2))).unwrap();
                let mut greeting = [0; 3];
                stream.read_exact(&mut greeting).unwrap();
                assert_eq!(greeting, [5, 1, 0]);
                stream.write_all(&[5, 0]).unwrap();
                let mut request = [0; 16];
                stream.read_exact(&mut request).unwrap();
                assert_eq!(&request, b"\x05\x01\x00\x03\x09localhost\x00\x50");
                stream.write_all(&[5, 0, 0, 1, 127, 0, 0, 1, 0, 80]).unwrap();
                let mut request = Vec::new();
                let mut byte = [0];
                while !request.ends_with(b"\r\n\r\n") {
                    assert!(request.len() < 1024);
                    stream.read_exact(&mut byte).unwrap();
                    request.push(byte[0]);
                }
                assert!(request.starts_with(b"GET / HTTP/1.1\r\nHost: localhost\r\n"));
                stream.write_all(b"HTTP/1.1 200 OK\r\nContent-Length: 2\r\n\r\nok").unwrap();
            });
            let result = super::run_domain_probe_with_tls_probe(
                &target,
                &transport,
                None,
                |_, _, _| TlsObservation {
                    status: "tls_ok".into(),
                    error: None,
                    failure_stage: None,
                    ..failed_probe()
                },
                |_, _, _| super::VolumeLegObservation::not_run("fixture"),
            )
            .unwrap();
            assert!(result.details.iter().any(|detail| detail.key == "httpStatus" && detail.value == "http_ok"));
            assert!(!result.details.iter().any(|detail| detail.key == "resolved"));
        });
    }

    #[test]
    fn handshake_success_is_backed_or_weakened_by_the_volume_leg() {
        use ripdpi_diagnostics_fat_header::fat_header::{StallDirection, StallEndMode, VolumeStatus};
        let ok = TlsObservation {
            status: "tls_ok".into(),
            error: None,
            failure_stage: None,
            connected_addr: Some("127.0.0.2:8443".parse().unwrap()),
            ..failed_probe()
        };
        let leg = |status| super::VolumeLegObservation { status, ..super::VolumeLegObservation::not_run("fixture") };
        let stalled = super::VolumeLegObservation {
            stall_direction: Some(StallDirection::Download),
            stall_end_mode: Some(StallEndMode::Silence),
            stall_bytes: 16_384,
            ordinary_exchange: Some(true),
            ..leg(VolumeStatus::Stalled)
        };
        for (volume, outcome) in [
            (leg(VolumeStatus::Verified), "tls_ok"),
            (leg(VolumeStatus::NotCovered), "tls_handshake_only"),
            (leg(VolumeStatus::Refused), "tls_handshake_only"),
            (stalled, "tls_post_handshake_stall"),
        ] {
            let target = DomainTarget {
                host: "localhost".into(),
                connect_ip: Some("127.0.0.1".into()),
                connect_ips: vec![],
                https_port: Some(9),
                http_port: Some(9),
                http_path: "/".into(),
                is_control: false,
                control_tier: None,
                concurrency_probe: None,
            };
            let mut leg_targets = Vec::new();
            let result = super::run_domain_probe_with_tls_probe(
                &target,
                &super::TransportConfig::Direct { route_experiment: None },
                None,
                |_, _, _| ok.clone(),
                |targets, port, _| {
                    leg_targets.push((targets.to_vec(), port));
                    volume.clone()
                },
            )
            .unwrap();
            assert_eq!(result.outcome, outcome, "{result:?}");
            assert_eq!(leg_targets.len(), 1);
            assert_eq!(leg_targets[0].1, 8443);
            let detail = |key: &str| result.details.iter().find(|detail| detail.key == key).map(|d| d.value.as_str());
            assert_eq!(detail("volumeStatus"), Some(volume.status.as_str()));
            assert_eq!(detail("tlsStatus"), Some("tls_ok"));
            if outcome == "tls_post_handshake_stall" {
                assert_eq!(detail("stallDirection"), Some("download"));
                assert_eq!(detail("stallEndMode"), Some("silence"));
                assert_eq!(detail("stallBytes"), Some("16384"));
                assert_eq!(detail("ordinaryExchange"), Some("ok"));
            }
        }
    }

    #[test]
    fn domain_probe_uses_later_pinned_address_and_preserves_host() {
        use crate::test_fixtures::HttpTextServer;
        use crate::types::DomainTarget;
        let server = HttpTextServer::start(|request| {
            assert!(String::from_utf8_lossy(&request).contains("\r\nHost: localhost:"));
            b"HTTP/1.1 200 OK\r\nContent-Length: 2\r\nConnection: close\r\n\r\nok".to_vec()
        });
        let target = DomainTarget {
            host: "localhost".into(),
            connect_ip: Some("::1".into()),
            connect_ips: vec!["127.0.0.1".into()],
            https_port: Some(9),
            http_port: Some(server.port()),
            http_path: "/".into(),
            is_control: false,
            control_tier: None,
            concurrency_probe: None,
        };
        let result = super::run_domain_probe(&target, &super::TransportConfig::Direct { route_experiment: None }, None);
        assert_eq!(result.outcome, "http_ok");
    }

    #[test]
    fn http_status_details_extract_code_and_class() {
        assert_eq!(http_status_code("http_status_301"), "301");
        assert_eq!(http_status_class("http_status_200"), "success");
        assert_eq!(http_status_class("http_status_301"), "redirect");
        assert_eq!(http_status_class("http_status_400"), "client_error");
        assert_eq!(http_status_class("http_status_503"), "server_error");
    }

    #[test]
    fn http_status_details_classify_symbolic_statuses() {
        assert_eq!(http_status_code("http_ok"), "");
        assert_eq!(http_status_class("http_ok"), "success");
        assert_eq!(http_status_class("http_blockpage"), "blockpage");
        assert_eq!(http_status_class("http_unreachable"), "unreachable");
        assert_eq!(http_status_class("not_run"), "not_run");
        assert_eq!(http_status_class("weird"), "unknown");
    }
}
