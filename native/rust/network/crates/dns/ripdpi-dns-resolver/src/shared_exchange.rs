use std::collections::HashMap;
use std::fmt;
use std::future::Future;
use std::hash::Hash;
use std::sync::{Arc, Mutex, PoisonError};

use futures::future::{BoxFuture, FutureExt, Shared, WeakShared};
use tokio::runtime::{Handle, Id};

use crate::transport::{ensure_doq_response_matches_query, unsigned_message};
use crate::{EncryptedDnsError, EncryptedDnsExchangeSuccess};

const MAX_GROUPS: usize = 256;
const MAX_QUERY_SIZE: usize = 4096;

type ExchangeResult = Result<EncryptedDnsExchangeSuccess, EncryptedDnsError>;
type ExchangeFuture = BoxFuture<'static, ExchangeResult>;
type Key<K> = (Id, K, Box<[u8]>);
type Registry<K> = Arc<Mutex<HashMap<Arc<Key<K>>, WeakShared<ExchangeFuture>>>>;

#[derive(Clone)]
pub struct DnsExchangeGroup<K> {
    registry: Registry<K>,
}

impl<K> Default for DnsExchangeGroup<K> {
    fn default() -> Self {
        Self { registry: Arc::default() }
    }
}

impl<K> fmt::Debug for DnsExchangeGroup<K> {
    fn fmt(&self, fmt: &mut fmt::Formatter<'_>) -> fmt::Result {
        fmt.debug_struct("DnsExchangeGroup").finish_non_exhaustive()
    }
}

struct Registration<K: Eq + Hash> {
    key: Arc<Key<K>>,
    registry: Registry<K>,
}

impl<K: Eq + Hash> Drop for Registration<K> {
    fn drop(&mut self) {
        let mut entries = self.registry.lock().unwrap_or_else(PoisonError::into_inner);
        if entries.get_key_value(&self.key).is_some_and(|(key, _)| Arc::ptr_eq(key, &self.key)) {
            entries.remove(&self.key);
        }
    }
}

enum Subscription<F> {
    Started(Shared<ExchangeFuture>),
    Joined(Shared<ExchangeFuture>, F),
    Independent(F),
}

impl<K: Eq + Hash + Send + Sync + 'static> DnsExchangeGroup<K> {
    /// # Cancel safety:
    /// cancel-safe: waiters drive the shared future. The last waiter drops the transport and removes its registration.
    pub async fn exchange<F, Fut>(&self, scope: K, query: &[u8], operation: F) -> ExchangeResult
    where
        F: FnOnce(Vec<u8>) -> Fut + Send + 'static,
        Fut: Future<Output = ExchangeResult> + Send + 'static,
    {
        if !shareable(query) {
            return operation(query.to_vec()).await;
        }
        let Ok(runtime) = Handle::try_current() else { return operation(query.to_vec()).await };
        let key = Arc::new((runtime.id(), scope, query[2..].into()));
        match self.subscribe(key, query, operation) {
            Subscription::Independent(start) => start(query.to_vec()).await,
            Subscription::Started(exchange) => exchange.await,
            Subscription::Joined(exchange, start) => {
                let mut response = exchange.await?;
                if response.response_bytes[..2] != query[..2] {
                    if unsigned_message(&response.response_bytes).is_none() {
                        let independent = start(query.to_vec()).await?;
                        ensure_doq_response_matches_query(query, &independent.response_bytes)?;
                        return Ok(independent);
                    }
                    response.response_bytes[..2].copy_from_slice(&query[..2]);
                }
                Ok(response)
            }
        }
    }

    fn subscribe<F, Fut>(&self, key: Arc<Key<K>>, query: &[u8], operation: F) -> Subscription<F>
    where
        F: FnOnce(Vec<u8>) -> Fut + Send + 'static,
        Fut: Future<Output = ExchangeResult> + Send + 'static,
    {
        let mut entries = self.registry.lock().unwrap_or_else(PoisonError::into_inner);
        if let Some(active) = entries.get(&key).and_then(WeakShared::upgrade) {
            return Subscription::Joined(active, operation);
        }
        entries.remove(&key);
        if entries.len() >= MAX_GROUPS {
            return Subscription::Independent(operation);
        }
        let registration = Registration { key: key.clone(), registry: self.registry.clone() };
        let query = query.to_vec();
        let future = async move {
            let _registration = registration;
            let response = operation(query.clone()).await?;
            ensure_doq_response_matches_query(&query, &response.response_bytes)?;
            Ok(response)
        }
        .boxed()
        .shared();
        if let Some(weak) = future.downgrade() {
            entries.insert(key, weak);
        }
        Subscription::Started(future)
    }
}

