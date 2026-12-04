use std::sync::{Arc, Mutex};

use ripdpi_native_log::{log_level_from_str, set_log_scope_level};

use crate::telemetry::TunnelTelemetryState;

use super::super::registry::{SESSIONS, TunnelSession, TunnelSessionState};
use super::super::runtime::shared_tunnel_runtime;
use super::super::{SessionError, TunnelSessionId};
use super::validation::parse_session_config;

pub fn create_session(config_json: &str) -> Result<TunnelSessionId, SessionError> {
    let parsed = parse_session_config(config_json).map_err(SessionError::invalid_argument)?;
    let config = Arc::new(parsed.config);
    let native_log_level = log_level_from_str(&config.misc.log_level).ok_or_else(|| {
        SessionError::invalid_argument(format!("Unsupported tunnel logLevel: {}", config.misc.log_level))
    })?;
    let runtime = shared_tunnel_runtime()
        .map_err(|err| SessionError::io(format!("Failed to initialize Tokio runtime: {err}")))?;
    let telemetry = Arc::new(TunnelTelemetryState::new(parsed.log_context));
    set_log_scope_level(telemetry.log_scope().to_string(), native_log_level);
    let key = SESSIONS.insert(TunnelSession {
        runtime,
        config,
        last_error: Arc::new(Mutex::new(None)),
        telemetry,
        state: Mutex::new(TunnelSessionState::Ready),
    });
    Ok(TunnelSessionId::from_i64(key as i64))
}
