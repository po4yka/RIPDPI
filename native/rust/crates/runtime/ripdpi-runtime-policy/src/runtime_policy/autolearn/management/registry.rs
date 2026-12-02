use super::super::store::{config_fingerprint, store_key};
use crate::runtime_policy::RuntimePolicy;
use ripdpi_config::RuntimeConfig;
use std::collections::BTreeMap;
use std::ops::Deref;
use std::path::{Path, PathBuf};
use std::sync::{
    Arc, LazyLock, Mutex, RwLock, Weak,
    atomic::{AtomicU64, Ordering},
};
use std::time::Instant;
pub trait LearnedHostProbe: Send + Sync {
    fn network_identity(&self) -> Option<String>;
    fn check(&self, host: &str, deadline: Instant) -> std::io::Result<usize>;
}

pub(super) type Registry = BTreeMap<PathBuf, Vec<Weak<Owner>>>;
pub(super) static ACTIVE: LazyLock<Mutex<Registry>> = LazyLock::new(|| Mutex::new(BTreeMap::new()));

pub(super) struct Owner {
    path: Option<PathBuf>,
    pub(super) config: Arc<RuntimeConfig>,
    pub(super) fingerprint: String,
    pub(super) cache: RwLock<RuntimePolicy>,
    probe: Mutex<Option<Weak<dyn LearnedHostProbe>>>,
    pub(super) staged: Mutex<Option<super::StagedCheck>>,
    pub(super) edit_epoch: AtomicU64,
}

pub struct ManagedHostPolicy(Arc<Owner>);

impl ManagedHostPolicy {
    pub fn load(config: Arc<RuntimeConfig>) -> Self {
        let mut registry = ACTIVE.lock().unwrap_or_else(std::sync::PoisonError::into_inner);
        let path = config
            .host_autolearn
            .store_path
            .as_deref()
            .filter(|_| config.host_autolearn.enabled)
            .map(|path| store_key(Path::new(path)));
        let owner = Arc::new(Owner {
            path,
            fingerprint: if config.host_autolearn.enabled { config_fingerprint(&config) } else { String::new() },
            cache: RwLock::new(RuntimePolicy::load(&config)),
            config,
            probe: Mutex::default(),
            staged: Mutex::default(),
            edit_epoch: AtomicU64::default(),
        });
        if let Some(path) = owner.path() {
            registry.entry(path.to_owned()).or_default().push(Arc::downgrade(&owner));
        }
        Self(owner)
    }

    pub fn set_probe(&self, probe: Option<&Arc<dyn LearnedHostProbe>>) {
        let _registry = ACTIVE.lock().unwrap_or_else(std::sync::PoisonError::into_inner);
        *self.0.probe.lock().unwrap_or_else(std::sync::PoisonError::into_inner) = probe.map(Arc::downgrade);
        self.0.edit_epoch.fetch_add(1, Ordering::Relaxed);
    }
}

impl Owner {
    fn path(&self) -> Option<&Path> {
        self.path.as_deref()
    }

    pub(super) fn probe(&self) -> Option<Arc<dyn LearnedHostProbe>> {
        self.probe.lock().ok()?.as_ref()?.upgrade()
    }
}

impl Deref for ManagedHostPolicy {
    type Target = RwLock<RuntimePolicy>;
    fn deref(&self) -> &Self::Target {
        &self.0.cache
    }
}

impl Drop for ManagedHostPolicy {
    fn drop(&mut self) {
        let Some(path) = self.0.path() else {
            return;
        };
        let mut registry = ACTIVE.lock().unwrap_or_else(std::sync::PoisonError::into_inner);
        if let Ok(mut cache) = self.0.cache.write() {
            cache.flush_host_store(&self.0.config);
        }
        if let Some(owners) = registry.get_mut(path) {
            owners.retain(|registered| !Weak::ptr_eq(registered, &Arc::downgrade(&self.0)));
            if owners.is_empty() {
                registry.remove(path);
            }
        }
    }
}

pub(super) fn live(registry: &Registry, path: &Path) -> Result<Option<Arc<Owner>>, &'static str> {
    match registry.get(path).map(Vec::as_slice) {
        None | Some([]) => Ok(None),
        Some([owner]) => owner.upgrade().map(Some).ok_or("busy"),
        Some(_) => Err("busy"),
    }
}
