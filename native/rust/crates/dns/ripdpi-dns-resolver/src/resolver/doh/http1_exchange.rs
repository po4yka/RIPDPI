use url::Url;

use super::DohExchange;
use super::http1_stream::exchange_binary_post_over_stream;
use crate::resolver::tcp::TcpDialer;
use crate::types::{EncryptedDnsError, EncryptedDnsTransport};

impl DohExchange<'_> {
    /// # Cancel safety:
    /// cancel-safe: cancellation drops the owned connection and all exchange state.
    pub(super) async fn exchange_doh_with_connector(&self, query_bytes: &[u8]) -> Result<Vec<u8>, EncryptedDnsError> {
        let base_url = self.inner.endpoint.doh_url.as_ref().ok_or(EncryptedDnsError::MissingDohUrl)?;
        self.exchange_binary_post_with_connector(
            base_url,
            query_bytes,
            crate::transport::DNS_MESSAGE_MEDIA_TYPE,
            crate::transport::DNS_MESSAGE_MEDIA_TYPE,
        )
        .await
    }

    /// # Cancel safety:
    /// cancel-safe: cancellation drops the owned TCP or TLS connection.
    pub(super) async fn exchange_binary_post_with_connector(
        &self,
        base_url: &str,
        body: &[u8],
        content_type: &str,
        accept: &str,
    ) -> Result<Vec<u8>, EncryptedDnsError> {
        let url = Url::parse(base_url).map_err(|err| EncryptedDnsError::InvalidUrl(err.to_string()))?;
        if !url.scheme().eq_ignore_ascii_case("https") {
            let mut tcp_stream = TcpDialer::new(self.inner).connect_doh_tcp().await?;
            return exchange_binary_post_over_stream(
                &mut tcp_stream,
                &url,
                body,
                content_type,
                accept,
                self.inner.timeout,
            )
            .await;
        }
        if matches!(self.inner.transport, EncryptedDnsTransport::Socks5Unix { .. }) {
            return self.exchange_binary_post_h2(&url, body, content_type, accept).await;
        }
        let mut tls_stream = self.connect_doh_tls(&url).await?;
        exchange_binary_post_over_stream(&mut tls_stream, &url, body, content_type, accept, self.inner.timeout).await
    }
}
