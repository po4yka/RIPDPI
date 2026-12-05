mod offline;
mod registry;
#[cfg(test)]
mod tests;
mod wire;

use super::store::store_key;
use super::{normalize_learned_host, store::network_scope_key};
use crate::runtime_policy::{
    RuntimePolicy, now_millis,
    types::{LearnedGroupStats, LearnedHostRecord},
};
use registry::{ACTIVE, Owner, live};
pub use registry::{LearnedHostProbe, ManagedHostPolicy};
use ripdpi_config::RuntimeConfig;
use serde_json::{Value, json};
use std::collections::BTreeMap;
use std::path::Path;
use std::sync::{
    Arc,
    atomic::{AtomicU64, Ordering},
};
use std::time::{Duration, Instant};
use wire::{Request, Selection, cursor, page, revision};

struct StagedCheck {
    token: String,
    row: Selection,
    group: usize,
    network: String,
    epoch: u64,
    expires: Instant,
}
pub fn manage_learned_hosts(path: &Path, request: &str) -> String {
    let result = serde_json::from_str(request).map_err(|_| "failed").and_then(|req| manage(&store_key(path), req));
    result.unwrap_or_else(|status| json!({"status":status})).to_string()
}

fn manage(path: &Path, request: Request) -> Result<Value, &'static str> {
    let registry = ACTIVE.lock().map_err(|_| "failed")?;
    let Some(owner) = live(&registry, path)? else {
        return offline::manage(path, request);
    };
    let scope = network_scope_key(&owner.config);
    match request {
        Request::List { query, after_scope_key, after_host } => {
            drop(registry);
            let active = owner.probe().and_then(|probe| probe.network_identity()).map(|_| scope);
            let cache = owner.cache.read().map_err(|_| "failed")?;
            page(cache.learned_host_rows(), &owner.fingerprint, active, &query, cursor(&after_scope_key, &after_host)?)
        }
        Request::Forget(row) => mutate(&owner, &row, None),
        Request::Recheck(row) => {
            drop(registry);
            if scope != row.scope_key || !valid_recheck_name(&row.host) {
                return Err("unavailable");
            }
            let probe = owner.probe().ok_or("unavailable")?;
            let network = probe.network_identity().ok_or("unavailable")?;
            let epoch = owner.edit_epoch.load(Ordering::Relaxed);
            verify(&*owner.cache.read().map_err(|_| "failed")?, &owner.fingerprint, &row)?;
            let deadline = Instant::now() + Duration::from_secs(8);
            let group = bounded_check(probe.clone(), row.host.clone(), deadline)?;
            let registry = ACTIVE.lock().map_err(|_| "failed")?;
            if !live(&registry, path)?.is_some_and(|current| Arc::ptr_eq(&current, &owner))
                || owner.edit_epoch.load(Ordering::Relaxed) != epoch
                || probe.network_identity().as_ref() != Some(&network)
            {
                return Err("stale");
            }
            verify(&*owner.cache.read().map_err(|_| "failed")?, &owner.fingerprint, &row)?;
            let group = group.map_err(|error| match error.kind() {
                std::io::ErrorKind::Unsupported | std::io::ErrorKind::PermissionDenied => "unavailable",
                _ => "inconclusive",
            })?;
            if group >= owner.config.groups.len() || Instant::now() >= deadline {
                return Err("inconclusive");
            }
            static NEXT: AtomicU64 = AtomicU64::new(1);
            let token = NEXT.fetch_add(1, Ordering::Relaxed).to_string();
            let reply = json!({"status":"ready", "confirmation":token});
            *owner.staged.lock().map_err(|_| "failed")? = Some(StagedCheck {
                token,
                row,
                group,
                network,
                epoch,
                expires: Instant::now() + Duration::from_secs(5),
            });
            Ok(reply)
        }
        Request::Confirm { scope_key, host, revision, confirmation } => {
            drop(registry);
            let probe = owner.probe().ok_or("stale")?;
            let registry = ACTIVE.lock().map_err(|_| "failed")?;
            if !live(&registry, path)?.is_some_and(|current| Arc::ptr_eq(&current, &owner)) {
                return Err("stale");
            }
            let mut staged = owner.staged.lock().map_err(|_| "failed")?;
            let row = Selection { scope_key, host, revision };
            let check = staged.as_ref().filter(|s| s.token == confirmation && s.row == row).ok_or("stale")?;
            if Instant::now() >= check.expires
                || check.epoch != owner.edit_epoch.load(Ordering::Relaxed)
                || probe.network_identity().as_ref() != Some(&check.network)
            {
                return Err("stale");
            }
            let group = check.group;
            *staged = None;
            let now = now_millis();
            let record = LearnedHostRecord {
                preferred_groups: vec![group],
                group_stats: BTreeMap::from([(
                    group,
                    LearnedGroupStats { success_count: 1, last_success_at_ms: now, ..Default::default() },
                )]),
                updated_at_ms: now,
                ..LearnedHostRecord::new_incarnation()
            };
            mutate(&owner, &row, Some(record))
        }
    }
}

