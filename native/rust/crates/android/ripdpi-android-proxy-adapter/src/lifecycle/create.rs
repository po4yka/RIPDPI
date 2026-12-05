use std::sync::{Arc, Mutex};

use jni::Env;
use jni::objects::JString;
use jni::sys::jlong;
use log::LevelFilter;
use ripdpi_native_log::{log_level_from_debug_verbosity, log_level_from_str, set_log_scope_level};
use ripdpi_proxy_config::{
    ProxyConfigError, RuntimeConfigEnvelope, parse_proxy_config_json, runtime_config_envelope_from_payload,
};

use crate::entry_error::proxy_error;
use crate::session::{ProxySession, ProxySessionState, SESSIONS};
use android_support::throw_illegal_argument_env;
use ripdpi_android_bridge_support::JniProxyError;
use ripdpi_ffi_support::decorate_message;
use ripdpi_proxy_telemetry::ProxyTelemetryState;
use ripdpi_runtime_api::RuntimeTelemetrySink;

fn invalid_config(err: ProxyConfigError) -> JniProxyError {
    JniProxyError::InvalidConfig(err.to_string())
}

pub(crate) fn create_session(
    env: &mut Env<'_>,
    config_json: JString,
    local_resolver: Arc<ripdpi_runtime_api::LocalNameResolver>,
) -> jlong {
    let Ok(json) = config_json.try_to_string(env) else {
        throw_illegal_argument_env(
            env,
            decorate_message(
                "Invalid proxy config payload",
                &proxy_error("create_config_invalid", "Invalid proxy config payload")
                    .with_cause_class("java.lang.IllegalArgumentException"),
            ),
        );
        return 0;
    };

    let payload = match parse_proxy_config_json(&json).map_err(invalid_config) {
        Ok(payload) => payload,
        Err(err) => {
            let detail = err.to_string();
            err.throw_with_payload(
                env,
                &proxy_error("create_config_parse_failed", detail)
                    .with_cause_class("java.lang.IllegalArgumentException"),
            );
            return 0;
        }
    };

    let envelope = match runtime_config_envelope_from_payload(payload).map_err(invalid_config) {
        Ok(envelope) => envelope,
        Err(err) => {
            let detail = err.to_string();
            err.throw_with_payload(
                env,
                &proxy_error("create_config_envelope_failed", detail)
                    .with_cause_class("java.lang.IllegalArgumentException"),
            );
            return 0;
        }
    };
    let Some(native_log_level) = native_log_level(env, &envelope) else {
        return 0;
    };
    let config = envelope.config;

    if let Err(err) = ripdpi_proxy_runtime::validate_proxy_config(&config) {
        let detail = err.to_string();
        JniProxyError::Io(err).throw_with_payload(
            env,
            &proxy_error("create_runtime_validation_failed", detail)
                .with_cause_class("java.io.IOException")
                .retryable(true),
        );
        return 0;
    }

    let autolearn_enabled = config.host_autolearn.enabled;
    let telemetry = Arc::new(ProxyTelemetryState::new(envelope.log_context.clone()));
    set_log_scope_level(telemetry.log_scope().to_string(), native_log_level);
    telemetry.on_event(ripdpi_runtime_api::RuntimeTelemetryEvent::HostAutolearnState {
        enabled: autolearn_enabled,
        learned_host_count: 0,
        penalized_host_count: 0,
        blocked_host_count: 0,
        last_block_signal: None,
        last_block_provider: None,
    });

    SESSIONS.insert(ProxySession {
        config,
        local_resolver,
        runtime_context: envelope.runtime_context,
        telemetry,
        state: Mutex::new(ProxySessionState::Idle),
    }) as jlong
}

fn native_log_level(env: &mut Env<'_>, envelope: &RuntimeConfigEnvelope) -> Option<LevelFilter> {
    match envelope.native_log_level.as_deref() {
        Some(value) => log_level_from_str(value).or_else(|| {
            let detail = format!("Unsupported proxy nativeLogLevel: {value}");
            throw_illegal_argument_env(
                env,
                decorate_message(
                    &detail,
                    &proxy_error("create_unsupported_log_level", detail.clone())
                        .with_cause_class("java.lang.IllegalArgumentException"),
                ),
            );
            None
        }),
        None => Some(log_level_from_debug_verbosity(envelope.config.process.debug)),
    }
}
