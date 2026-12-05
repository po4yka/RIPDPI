use std::net::SocketAddr;
use std::sync::{Arc, Condvar, Mutex};
use std::time::Duration;

use ripdpi_proxy_runtime_adapter::model::runtime_api::{ListenerAddress, RuntimeTelemetryEvent, RuntimeTelemetrySink};
use rustls::client::danger::{HandshakeSignatureValid, ServerCertVerified, ServerCertVerifier};
use rustls::pki_types::{CertificateDer, ServerName, UnixTime};
use rustls::{DigitallySignedStruct, Error as TlsError, SignatureScheme};

// ── StartupLatch ──

#[derive(Default)]
pub struct StartupLatch {
    started: Mutex<bool>,
    ready: Condvar,
}

impl StartupLatch {
    pub fn mark_started(&self) {
        let mut started = self.started.lock().expect("lock startup latch");
        *started = true;
        self.ready.notify_all();
    }

    pub fn wait(&self, timeout: Duration) {
        let started = self.started.lock().expect("lock startup latch");
        let (started, _) =
            self.ready.wait_timeout_while(started, timeout, |started| !*started).expect("wait proxy startup");
        assert!(*started, "proxy listener did not report startup within {timeout:?}");
    }
}

// ── ProxyHarnessTelemetry ──

pub struct ProxyHarnessTelemetry {
    pub startup: Arc<StartupLatch>,
    pub delegate: Option<Arc<dyn RuntimeTelemetrySink>>,
}

impl RuntimeTelemetrySink for ProxyHarnessTelemetry {
    fn on_event(&self, event: RuntimeTelemetryEvent<'_>) {
        match event {
            RuntimeTelemetryEvent::ApplicationTraffic { sent, received } => {
                if let Some(delegate) = &self.delegate {
                    delegate.on_event(RuntimeTelemetryEvent::ApplicationTraffic { sent, received });
                }
            }
            RuntimeTelemetryEvent::ListenerStarted { bind_addr, max_clients, group_count } => {
                if let Some(delegate) = &self.delegate {
                    delegate.on_event(RuntimeTelemetryEvent::ListenerStarted { bind_addr, max_clients, group_count });
                }
                // The latch publishes completed telemetry to callers returning from start_proxy.
                self.startup.mark_started();
            }
            RuntimeTelemetryEvent::ListenerStopped => {
                if let Some(delegate) = &self.delegate {
                    delegate.on_event(RuntimeTelemetryEvent::ListenerStopped);
                }
            }
            RuntimeTelemetryEvent::ClientAccepted => {
                if let Some(delegate) = &self.delegate {
                    delegate.on_event(RuntimeTelemetryEvent::ClientAccepted);
                }
            }
            RuntimeTelemetryEvent::ClientFinished => {
                if let Some(delegate) = &self.delegate {
                    delegate.on_event(RuntimeTelemetryEvent::ClientFinished);
                }
            }
            RuntimeTelemetryEvent::ClientError(error) => {
                if let Some(delegate) = &self.delegate {
                    delegate.on_event(RuntimeTelemetryEvent::ClientError(error));
                }
            }
            RuntimeTelemetryEvent::FailureClassified { target, failure, host } => {
                if let Some(delegate) = &self.delegate {
                    delegate.on_event(RuntimeTelemetryEvent::FailureClassified { target, failure, host });
                }
            }
            RuntimeTelemetryEvent::RouteSelected { target, group_index, host, phase } => {
                if let Some(delegate) = &self.delegate {
                    delegate.on_event(RuntimeTelemetryEvent::RouteSelected { target, group_index, host, phase });
                }
            }
            RuntimeTelemetryEvent::UpstreamConnected { upstream_addr, rtt_ms: upstream_rtt_ms } => {
                if let Some(delegate) = &self.delegate {
                    delegate
                        .on_event(RuntimeTelemetryEvent::UpstreamConnected { upstream_addr, rtt_ms: upstream_rtt_ms });
                }
            }
            RuntimeTelemetryEvent::RouteAdvanced { target, from_group, to_group, trigger, host } => {
                if let Some(delegate) = &self.delegate {
                    delegate.on_event(RuntimeTelemetryEvent::RouteAdvanced {
                        target,
                        from_group,
                        to_group,
                        trigger,
                        host,
                    });
                }
            }
            RuntimeTelemetryEvent::RetryPaced { target, group_index, reason, backoff_ms } => {
                if let Some(delegate) = &self.delegate {
                    delegate.on_event(RuntimeTelemetryEvent::RetryPaced { target, group_index, reason, backoff_ms });
                }
            }
            RuntimeTelemetryEvent::HostAutolearnState {
                enabled,
                learned_host_count,
                penalized_host_count,
                blocked_host_count,
                last_block_signal,
                last_block_provider,
            } => {
                if let Some(delegate) = &self.delegate {
                    delegate.on_event(RuntimeTelemetryEvent::HostAutolearnState {
                        enabled,
                        learned_host_count,
                        penalized_host_count,
                        blocked_host_count,
                        last_block_signal,
                        last_block_provider,
                    });
                }
            }
            RuntimeTelemetryEvent::HostAutolearnEvent { action, host, group_index } => {
                if let Some(delegate) = &self.delegate {
                    delegate.on_event(RuntimeTelemetryEvent::HostAutolearnEvent { action, host, group_index });
                }
            }
            RuntimeTelemetryEvent::ClientSlotExhausted => {
                if let Some(delegate) = &self.delegate {
                    delegate.on_event(RuntimeTelemetryEvent::ClientSlotExhausted);
                }
            }
            RuntimeTelemetryEvent::TlsHandshakeCompleted { target, latency_ms } => {
                if let Some(delegate) = &self.delegate {
                    delegate.on_event(RuntimeTelemetryEvent::TlsHandshakeCompleted { target, latency_ms });
                }
            }
            _ => {}
        }
    }
}

