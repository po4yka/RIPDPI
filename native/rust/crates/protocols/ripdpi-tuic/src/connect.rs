use std::collections::HashMap;
use std::io;
use std::sync::Arc;
use std::sync::atomic::{AtomicU16, AtomicUsize};

use rustls::ClientConfig as RustlsClientConfig;
use rustls::pki_types::CertificateDer;
use rustls::pki_types::pem::PemObject;
use tokio::sync::Mutex;

use crate::client::{AbortOnDrop, ActiveTask, ClientInner, send_heartbeats};
use crate::config::Config;
use crate::endpoint::{build_tls_config, connect_first_reachable, resolve_server_addrs, validate_config};
use crate::migration::QuicMigration;
use crate::protocol::{
    TuicAddress, authenticate_connection, classify_handshake_failure, hint_close_before_server_data,
};
use crate::tcp::{DuplexStream, encode_connect_header};
use crate::udp::{UdpSession, dispatch_incoming_datagrams};

#[derive(Clone)]
pub struct TuicClient {
    inner: Arc<ClientInner>,
}

impl TuicClient {
    /// # Cancel safety:
    /// cancel-safe: validation opens no sockets; the pending carrier is owned until publication.
    pub async fn connect(config: Config) -> io::Result<Self> {
        validate_config(&config)?;
        let additional_roots = additional_roots_from_pem(config.root_certificate_pem.as_deref())?;
        let tls_config = build_tls_config(additional_roots, &config.alpn)?;
        Self::connect_with_tls(config, tls_config).await
    }

    /// # Cancel safety:
    /// cancel-safe: validation and resolution keep no state, and the pending
    /// carrier is owned until publication.
    pub(crate) async fn connect_with_tls(config: Config, tls_config: RustlsClientConfig) -> io::Result<Self> {
        validate_config(&config)?;
        let addrs = resolve_server_addrs(
            &config.server,
            config.server_port,
            config.outbound_bind_ip,
            &config.socket_protection,
        )
        .await?;
        Self::connect_with_addrs(config, tls_config, &addrs).await
    }

    /// # Cancel safety:
    /// cancel-safe: see [`connect_first_reachable`]; the pending carrier is owned until publication.
    pub(crate) async fn connect_with_addrs(
        config: Config,
        tls_config: RustlsClientConfig,
        addrs: &[std::net::SocketAddr],
    ) -> io::Result<Self> {
        let (endpoint, current_socket, connection, socket_spec) =
            connect_first_reachable(&config, &tls_config, addrs).await?;
        // A v4 server completes QUIC/TLS but rejects this client's v5 auth frame,
        // surfacing as an application-close. Classify it so the relay layer can
        // report `TuicVersionUnsupported` instead of a generic protocol error.
        authenticate_connection(&connection, &config)
            .await
            .map_err(|error| classify_handshake_failure(&connection, error))?;
        let max_datagram_size = connection.max_datagram_size();

        let inner = Arc::new(ClientInner {
            dispatch_task: std::sync::OnceLock::new(),
            connection,
            udp_enabled: config.udp_enabled,
            next_assoc_id: AtomicU16::new(1),
            registrations: Mutex::new(HashMap::new()),
            max_datagram_size,
            migration: Arc::new(QuicMigration::new_not_attempted(
                endpoint,
                current_socket,
                socket_spec,
                config.quic_migrate_after_handshake,
            )),
            active_tasks: AtomicUsize::new(0),
        });
        if config.udp_enabled && max_datagram_size.is_some() {
            // The dispatcher holds a weak handle and `ClientInner` owns its
            // abort guard, so it runs while the client or any UDP session is
            // open, and stops when the last of them drops.
            let task = tokio::spawn(dispatch_incoming_datagrams(inner.connection.clone(), Arc::downgrade(&inner)));
            let _ = inner.dispatch_task.set(AbortOnDrop(task));
        }

        if max_datagram_size.is_some() {
            // Detached on purpose: open streams and UDP sessions keep
            // `ClientInner` alive after the last `TuicClient` drops, and they
            // still need heartbeats. The task ends with `ClientInner`.
            tokio::spawn(send_heartbeats(Arc::downgrade(&inner)));
        }

        Ok(Self { inner })
    }

