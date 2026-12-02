use std::net::IpAddr;
use std::sync::Arc;

use android_support::SharedJvm;
use jni::Env;
use jni::objects::{JObject, JObjectArray, JString, JValue};
use jni::refs::IntoAuto;
use ripdpi_runtime_api::LocalNameResolver;

pub(crate) fn local_name_resolver(env: &Env<'_>, receiver: JObject<'_>) -> jni::errors::Result<Arc<LocalNameResolver>> {
    let vm = SharedJvm::new(&env.get_java_vm()?);
    let receiver = env.new_global_ref(receiver)?;
    Ok(Arc::new(move |host| {
        let result: jni::errors::Result<Vec<IpAddr>> = vm.attach_current_thread_for_scope(|env| {
            let result = resolve(env, &receiver, host);
            if result.is_err() && env.exception_check() {
                env.exception_clear();
            }
            result
        });
        result.unwrap_or_default()
    }))
}

fn resolve(env: &mut Env<'_>, receiver: &JObject<'_>, host: &str) -> jni::errors::Result<Vec<IpAddr>> {
    let host = env.new_string(host)?;
    let result = env.call_method(
        receiver,
        jni::jni_str!("resolveLocalNetworkHost"),
        jni::jni_sig!("(Ljava/lang/String;)[Ljava/lang/String;"),
        &[JValue::Object(&host)],
    )?;
    let array = JObjectArray::<JString>::cast_local(env, result.l()?)?;
    let mut addresses = Vec::new();
    for index in 0..array.len(env)? {
        let value = array.get_element(env, index)?;
        let value = value.auto();
        if let Ok(ip) = value.mutf8_chars(env)?.to_str().parse() {
            addresses.push(ip);
        }
    }
    Ok(addresses)
}
