use std::io;

use serde::Deserialize;

use cancellation::HttpRequestId;

mod cancellation;
mod dto;
mod executor;
#[cfg(test)]
mod owned_stack_fingerprint_snapshot_tests;
mod redirect;
mod redirect_hop;
mod request;
mod request_builder;
#[cfg(test)]
mod tests;
mod tls_profile;
mod url_endpoint;

#[derive(Deserialize)]
#[serde(tag = "operation", rename_all = "camelCase")]
enum HttpCommand {
    Create,
    Execute {
        #[serde(rename = "requestHandle")]
        handle: i64,
        #[serde(rename = "requestJson")]
        request: String,
    },
    Cancel {
        #[serde(rename = "requestHandle")]
        handle: i64,
    },
    Release {
        #[serde(rename = "requestHandle")]
        handle: i64,
    },
}

pub(crate) fn execute(request_json: &str) -> io::Result<String> {
    let value: serde_json::Value =
        serde_json::from_str(request_json).map_err(|error| io::Error::new(io::ErrorKind::InvalidInput, error))?;
    if value.get("operation").is_none() {
        return executor::execute(request_json);
    }
    let command = serde_json::from_value(value).map_err(|error| io::Error::new(io::ErrorKind::InvalidInput, error))?;
    match command {
        HttpCommand::Create => Ok(serde_json::json!({"requestHandle": create_http_request().as_i64()}).to_string()),
        HttpCommand::Execute { handle, request } => execute_http_request(HttpRequestId::from_i64(handle), &request),
        HttpCommand::Cancel { handle } => {
            cancel_http_request(HttpRequestId::from_i64(handle));
            Ok("{}".to_owned())
        }
        HttpCommand::Release { handle } => {
            release_http_request(HttpRequestId::from_i64(handle));
            Ok("{}".to_owned())
        }
    }
}

fn create_http_request() -> HttpRequestId {
    cancellation::create()
}

fn cancel_http_request(handle: HttpRequestId) {
    cancellation::cancel(handle);
}

fn release_http_request(handle: HttpRequestId) {
    cancellation::release(handle);
}

fn execute_http_request(handle: HttpRequestId, request_json: &str) -> io::Result<String> {
    executor::execute_cancellable(request_json, cancellation::subscribe(handle)?)
}
