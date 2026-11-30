use std::collections::HashMap;
use std::io;
use std::sync::Arc;
use std::time::Duration;

use tokio::sync::{Mutex, mpsc};

use crate::auth::PrivacyPassCache;
use crate::client::MasqueClientInner;
use crate::config::{MasqueConfig, MasqueTcpProtocol};
use crate::migration::QuicMigrationState;
use crate::response::{AttemptError, bounded_attempt};
use crate::transport::AsyncIo;
use crate::transport::h2::{attempt_h2_connect_tcp, attempt_h2_connect_tcp_over_transport};
use crate::udp_relay::MasqueUdpRelay;
use crate::validation::validate_config;

const H3_TCP_UNSUPPORTED_TOKEN: &str = "masque_h3_tcp_unsupported";

pub struct MasqueClient {
    pub(crate) inner: Arc<MasqueClientInner>,
}

impl MasqueClient {
    pub fn new(config: MasqueConfig) -> io::Result<Self> {
        validate_config(&config)?;
        let provider_client = reqwest::Client::builder()
            .timeout(Duration::from_secs(15))
            .build()
            .map_err(|error| io::Error::other(format!("failed to build Privacy Pass provider client: {error}")))?;

        Ok(Self {
            inner: Arc::new(MasqueClientInner {
                config,
                provider_client,
                privacy_pass_cache: Mutex::new(PrivacyPassCache::default()),
                migration: QuicMigrationState::not_attempted(),
            }),
        })
    }

    pub async fn connect(config: &MasqueConfig, target: &str) -> io::Result<Box<dyn AsyncIo>> {
        Self::new(config.clone())?.connect_tcp(target).await
    }

    pub async fn connect_over<S>(config: &MasqueConfig, transport: S, target: &str) -> io::Result<Box<dyn AsyncIo>>
    where
        S: AsyncIo + 'static,
    {
        Self::new(config.clone())?.connect_tcp_over(transport, target).await
    }

    pub async fn connect_tcp(&self, target: &str) -> io::Result<Box<dyn AsyncIo>> {
        match self.inner.config.tcp_protocol {
            MasqueTcpProtocol::Http2 => match self.connect_tcp_h2(target).await {
                Ok(stream) => {
                    self.inner
                        .migration
                        .record_quic_migration_status("http2_selected", Some("rfc9113_classic_connect"))
                        .await;
                    Ok(stream)
                }
                Err(error) => {
                    self.inner.migration.record_quic_migration_status("failed", Some("http2_connect_failed")).await;
                    Err(error)
                }
            },
            MasqueTcpProtocol::Http3 => {
                self.inner.migration.record_quic_migration_status("failed", Some(H3_TCP_UNSUPPORTED_TOKEN)).await;
                Err(h3_tcp_unsupported())
            }
        }
    }

    pub async fn connect_tcp_over<S>(&self, transport: S, target: &str) -> io::Result<Box<dyn AsyncIo>>
    where
        S: AsyncIo + 'static,
    {
        if self.inner.config.tcp_protocol == MasqueTcpProtocol::Http3 {
            self.inner.migration.record_quic_migration_status("failed", Some(H3_TCP_UNSUPPORTED_TOKEN)).await;
            return Err(h3_tcp_unsupported());
        }
        let auth_header = self.inner.request_auth_header().await?;
        match bounded_attempt(
            "MASQUE H2 CONNECT",
            attempt_h2_connect_tcp_over_transport(&self.inner.config, transport, target, auth_header.as_ref()),
        )
        .await
        {
            Ok(stream) => {
                self.inner
                    .migration
                    .record_quic_migration_status("http2_chained", Some("http2_connect_tcp_over_entry_hop"))
                    .await;
                Ok(Box::new(stream))
            }
            Err(AttemptError::PrivacyPassChallenge(_)) => Err(io::Error::new(
                io::ErrorKind::PermissionDenied,
                "MASQUE Privacy Pass retry is unavailable for chained TCP exits",
            )),
            Err(AttemptError::Io(error)) => {
                self.inner.migration.record_quic_migration_status("failed", Some("http2_chained_connect_failed")).await;
                Err(error)
            }
        }
    }

    pub fn udp_session(&self) -> MasqueUdpRelay {
        let (incoming_tx, incoming_rx) = mpsc::channel(64);
        MasqueUdpRelay { client: Arc::clone(&self.inner), flows: HashMap::new(), incoming_tx, incoming_rx }
    }

    pub fn quic_migration_snapshot(&self) -> (Option<String>, Option<String>) {
        self.inner.migration.quic_migration_snapshot()
    }

    async fn connect_tcp_h2(&self, target: &str) -> io::Result<Box<dyn AsyncIo>> {
        let auth_header = self.inner.request_auth_header().await?;
        let stream = self
            .inner
            .attempt_with_privacy_pass_retry(auth_header, |header| async move {
                bounded_attempt(
                    "MASQUE H2 CONNECT",
                    attempt_h2_connect_tcp(&self.inner.config, target, header.as_ref()),
                )
                .await
            })
            .await?;
        Ok(Box::new(stream))
    }
}

fn h3_tcp_unsupported() -> io::Error {
    io::Error::new(
        io::ErrorKind::Unsupported,
        format!(
            "{H3_TCP_UNSUPPORTED_TOKEN}: HTTP/3 TCP requires RFC 9114 classic CONNECT, which the pinned H3 encoder cannot emit; select HTTP/2"
        ),
    )
}
