use std::net::IpAddr;
use std::time::Instant;

use super::EncryptedDnsResolver;
use crate::transport::ordered_ip_answers;
use crate::types::EncryptedDnsError;

impl EncryptedDnsResolver {
    pub fn resolve_address_candidates_blocking(
        &self,
        a_query: &[u8],
        aaaa_query: Option<&[u8]>,
        deadline: Instant,
        should_cancel: &dyn Fn() -> bool,
    ) -> Result<Vec<IpAddr>, EncryptedDnsError> {
        let now = Instant::now();
        let deadline = now + self.inner.timeout.min(deadline.saturating_duration_since(now));
        let lookup = async |query: &[u8]| {
            let timed_out = || EncryptedDnsError::Request("DNS address lookup timed out".into());
            if Instant::now() >= deadline {
                return Err(timed_out());
            }
            let response = tokio::time::timeout_at(deadline.into(), self.exchange_until_cancel(query, should_cancel))
                .await
                .map_err(|_| timed_out())??;
            ordered_ip_answers(query, &response)
        };
        self.blocking_runtime()?.get().block_on(async {
            let (v4, v6) = tokio::join!(lookup(a_query), async {
                match aaaa_query {
                    Some(query) => lookup(query).await,
                    None => Ok(Vec::new()),
                }
            });
            if should_cancel() {
                return Err(EncryptedDnsError::Request("encrypted DNS lookup cancelled".into()));
            }
            match (v4, v6) {
                (Ok(v4), Ok(v6)) if !v4.is_empty() || !v6.is_empty() => {
                    let mut candidates = Vec::with_capacity(v4.len() + v6.len());
                    for i in 0..v4.len().max(v6.len()) {
                        candidates.extend(v4.get(i));
                        candidates.extend(v6.get(i));
                    }
                    Ok(candidates)
                }
                (Ok(addresses), Err(_)) | (Err(_), Ok(addresses)) if !addresses.is_empty() => Ok(addresses),
                (Err(err), _) | (_, Err(err)) => Err(err),
                _ => Err(EncryptedDnsError::NoAnswer),
            }
        })
    }
}