#[cfg(test)]
mod tests {
    use super::*;
    use std::sync::mpsc::{Receiver, SyncSender, sync_channel};

    use super::super::START_TIMEOUT;

    struct BlockingListenerTelemetry {
        entered: SyncSender<(ListenerAddress, usize, usize)>,
        release: Mutex<Receiver<()>>,
    }

    impl RuntimeTelemetrySink for BlockingListenerTelemetry {
        fn on_event(&self, event: RuntimeTelemetryEvent<'_>) {
            if let RuntimeTelemetryEvent::ListenerStarted { bind_addr, max_clients, group_count } = event {
                self.entered.send((bind_addr, max_clients, group_count)).expect("report delegate entry");
                self.release
                    .lock()
                    .expect("lock delegate release")
                    .recv_timeout(START_TIMEOUT)
                    .expect("release delegate");
            }
        }
    }

    #[test]
    fn startup_waits_for_listener_telemetry_delegate() {
        let startup = Arc::new(StartupLatch::default());
        let (entered_tx, entered_rx) = sync_channel(1);
        let (release_tx, release_rx) = sync_channel(1);
        let telemetry = ProxyHarnessTelemetry {
            startup: startup.clone(),
            delegate: Some(Arc::new(BlockingListenerTelemetry {
                entered: entered_tx,
                release: Mutex::new(release_rx),
            })),
        };
        let bind_addr = ListenerAddress::Tcp(SocketAddr::from(([127, 0, 0, 1], 12345)));
        let worker = std::thread::spawn(move || {
            telemetry.on_event(RuntimeTelemetryEvent::ListenerStarted { bind_addr, max_clients: 128, group_count: 2 });
        });

        let forwarded = entered_rx.recv_timeout(START_TIMEOUT).expect("delegate entered");
        let ready_while_delegate_blocked = *startup.started.lock().expect("inspect startup latch");
        release_tx.send(()).expect("release delegate");
        worker.join().expect("listener telemetry worker");

        assert_eq!(forwarded, (bind_addr, 128, 2));
        assert!(!ready_while_delegate_blocked, "startup was published before listener telemetry completed");
        startup.wait(START_TIMEOUT);
    }
}

// ── NoCertificateVerification ──

#[derive(Debug)]
pub struct NoCertificateVerification;

impl ServerCertVerifier for NoCertificateVerification {
    fn verify_server_cert(
        &self,
        _end_entity: &CertificateDer<'_>,
        _intermediates: &[CertificateDer<'_>],
        _server_name: &ServerName<'_>,
        _ocsp_response: &[u8],
        _now: UnixTime,
    ) -> Result<ServerCertVerified, TlsError> {
        Ok(ServerCertVerified::assertion())
    }

    fn verify_tls12_signature(
        &self,
        _message: &[u8],
        _cert: &CertificateDer<'_>,
        _dss: &DigitallySignedStruct,
    ) -> Result<HandshakeSignatureValid, TlsError> {
        Ok(HandshakeSignatureValid::assertion())
    }

    fn verify_tls13_signature(
        &self,
        _message: &[u8],
        _cert: &CertificateDer<'_>,
        _dss: &DigitallySignedStruct,
    ) -> Result<HandshakeSignatureValid, TlsError> {
        Ok(HandshakeSignatureValid::assertion())
    }

    fn supported_verify_schemes(&self) -> Vec<SignatureScheme> {
        vec![
            SignatureScheme::ECDSA_NISTP256_SHA256,
            SignatureScheme::ECDSA_NISTP384_SHA384,
            SignatureScheme::RSA_PSS_SHA256,
            SignatureScheme::RSA_PSS_SHA384,
            SignatureScheme::RSA_PKCS1_SHA256,
            SignatureScheme::RSA_PKCS1_SHA384,
            SignatureScheme::ED25519,
        ]
    }
}
