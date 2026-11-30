fn silent_after_first_response(answer_control: bool) -> (u16, std::thread::JoinHandle<()>) {
    use std::io::{Read, Write};
    let listener = std::net::TcpListener::bind("127.0.0.1:0").unwrap();
    let port = listener.local_addr().unwrap().port();
    let handle = std::thread::spawn(move || {
        let (mut fat, _) = listener.accept().unwrap();
        crate::test_fixtures::read_until_marker(&mut fat, b"\r\n\r\n");
        fat.write_all(b"HTTP/1.1 200 OK\r\nContent-Length: 0\r\n\r\n").unwrap();
        let (mut control, _) = listener.accept().unwrap();
        let request = crate::test_fixtures::read_until_marker(&mut control, b"\r\n\r\n");
        assert!(request.len() < 256, "the control is an ordinary request");
        if answer_control {
            control.write_all(b"HTTP/1.1 200 OK\r\nConnection: close\r\n\r\n").unwrap();
        }
        drop(control);
        let _ = fat.read(&mut [0; 1]);
    });
    (port, handle)
}

#[test]
fn silence_after_threshold_is_evidence_and_the_control_confirms_it() {
    for (answer_control, outcome, confidence, control_after) in
        [(true, "tcp_16kb_blocked", "confirmed", "true"), (false, "tcp_freeze_after_threshold", "unconfirmed", "false")]
    {
        let (port, server) = silent_after_first_response(answer_control);
        let result = super::run_tcp_probe(
            &tcp_target(port, None),
            &[],
            &super::TransportConfig::Direct { route_experiment: None },
            None,
        );
        server.join().unwrap();
        let detail = |key| result.details.iter().find(|detail| detail.key == key).unwrap().value.as_str();
        assert_eq!(result.outcome, outcome, "{result:?}");
        assert_eq!(detail("tcpAttentionConfidence"), confidence);
        assert_eq!(detail("stallEndMode"), "silence");
        assert_eq!(detail("stallPosition"), "after_threshold");
        assert_eq!(detail("controlBefore"), "true");
        assert_eq!(detail("controlAfter"), control_after);
        assert_eq!(detail("bytesAtLastResponse"), "8261");
        assert!(detail("bytesAtStall").parse::<usize>().unwrap() >= 16 * 1024);
        assert_eq!(detail("tlsRecordsAtStall"), "");
    }
}

fn tcp_target(port: u16, sni: Option<&str>) -> crate::types::TcpTarget {
    crate::types::TcpTarget {
        id: "local-transfer".into(),
        provider: "Local transfer".into(),
        ip: "127.0.0.1".into(),
        port,
        sni: sni.map(str::to_string),
        host_header: None,
        asn: None,
        fat_header_requests: Some(3),
        alt_port: None,
    }
}

#[test]
fn evidence_whitelist_rejects_http_errors_and_short_success() {
    use crate::test_fixtures::{FatServerMode, TlsHttpServer, TlsMode};
    for response in [
        &b"HTTP/1.1 403 Forbidden\r\nContent-Length: 0\r\nConnection: close\r\n\r\n"[..],
        &b"HTTP/1.1 200 OK\r\nContent-Length: 0\r\nConnection: close\r\n\r\n"[..],
    ] {
        let server =
            TlsHttpServer::start(TlsMode::Single("original.example".into()), FatServerMode::HttpResponse(response));
        let result = super::run_tcp_probe(
            &tcp_target(server.port(), Some("original.example")),
            &["allowed.example".into()],
            &super::TransportConfig::Direct { route_experiment: None },
            None,
        );
        assert_eq!(result.outcome, "inconclusive", "{result:?}");
        assert!(result.details.iter().any(|d| d.key == "responsesSeen" && d.value == "1"), "{result:?}");
    }
}

#[test]
fn evidence_whitelist_accepts_completed_transfer() {
    use crate::test_fixtures::{FatServerMode, TlsHttpServer, TlsMode};
    let server = TlsHttpServer::start(
        TlsMode::Single("original.example".into()),
        FatServerMode::AllowSni { name: "allowed.example".into(), host: "original.example".into() },
    );
    let result = super::run_tcp_probe(
        &tcp_target(server.port(), Some("original.example")),
        &["allowed.example".into()],
        &super::TransportConfig::Direct { route_experiment: None },
        None,
    );
    assert_eq!(result.outcome, "whitelist_sni_ok", "{result:?}");
    assert!(result.details.iter().any(|d| d.key == "selectedSni" && d.value == "allowed.example"));
    assert!(result.details.iter().any(|d| d.key == "responsesSeen" && d.value == "3"));
    let attempts = &result.details.iter().find(|detail| detail.key == "attempts").unwrap().value;
    assert!(attempts.contains("original.example:inconclusive:initial"));
    assert!(attempts.contains("allowed.example:ok:alternate_sni"));
}

