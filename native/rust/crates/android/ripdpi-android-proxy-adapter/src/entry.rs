use android_support::init_android_logging;
use jni::objects::{JObject, JString};
use jni::sys::{jboolean, jint, jlong, jstring};
use jni::{EnvUnowned, Outcome};

use ripdpi_android_bridge_support::extract_panic_message;
use ripdpi_ffi_support::{NativeBridgeError, NativeBridgeErrorDomain};

use crate::entry_error::{log_and_throw, log_and_throw_with_payload};
use crate::geo_versions::{geoip_metadata, validate_database};
use crate::lifecycle::{
    create_session, destroy_session, local_name_resolver, start_session, stop_session, update_network_snapshot,
};
use crate::telemetry::{poll_proxy_forwarding_evidence, poll_proxy_telemetry};

fn proxy_bridge_error(code: &'static str, message: &str) -> NativeBridgeError {
    NativeBridgeError::new(NativeBridgeErrorDomain::Proxy, code, message)
}

pub fn proxy_create_entry(mut env: EnvUnowned<'_>, bindings: JObject, config_json: JString) -> jlong {
    init_android_logging("ripdpi-native");
    match env
        .with_env(move |env| -> jni::errors::Result<jlong> {
            let resolver = local_name_resolver(env, bindings)?;
            Ok(create_session(env, config_json, resolver))
        })
        .into_outcome()
    {
        Outcome::Ok(handle) => handle,
        Outcome::Err(err) => {
            let detail = err.to_string();
            let bridge = proxy_bridge_error("create_failed", &detail).with_cause_class("jni.errors.Error");
            log_and_throw_with_payload(&mut env, "Proxy session creation failed", &detail, &bridge);
            0
        }
        Outcome::Panic(payload) => {
            let detail = extract_panic_message(payload);
            let bridge = proxy_bridge_error("create_panic", &detail).with_cause_class("java.lang.RuntimeException");
            log_and_throw_with_payload(&mut env, "Proxy session creation panicked", &detail, &bridge);
            0
        }
    }
}

pub fn proxy_start_entry(mut env: EnvUnowned<'_>, handle: jlong) -> jint {
    init_android_logging("ripdpi-native");
    match env.with_env(move |env| -> jni::errors::Result<jint> { Ok(start_session(env, handle)) }).into_outcome() {
        Outcome::Ok(result) => result,
        Outcome::Err(err) => {
            let detail = err.to_string();
            let bridge = proxy_bridge_error("start_failed", &detail)
                .with_cause_class("jni.errors.Error")
                .with_handle_state("unknown");
            log_and_throw_with_payload(&mut env, "Proxy session start failed", &detail, &bridge);
            libc::EINVAL
        }
        Outcome::Panic(payload) => {
            let detail = extract_panic_message(payload);
            let bridge = proxy_bridge_error("start_panic", &detail)
                .with_cause_class("java.lang.RuntimeException")
                .with_handle_state("unknown");
            log_and_throw_with_payload(&mut env, "Proxy session start panicked", &detail, &bridge);
            libc::EINVAL
        }
    }
}

pub fn proxy_stop_entry(mut env: EnvUnowned<'_>, handle: jlong) {
    init_android_logging("ripdpi-native");
    match env
        .with_env(move |env| -> jni::errors::Result<()> {
            stop_session(env, handle);
            Ok(())
        })
        .into_outcome()
    {
        Outcome::Ok(()) => {}
        Outcome::Err(err) => {
            let detail = err.to_string();
            let bridge = proxy_bridge_error("stop_failed", &detail)
                .with_cause_class("jni.errors.Error")
                .with_handle_state("unknown");
            log_and_throw_with_payload(&mut env, "Proxy session stop failed", &detail, &bridge);
        }
        Outcome::Panic(payload) => {
            let detail = extract_panic_message(payload);
            let bridge = proxy_bridge_error("stop_panic", &detail)
                .with_cause_class("java.lang.RuntimeException")
                .with_handle_state("unknown");
            log_and_throw_with_payload(&mut env, "Proxy session stop panicked", &detail, &bridge);
        }
    }
}

pub fn proxy_poll_telemetry_entry(mut env: EnvUnowned<'_>, handle: jlong) -> jstring {
    init_android_logging("ripdpi-native");
    match env
        .with_env(move |env| -> jni::errors::Result<jstring> { Ok(poll_proxy_telemetry(env, handle)) })
        .into_outcome()
    {
        Outcome::Ok(value) => value,
        Outcome::Err(err) => {
            log_and_throw(&mut env, "Proxy telemetry polling failed", &err.to_string());
            std::ptr::null_mut()
        }
        Outcome::Panic(payload) => {
            log_and_throw(&mut env, "Proxy telemetry polling panicked", &extract_panic_message(payload));
            std::ptr::null_mut()
        }
    }
}

