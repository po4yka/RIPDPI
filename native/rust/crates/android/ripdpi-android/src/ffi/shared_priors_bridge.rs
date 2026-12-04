use jni::EnvUnowned;
use jni::objects::{JObject, JString};
use jni::sys::jstring;
use ripdpi_ffi_support::ffi_boundary;

// Verify a signed shared-priors bundle and write the resulting prior store into
// the process-wide registry. The JSON return keeps the Kotlin contract
// self-describing for retry/log/surface decisions.
#[unsafe(no_mangle)]
pub extern "system" fn Java_com_poyka_ripdpi_core_RipDpiSharedPriorsNativeBindings_jniApplySharedPriors(
    env: EnvUnowned<'_>,
    _thiz: JObject<'_>,
    manifest_json: JString<'_>,
    priors_base64: JString<'_>,
    watermark_path: JString<'_>,
) -> jstring {
    ffi_boundary(core::ptr::null_mut(), move || {
        ripdpi_android_platform_adapter::apply_entry(env, manifest_json, priors_base64, watermark_path)
    })
}
