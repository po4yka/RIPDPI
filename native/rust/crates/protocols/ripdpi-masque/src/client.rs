use tokio::sync::Mutex;

use crate::auth::PrivacyPassCache;
use crate::config::MasqueConfig;
use crate::migration::QuicMigrationState;

pub(crate) struct MasqueClientInner {
    pub(crate) config: MasqueConfig,
    pub(crate) provider_client: reqwest::Client,
    pub(crate) privacy_pass_cache: Mutex<PrivacyPassCache>,
    pub(crate) migration: QuicMigrationState,
}
