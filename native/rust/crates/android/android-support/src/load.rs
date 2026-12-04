use std::sync::OnceLock;

use jni::sys::jint;

use crate::JNI_VERSION;

pub fn on_load(tag: &'static str) -> jint {
    ignore_sigpipe();
    init_android_logging(tag);
    ripdpi_native_log::install_panic_hook();
    JNI_VERSION
}

pub fn init_android_logging(tag: &'static str) {
    static INIT: OnceLock<()> = OnceLock::new();
    INIT.get_or_init(|| {
        log::set_max_level(ripdpi_native_log::default_log_level());
        #[cfg(target_os = "android")]
        ripdpi_native_log::install_log_backend(Box::new(android_logger::AndroidLogger::new(
            android_logger::Config::default().with_tag(tag),
        )));

        #[cfg(not(target_os = "android"))]
        {
            let _ = tag;
        }
    });
}

pub fn ignore_sigpipe() {
    use nix::sys::signal::{SigHandler, Signal, signal};
    // SAFETY: Ignoring SIGPIPE is async-signal-safe. The previous handler is
    // discarded; we don't need to restore it.
    let _ = unsafe { signal(Signal::SIGPIPE, SigHandler::SigIgn) };
}
