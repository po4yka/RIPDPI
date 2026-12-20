use std::io;
use std::os::fd::RawFd;
use std::sync::Arc;

use jni::objects::JString;
use jni::{EnvUnowned, Outcome};
use ripdpi_native_protect::ProtectCallback;
use ripdpi_warp_provisioning::ProvisioningRequest;
use serde::Serialize;

struct ProvisioningProtector;

impl ProtectCallback for ProvisioningProtector {
    fn protect(&self, fd: RawFd) -> io::Result<()> {
        ripdpi_protect_registry::protect_socket_if_registered(fd)
    }
}

#[derive(Debug, Serialize)]
struct NativeWarpProvisioningHttpResponse {
    #[serde(rename = "statusCode")]
    status_code: Option<u16>,
    body: Option<String>,
    error: Option<String>,
}

pub(crate) fn execute_from_jni(mut env: EnvUnowned<'_>, request_json: JString<'_>) -> jni::sys::jstring {
    match env
        .with_env(move |env| -> jni::errors::Result<jni::sys::jstring> {
            let request_json: String = request_json.mutf8_chars(env)?.to_str().into_owned();
            let payload = execute(&request_json).unwrap_or_else(|error| {
                serde_json::json!({
                    "error": error.to_string(),
                })
                .to_string()
            });
            Ok(env.new_string(payload)?.into_raw())
        })
        .into_outcome()
    {
        Outcome::Ok(value) => value,
        _ => std::ptr::null_mut(),
    }
}

fn execute(request_json: &str) -> io::Result<String> {
    let request: ProvisioningRequest =
        serde_json::from_str(request_json).map_err(|error| io::Error::new(io::ErrorKind::InvalidInput, error))?;
    let runtime = tokio::runtime::Builder::new_current_thread().enable_all().build().map_err(io::Error::other)?;
    let response = runtime.block_on(ripdpi_warp_provisioning::execute(request, Arc::new(ProvisioningProtector)));
    runtime.shutdown_background();
    let payload = match response {
        Ok(response) => NativeWarpProvisioningHttpResponse {
            status_code: Some(response.status_code),
            body: Some(response.body),
            error: None,
        },
        Err(error) => {
            NativeWarpProvisioningHttpResponse { status_code: None, body: None, error: Some(error.to_string()) }
        }
    };
    serde_json::to_string(&payload).map_err(io::Error::other)
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn invalid_provisioning_input_keeps_the_wire_error_shape() {
        let response = execute(r#"{"method":"POST","url":"bad url"}"#).expect("encoded error");
        let payload: serde_json::Value = serde_json::from_str(&response).expect("JSON response");
        assert_eq!(payload.get("statusCode"), Some(&serde_json::Value::Null));
        assert_eq!(payload.get("body"), Some(&serde_json::Value::Null));
        assert!(payload["error"].as_str().is_some_and(|message| message.starts_with("invalid URL: ")));
    }
}
