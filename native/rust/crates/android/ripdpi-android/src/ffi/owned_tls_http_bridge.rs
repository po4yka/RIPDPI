use jni::EnvUnowned;
use jni::objects::{JObject, JString};
use jni::sys::jstring;
use ripdpi_ffi_support::ffi_boundary;

use crate::json_entry::json_entry;

#[unsafe(no_mangle)]
pub extern "system" fn Java_com_poyka_ripdpi_core_NativeOwnedTlsHttpFetcherNativeBindings_jniExecute(
    env: EnvUnowned<'_>,
    _thiz: JObject<'_>,
    request_json: JString<'_>,
) -> jstring {
    ffi_boundary(core::ptr::null_mut(), move || json_entry(env, request_json, ripdpi_owned_fetch::execute))
}
