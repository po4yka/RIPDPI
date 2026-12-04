use std::mem::DropGuard;
use std::sync::{Arc, PoisonError};

use jni::Env;
use jni::sys::{jint, jlong};
use ripdpi_config::RuntimeConfig;
use ripdpi_runtime_api::EmbeddedProxyControl;

use crate::entry_error::proxy_error;
use crate::session::{
    ProxySessionState, ProxyStartTransition, clear_proxy_stop_request, lookup_proxy_session, try_mark_proxy_running,
};
use android_support::{throw_illegal_state_env, throw_io_exception_env};
use ripdpi_ffi_support::decorate_message;
use ripdpi_proxy_telemetry::CompositeProxyTelemetrySink;
use ripdpi_proxy_telemetry::{ProxyTelemetryObserver, ProxyTelemetryState};

pub(crate) fn start_session(env: &mut Env<'_>, handle: jlong) -> jint {
    let session = match lookup_proxy_session(handle) {
        Ok(session) => session,
        Err(err) => {
            let detail = err.to_string();
            err.throw_with_payload(
                env,
                &proxy_error("start_handle_invalid", detail)
                    .with_cause_class("java.lang.IllegalArgumentException")
                    .with_handle_state("invalid_or_unknown"),
            );
            return libc::EINVAL;
        }
    };

    let config = session.config.clone();
    let listener = match open_proxy_listener(&config, &session.telemetry) {
        Ok(listener) => listener,
        Err(err) => {
            clear_proxy_stop_request(&mut session.state.lock().unwrap_or_else(PoisonError::into_inner));
            let detail = format!("Failed to open proxy listener: {err}");
            throw_io_exception_env(
                env,
                decorate_message(
                    &detail,
                    &proxy_error("start_listener_open_failed", detail.clone())
                        .with_cause_class("java.io.IOException")
                        .retryable(true),
                ),
            );
            return libc::EINVAL;
        }
    };

    session.telemetry.clear_last_error();
    // Install the QualityWindowSink alongside the existing
    // ProxyTelemetryObserver so producer-side TCP-connect timing in
    // ripdpi-proxy-runtime feeds the process-wide QualityWindow. See
    // `ripdpi-proxy-telemetry` `quality_sink.rs` for the composition rationale.
    let observer = ProxyTelemetryObserver { state: session.telemetry.clone() };
    let control = Arc::new(
        EmbeddedProxyControl::new_with_context(
            Some(Arc::new(CompositeProxyTelemetrySink::new(observer))),
            session.runtime_context.clone(),
        )
        .with_local_name_resolver(session.local_resolver.clone()),
    );

    {
        let mut state = session.state.lock().unwrap_or_else(PoisonError::into_inner);
        match try_mark_proxy_running(&mut state, control.clone()) {
            Ok(ProxyStartTransition::Running) => {}
            Ok(ProxyStartTransition::StoppedBeforeStart) => {
                drop(state);
                session.telemetry.push_event("proxy", "info", "start skipped: stop requested first".to_string());
                return 0;
            }
            Err(message) => {
                throw_illegal_state_env(
                    env,
                    decorate_message(
                        message,
                        &proxy_error("start_invalid_state", message)
                            .with_cause_class("java.lang.IllegalStateException")
                            .with_handle_state(message),
                    ),
                );
                return libc::EINVAL;
            }
        }
    }

    let guard = DropGuard::new(&session.state, |state| {
        let mut state = state.lock().unwrap_or_else(PoisonError::into_inner);
        if matches!(*state, ProxySessionState::Running { .. }) {
            *state = ProxySessionState::Idle;
        }
    });
    let result = ripdpi_proxy_runtime::run_proxy_with_embedded_control(
        config,
        listener,
        control,
        Arc::new(ripdpi_ws_tunnel::TelegramWsTransport),
    );
    let mut state = session.state.lock().unwrap_or_else(PoisonError::into_inner);
    *state = ProxySessionState::Idle;
    drop(state);
    DropGuard::dismiss(guard);

    if let Err(err) = &result {
        session.telemetry.on_client_error(err.to_string());
    }
    result.map_or_else(|err| positive_os_error(&err, libc::EINVAL), |_| 0)
}

fn positive_os_error(err: &std::io::Error, fallback: i32) -> i32 {
    err.raw_os_error().unwrap_or(fallback)
}

pub(crate) fn open_proxy_listener(
    config: &RuntimeConfig,
    telemetry: &ProxyTelemetryState,
) -> Result<ripdpi_proxy_runtime::ProxyListener, std::io::Error> {
    ripdpi_proxy_runtime::create_listener(config).map_err(|err| {
        telemetry.on_client_error(format!("listener open failed: {err}"));
        err
    })
}
