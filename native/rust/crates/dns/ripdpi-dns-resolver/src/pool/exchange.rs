use std::mem::DropGuard;
use std::time::Instant;

use super::ResolverPool;
use super::health_updates::elapsed_ms;
use crate::types::{EncryptedDnsError, EncryptedDnsExchangeSuccess};

impl ResolverPool {
    /// Tries each resolver in health-ranked order, returning the first successful response.
    ///
    /// Callers bound the total time with `tokio::time::timeout`.
    ///
    /// # Cancel safety:
    /// cancel-safe: each caller owns its interest in the exchange. Dropping the last caller
    /// drops the outstanding attempt, which records one failure through its guard.
    pub async fn exchange(&self, query: &[u8]) -> Result<EncryptedDnsExchangeSuccess, EncryptedDnsError> {
        let pool = self.clone();
        self.inner.pending.exchange((), query, move |wire| async move { pool.try_endpoints(&wire).await }).await
    }

    /// # Cancel safety:
    /// cancel-safe: the attempt guard records one failure if the pending endpoint is cancelled.
    async fn try_endpoints(&self, query: &[u8]) -> Result<EncryptedDnsExchangeSuccess, EncryptedDnsError> {
        let order = self.eligible_order()?;

        let mut last_error = EncryptedDnsError::InvalidEndpoint("no resolvers tried".to_string());
        for idx in order {
            let started = Instant::now();
            let guard = DropGuard::new((idx, started), |(idx, started)| {
                self.record_attempt_failure(idx, elapsed_ms(started));
            });
            let result = self.inner.resolvers[idx].exchange_with_metadata(query).await;
            DropGuard::dismiss(guard);
            match result {
                Ok(success) => {
                    self.record_success(idx, &success);
                    return Ok(success);
                }
                Err(err) => {
                    self.record_failure(idx, &err, elapsed_ms(started));
                    last_error = err;
                }
            }
        }
        Err(last_error)
    }

    /// Blocking variant of `exchange`.
    pub fn exchange_blocking(&self, query: &[u8]) -> Result<EncryptedDnsExchangeSuccess, EncryptedDnsError> {
        let owner = self
            .inner
            .resolvers
            .first()
            .ok_or_else(|| EncryptedDnsError::InvalidEndpoint("resolver pool is empty".into()))?;
        owner.blocking_runtime()?.get().block_on(self.exchange(query))
    }

    fn eligible_order(&self) -> Result<Vec<usize>, EncryptedDnsError> {
        if self.inner.resolvers.is_empty() {
            return Err(EncryptedDnsError::InvalidEndpoint("resolver pool is empty".to_string()));
        }
        let order = self.try_order();
        if order.is_empty() {
            return Err(EncryptedDnsError::InvalidEndpoint("no eligible resolver in pool".to_string()));
        }
        Ok(order)
    }
}
