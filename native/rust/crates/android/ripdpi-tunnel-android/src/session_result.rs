use android_support::{sanitize_error_message, throw_runtime_exception};
use android_support::{
    throw_illegal_argument_env, throw_illegal_state_env, throw_io_exception_env, throw_runtime_exception_env,
};
use jni::sys::{jlong, jlongArray, jstring};
use jni::{Env, EnvUnowned, Outcome};
use ripdpi_tunnel_session::{SessionError, TunnelSessionId, session_stats};

fn throw_session_error(env: &mut Env<'_>, error: SessionError) {
    match error {
        SessionError::InvalidArgument(message) => throw_illegal_argument_env(env, message),
        SessionError::IllegalState(message) => throw_illegal_state_env(env, message),
        SessionError::Io(message) => throw_io_exception_env(env, message),
        SessionError::Runtime(message) => throw_runtime_exception_env(env, message),
    }
}

pub(crate) fn session_value<T>(env: &mut Env<'_>, result: Result<T, SessionError>, fallback: T) -> T {
    result.unwrap_or_else(|error| {
        throw_session_error(env, error);
        fallback
    })
}

pub(crate) fn session_string(env: &mut Env<'_>, result: Result<String, SessionError>) -> jstring {
    let Some(value) = session_value(env, result.map(Some), None) else { return std::ptr::null_mut() };
    match env.new_string(value) {
        Ok(value) => value.into_raw(),
        Err(err) => {
            throw_runtime_exception_env(env, err.to_string());
            std::ptr::null_mut()
        }
    }
}

pub(crate) fn session_stats_array(env: &mut Env<'_>, handle: jlong) -> jlongArray {
    let Some(values) = session_value(env, session_stats(TunnelSessionId::from_i64(handle)).map(Some), None) else {
        return std::ptr::null_mut();
    };
    match env.new_long_array(4) {
        Ok(arr) if arr.set_region(env, 0, &values).is_ok() => arr.into_raw(),
        _ => std::ptr::null_mut(),
    }
}

pub(crate) fn run_session_entry<T: Copy>(
    mut env: EnvUnowned<'_>,
    operation: &str,
    fallback: T,
    body: impl FnOnce(&mut Env<'_>) -> T,
) -> T {
    android_support::init_android_logging("ripdpi-tunnel-native");
    match env.with_env(move |env| -> jni::errors::Result<T> { Ok(body(env)) }).into_outcome() {
        Outcome::Ok(value) => value,
        Outcome::Err(err) => {
            log::error!("{operation} failed: {err}");
            throw_runtime_exception(&mut env, sanitize_error_message(&err.to_string(), &format!("{operation} failed")));
            fallback
        }
        Outcome::Panic(_) => {
            log::error!("{operation} panicked");
            throw_runtime_exception(&mut env, sanitize_error_message("panic", &format!("{operation} failed")));
            fallback
        }
    }
}
