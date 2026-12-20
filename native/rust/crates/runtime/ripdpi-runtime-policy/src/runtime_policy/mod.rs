mod autolearn;
pub use autolearn::{LearnedHostProbe, ManagedHostPolicy, manage_learned_hosts};
mod cache;
mod matching;
mod response_failure;
mod selection;
mod types;

#[cfg(test)]
mod test_support;

use std::collections::{BTreeMap, VecDeque};
use std::sync::LazyLock;
#[cfg(test)]
use std::sync::atomic::{AtomicU64, Ordering};
use std::time::{SystemTime, UNIX_EPOCH};

pub use ripdpi_runtime_decision_ports::policy_ports::{
    ConnectionRoute, DnsTamperingEvidence, ExtractedHost, HostAutolearnEvent, HostAutolearnState, HostSource,
    RetrySelectionPenalty, RouteAdvance, TransportProtocol,
};
use types::{GroupPolicy, LearnedHostRecord, PendingBlockedHost};

pub use matching::{ProfileLookupResult, ProfileLookupTarget, preview_profile};

pub use response_failure::{classify_response_failure, response_requires_dns_tampering_evidence};

#[doc(hidden)]
pub use matching::{
    GeoMatcher, delayed_tcp_route_matches, extract_host, extract_host_info, group_requires_payload,
    is_tls_client_hello_payload, route_matches_payload, route_matches_payload_with_geo,
};

const HOST_AUTOLEARN_STORE_VERSION: u32 = 1;
const DEFAULT_NETWORK_SCOPE_KEY: &str = "default";
const AUTOLEARN_PERSIST_DEBOUNCE_MS: u64 = 2_000;
const BLOCK_CONFIRMATION_WINDOW_MS: u64 = 5 * 60 * 1_000;
const BLOCKED_HOST_TTL_MS: u64 = 24 * 60 * 60 * 1_000;

static EMPTY_LEARNED_HOSTS: LazyLock<BTreeMap<String, LearnedHostRecord>> = LazyLock::new(BTreeMap::new);

#[derive(Debug, Default)]
pub struct RuntimePolicy {
    records: cache::ConnectionCache,
    groups: Vec<GroupPolicy>,
    order: Vec<usize>,
    learned_hosts_by_scope: BTreeMap<String, BTreeMap<String, LearnedHostRecord>>,
    pending_blocked_hosts_by_scope: BTreeMap<String, BTreeMap<String, PendingBlockedHost>>,
    autolearn_events: VecDeque<HostAutolearnEvent>,
    last_persist_at_ms: u64,
}

impl RuntimePolicy {
    pub fn load(config: &ripdpi_config::RuntimeConfig) -> Self {
        let mut policy = Self::load_routes(config);
        if config.host_autolearn.enabled {
            match autolearn::load_learned_host_store(config) {
                Ok(hosts) => policy.learned_hosts_by_scope = hosts,
                Err(types::LoadLearnedHostStoreError::Invalidated) => {
                    policy.autolearn_events.push_back(HostAutolearnEvent {
                        action: "store_reset",
                        host: None,
                        group_index: None,
                    });
                }
                Err(types::LoadLearnedHostStoreError::Io) => {}
            }
        }
        policy
    }
}

pub(super) fn now_unix() -> i64 {
    SystemTime::now().duration_since(UNIX_EPOCH).unwrap_or_default().as_secs() as i64
}

pub(super) fn now_millis() -> u64 {
    SystemTime::now().duration_since(UNIX_EPOCH).unwrap_or_default().as_millis() as u64
}

#[cfg(test)]
pub(super) fn next_temp_file_nonce() -> u64 {
    static TEMP_FILE_NONCE: AtomicU64 = AtomicU64::new(0);
    let sequence = TEMP_FILE_NONCE.fetch_add(1, Ordering::Relaxed);
    mix_temp_file_nonce(now_millis(), std::process::id(), sequence)
}

