use jni::EnvUnowned;
use jni::objects::{JObject, JString};
use jni::sys::{jlong, jstring};
use ripdpi_ffi_support::ffi_boundary;
use ripdpi_owned_fetch::EchRequestId;

use crate::json_entry::json_entry;

#[unsafe(no_mangle)]
pub extern "system" fn Java_com_poyka_ripdpi_core_NativeEchTlsHandshakeBridge_jniConnect(
    env: EnvUnowned<'_>,
    _thiz: JObject<'_>,
    handle: jlong,
    request_json: JString<'_>,
) -> jstring {
    ffi_boundary(core::ptr::null_mut(), move || {
        let handle = EchRequestId::from_i64(handle);
        json_entry(env, request_json, |request| ripdpi_owned_fetch::connect_ech_request(handle, request))
    })
}

#[unsafe(no_mangle)]
pub extern "system" fn Java_com_poyka_ripdpi_core_NativeEchTlsHandshakeBridge_jniCreateRequest(
    _env: EnvUnowned<'_>,
    _thiz: JObject<'_>,
) -> jlong {
    ffi_boundary(0, || ripdpi_owned_fetch::create_ech_request().as_i64())
}

#[unsafe(no_mangle)]
pub extern "system" fn Java_com_poyka_ripdpi_core_NativeEchTlsHandshakeBridge_jniCancelRequest(
    _env: EnvUnowned<'_>,
    _thiz: JObject<'_>,
    handle: jlong,
) {
    ffi_boundary((), || ripdpi_owned_fetch::cancel_ech_request(EchRequestId::from_i64(handle)));
}

#[unsafe(no_mangle)]
pub extern "system" fn Java_com_poyka_ripdpi_core_NativeEchTlsHandshakeBridge_jniReleaseRequest(
    _env: EnvUnowned<'_>,
    _thiz: JObject<'_>,
    handle: jlong,
) {
    ffi_boundary((), || ripdpi_owned_fetch::release_ech_request(EchRequestId::from_i64(handle)));
}
