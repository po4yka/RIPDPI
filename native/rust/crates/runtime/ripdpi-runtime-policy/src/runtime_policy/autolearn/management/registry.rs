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

type Owners = Mutex<Vec<Weak<Owner>>>;

pub(super) fn owners_for(path: &Path) -> Arc<Owners> {
    static STORES: LazyLock<Mutex<BTreeMap<PathBuf, Weak<Owners>>>> = LazyLock::new(Mutex::default);
    let mut stores = STORES.lock().unwrap_or_else(std::sync::PoisonError::into_inner);
    if let Some(owners) = stores.get(path).and_then(Weak::upgrade) {
        return owners;
    }
    stores.retain(|_, entry| entry.strong_count() > 0);
    let owners = Arc::new(Owners::default());
    stores.insert(path.to_owned(), Arc::downgrade(&owners));
    owners
}

pub(super) struct Owner {
    store: Option<Arc<Owners>>,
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
        let store = config
            .host_autolearn
            .store_path
            .as_deref()
            .filter(|_| config.host_autolearn.enabled)
            .map(|path| owners_for(&store_key(Path::new(path))));
        let owners = store.as_ref().map(|s| s.lock().unwrap_or_else(std::sync::PoisonError::into_inner));
        let owner = Arc::new(Owner {
            store: store.clone(),
            fingerprint: if config.host_autolearn.enabled { config_fingerprint(&config) } else { String::new() },
            cache: RwLock::new(RuntimePolicy::load(&config)),
            config,
            probe: Mutex::default(),
            staged: Mutex::default(),
            edit_epoch: AtomicU64::default(),
        });
        if let Some(mut owners) = owners {
            owners.push(Arc::downgrade(&owner));
        }
        Self(owner)
    }

    pub fn set_probe(&self, probe: Option<&Arc<dyn LearnedHostProbe>>) {
        let _owners = self.0.store.as_ref().map(|s| s.lock().unwrap_or_else(std::sync::PoisonError::into_inner));
        *self.0.probe.lock().unwrap_or_else(std::sync::PoisonError::into_inner) = probe.map(Arc::downgrade);
        self.0.edit_epoch.fetch_add(1, Ordering::Relaxed);
    }
}

impl Owner {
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
        let Some(store) = &self.0.store else {
            return;
        };
        let mut owners = store.lock().unwrap_or_else(std::sync::PoisonError::into_inner);
        if let Ok(mut cache) = self.0.cache.write() {
            cache.flush_host_store(&self.0.config);
        }
        owners.retain(|registered| !Weak::ptr_eq(registered, &Arc::downgrade(&self.0)));
    }
}

pub(super) fn live(owners: &[Weak<Owner>]) -> Result<Option<Arc<Owner>>, &'static str> {
    match owners {
        [] => Ok(None),
        [owner] => owner.upgrade().map(Some).ok_or("busy"),
        _ => Err("busy"),
    }
}
