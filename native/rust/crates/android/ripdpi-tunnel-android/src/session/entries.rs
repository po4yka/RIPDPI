use android_support::{
    sanitize_error_message, throw_illegal_argument_env, throw_illegal_state_env, throw_io_exception_env,
    throw_runtime_exception, throw_runtime_exception_env,
};
use jni::objects::JString;
use jni::sys::{jint, jlong, jlongArray, jstring};
use jni::{Env, EnvUnowned, Outcome};
use ripdpi_tunnel_session::{
    SessionError, TunnelSessionId, create_session, destroy_session, session_forwarding_evidence_json,
    session_icmp_ingress_packets, session_stats, session_telemetry_json, start_session, stop_session,
};

fn throw_session_error(env: &mut Env<'_>, error: SessionError) {
    match error {
        SessionError::InvalidArgument(message) => throw_illegal_argument_env(env, message),
        SessionError::IllegalState(message) => throw_illegal_state_env(env, message),
        SessionError::Io(message) => throw_io_exception_env(env, message),
        SessionError::Runtime(message) => throw_runtime_exception_env(env, message),
    }
}

fn session_value<T>(env: &mut Env<'_>, result: Result<T, SessionError>, fallback: T) -> T {
    result.unwrap_or_else(|error| {
        throw_session_error(env, error);
        fallback
    })
}

fn session_string(env: &mut Env<'_>, result: Result<String, SessionError>) -> jstring {
    let Some(value) = session_value(env, result.map(Some), None) else { return std::ptr::null_mut() };
    match env.new_string(value) {
        Ok(value) => value.into_raw(),
        Err(err) => {
            throw_runtime_exception_env(env, err.to_string());
            std::ptr::null_mut()
        }
    }
}

fn session_stats_array(env: &mut Env<'_>, handle: jlong) -> jlongArray {
    let Some(values) = session_value(env, session_stats(TunnelSessionId::from_i64(handle)).map(Some), None) else {
        return std::ptr::null_mut();
    };
    match env.new_long_array(4) {
        Ok(arr) if arr.set_region(env, 0, &values).is_ok() => arr.into_raw(),
        _ => std::ptr::null_mut(),
    }
}

pub(crate) fn tunnel_create_entry(mut env: EnvUnowned<'_>, config_json: JString) -> jlong {
    android_support::init_android_logging("ripdpi-tunnel-native");
    match env
        .with_env(move |env| -> jni::errors::Result<jlong> {
            {
                let Ok(json) = config_json.try_to_string(env) else {
                    throw_illegal_argument_env(env, "Invalid tunnel config payload");
                    return Ok(0);
                };
                Ok(session_value(env, create_session(&json).map(TunnelSessionId::as_i64), 0))
            }
        })
        .into_outcome()
    {
        Outcome::Ok(handle) => handle,
        Outcome::Err(err) => {
            log::error!("Tunnel session creation failed: {err}");
            throw_runtime_exception(
                &mut env,
                sanitize_error_message(&err.to_string(), "Tunnel session creation failed"),
            );
            0
        }
        Outcome::Panic(_) => {
            log::error!("Tunnel session creation panicked");
            throw_runtime_exception(&mut env, sanitize_error_message("panic", "Tunnel session creation failed"));
            0
        }
    }
}

pub(crate) fn tunnel_start_entry(mut env: EnvUnowned<'_>, handle: jlong, tun_fd: jint) {
    android_support::init_android_logging("ripdpi-tunnel-native");
    match env
        .with_env(move |env| -> jni::errors::Result<()> {
            session_value(env, start_session(TunnelSessionId::from_i64(handle), tun_fd), ());
            Ok(())
        })
        .into_outcome()
    {
        Outcome::Ok(()) => {}
        Outcome::Err(err) => {
            log::error!("Tunnel session start failed: {err}");
            throw_runtime_exception(&mut env, sanitize_error_message(&err.to_string(), "Tunnel session start failed"));
        }
        Outcome::Panic(_) => {
            log::error!("Tunnel session start panicked");
            throw_runtime_exception(&mut env, sanitize_error_message("panic", "Tunnel session start failed"));
        }
    }
}

pub(crate) fn tunnel_stop_entry(mut env: EnvUnowned<'_>, handle: jlong) {
    android_support::init_android_logging("ripdpi-tunnel-native");
    match env
        .with_env(move |env| -> jni::errors::Result<()> {
            session_value(env, stop_session(TunnelSessionId::from_i64(handle)), ());
            Ok(())
        })
        .into_outcome()
    {
        Outcome::Ok(()) => {}
        Outcome::Err(err) => {
            log::error!("Tunnel session stop failed: {err}");
            throw_runtime_exception(&mut env, sanitize_error_message(&err.to_string(), "Tunnel session stop failed"));
        }
        Outcome::Panic(_) => {
            log::error!("Tunnel session stop panicked");
            throw_runtime_exception(&mut env, sanitize_error_message("panic", "Tunnel session stop failed"));
        }
    }
}

