use jni::EnvUnowned;
use jni::objects::{JObject, JString};
use jni::sys::jstring;
use ripdpi_ffi_support::ffi_boundary;

#[unsafe(no_mangle)]
pub extern "system" fn Java_com_poyka_ripdpi_core_NativeDnsMorphFetcherNativeBindings_jniFetch(
    env: EnvUnowned<'_>,
    _thiz: JObject<'_>,
    request_json: JString<'_>,
) -> jstring {
    ffi_boundary(core::ptr::null_mut(), move || {
        ripdpi_android_platform_adapter::fetch_dns_morph_entry(env, request_json)
    })
}
