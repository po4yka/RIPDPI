mod ffi_boundary;
mod handles;
mod native_bridge_error;
mod sync;

pub use ffi_boundary::ffi_boundary;
pub use handles::HandleRegistry;
pub use native_bridge_error::{
    NativeBridgeError, NativeBridgeErrorDomain, SCHEMA_VERSION as NATIVE_BRIDGE_ERROR_SCHEMA_VERSION,
    SENTINEL as NATIVE_BRIDGE_ERROR_SENTINEL, decorate_message,
};
