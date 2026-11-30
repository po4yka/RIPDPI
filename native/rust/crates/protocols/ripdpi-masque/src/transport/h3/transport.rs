use std::future::poll_fn;
use std::io;
use std::task::Poll;

use bytes::Bytes;
use h3::ConnectionState;

use super::retry::connect_quic_with_ech_retry;
use super::socket::maybe_rebind_quic_endpoint;
use crate::config::MasqueConfig;
use crate::response::AttemptError;

use crate::transport::url::parse_proxy_origin;

/// Matches the 16 KiB header-list cap on the H2 carrier.
const MAX_FIELD_SECTION_SIZE: u64 = 16 * 1024;

/// # Cancel safety:
/// cancel-safe: the unpublished QUIC connection and H3 handshake remain owned;
/// dropping them initiates transport shutdown.
pub(super) async fn connect_h3_transport(
    config: &MasqueConfig,
    enable_datagram: bool,
    terminal: std::sync::Arc<std::sync::Mutex<bool>>,
) -> Result<
    (
        h3::client::Connection<h3_quinn::Connection, Bytes>,
        h3::client::SendRequest<h3_quinn::OpenStreams, Bytes>,
        quinn::Connection,
    ),
    AttemptError,
> {
    let proxy_origin = parse_proxy_origin(config)?;
    let (endpoint, connection, proxy_addr) = connect_quic_with_ech_retry(config, &proxy_origin, terminal).await?;
    maybe_rebind_quic_endpoint(config, &endpoint, proxy_addr)
        .map_err(|error| io::Error::other(format!("failed to rebind QUIC transport: {error}")))?;

    let mut builder = h3::client::builder();
    builder.enable_extended_connect(true);
    builder.enable_datagram(enable_datagram);
    builder.max_field_section_size(MAX_FIELD_SECTION_SIZE);
    let path_connection = connection.clone();
    let (mut driver, request_sender) = builder.build(h3_quinn::Connection::new(connection)).await.map_err(|error| {
        io::Error::new(io::ErrorKind::ConnectionRefused, format!("failed to negotiate HTTP/3: {error}"))
    })?;
    poll_fn(|cx| {
        if let Poll::Ready(error) = driver.poll_close(cx) {
            return Poll::Ready(Err(io::Error::new(
                io::ErrorKind::ConnectionRefused,
                format!("HTTP/3 control stream closed before CONNECT-UDP: {error}"),
            )));
        }
        let Some(settings) = driver.peer_settings() else {
            return Poll::Pending;
        };
        if !settings.enable_extended_connect() {
            return Poll::Ready(Err(io::Error::new(
                io::ErrorKind::Unsupported,
                "masque_h3_extended_connect_unsupported: proxy did not enable Extended CONNECT",
            )));
        }
        if enable_datagram && !settings.enable_datagram() {
            return Poll::Ready(Err(io::Error::new(
                io::ErrorKind::Unsupported,
                "masque_h3_datagram_unsupported: proxy did not enable HTTP Datagrams; capsule-only H3 is unsupported",
            )));
        }
        if enable_datagram && path_connection.max_datagram_size().is_none() {
            return Poll::Ready(Err(io::Error::new(
                io::ErrorKind::Unsupported,
                "masque_h3_datagram_unsupported: proxy did not enable QUIC DATAGRAM transport",
            )));
        }
        Poll::Ready(Ok(()))
    })
    .await?;
    Ok((driver, request_sender, path_connection))
}
