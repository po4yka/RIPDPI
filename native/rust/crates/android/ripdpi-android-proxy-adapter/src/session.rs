//! The proxy session: its handle registry and the state transitions applied under its mutex.

use std::sync::{Arc, Mutex};

use jni::sys::jlong;
use ripdpi_config::RuntimeConfig;
use ripdpi_ffi_support::HandleRegistry;
use ripdpi_native_log::clear_log_scope_level;
use ripdpi_proxy_config::ProxyRuntimeContext;
use ripdpi_runtime_api::EmbeddedProxyControl;

use ripdpi_android_bridge_support::JniProxyError;
use ripdpi_android_bridge_support::to_handle;
use ripdpi_android_telemetry_adapter::ProxyTelemetryState;

pub(crate) static SESSIONS: std::sync::LazyLock<HandleRegistry<ProxySession>> =
    std::sync::LazyLock::new(HandleRegistry::new);

pub(crate) struct ProxySession {
    pub(crate) config: RuntimeConfig,
    pub(crate) local_resolver: Arc<ripdpi_runtime_api::LocalNameResolver>,
    pub(crate) runtime_context: Option<ProxyRuntimeContext>,
    pub(crate) telemetry: Arc<ProxyTelemetryState>,
    pub(crate) state: Mutex<ProxySessionState>,
}

pub(crate) enum ProxySessionState {
    Idle,
    StopRequested,
    Running { control: Arc<EmbeddedProxyControl> },
    Destroyed,
}

pub(crate) fn lookup_proxy_session(handle: jlong) -> Result<Arc<ProxySession>, JniProxyError> {
    let handle = to_handle(handle).ok_or_else(JniProxyError::invalid_handle)?;
    SESSIONS.get(handle).ok_or_else(JniProxyError::unknown_handle)
}

pub(crate) fn remove_proxy_session(handle: jlong) -> Result<Arc<ProxySession>, JniProxyError> {
    let handle = to_handle(handle).ok_or_else(JniProxyError::invalid_handle)?;
    let session = SESSIONS.remove(handle).ok_or_else(JniProxyError::unknown_handle)?;
    clear_log_scope_level(session.telemetry.log_scope());
    Ok(session)
}

/// Result of a successful start transition.
#[derive(Debug, PartialEq, Eq)]
pub(crate) enum ProxyStartTransition {
    Running,
    StoppedBeforeStart,
}

pub(crate) fn try_mark_proxy_running(
    state: &mut ProxySessionState,
    control: Arc<EmbeddedProxyControl>,
) -> Result<ProxyStartTransition, &'static str> {
    match *state {
        ProxySessionState::Idle => {
            *state = ProxySessionState::Running { control };
            Ok(ProxyStartTransition::Running)
        }
        ProxySessionState::StopRequested => {
            *state = ProxySessionState::Idle;
            Ok(ProxyStartTransition::StoppedBeforeStart)
        }
        ProxySessionState::Running { .. } => Err("Proxy session is already running"),
        ProxySessionState::Destroyed => Err("Proxy session has been destroyed"),
    }
}

/// Record a stop request. A running session returns its control for
/// shutdown; a session that has not started yet latches the request for the
/// next start.
pub(crate) fn request_proxy_stop(
    state: &mut ProxySessionState,
) -> Result<Option<Arc<EmbeddedProxyControl>>, &'static str> {
    match state {
        ProxySessionState::Idle | ProxySessionState::StopRequested => {
            *state = ProxySessionState::StopRequested;
            Ok(None)
        }
        ProxySessionState::Running { control } => Ok(Some(control.clone())),
        ProxySessionState::Destroyed => Err("Proxy session has been destroyed"),
    }
}

/// Drop a latched stop after a start that ended before consuming it, so a
/// retried start on the same handle runs instead of returning 0 at once.
pub(crate) fn clear_proxy_stop_request(state: &mut ProxySessionState) {
    if matches!(state, ProxySessionState::StopRequested) {
        *state = ProxySessionState::Idle;
    }
}

pub(crate) fn ensure_proxy_destroyable(state: &ProxySessionState) -> Result<(), &'static str> {
    match *state {
        ProxySessionState::Idle | ProxySessionState::StopRequested => Ok(()),
        ProxySessionState::Running { .. } => Err("Cannot destroy a running proxy session"),
        ProxySessionState::Destroyed => Err("Proxy session has already been destroyed"),
    }
}