pub(crate) fn tunnel_stats_entry(mut env: EnvUnowned<'_>, handle: jlong) -> jlongArray {
    android_support::init_android_logging("ripdpi-tunnel-native");
    match env
        .with_env(move |env| -> jni::errors::Result<jlongArray> { Ok(session_stats_array(env, handle)) })
        .into_outcome()
    {
        Outcome::Ok(stats) => stats,
        Outcome::Err(err) => {
            log::error!("Tunnel stats retrieval failed: {err}");
            throw_runtime_exception(
                &mut env,
                sanitize_error_message(&err.to_string(), "Tunnel stats retrieval failed"),
            );
            std::ptr::null_mut()
        }
        Outcome::Panic(_) => {
            log::error!("Tunnel stats retrieval panicked");
            throw_runtime_exception(&mut env, sanitize_error_message("panic", "Tunnel stats retrieval failed"));
            std::ptr::null_mut()
        }
    }
}

pub(crate) fn tunnel_forwarding_evidence_entry(mut env: EnvUnowned<'_>, handle: jlong) -> jstring {
    android_support::init_android_logging("ripdpi-tunnel-native");
    match env
        .with_env(move |env| -> jni::errors::Result<jstring> {
            Ok(session_string(env, session_forwarding_evidence_json(TunnelSessionId::from_i64(handle))))
        })
        .into_outcome()
    {
        Outcome::Ok(evidence) => evidence,
        Outcome::Err(err) => {
            log::error!("Tunnel forwarding evidence retrieval failed: {err}");
            throw_runtime_exception(
                &mut env,
                sanitize_error_message(&err.to_string(), "Tunnel forwarding evidence retrieval failed"),
            );
            std::ptr::null_mut()
        }
        Outcome::Panic(_) => {
            log::error!("Tunnel forwarding evidence retrieval panicked");
            std::ptr::null_mut()
        }
    }
}

#[cfg(test)]
pub(crate) fn tunnel_forwarding_evidence_panic_entry(mut env: EnvUnowned<'_>) -> jstring {
    android_support::init_android_logging("ripdpi-tunnel-native");
    match env
        .with_env(|_env| -> jni::errors::Result<jstring> { panic!("injected forwarding evidence panic") })
        .into_outcome()
    {
        Outcome::Ok(evidence) => evidence,
        Outcome::Err(err) => {
            log::error!("Tunnel forwarding evidence panic test failed unexpectedly: {err}");
            throw_runtime_exception(
                &mut env,
                sanitize_error_message(&err.to_string(), "Tunnel forwarding evidence retrieval failed"),
            );
            std::ptr::null_mut()
        }
        Outcome::Panic(_) => std::ptr::null_mut(),
    }
}

pub(crate) fn tunnel_icmp_ingress_packets_entry(mut env: EnvUnowned<'_>, handle: jlong) -> jlong {
    android_support::init_android_logging("ripdpi-tunnel-native");
    match env
        .with_env(move |env| -> jni::errors::Result<jlong> {
            Ok(session_value(env, session_icmp_ingress_packets(TunnelSessionId::from_i64(handle)), 0))
        })
        .into_outcome()
    {
        Outcome::Ok(value) => value,
        Outcome::Err(err) => {
            log::error!("Tunnel ICMP ingress retrieval failed: {err}");
            throw_runtime_exception(
                &mut env,
                sanitize_error_message(&err.to_string(), "Tunnel ICMP ingress retrieval failed"),
            );
            0
        }
        Outcome::Panic(_) => {
            log::error!("Tunnel ICMP ingress retrieval panicked");
            throw_runtime_exception(&mut env, sanitize_error_message("panic", "Tunnel ICMP ingress retrieval failed"));
            0
        }
    }
}

pub(crate) fn tunnel_telemetry_entry(mut env: EnvUnowned<'_>, handle: jlong) -> jstring {
    android_support::init_android_logging("ripdpi-tunnel-native");
    match env
        .with_env(move |env| -> jni::errors::Result<jstring> {
            Ok(session_string(env, session_telemetry_json(TunnelSessionId::from_i64(handle))))
        })
        .into_outcome()
    {
        Outcome::Ok(telemetry) => telemetry,
        Outcome::Err(err) => {
            log::error!("Tunnel telemetry retrieval failed: {err}");
            throw_runtime_exception(
                &mut env,
                sanitize_error_message(&err.to_string(), "Tunnel telemetry retrieval failed"),
            );
            std::ptr::null_mut()
        }
        Outcome::Panic(_) => {
            log::error!("Tunnel telemetry retrieval panicked");
            throw_runtime_exception(&mut env, sanitize_error_message("panic", "Tunnel telemetry retrieval failed"));
            std::ptr::null_mut()
        }
    }
}

pub(crate) fn tunnel_destroy_entry(mut env: EnvUnowned<'_>, handle: jlong) {
    android_support::init_android_logging("ripdpi-tunnel-native");
    match env
        .with_env(move |env| -> jni::errors::Result<()> {
            session_value(env, destroy_session(TunnelSessionId::from_i64(handle)), ());
            Ok(())
        })
        .into_outcome()
    {
        Outcome::Ok(()) => {}
        Outcome::Err(err) => {
            log::error!("Tunnel session destroy failed: {err}");
            throw_runtime_exception(
                &mut env,
                sanitize_error_message(&err.to_string(), "Tunnel session destroy failed"),
            );
        }
        Outcome::Panic(_) => {
            log::error!("Tunnel session destroy panicked");
            throw_runtime_exception(&mut env, sanitize_error_message("panic", "Tunnel session destroy failed"));
        }
    }
}