    /// Opens a TUIC `Connect` stream to `authority`.
    ///
    /// # Cancel safety
    ///
    /// cancel-safe: a cancelled call drops its stream. A migration it started
    /// rolls back if the stream did not open, and is otherwise confirmed in
    /// the background, so the stream never waits for the server.
    pub async fn tcp_connect(&self, authority: &str) -> io::Result<DuplexStream> {
        let target = TuicAddress::from_authority(authority)?;
        let migration = self.inner.migration.begin_quic_migration(&self.inner.connection)?;
        match self.open_tcp_stream(&target).await {
            Ok(stream) => {
                if let Some(migration) = migration {
                    migration.confirm_in_background(&self.inner.connection, "path_validated_after_stream_open");
                }
                Ok(stream)
            }
            Err(error) => match migration {
                Some(migration) => {
                    migration.rollback("stream_open_failed_after_rebind")?;
                    self.open_tcp_stream(&target).await
                }
                None => Err(error),
            },
        }
    }

    /// Opens a UDP session on this connection.
    ///
    /// # Cancel safety:
    /// cancel-safe: it does not await.
    pub async fn udp_session(&self) -> io::Result<UdpSession> {
        if let Some(reason) = self.inner.connection.close_reason() {
            return Err(io::Error::new(io::ErrorKind::BrokenPipe, format!("TUIC connection is closed: {reason}")));
        }
        if !self.inner.udp_enabled {
            return Err(io::Error::new(io::ErrorKind::Unsupported, "TUIC UDP relay is disabled by configuration"));
        }
        if self.inner.max_datagram_size.is_none() {
            return Err(io::Error::new(
                io::ErrorKind::Unsupported,
                "TUIC datagram relay is not available on this connection",
            ));
        }

        Ok(UdpSession::new(Arc::clone(&self.inner)))
    }

    /// Whether the QUIC connection is closed (by the peer, a timeout, or a
    /// local close). A closed client cannot open streams or carry datagrams.
    pub fn is_closed(&self) -> bool {
        self.inner.connection.close_reason().is_some()
    }

    pub fn quic_migration_snapshot(&self) -> (Option<String>, Option<String>) {
        self.inner.migration.snapshot()
    }

    /// # Cancel safety:
    /// cancel-safe: a cancelled call drops the half-open stream; nothing else is published.
    async fn open_tcp_stream(&self, target: &TuicAddress) -> io::Result<DuplexStream> {
        // Classify a relay-handshake failure: a v4 server rejects the v5 Connect
        // command by application-closing the connection, which `open_bi` /
        // `encode_connect_header` surface as an error here.
        self.open_tcp_stream_inner(target)
            .await
            .map_err(|error| classify_handshake_failure(&self.inner.connection, error))
            .map_err(|error| hint_close_before_server_data(&self.inner.connection, error))
    }

    /// # Cancel safety:
    /// cancel-safe: the stream is returned only after its Connect header is written.
    async fn open_tcp_stream_inner(&self, target: &TuicAddress) -> io::Result<DuplexStream> {
        let (mut send, recv) = self.inner.connection.open_bi().await?;
        encode_connect_header(&mut send, target).await?;
        Ok(DuplexStream {
            send,
            recv,
            connection: self.inner.connection.clone(),
            _active: ActiveTask::new(Arc::clone(&self.inner)),
        })
    }
}

/// Parse the optional PEM trust anchor into DER certificates for
/// [`build_tls_config`]'s `additional_roots`. Pins a self-signed / private-CA
/// server cert; verification stays ON.
fn additional_roots_from_pem(pem: Option<&str>) -> io::Result<Option<Vec<CertificateDer<'static>>>> {
    let Some(pem) = pem.filter(|value| !value.trim().is_empty()) else {
        return Ok(None);
    };
    let certificates =
        CertificateDer::pem_slice_iter(pem.as_bytes()).collect::<Result<Vec<_>, _>>().map_err(|error| {
            io::Error::new(io::ErrorKind::InvalidInput, format!("invalid TUIC root certificate PEM: {error}"))
        })?;
    if certificates.is_empty() {
        return Err(io::Error::new(io::ErrorKind::InvalidInput, "TUIC root certificate PEM contained no certificates"));
    }
    Ok(Some(certificates))
}