pub fn proxy_poll_forwarding_evidence_entry(mut env: EnvUnowned<'_>, handle: jlong) -> jstring {
    init_android_logging("ripdpi-native");
    match env
        .with_env(move |env| -> jni::errors::Result<jstring> { Ok(poll_proxy_forwarding_evidence(env, handle)) })
        .into_outcome()
    {
        Outcome::Ok(value) => value,
        Outcome::Err(err) => {
            log_and_throw(&mut env, "Proxy forwarding evidence polling failed", &err.to_string());
            std::ptr::null_mut()
        }
        Outcome::Panic(payload) => {
            log_and_throw(&mut env, "Proxy forwarding evidence polling panicked", &extract_panic_message(payload));
            std::ptr::null_mut()
        }
    }
}

pub fn proxy_destroy_entry(mut env: EnvUnowned<'_>, handle: jlong) {
    init_android_logging("ripdpi-native");
    match env
        .with_env(move |env| -> jni::errors::Result<()> {
            destroy_session(env, handle);
            Ok(())
        })
        .into_outcome()
    {
        Outcome::Ok(()) => {}
        Outcome::Err(err) => {
            let detail = err.to_string();
            let bridge = proxy_bridge_error("destroy_failed", &detail)
                .with_cause_class("jni.errors.Error")
                .with_handle_state("unknown");
            log_and_throw_with_payload(&mut env, "Proxy session destroy failed", &detail, &bridge);
        }
        Outcome::Panic(payload) => {
            let detail = extract_panic_message(payload);
            let bridge = proxy_bridge_error("destroy_panic", &detail)
                .with_cause_class("java.lang.RuntimeException")
                .with_handle_state("unknown");
            log_and_throw_with_payload(&mut env, "Proxy session destroy panicked", &detail, &bridge);
        }
    }
}

pub fn proxy_update_network_snapshot_entry(mut env: EnvUnowned<'_>, handle: jlong, snapshot_json: JString) {
    init_android_logging("ripdpi-native");
    match env
        .with_env(move |env| -> jni::errors::Result<()> {
            update_network_snapshot(env, handle, snapshot_json);
            Ok(())
        })
        .into_outcome()
    {
        Outcome::Ok(()) => {}
        Outcome::Err(err) => log_and_throw(&mut env, "Proxy network snapshot update failed", &err.to_string()),
        Outcome::Panic(payload) => {
            log_and_throw(&mut env, "Proxy network snapshot update panicked", &extract_panic_message(payload));
        }
    }
}

pub fn proxy_geoip_metadata_entry(
    mut env: EnvUnowned<'_>,
    geoip_db_path: JString,
    geosite_db_path: JString,
    ip: JString,
) -> jstring {
    init_android_logging("ripdpi-native");
    match env
        .with_env(move |env| -> jni::errors::Result<jstring> {
            Ok(geoip_metadata(env, geoip_db_path, geosite_db_path, ip))
        })
        .into_outcome()
    {
        Outcome::Ok(value) => value,
        Outcome::Err(err) => {
            log_and_throw(&mut env, "Proxy geoip metadata lookup failed", &err.to_string());
            std::ptr::null_mut()
        }
        Outcome::Panic(payload) => {
            log_and_throw(&mut env, "Proxy geoip metadata lookup panicked", &extract_panic_message(payload));
            std::ptr::null_mut()
        }
    }
}

/// Validates an asset with the runtime parser before the caller installs its file.
pub fn proxy_validate_geo_database_entry(mut env: EnvUnowned<'_>, path: JString, is_geosite: jboolean) -> jboolean {
    init_android_logging("ripdpi-native");
    match env
        .with_env(move |env| -> jni::errors::Result<jboolean> { Ok(validate_database(env, path, is_geosite)) })
        .into_outcome()
    {
        Outcome::Ok(result) => result,
        Outcome::Err(error) => {
            log_and_throw(&mut env, "Geo database validation failed", &error.to_string());
            jni::sys::JNI_FALSE
        }
        Outcome::Panic(payload) => {
            log_and_throw(&mut env, "Geo database validation panicked", &extract_panic_message(payload));
            jni::sys::JNI_FALSE
        }
    }
}

pub fn proxy_manage_learned_hosts_entry(mut env: EnvUnowned<'_>, store_path: JString, request: JString) -> jstring {
    match env
        .with_env(move |env| -> jni::errors::Result<jstring> {
            let path = store_path.try_to_string(env)?;
            let request = request.try_to_string(env)?;
            let response = ripdpi_proxy_runtime::manage_learned_hosts(std::path::Path::new(&path), &request);
            Ok(env.new_string(response)?.into_raw())
        })
        .into_outcome()
    {
        Outcome::Ok(value) => value,
        Outcome::Err(err) => {
            log_and_throw(&mut env, "Learned host action failed", &err.to_string());
            std::ptr::null_mut()
        }
        Outcome::Panic(payload) => {
            log_and_throw(&mut env, "Learned host action panicked", &extract_panic_message(payload));
            std::ptr::null_mut()
        }
    }
}
