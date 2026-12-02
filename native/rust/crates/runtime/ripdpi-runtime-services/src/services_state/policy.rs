use std::sync::{Arc, RwLock};

use ripdpi_config::RuntimeConfig;
use ripdpi_runtime_policy::direct_path_learning::DirectPathLearningState;
use ripdpi_runtime_policy::runtime_policy::ManagedHostPolicy;

pub(crate) struct PolicyServicesHandle {
    pub(crate) cache: ManagedHostPolicy,
    pub(crate) direct_path_learning: Arc<RwLock<DirectPathLearningState>>,
}

impl PolicyServicesHandle {
    pub(crate) fn from_config(config: &Arc<RuntimeConfig>) -> Self {
        Self {
            cache: ManagedHostPolicy::load(config.clone()),
            direct_path_learning: Arc::new(RwLock::new(DirectPathLearningState::default())),
        }
    }
}