#[test]
fn evidence_clean_close_keeps_bytes_without_a_cutoff_claim() {
    use crate::test_fixtures::{FatServerMode, PlainFatHeaderServer};
    let server = PlainFatHeaderServer::start(FatServerMode::CutoffAtThreshold);
    let result = super::run_tcp_probe(
        &tcp_target(server.port(), None),
        &[],
        &super::TransportConfig::Direct { route_experiment: None },
        None,
    );
    let tcp = ripdpi_diagnostics_classification::observations::observation_for_probe(&result).unwrap().tcp.unwrap();
    assert!(tcp.bytes_sent.unwrap() >= 16 * 1024);
    assert_eq!(tcp.responses_seen, Some(1));
    assert_eq!(tcp.observed_window_size, None);
    assert_eq!(tcp.rst_origin, None);
    assert_eq!(tcp.tcp_block_method, None);
    assert_eq!(tcp.rst_timing_ms, None);
    assert_eq!(result.outcome, "inconclusive");
    assert!(result.details.iter().any(|d| d.key == "failureStage" && d.value == "response_read"));
    assert!(result.details.iter().any(|d| d.key == "stallEndMode" && d.value == "fin"), "{result:?}");
    assert!(result.details.iter().any(|d| d.key == "controlAfter" && d.value == "not_run"));
}

#[test]
fn connection_refusal_with_tls_selected_retries_before_handshake() {
    let listener = std::net::TcpListener::bind("127.0.0.1:0").unwrap();
    let port = listener.local_addr().unwrap().port();
    drop(listener);
    let result = super::run_tcp_probe(
        &tcp_target(port, Some("control.test")),
        &["alternate.test".to_string()],
        &super::TransportConfig::Direct { route_experiment: None },
        None,
    );

    assert_eq!(result.outcome, "tcp_connect_failed", "{result:?}");
    let attempts = &result.details.iter().find(|detail| detail.key == "attempts").unwrap().value;
    assert_eq!(attempts.split('|').count(), 2);
    assert!(!attempts.contains("alternate.test"));
    assert!(result.details.iter().any(|detail| detail.key == "failureStage" && detail.value == "tcp_connect"));
    assert!(result.details.iter().any(|detail| detail.key == "probeRetryCount" && detail.value == "1"));
}

#[test]
fn http_refusal_does_not_retry_connect() {
    use crate::test_fixtures::{FatServerMode, PlainFatHeaderServer};
    let server = PlainFatHeaderServer::start(FatServerMode::HttpResponse(
        b"HTTP/1.1 431 Request Header Fields Too Large\r\nConnection: close\r\n\r\n",
    ));
    let result = super::run_tcp_probe(
        &tcp_target(server.port(), None),
        &[],
        &super::TransportConfig::Direct { route_experiment: None },
        None,
    );

    assert_eq!(result.outcome, "inconclusive");
    assert!(result.details.iter().any(|detail| detail.key == "failureStage" && detail.value == "http_response"));
    assert!(result.details.iter().any(|detail| detail.key == "probeRetryCount" && detail.value == "0"));
    assert!(result.details.iter().any(|detail| detail.key == "responsesSeen" && detail.value == "1"));
}

#[test]
fn cancel_during_second_response_preserves_the_first_response() {
    use std::io::{Read, Write};
    use std::sync::atomic::{AtomicBool, Ordering};
    use std::time::{Duration, Instant};

    let listener = std::net::TcpListener::bind("127.0.0.1:0").unwrap();
    let port = listener.local_addr().unwrap().port();
    let cancel = AtomicBool::new(false);
    std::thread::scope(|scope| {
        let cancel = &cancel;
        let peer = scope.spawn(move || {
            let (mut peer, _) = listener.accept().unwrap();
            peer.set_read_timeout(Some(Duration::from_secs(3))).unwrap();
            let first = crate::test_fixtures::read_until_marker(&mut peer, b"\r\n\r\n");
            assert!(first.starts_with(b"HEAD / HTTP/1.1\r\n"));
            peer.write_all(b"HTTP/1.1 200 OK\r\n\r\n").unwrap();
            let second = crate::test_fixtures::read_until_marker(&mut peer, b"\r\n\r\n");
            assert!(second.starts_with(b"HEAD / HTTP/1.1\r\n"));
            let cancelled_at = Instant::now();
            cancel.store(true, Ordering::Release);
            assert_eq!(peer.read(&mut [0]).unwrap(), 0, "an additional request was sent");
            (cancelled_at, first.len() + second.len())
        });
        let result = super::run_tcp_probe_with_cancel(
            &tcp_target(port, None),
            &[],
            &super::TransportConfig::Direct { route_experiment: None },
            None,
            cancel,
        );
        let finished_at = Instant::now();
        let (cancelled_at, bytes_read) = peer.join().unwrap();
        assert!(finished_at.duration_since(cancelled_at) < Duration::from_millis(900));
        assert_eq!(result.outcome, "inconclusive");
        let detail = |key| result.details.iter().find(|detail| detail.key == key).unwrap().value.as_str();
        assert_eq!(detail("lastError"), "scan_cancelled");
        assert_eq!(detail("bytesSent"), bytes_read.to_string());
        assert_eq!(detail("responsesSeen"), "1");
        assert_eq!(detail("probeRetryCount"), "0");
    });
}

#[test]
fn alternate_sni_candidates_skip_duplicates_baseline_and_non_dns_names() {
    let target = tcp_target(443, Some("Base.Example."));
    let inputs = [
        "",
        "BASE.EXAMPLE",
        "127.0.0.1",
        "bad:abc",
        "a.example.",
        "A.EXAMPLE",
        "b.example",
        "c.example",
        "d.example",
        "e.example",
    ]
    .map(str::to_string);

    assert_eq!(
        super::distinct_sni_candidates(&target, "Base.Example.", &inputs),
        ["a.example", "b.example", "c.example", "d.example"],
    );
}
