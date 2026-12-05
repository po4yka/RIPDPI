use ipnet::IpNet;
use std::fs;
use std::io::{self, Write};
use std::net::{IpAddr, SocketAddr};
use std::path::Path;

use ripdpi_config::{RuntimeConfig, dump_cache_entries, load_cache_entries_from_path};

use super::route_from_record;
use crate::runtime_policy::ConnectionRoute;
use crate::runtime_policy::now_unix;
use crate::runtime_policy::types::CacheRecord;

#[derive(Debug, Default)]
pub(in crate::runtime_policy) struct ConnectionCache(pub(super) Vec<CacheRecord>);

impl ConnectionCache {
    pub(super) fn load(config: &RuntimeConfig) -> Self {
        let mut records = Vec::new();
        for (group_index, group) in config.groups.iter().enumerate() {
            let Some(path) = group.policy.cache_file.as_deref() else {
                continue;
            };
            if path == "-" {
                continue;
            }
            if let Ok(entries) = load_cache_entries_from_path(Path::new(path)) {
                records.extend(entries.into_iter().map(|entry| CacheRecord { entry, group_index, attempted_mask: 0 }));
            }
        }
        Self(records)
    }

    pub(super) fn lookup(&mut self, config: &RuntimeConfig, dest: SocketAddr) -> Option<ConnectionRoute> {
        let now = now_unix();
        self.0.retain(|record| !is_expired(config, record, now));
        self.0.iter().find(|record| cache_matches(&record.entry, dest)).map(route_from_record)
    }

    pub(super) fn store(
        &mut self,
        config: &RuntimeConfig,
        dest: SocketAddr,
        group_index: usize,
        attempted_mask: u64,
        host: Option<String>,
    ) {
        let entry = ripdpi_config::CacheEntry {
            addr: dest.ip(),
            bits: cache_bits(config, dest.ip()),
            port: dest.port(),
            time: now_unix(),
            host,
        };
        if let Some(existing) = self.0.iter_mut().find(|record| cache_matches(&record.entry, dest)) {
            existing.entry = entry;
            existing.group_index = group_index;
            existing.attempted_mask = attempted_mask;
        } else {
            self.0.push(CacheRecord { entry, group_index, attempted_mask });
        }
    }

    pub(super) fn clear(&mut self, dest: SocketAddr) -> bool {
        let before = self.0.len();
        self.0.retain(|record| !cache_matches(&record.entry, dest));
        self.0.len() != before
    }

    pub(super) fn clear_all(&mut self) -> usize {
        let cleared = self.0.len();
        self.0.clear();
        cleared
    }

    pub(super) fn persist_group(&self, config: &RuntimeConfig, group_index: usize) {
        let Some(path) = config.groups[group_index].policy.cache_file.as_deref() else {
            return;
        };
        if path == "-" {
            return;
        }
        let entries: Vec<_> = self
            .0
            .iter()
            .filter(|record| record.group_index == group_index)
            .map(|record| record.entry.clone())
            .collect();
        if let Err(err) = write_cache_file(Path::new(path), dump_cache_entries(&entries).as_bytes()) {
            tracing::warn!("cache persist failed (non-fatal): {err}");
        }
    }
}

fn write_cache_file(path: &Path, payload: &[u8]) -> io::Result<()> {
    let parent = path.parent().filter(|parent| !parent.as_os_str().is_empty()).unwrap_or(Path::new("."));
    let mut file = tempfile::NamedTempFile::new_in(parent)?;
    file.write_all(payload)?;
    match fs::metadata(path) {
        Ok(metadata) => file.as_file().set_permissions(metadata.permissions())?,
        Err(error) if error.kind() == io::ErrorKind::NotFound => {}
        Err(error) => return Err(error),
    }
    file.as_file().sync_all()?;
    file.persist(path).map_err(|error| error.error)?;
    // Best-effort directory sync keeps the existing durability contract.
    let _ = fs::File::open(parent).and_then(|dir| dir.sync_all());
    Ok(())
}

pub(super) fn cache_matches(entry: &ripdpi_config::CacheEntry, dest: SocketAddr) -> bool {
    if entry.port != dest.port() {
        return false;
    }
    u8::try_from(entry.bits)
        .ok()
        .and_then(|prefix| IpNet::new(entry.addr, prefix).ok())
        .is_some_and(|network| network.contains(&dest.ip()))
}

pub(super) fn is_expired(config: &RuntimeConfig, record: &CacheRecord, now: i64) -> bool {
    let Some(group) = config.groups.get(record.group_index) else {
        return true;
    };
    let ttl = if group.policy.cache_ttl != 0 { group.policy.cache_ttl } else { config.adaptive.cache_ttl };
    ttl != 0 && now > record.entry.time + ttl
}

pub(super) fn cache_bits(config: &RuntimeConfig, ip: IpAddr) -> u16 {
    match ip {
        IpAddr::V4(_) if config.adaptive.cache_prefix != 0 => (32 - config.adaptive.cache_prefix as u16).max(1),
        IpAddr::V4(_) => 32,
        IpAddr::V6(_) => 128,
    }
}

#[cfg(test)]
mod atomic_file_tests {
    use super::*;

    #[test]
    fn failed_replacement_keeps_destination_and_removes_temporary_file() {
        let temp = tempfile::tempdir().unwrap();
        let destination = temp.path().join("store.json");
        fs::create_dir(&destination).unwrap();
        fs::write(destination.join("marker"), b"old state").unwrap();
        assert!(write_cache_file(&destination, b"new state").is_err());
        assert_eq!(fs::read(destination.join("marker")).unwrap(), b"old state");
        assert_eq!(fs::read_dir(temp.path()).unwrap().count(), 1);
    }

    #[cfg(unix)]
    #[test]
    fn replacement_is_private_and_preserves_existing_permissions() {
        use std::os::unix::fs::PermissionsExt;
        let temp = tempfile::tempdir().unwrap();
        let destination = temp.path().join("store.json");
        write_cache_file(&destination, b"first").unwrap();
        assert_eq!(fs::metadata(&destination).unwrap().permissions().mode() & 0o777, 0o600);
        fs::set_permissions(&destination, fs::Permissions::from_mode(0o640)).unwrap();
        write_cache_file(&destination, b"replacement").unwrap();
        assert_eq!(fs::read(&destination).unwrap(), b"replacement");
        assert_eq!(fs::metadata(&destination).unwrap().permissions().mode() & 0o777, 0o640);
        assert_eq!(fs::read_dir(temp.path()).unwrap().count(), 1);
    }
}
