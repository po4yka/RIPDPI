use std::collections::HashMap;
use std::sync::{Mutex, OnceLock, PoisonError};

use log::LevelFilter;
use tracing_subscriber::prelude::*;

use crate::tracing_layer::{EventRingLayer, LogFacadeLayer};

/// Install a global panic hook that logs the panic message and a full
/// backtrace via `log::error!`. Must be called **after** `init_android_logging`
/// so that the log backend is already wired up to logcat (on Android) or
/// stderr (on other targets).
///
/// Guarded by `OnceLock` -- safe to call from multiple `.so` loads.
pub fn install_panic_hook() {
    static HOOK: OnceLock<()> = OnceLock::new();
    HOOK.get_or_init(|| {
        std::panic::set_hook(Box::new(|info| {
            let backtrace = std::backtrace::Backtrace::force_capture();
            log::error!("PANIC: {info}\n{backtrace}");
        }));
    });
}

pub fn install_log_backend(backend: Box<dyn log::Log>) {
    static LOGGER: OnceLock<TargetFilteredLogger> = OnceLock::new();
    let logger = LOGGER.get_or_init(|| TargetFilteredLogger(backend));
    if log::set_logger(logger).is_err() {
        log::warn!("native logger is already installed");
    }

    let facade = LogFacadeLayer.with_filter(tracing_subscriber::filter::filter_fn(|metadata| {
        allows_log_target(metadata.target(), tracing_log::AsLog::as_log(metadata.level()))
    }));
    let subscriber = tracing_subscriber::registry().with(facade).with(EventRingLayer::global());
    // The Android logger owns the log facade. Installing LogTracer here would
    // conflict with it and feed this layer's log records back into tracing.
    if tracing::subscriber::set_global_default(subscriber).is_err() {
        log::error!("native tracing subscriber is already installed");
    }
}

/// Third-party crates (rustls, quinn, h2, hyper) print server names and
/// handshake detail at DEBUG and TRACE, so only RIPDPI crates may log below INFO.
pub(crate) fn allows_log_target(target: &str, level: log::Level) -> bool {
    level <= log::Level::Info || target.starts_with("ripdpi") || target.starts_with("android_support")
}

struct TargetFilteredLogger(Box<dyn log::Log>);

impl log::Log for TargetFilteredLogger {
    fn enabled(&self, metadata: &log::Metadata<'_>) -> bool {
        allows_log_target(metadata.target(), metadata.level()) && self.0.enabled(metadata)
    }

    fn log(&self, record: &log::Record<'_>) {
        if allows_log_target(record.target(), record.level()) {
            self.0.log(record);
        }
    }

    fn flush(&self) {
        self.0.flush();
    }
}

pub fn default_log_level() -> LevelFilter {
    if cfg!(debug_assertions) { LevelFilter::Debug } else { LevelFilter::Info }
}

pub fn log_level_from_str(level: &str) -> Option<LevelFilter> {
    match level.trim().to_ascii_lowercase().as_str() {
        "trace" => Some(LevelFilter::Trace),
        "debug" => Some(LevelFilter::Debug),
        "info" => Some(LevelFilter::Info),
        "warn" | "warning" => Some(LevelFilter::Warn),
        "error" => Some(LevelFilter::Error),
        "off" => Some(LevelFilter::Off),
        _ => None,
    }
}

pub fn log_level_from_debug_verbosity(debug: i32) -> LevelFilter {
    match debug {
        i32::MIN..=0 => LevelFilter::Info,
        1 => LevelFilter::Debug,
        _ => LevelFilter::Trace,
    }
}

pub fn set_log_scope_level(scope: impl Into<String>, level: LevelFilter) {
    let mut scopes = log_scope_levels().lock().unwrap_or_else(PoisonError::into_inner);
    scopes.insert(scope.into(), level);
    apply_log_level(&scopes);
}

pub fn clear_log_scope_level(scope: &str) {
    let mut scopes = log_scope_levels().lock().unwrap_or_else(PoisonError::into_inner);
    scopes.remove(scope);
    apply_log_level(&scopes);
}

pub fn log_with_level(level: &str, message: impl AsRef<str>) {
    let message = message.as_ref();
    match level.trim().to_ascii_lowercase().as_str() {
        "trace" => log::trace!("{message}"),
        "debug" => log::debug!("{message}"),
        "warn" | "warning" => log::warn!("{message}"),
        "error" => log::error!("{message}"),
        _ => log::info!("{message}"),
    }
}

fn log_scope_levels() -> &'static Mutex<HashMap<String, LevelFilter>> {
    static LOG_SCOPE_LEVELS: OnceLock<Mutex<HashMap<String, LevelFilter>>> = OnceLock::new();
    LOG_SCOPE_LEVELS.get_or_init(|| Mutex::new(HashMap::new()))
}

fn apply_log_level(scopes: &HashMap<String, LevelFilter>) {
    let level = scopes.values().copied().max().unwrap_or_else(default_log_level);
    log::set_max_level(level);
}
