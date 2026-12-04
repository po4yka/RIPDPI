mod exceptions;
mod load;
mod shared_jvm;

#[cfg(test)]
mod tests;

use jni::sys::jint;

pub use exceptions::{
    describe_exception, sanitize_error_message, throw_illegal_argument, throw_illegal_argument_env,
    throw_illegal_state, throw_illegal_state_env, throw_io_exception, throw_io_exception_env, throw_runtime_exception,
    throw_runtime_exception_env,
};
pub use load::{ignore_sigpipe, init_android_logging, on_load};
pub use shared_jvm::SharedJvm;

pub const JNI_VERSION: jint = jni::sys::JNI_VERSION_1_6;
