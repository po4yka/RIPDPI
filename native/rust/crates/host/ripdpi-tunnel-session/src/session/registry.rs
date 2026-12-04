use std::sync::{Arc, LazyLock, Mutex};
use std::thread::JoinHandle;

use ripdpi_ffi_support::HandleRegistry;
use ripdpi_native_log::clear_log_scope_level;
use ripdpi_tunnel_core::Stats;
use tokio::runtime::Runtime;
use tokio_util::sync::CancellationToken;

use super::TunnelSessionId;
use crate::telemetry::TunnelTelemetryState;

pub(crate) static SESSIONS: LazyLock<HandleRegistry<TunnelSession>> = LazyLock::new(HandleRegistry::new);

pub(crate) struct TunnelSession {
    pub(crate) runtime: Arc<Runtime>,
    pub(crate) config: Arc<ripdpi_tunnel_config::Config>,
    pub(crate) last_error: Arc<Mutex<Option<String>>>,
    pub(crate) telemetry: Arc<TunnelTelemetryState>,
    pub(crate) state: Mutex<TunnelSessionState>,
}

pub(crate) enum TunnelSessionState {
    Ready,
    Starting {
        cancel: Arc<CancellationToken>,
    },
    /// A cancelled worker still owns its TUN fd. The reaper normally joins it.
    /// If the reaper cannot start, this state keeps the handle for a stop retry.
    /// `worker` is empty while the reaper owns the handle.
    CleanupPending {
        cancel: Arc<CancellationToken>,
        worker: Option<JoinHandle<()>>,
    },
    Running {
        cancel: Arc<CancellationToken>,
        stats: Arc<Stats>,
        worker: JoinHandle<()>,
    },
    Destroyed,
}

pub(crate) fn lookup_tunnel_session(handle: TunnelSessionId) -> Result<Arc<TunnelSession>, &'static str> {
    let handle = handle.registry_key().ok_or("Invalid tunnel handle")?;
    SESSIONS.get(handle).ok_or("Unknown tunnel handle")
}

pub(crate) fn remove_tunnel_session(handle: TunnelSessionId) -> Result<Arc<TunnelSession>, &'static str> {
    let handle = handle.registry_key().ok_or("Invalid tunnel handle")?;
    let session = SESSIONS.remove(handle).ok_or("Unknown tunnel handle")?;
    clear_log_scope_level(session.telemetry.log_scope());
    Ok(session)
}
