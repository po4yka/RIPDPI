use std::sync::OnceLock;
use std::sync::atomic::{AtomicBool, Ordering};

use jni::EnvUnowned;
use jni::objects::{JByteArray, JObject, JString};
use jni::sys::{jboolean, jint, jstring};
use ripdpi_ffi_support::{HandleRegistry, ffi_boundary};

use ripdpi_android_platform_adapter::{DoqRequestControls, QUIC_RESPONSE_VALIDATION_ERROR};

const MAX_DOQ_REQUESTS: usize = 8;
static REQUESTS: OnceLock<HandleRegistry<AtomicBool>> = OnceLock::new();

fn requests() -> &'static HandleRegistry<AtomicBool> {
    REQUESTS.get_or_init(HandleRegistry::new)
}

const CONTROLS: DoqRequestControls = DoqRequestControls {
    reserve: || requests().try_insert_bounded(AtomicBool::new(false), MAX_DOQ_REQUESTS),
    // A request-specific sticky flag publishes no other state.
    cancel: |id| {
        if let Some(cancelled) = requests().get(id) {
            cancelled.store(true, Ordering::Relaxed);
        }
    },
    release: |id| {
        if let Some(cancelled) = requests().remove(id) {
            cancelled.store(true, Ordering::Relaxed);
        }
    },
    cancellation: |id| requests().get(id),
};

#[unsafe(no_mangle)]
pub extern "system" fn Java_com_poyka_ripdpi_diagnostics_dpi_NativeDoqQuicClientNativeBindings_jniExchange(
    env: EnvUnowned<'_>,
    _thiz: JObject<'_>,
    request_json: JString<'_>,
) -> jstring {
    ffi_boundary(core::ptr::null_mut(), move || {
        ripdpi_android_platform_adapter::exchange_doq_entry(env, request_json, &CONTROLS)
    })
}

#[unsafe(no_mangle)]
pub extern "system" fn Java_com_poyka_ripdpi_diagnostics_dpi_NativeQuicInitialPacketBindings_jniCreate(
    env: EnvUnowned<'_>,
    _thiz: JObject<'_>,
    request_json: JString<'_>,
) -> jstring {
    ffi_boundary(core::ptr::null_mut(), move || {
        ripdpi_android_platform_adapter::create_quic_initial_entry(env, request_json)
    })
}

#[unsafe(no_mangle)]
pub extern "system" fn Java_com_poyka_ripdpi_diagnostics_dpi_NativeQuicInitialPacketBindings_jniValidate(
    env: EnvUnowned<'_>,
    _thiz: JObject<'_>,
    request: JByteArray<'_>,
    response: JByteArray<'_>,
    version_negotiation: jboolean,
) -> jint {
    ffi_boundary(QUIC_RESPONSE_VALIDATION_ERROR, move || {
        ripdpi_android_platform_adapter::validate_quic_response_entry(env, request, response, version_negotiation)
    })
}