/// Derive a temp-file nonce from a millisecond timestamp, the OS process id,
/// and an in-process monotonic sequence counter.
///
/// The in-process `sequence` already guarantees uniqueness across calls within
/// one process. Folding `pid` in makes the nonce unique *across* processes too:
/// nextest runs each `#[test]` in its own process, and two processes launched
/// in the same millisecond would otherwise compute identical `timestamp`/
/// `sequence` values and collide on a shared temp-file path. The pid occupies
/// the top 16 bits so each process owns a disjoint nonce space regardless of
/// wall-clock collisions.
#[cfg(test)]
fn mix_temp_file_nonce(now_ms: u64, pid: u32, sequence: u64) -> u64 {
    let pid_bits = u64::from(pid) << 48;
    let timestamp = (now_ms << 16) & 0x0000_FFFF_FFFF_0000;
    let sequence = sequence & 0xFFFF;
    pid_bits | timestamp | sequence
}

#[cfg(test)]
mod tests {
    use std::env;
    use std::fs;

    use ripdpi_config::DesyncGroup;

    use super::test_support::{autolearn_config, sample_dest};
    use super::{ConnectionRoute, RouteAdvance, RuntimePolicy, TransportProtocol, mix_temp_file_nonce};

    #[test]
    fn temp_file_nonce_is_process_unique_across_same_timestamp() {
        // nextest runs each `#[test]` in its own process; two processes that
        // start in the same millisecond compute the same timestamp and the same
        // initial sequence (the in-process atomic resets to 0 per process).
        // Without folding the process id in, both would derive the same nonce
        // and therefore the same temp-file path on the shared filesystem,
        // producing the order/parallelism-dependent flake this test guards.
        let now_ms = 1_700_000_000_000;
        let seq = 0;
        let a = mix_temp_file_nonce(now_ms, 4242, seq);
        let b = mix_temp_file_nonce(now_ms, 7777, seq);
        assert_ne!(a, b, "same timestamp+sequence in distinct processes must yield distinct nonces");

        // Within a single process the monotonic sequence keeps nonces distinct.
        let same_pid = 4242;
        let first = mix_temp_file_nonce(now_ms, same_pid, 0);
        let second = mix_temp_file_nonce(now_ms, same_pid, 1);
        assert_ne!(first, second, "successive in-process calls must yield distinct nonces");
    }

    #[test]
    fn facade_select_advance_and_note_success_preserves_flow() {
        let mut config = autolearn_config(2, 16);
        let mut second = DesyncGroup::new(1);
        second.matches.detect = ripdpi_config::DETECT_RECONN;
        config.groups[1] = second;
        let dest = sample_dest(443);
        let mut policy = RuntimePolicy::load(&config);

        let initial =
            policy.select_initial(dest, None, None, true, TransportProtocol::Tcp, &config).expect("initial route");
        assert_eq!(initial.group_index, 0);

        let next = policy
            .advance_route(
                &config,
                &initial,
                RouteAdvance {
                    dest,
                    payload: None,
                    transport: TransportProtocol::Tcp,
                    trigger: ripdpi_config::DETECT_RECONN,
                    can_reconnect: true,
                    host: Some("example.org".to_string()),
                    penalize_strategy_failure: true,
                    retry_penalties: None,
                },
            )
            .expect("advance route")
            .expect("next route");
        assert_eq!(next.group_index, 1);

        policy.note_route_success(&config, dest, &next, Some("example.org")).expect("note success");

        let reselected = policy
            .select_initial(dest, None, Some("example.org"), true, TransportProtocol::Tcp, &config)
            .expect("reselected route");
        assert_eq!(reselected.group_index, 1);
    }

    #[test]
    fn facade_reload_preserves_cache_and_autolearn_state() {
        let mut config = autolearn_config(2, 16);
        let cache_path = env::temp_dir().join(format!("ripdpi-runtime-cache-{}.txt", super::next_temp_file_nonce()));
        config.groups[1].policy.cache_file = Some(cache_path.to_string_lossy().into_owned());
        let dest = sample_dest(443);
        let mut policy = RuntimePolicy::load(&config);
        let route = ConnectionRoute { group_index: 1, attempted_mask: 0, route_advances: 0 };

        policy.note_route_success(&config, dest, &route, Some("docs.example.test")).expect("persist success");

        let mut reloaded = RuntimePolicy::load(&config);
        let cached = reloaded.lookup_and_prune(&config, dest).expect("cached route");
        assert_eq!(cached.group_index, 1);
        assert!(reloaded.learned_hosts(&config).contains_key("docs.example.test"));
        let _ = fs::remove_file(cache_path);
    }
}