fn valid_recheck_name(host: &str) -> bool {
    host.len() <= 253
        && normalize_learned_host(host).as_deref() == Some(host)
        && host.split('.').all(|label| {
            !label.is_empty()
                && label.len() <= 63
                && !label.starts_with('-')
                && !label.ends_with('-')
                && label.bytes().all(|b| b.is_ascii_alphanumeric() || b == b'-')
        })
}

fn mutate(owner: &Owner, row: &Selection, replacement: Option<LearnedHostRecord>) -> Result<Value, &'static str> {
    let mut cache = owner.cache.write().map_err(|_| "failed")?;
    verify(&cache, &owner.fingerprint, row)?;
    cache.replace_learned_host(&owner.config, row, replacement)?;
    drop(cache);
    owner.edit_epoch.fetch_add(1, Ordering::Relaxed);
    Ok(json!({"status":"ok"}))
}

fn verify(cache: &RuntimePolicy, fingerprint: &str, row: &Selection) -> Result<(), &'static str> {
    let record = cache.learned_host(&row.scope_key, &row.host).ok_or("stale")?;
    if revision(fingerprint, &row.scope_key, &row.host, record)? != row.revision {
        return Err("stale");
    }
    Ok(())
}

impl RuntimePolicy {
    fn learned_host_rows(&self) -> impl Iterator<Item = (&String, &String, &LearnedHostRecord)> {
        self.learned_hosts_by_scope
            .iter()
            .flat_map(|(scope, hosts)| hosts.iter().map(move |(host, record)| (scope, host, record)))
    }

    fn learned_host(&self, scope: &str, host: &str) -> Option<&LearnedHostRecord> {
        self.learned_hosts_by_scope.get(scope).and_then(|hosts| hosts.get(host))
    }

    fn replace_learned_host(
        &mut self,
        config: &RuntimeConfig,
        row: &Selection,
        replacement: Option<LearnedHostRecord>,
    ) -> Result<(), &'static str> {
        let hosts = self.learned_hosts_by_scope.get_mut(&row.scope_key).ok_or("stale")?;
        let old = hosts.remove(&row.host).ok_or("stale")?;
        if let Some(record) = replacement {
            hosts.insert(row.host.clone(), record);
        }
        if hosts.is_empty() {
            self.learned_hosts_by_scope.remove(&row.scope_key);
        }
        if self.write_host_store(config).is_err() {
            self.learned_hosts_by_scope.entry(row.scope_key.clone()).or_default().insert(row.host.clone(), old);
            return Err("failed");
        }
        if let Some(pending) = self.pending_blocked_hosts_by_scope.get_mut(&row.scope_key) {
            pending.remove(&row.host);
        }
        Ok(())
    }
}

fn bounded_check(
    probe: Arc<dyn LearnedHostProbe>,
    host: String,
    deadline: Instant,
) -> Result<std::io::Result<usize>, &'static str> {
    use std::sync::{atomic::AtomicBool, mpsc};
    static BUSY: AtomicBool = AtomicBool::new(false);
    struct Slot;
    impl Drop for Slot {
        fn drop(&mut self) {
            BUSY.store(false, Ordering::Release);
        }
    }
    BUSY.compare_exchange(false, true, Ordering::Acquire, Ordering::Relaxed).map_err(|_| "busy")?;
    let slot = Slot;
    let (tx, rx) = mpsc::sync_channel(1);
    std::thread::Builder::new()
        .name("ripdpi-host-check".into())
        .spawn(move || {
            let result = probe.check(&host, deadline);
            drop(slot);
            let _ = tx.send(result);
        })
        .map_err(|_| "failed")?;
    rx.recv_timeout(deadline.saturating_duration_since(Instant::now())).map_err(|_| "inconclusive")
}
