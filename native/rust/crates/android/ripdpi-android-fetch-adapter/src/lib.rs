#![forbid(unsafe_code)]

mod connect;
mod dns;
mod entry;
mod entry_dispatch;
mod http;
mod native_ech;
mod socket_protection;

use std::io;

pub fn execute(request_json: &str) -> io::Result<String> {
    http::execute(request_json)
}

pub fn connect_ech(request_json: &str) -> io::Result<String> {
    native_ech::connect(request_json)
}

/// A non-owning identifier for a request in the ECH cancellation registry.
#[derive(Clone, Copy, Debug, Eq, PartialEq)]
pub struct EchRequestId(u64);

impl EchRequestId {
    /// Decode a Java long without changing its bit pattern.
    pub const fn from_jni(value: i64) -> Self {
        Self(value as u64)
    }

    /// Encode this identifier as the Java long used by the JNI bridge.
    pub const fn as_jni(self) -> i64 {
        self.0 as i64
    }
}

pub fn create_ech_request() -> EchRequestId {
    native_ech::cancellation::create()
}

pub fn cancel_ech_request(handle: EchRequestId) {
    native_ech::cancellation::cancel(handle);
}

pub fn release_ech_request(handle: EchRequestId) {
    native_ech::cancellation::release(handle);
}

pub fn connect_ech_request(handle: EchRequestId, request_json: &str) -> io::Result<String> {
    let receiver = native_ech::cancellation::subscribe(handle)?;
    native_ech::connect_cancellable(request_json, receiver)
}

pub use entry::{connect_ech_entry, execute_entry};
