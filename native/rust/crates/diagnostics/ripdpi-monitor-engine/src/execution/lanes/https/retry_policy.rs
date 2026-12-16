mod handshake;

use crate::connectivity::append_tls_attempt_details;
use crate::tls::ProbeStreamOptions;
use crate::transport::TransportConfig;
use crate::types::{DomainTarget, ProbeDetail};

use self::handshake::retry_tls13_handshake;

pub(super) struct HttpsRetryDecision {
    pub(super) final_outcome: String,
}

pub(super) fn apply_https_retry_policy(
    transport: &TransportConfig,
    target: &DomainTarget,
    options: &ProbeStreamOptions<'_>,
    should_abort: &(dyn Fn() -> Option<&'static str> + Sync),
    https_port: u16,
    outcome: &str,
    details: &mut Vec<ProbeDetail>,
) -> HttpsRetryDecision {
    if outcome == "tls_handshake_failed" && should_abort().is_none() {
        let retry = retry_tls13_handshake(transport, target, options, should_abort, https_port);
        let retry_success = retry.status == "tls_ok";
        append_tls_attempt_details(details, "tlsRetry", &retry, transport);
        details.push(ProbeDetail { key: "retryOnlySuccess".to_string(), value: retry_success.to_string() });
        details.push(ProbeDetail { key: "probeRetryCount".to_string(), value: "1".to_string() });
        let final_outcome = outcome.to_string();

        HttpsRetryDecision { final_outcome }
    } else {
        details.push(ProbeDetail { key: "probeRetryCount".to_string(), value: "0".to_string() });
        HttpsRetryDecision { final_outcome: outcome.to_string() }
    }
}

#[cfg(test)]
mod tests {
    use std::net::{Ipv4Addr, SocketAddr, TcpListener};
    use std::sync::Arc;
    use std::thread::JoinHandle;

    use rustls::pki_types::PrivateKeyDer;
    use rustls::{ServerConfig, ServerConnection};

    use crate::tls::{NoCertificateVerification, ProbeStreamOptions};
    use crate::transport::TransportConfig;
    use crate::types::{DomainTarget, ProbeDetail};

    use super::apply_https_retry_policy;

    #[test]
    fn retry_only_success_is_not_promoted_to_stable_tls_success() {
        let server = TlsHandshakeServer::spawn();
        let target = DomainTarget {
            host: "localhost".to_string(),
            connect_ip: Some(Ipv4Addr::LOCALHOST.to_string()),
            connect_ips: Vec::new(),
            https_port: Some(server.addr.port()),
            http_port: None,
            http_path: "/".to_string(),
            is_control: false,
            control_tier: None,
            concurrency_probe: None,
        };
        let transport = TransportConfig::Direct { route_experiment: None };
        let verifier: Arc<dyn rustls::client::danger::ServerCertVerifier> = Arc::new(NoCertificateVerification);
        let mut details = Vec::<ProbeDetail>::new();

        let decision = apply_https_retry_policy(
            &transport,
            &target,
            &ProbeStreamOptions {
                certificate_policy: crate::tls::ProbeCertificatePolicy::Custom(&verifier),
                ..ProbeStreamOptions::default()
            },
            &|| None,
            server.addr.port(),
            "tls_handshake_failed",
            &mut details,
        );

        assert_eq!(decision.final_outcome, "tls_handshake_failed");
        assert_eq!(detail_value(&details, "tlsRetryStatus"), "tls_ok");
        assert_eq!(detail_value(&details, "retryOnlySuccess"), "true");
        assert_eq!(detail_value(&details, "probeRetryCount"), "1");
        server.join();
    }

    fn detail_value<'a>(details: &'a [ProbeDetail], key: &str) -> &'a str {
        details.iter().find(|detail| detail.key == key).map(|detail| detail.value.as_str()).expect("detail exists")
    }

    struct TlsHandshakeServer {
        addr: SocketAddr,
        handle: JoinHandle<()>,
    }

    impl TlsHandshakeServer {
        fn spawn() -> Self {
            let certificate =
                rcgen::generate_simple_self_signed(vec!["localhost".to_string()]).expect("self-signed certificate");
            let cert_der = certificate.cert.der().clone();
            let key_der = PrivateKeyDer::Pkcs8(certificate.signing_key.serialize_der().into());
            let config = ServerConfig::builder_with_provider(rustls::crypto::aws_lc_rs::default_provider().into())
                .with_safe_default_protocol_versions()
                .expect("aws-lc-rs provider supports default TLS versions")
                .with_no_client_auth()
                .with_single_cert(vec![cert_der], key_der)
                .expect("server config");
            let listener = TcpListener::bind((Ipv4Addr::LOCALHOST, 0)).expect("bind fixture");
            let addr = listener.local_addr().expect("fixture addr");
            let handle = std::thread::spawn(move || {
                let (mut socket, _) = listener.accept().expect("accept fixture connection");
                let mut connection = ServerConnection::new(Arc::new(config)).expect("server connection");
                while connection.is_handshaking() {
                    connection.complete_io(&mut socket).expect("server handshake");
                }
            });

            Self { addr, handle }
        }

        fn join(self) {
            self.handle.join().expect("fixture thread");
        }
    }
}