fn shareable(query: &[u8]) -> bool {
    if !(17..=MAX_QUERY_SIZE).contains(&query.len())
        || query[2] & !1 != 0
        || query[3] & !0x30 != 0
        || query[4..11] != [0, 1, 0, 0, 0, 0, 0]
        || query[11] > 1
    {
        return false;
    }
    let mut cursor = 12;
    while let Some(&len) = query.get(cursor) {
        cursor += 1;
        if len == 0 {
            break;
        }
        if len > 63 {
            return false;
        }
        cursor += usize::from(len);
    }
    let Some([qtype_hi, qtype_lo, 0, 1]) = query.get(cursor..cursor + 4) else { return false };
    if cursor - 12 > 255 || matches!(u16::from_be_bytes([*qtype_hi, *qtype_lo]), 0 | 249..=254) {
        return false;
    }
    let tail = &query[cursor + 4..];
    if query[11] == 0 {
        return tail.is_empty();
    }
    let [0, 0, 41, _, _, 0, 0, _, _, hi, lo, options @ ..] = tail else { return false };
    if usize::from(u16::from_be_bytes([*hi, *lo])) != options.len() {
        return false;
    }
    let mut rest = options;
    while let [_, _, hi, lo, data @ ..] = rest {
        let Some(next) = data.get(usize::from(u16::from_be_bytes([*hi, *lo]))..) else { return false };
        rest = next;
    }
    rest.is_empty()
}

#[cfg(test)]
mod tests {
    use super::*;
    use futures::{future, poll};
    use std::task::Poll;

    const QUERY: &[u8] = &[12, 34, 1, 0, 0, 1, 0, 0, 0, 0, 0, 0, 1, b'x', 0, 0, 1, 0, 1];

    #[test]
    fn eligibility_excludes_signed_transactions_transfers_and_malformed_messages() {
        assert!(shareable(QUERY));
        for (offset, value) in [(2, 0x80), (2, 0x28), (7, 1), (12, 0xc0), (16, 249), (16, 251), (16, 252)] {
            let mut query = QUERY.to_vec();
            query[offset] = value;
            assert!(!shareable(&query));
        }
        for rrtype in [24, 250] {
            let mut query = QUERY.to_vec();
            query[11] = 1;
            query.extend_from_slice(&[0, 0, rrtype, 0, 1, 0, 0, 0, 0, 0, 0]);
            assert!(!shareable(&query));
        }
        let mut opt = QUERY.to_vec();
        opt[11] = 1;
        opt.extend_from_slice(&[0, 0, 41, 4, 208, 0, 0, 128, 0, 0, 6, 0, 12, 0, 2, 0, 0]);
        assert!(shareable(&opt));
        opt.pop();
        assert!(!shareable(&opt));
    }

    /// # Cancel safety:
    /// cancel-safe: all simulated exchanges are owned by the test.
    #[tokio::test]
    async fn signed_and_malformed_answers_require_an_independent_exchange_for_another_id() {
        let mut tsig = b"\x0bhmac-sha256\0".to_vec();
        tsig.extend([0, 0, 0x65, 0, 0, 0, 1, 44, 0, 0, 12, 34, 0, 0, 0, 0]);
        for (record_type, rdata) in [(24, vec![0; 20]), (250, tsig), (1, vec![192, 0, 2])] {
            let group = DnsExchangeGroup::default();
            let mut answer = QUERY.to_vec();
            answer[2] |= 0x80;
            answer[11] = 1;
            answer.extend([0, 0, record_type, 0, 255, 0, 0, 0, 0, 0, rdata.len() as u8]);
            answer.extend(rdata);
            if record_type == 250 {
                assert!(hickory_proto::op::Message::from_vec(&answer).is_ok());
            }
            let signed = answer.clone();
            let (ready, release) = tokio::sync::oneshot::channel();
            let mut leader = Box::pin(group.exchange((), QUERY, move |_| async move {
                release.await.unwrap();
                Ok(EncryptedDnsExchangeSuccess { response_bytes: signed, endpoint_label: String::new(), latency_ms: 4 })
            }));
            assert!(poll!(&mut leader).is_pending());
            let mut other = QUERY.to_vec();
            other[0] ^= 1;
            let mut follower = Box::pin(group.exchange((), &other, |mut query| async move {
                query[2] |= 0x80;
                Ok(EncryptedDnsExchangeSuccess { response_bytes: query, endpoint_label: String::new(), latency_ms: 2 })
            }));
            assert!(poll!(&mut follower).is_pending());
            ready.send(()).unwrap();
            let (original, fresh) = tokio::join!(leader, follower);
            assert_eq!(original.unwrap().response_bytes, answer);
            let fresh = fresh.unwrap();
            assert_eq!(fresh.latency_ms, 2);
            other[2] |= 0x80;
            assert_eq!(fresh.response_bytes, other);
        }
    }

    /// # Cancel safety:
    /// cancel-safe: dropping the waiter collection unregisters the pending exchanges.
    #[tokio::test]
    async fn a_full_registry_still_shares_existing_keys_and_releases_abandoned_keys() {
        let group = DnsExchangeGroup::default();
        let mut held = Vec::new();
        for scope in 0..MAX_GROUPS {
            let mut waiter = Box::pin(group.exchange(scope, QUERY, |_| future::pending()));
            assert!(poll!(&mut waiter).is_pending());
            held.push(waiter);
        }
        let should_start = |_| future::ready(Err(EncryptedDnsError::NoAnswer));
        let mut duplicate = Box::pin(group.exchange(0, QUERY, should_start));
        assert!(poll!(&mut duplicate).is_pending());
        let mut overflow = Box::pin(group.exchange(MAX_GROUPS, QUERY, should_start));
        assert!(matches!(poll!(&mut overflow), Poll::Ready(Err(EncryptedDnsError::NoAnswer))));
        drop(held);
        assert_eq!(group.registry.lock().unwrap().len(), 1);
        drop(duplicate);
        assert!(group.registry.lock().unwrap().is_empty());
    }
}
