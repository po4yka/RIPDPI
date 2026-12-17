use std::num::NonZeroUsize;
use std::sync::Mutex;
use std::time::{Duration, Instant};

use lru::LruCache;

#[derive(Debug, Clone, PartialEq, Eq)]
pub(crate) enum ResolverMappingSource {
    System,
    DohPrimary,
    DohSecondary,
}

#[derive(Debug, Clone, PartialEq, Eq, Hash)]
pub(crate) struct ResolverMappingKey {
    host: String,
    network_scope: String,
}

impl ResolverMappingKey {
    pub(crate) fn new(host: &str, network_scope: &str) -> Self {
        Self {
            host: host.trim().trim_end_matches('.').to_ascii_lowercase(),
            network_scope: network_scope.trim().to_string(),
        }
    }
}

struct CacheEntry {
    source: ResolverMappingSource,
    expires_at: Instant,
}

pub(crate) struct ResolverMappingCache {
    entries: Mutex<LruCache<ResolverMappingKey, CacheEntry>>,
}

impl ResolverMappingCache {
    const CAPACITY: NonZeroUsize = NonZeroUsize::new(1024).expect("capacity is non-zero");
    const DEFAULT_TTL: Duration = Duration::from_secs(7 * 24 * 3600);

    pub(crate) fn insert_default_ttl(&self, key: ResolverMappingKey, source: ResolverMappingSource) {
        self.insert(key, source, Self::DEFAULT_TTL);
    }

    fn insert(&self, key: ResolverMappingKey, source: ResolverMappingSource, ttl: Duration) {
        if let Ok(mut entries) = self.entries.lock() {
            entries.put(key, CacheEntry { source, expires_at: Instant::now() + ttl });
        }
    }

    pub(crate) fn lookup(&self, key: &ResolverMappingKey) -> Option<ResolverMappingSource> {
        let mut entries = self.entries.lock().ok()?;
        let entry = entries.get(key)?;
        if entry.expires_at <= Instant::now() {
            entries.pop(key);
            return None;
        }
        Some(entry.source.clone())
    }
}

impl Default for ResolverMappingCache {
    fn default() -> Self {
        Self { entries: Mutex::new(LruCache::new(Self::CAPACITY)) }
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn lookup_hits_by_normalized_host_and_network_scope() {
        let cache = ResolverMappingCache::default();
        cache.insert_default_ttl(
            ResolverMappingKey::new("Example.Org.", "wifi:home"),
            ResolverMappingSource::DohPrimary,
        );

        assert_eq!(
            cache.lookup(&ResolverMappingKey::new("example.org", "wifi:home")),
            Some(ResolverMappingSource::DohPrimary)
        );
        assert_eq!(cache.lookup(&ResolverMappingKey::new("example.org", "cell:carrier")), None);
    }

    #[test]
    fn lookup_drops_expired_entries() {
        let cache = ResolverMappingCache::default();
        let key = ResolverMappingKey::new("example.org", "wifi:home");
        cache.insert(key.clone(), ResolverMappingSource::DohPrimary, Duration::from_millis(1));

        std::thread::sleep(Duration::from_millis(5));

        assert_eq!(cache.lookup(&key), None);
    }
}
