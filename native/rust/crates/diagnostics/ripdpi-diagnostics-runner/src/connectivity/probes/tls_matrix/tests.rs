use super::*;
use rustls::pki_types::PrivateKeyDer;
use std::net::{Ipv4Addr, Ipv6Addr, TcpListener};
use std::sync::Arc;

#[test]
fn classifies_only_complete_comparable_patterns() {
    for (cells, expected) in [
        (["OK"; 4], "ALL_OK"),
        (["TLS_ERROR", "OK", "TIMEOUT", "OK"], "NAME_PATTERN"),
        (["OK", "TIMEOUT", "OK", "TLS_ERROR"], "NAME_PATTERN"),
        (["OK", "OK", "TLS_ERROR", "CONNECT_ERROR"], "ADDRESS_PATTERN"),
        (["TIMEOUT", "TIMEOUT", "OK", "OK"], "ADDRESS_PATTERN"),
        (["OK", "CONNECT_ERROR", "OK", "TLS_ERROR"], "MIXED"),
        (["OK", "TLS_ERROR", "TLS_ERROR", "OK"], "MIXED"),
        (["OK", "CERTIFICATE_ERROR", "OK", "CERTIFICATE_ERROR"], "INCONCLUSIVE"),
        (["OK", "OK", "OK", "NOT_RUN"], "INCONCLUSIVE"),
        (["TLS_ERROR"; 4], "INCONCLUSIVE"),
    ] {
        assert_eq!(classify(&cells), expected, "{cells:?}");
    }
}

#[test]
fn raw_path_and_cancellation_are_checked_before_opening_a_socket() {
    let config = TlsHopComparisonConfig {
        host: "192.0.2.1".into(),
        second_ip: Some("192.0.2.2".into()),
        control_sni: "one.example".into(),
        test_sni: "two.example".into(),
    };
    for (raw_path, cancel, outcome) in [(true, true, "tls_matrix_cancelled"), (false, false, "tls_matrix_unsupported")]
    {
        let report = crate::connectivity::run_tls_hop_comparison(
            &config,
            &direct_transport(),
            raw_path,
            &AtomicBool::new(cancel),
        );
        assert_eq!(report.outcome, outcome);
        assert_eq!(report.target, "TLS address/name matrix");
        let evidence = &report.details.iter().find(|d| d.key == "tlsMatrixEvidence").unwrap().value;
        assert_eq!(evidence.matches("NOT_RUN").count(), 4);
        assert!(!evidence.contains("192.0.2.") && !evidence.contains(".example"));
    }
}

#[test]
fn pins_the_socket_to_the_ip_sends_the_requested_sni_and_rejects_untrusted_certificate() {
    let listener = TcpListener::bind((Ipv4Addr::LOCALHOST, 0)).unwrap();
    let destination = listener.local_addr().unwrap();
    let second = TcpListener::bind((Ipv6Addr::LOCALHOST, destination.port())).unwrap();
    let second_ip = second.local_addr().unwrap().ip();
    let cert = rcgen::generate_simple_self_signed(vec!["one.example".into(), "two.example".into()]).unwrap();
    let config = rustls::ServerConfig::builder_with_provider(rustls::crypto::aws_lc_rs::default_provider().into())
        .with_safe_default_protocol_versions()
        .unwrap()
        .with_no_client_auth()
        .with_single_cert(vec![cert.cert.der().clone()], PrivateKeyDer::Pkcs8(cert.signing_key.serialize_der().into()))
        .unwrap();
    let server = std::thread::spawn(move || {
        let config = Arc::new(config);
        for listener in [listener, second] {
            for name in ["one.example", "two.example"] {
                let (mut stream, _) = listener.accept().unwrap();
                stream.set_read_timeout(Some(Duration::from_secs(2))).unwrap();
                let mut connection = rustls::ServerConnection::new(config.clone()).unwrap();
                while connection.is_handshaking() {
                    if connection.complete_io(&mut stream).is_err() {
                        break;
                    }
                }
                assert_eq!(connection.server_name(), Some(name));
            }
        }
    });
    let mut cells = ["NOT_RUN"; 4];
    assert_eq!(
        measure(
            destination.port(),
            [destination.ip(), second_ip],
            ["one.example", "two.example"],
            &AtomicBool::new(false),
            &mut cells
        ),
        "INCONCLUSIVE"
    );
    assert_eq!(cells, ["CERTIFICATE_ERROR"; 4]);
    server.join().unwrap();
}

#[test]
fn server_silence_and_scan_expiry_are_distinct_from_connection_failure() {
    use std::io::Read;
    let listener = TcpListener::bind((Ipv4Addr::LOCALHOST, 0)).unwrap();
    let addr = listener.local_addr().unwrap();
    let server = std::thread::spawn(move || {
        for _ in 0..2 {
            let (mut socket, _) = listener.accept().unwrap();
            socket.set_read_timeout(Some(Duration::from_secs(3))).unwrap();
            let mut hello = Vec::new();
            socket.read_to_end(&mut hello).unwrap();
            assert_eq!(hello.first(), Some(&22));
        }
    });
    for (scan_limited, expected) in [(false, Ok("TIMEOUT")), (true, Err("INCONCLUSIVE"))] {
        assert_eq!(
            with_scan_io_deadline(Some(Instant::now() + Duration::from_millis(200)), || {
                handshake(addr.ip(), addr.port(), "one.example", scan_limited, &|| None)
            }),
            expected
        );
    }
    server.join().unwrap();
    assert_eq!(handshake(addr.ip(), addr.port(), "one.example", false, &|| None), Ok("CONNECT_ERROR"));
}

#[test]
fn a_server_certificate_required_alert_is_a_certificate_error() {
    use std::io::{Read, Write};
    let listener = TcpListener::bind((Ipv4Addr::LOCALHOST, 0)).unwrap();
    let addr = listener.local_addr().unwrap();
    let server = std::thread::spawn(move || {
        let (mut socket, _) = listener.accept().unwrap();
        socket.set_read_timeout(Some(Duration::from_secs(2))).unwrap();
        let mut header = [0; 5];
        socket.read_exact(&mut header).unwrap();
        let mut hello = vec![0; usize::from(u16::from_be_bytes([header[3], header[4]]))];
        socket.read_exact(&mut hello).unwrap();
        socket.write_all(&[21, 3, 3, 0, 2, 2, 116]).unwrap();
    });
    assert_eq!(handshake(addr.ip(), addr.port(), "one.example", false, &|| None), Ok("CERTIFICATE_ERROR"));
    server.join().unwrap();
}

#[test]
fn a_tls_failure_before_the_first_write_is_not_name_evidence() {
    use std::io::Read;
    let listener = TcpListener::bind((Ipv4Addr::LOCALHOST, 0)).unwrap();
    let addr = listener.local_addr().unwrap();
    assert_eq!(handshake(addr.ip(), addr.port(), "invalid name", false, &|| None), Ok("CONNECT_ERROR"));
    let (mut stream, _) = listener.accept().unwrap();
    assert_eq!(stream.read(&mut [0u8]).unwrap(), 0);
}
