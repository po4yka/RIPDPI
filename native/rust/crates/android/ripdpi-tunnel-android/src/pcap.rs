use std::path::PathBuf;

use android_support::{sanitize_error_message, throw_runtime_exception};
use jni::objects::JString;
use jni::sys::{jint, jlong};
use jni::{EnvUnowned, Outcome};

use ripdpi_tunnel_session::{
    TunnelSessionId, adopt_pcap_dest_fd, pcap_list_captures, pcap_redact, pcap_start, pcap_stop,
};

pub(crate) fn tunnel_pcap_start_entry(
    mut env: EnvUnowned<'_>,
    handle: jlong,
    capture_dir: JString,
    max_file_bytes: jlong,
    max_files: jint,
) -> jlong {
    android_support::init_android_logging("ripdpi-tunnel-native");
    match env
        .with_env(move |env| -> jni::errors::Result<jlong> {
            let dir =
                capture_dir.try_to_string(env).map(PathBuf::from).map_err(|_| jni::errors::Error::JavaException)?;
            Ok(pcap_start(TunnelSessionId::from_i64(handle), dir, max_file_bytes, max_files))
        })
        .into_outcome()
    {
        Outcome::Ok(set_id) => set_id,
        Outcome::Err(err) => {
            log::error!("Tunnel pcap start failed: {err}");
            throw_runtime_exception(&mut env, sanitize_error_message(&err.to_string(), "Tunnel pcap start failed"));
            0
        }
        Outcome::Panic(_) => {
            log::error!("Tunnel pcap start panicked");
            throw_runtime_exception(&mut env, sanitize_error_message("panic", "Tunnel pcap start failed"));
            0
        }
    }
}

pub(crate) fn tunnel_pcap_stop_entry(mut env: EnvUnowned<'_>, handle: jlong, finished_only: bool) -> jni::sys::jstring {
    android_support::init_android_logging("ripdpi-tunnel-native");
    match env
        .with_env(move |env| -> jni::errors::Result<jni::sys::jstring> {
            match pcap_stop(TunnelSessionId::from_i64(handle), finished_only) {
                Some(json) => Ok(env.new_string(json)?.into_raw()),
                None => Ok(std::ptr::null_mut()),
            }
        })
        .into_outcome()
    {
        Outcome::Ok(json) => json,
        Outcome::Err(err) => {
            log::error!("Tunnel pcap stop failed: {err}");
            throw_runtime_exception(&mut env, sanitize_error_message(&err.to_string(), "Tunnel pcap stop failed"));
            std::ptr::null_mut()
        }
        Outcome::Panic(_) => {
            log::error!("Tunnel pcap stop panicked");
            throw_runtime_exception(&mut env, sanitize_error_message("panic", "Tunnel pcap stop failed"));
            std::ptr::null_mut()
        }
    }
}

pub(crate) fn tunnel_pcap_list_captures_entry(
    mut env: EnvUnowned<'_>,
    capture_dir: JString,
    cleanup_only: bool,
) -> jni::sys::jstring {
    android_support::init_android_logging("ripdpi-tunnel-native");
    match env
        .with_env(move |env| -> jni::errors::Result<jni::sys::jstring> {
            let dir =
                capture_dir.try_to_string(env).map(PathBuf::from).map_err(|_| jni::errors::Error::JavaException)?;
            match pcap_list_captures(dir, cleanup_only) {
                Some(json) => Ok(env.new_string(json)?.into_raw()),
                None => Ok(std::ptr::null_mut()),
            }
        })
        .into_outcome()
    {
        Outcome::Ok(json) => json,
        Outcome::Err(err) => {
            log::error!("Tunnel pcap list failed: {err}");
            throw_runtime_exception(&mut env, sanitize_error_message(&err.to_string(), "Tunnel pcap list failed"));
            std::ptr::null_mut()
        }
        Outcome::Panic(_) => {
            log::error!("Tunnel pcap list panicked");
            throw_runtime_exception(&mut env, sanitize_error_message("panic", "Tunnel pcap list failed"));
            std::ptr::null_mut()
        }
    }
}

pub(crate) fn tunnel_pcap_redact_entry(mut env: EnvUnowned<'_>, source_path: JString, dest_fd: jint) -> jlong {
    let Some(dest_fd) = adopt_pcap_dest_fd(dest_fd) else {
        return 0;
    };
    android_support::init_android_logging("ripdpi-tunnel-native");
    match env
        .with_env(move |env| -> jni::errors::Result<jlong> {
            let path =
                source_path.try_to_string(env).map(PathBuf::from).map_err(|_| jni::errors::Error::JavaException)?;
            Ok(pcap_redact(path, dest_fd))
        })
        .into_outcome()
    {
        Outcome::Ok(bytes) => bytes,
        Outcome::Err(err) => {
            log::error!("Tunnel pcap redact failed: {err}");
            throw_runtime_exception(&mut env, sanitize_error_message(&err.to_string(), "Tunnel pcap redact failed"));
            0
        }
        Outcome::Panic(_) => {
            log::error!("Tunnel pcap redact panicked");
            throw_runtime_exception(&mut env, sanitize_error_message("panic", "Tunnel pcap redact failed"));
            0
        }
    }
}
