use tracing::Level;

use super::state::TunnelTelemetryState;
use crate::config::TunnelLogContext;

struct LogContextProjection<'a> {
    runtime_id: &'a str,
    mode: &'a str,
    policy_signature: &'a str,
    fingerprint_hash: &'a str,
    diagnostics_session_id: &'a str,
}

impl<'a> LogContextProjection<'a> {
    fn from_context(log_context: Option<&'a TunnelLogContext>) -> Self {
        Self {
            runtime_id: log_context.and_then(|context| context.runtime_id.as_deref()).unwrap_or(""),
            mode: log_context.and_then(|context| context.mode.as_deref()).unwrap_or(""),
            policy_signature: log_context.and_then(|context| context.policy_signature.as_deref()).unwrap_or(""),
            fingerprint_hash: log_context.and_then(|context| context.fingerprint_hash.as_deref()).unwrap_or(""),
            diagnostics_session_id: log_context
                .and_then(|context| context.diagnostics_session_id.as_deref())
                .unwrap_or(""),
        }
    }
}

macro_rules! emit_tunnel_event {
    ($level:expr_2021, $state:expr_2021, $source:expr_2021, $kind:expr_2021, $message:expr_2021) => {{
        let context = LogContextProjection::from_context($state.log_context.as_ref());
        tracing::event!(
            $level,
            ring = "tunnel",
            subsystem = "tunnel",
            session = $state.session_id.as_str(),
            source = $source,
            kind = $kind,
            runtime_id = context.runtime_id,
            mode = context.mode,
            policy_signature = context.policy_signature,
            fingerprint_hash = context.fingerprint_hash,
            diagnostics_session_id = context.diagnostics_session_id,
            "{}",
            $message
        );
    }};
}

impl TunnelTelemetryState {
    pub(crate) fn log_line(&self, source: &str, level: &str, message: &str) {
        self.emit_log(source, None, level, message);
    }

    pub(crate) fn push_event(&self, source: &str, level: &str, message: String) {
        self.log_line(source, level, &message);
    }

    pub(crate) fn push_event_kind(&self, source: &str, level: &str, kind: &str, message: String) {
        self.emit_log(source, Some(kind), level, &message);
    }

    fn emit_log(&self, source: &str, kind: Option<&str>, level: &str, message: &str) {
        match normalized_level(level) {
            Level::TRACE => emit_tunnel_event!(Level::TRACE, self, source, kind, message),
            Level::DEBUG => emit_tunnel_event!(Level::DEBUG, self, source, kind, message),
            Level::WARN => emit_tunnel_event!(Level::WARN, self, source, kind, message),
            Level::ERROR => emit_tunnel_event!(Level::ERROR, self, source, kind, message),
            _ => emit_tunnel_event!(Level::INFO, self, source, kind, message),
        }
    }
}

fn normalized_level(level: &str) -> Level {
    match level.trim().to_ascii_lowercase().as_str() {
        "trace" => Level::TRACE,
        "debug" => Level::DEBUG,
        "warn" | "warning" => Level::WARN,
        "error" => Level::ERROR,
        _ => Level::INFO,
    }
}
