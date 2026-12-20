#![forbid(unsafe_code)]

use std::io;
use std::net::IpAddr;
use std::os::fd::RawFd;
use std::sync::atomic::{AtomicU64, Ordering};
use std::sync::{Arc, RwLock};

use ripdpi_native_protect::ProtectCallback;

#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub struct ProtectGeneration(u64);

impl ProtectGeneration {
    #[must_use]
    pub const fn token(self) -> u64 {
        self.0
    }

    #[must_use]
    pub const fn from_token(token: u64) -> Self {
        Self(token)
    }
}

struct RegisteredProtect {
    generation: ProtectGeneration,
    callback: Arc<dyn ProtectCallback>,
}

static PROTECT_CB: RwLock<Option<RegisteredProtect>> = RwLock::new(None);
static NEXT_GENERATION: AtomicU64 = AtomicU64::new(1);

fn registry_read() -> std::sync::RwLockReadGuard<'static, Option<RegisteredProtect>> {
    match PROTECT_CB.read() {
        Ok(guard) => guard,
        Err(poisoned) => poisoned.into_inner(),
    }
}

fn registry_write() -> std::sync::RwLockWriteGuard<'static, Option<RegisteredProtect>> {
    match PROTECT_CB.write() {
        Ok(guard) => guard,
        Err(poisoned) => poisoned.into_inner(),
    }
}

#[must_use = "dropping the generation leaves this registration unpairable; keep it for unregister_protect_callback_if"]
pub fn register_protect_callback_versioned(cb: Arc<dyn ProtectCallback>) -> ProtectGeneration {
    // ordering: Relaxed gives a unique token; the write lock below orders the slot write.
    let generation = ProtectGeneration(NEXT_GENERATION.fetch_add(1, Ordering::Relaxed));
    let mut guard = registry_write();
    if let Some(previous) = guard.as_ref() {
        tracing::warn!(
            previous_generation = previous.generation.token(),
            generation = generation.token(),
            "vpn protect callback overwritten before unregister"
        );
    }
    *guard = Some(RegisteredProtect { generation, callback: cb });
    generation
}

pub fn register_protect_callback(cb: Arc<dyn ProtectCallback>) {
    let _ = register_protect_callback_versioned(cb);
}

#[must_use = "a false return means the slot was not cleared (stale generation or empty); ignoring it hides an unpaired release"]
pub fn unregister_protect_callback_if(generation: ProtectGeneration) -> bool {
    let mut guard = registry_write();
    match guard.as_ref() {
        Some(registered) if registered.generation == generation => {
            *guard = None;
            true
        }
        Some(_) | None => false,
    }
}

pub fn unregister_protect_callback() {
    let mut guard = registry_write();
    *guard = None;
}

pub fn protect_socket_via_callback(fd: RawFd) -> io::Result<()> {
    let callback = protect_callback_snapshot();
    callback
        .ok_or_else(|| io::Error::new(io::ErrorKind::NotConnected, "VPN protect callback not registered"))?
        .protect(fd)
}

pub fn protect_socket_if_registered(fd: RawFd) -> io::Result<()> {
    protect_callback_snapshot().map_or(Ok(()), |callback| callback.protect(fd))
}

pub fn resolve_host_via_callback(host: &str) -> io::Result<Vec<IpAddr>> {
    protect_callback_snapshot()
        .ok_or_else(|| io::Error::new(io::ErrorKind::NotConnected, "VPN protect callback not registered"))?
        .resolve_host(host)
}

#[derive(Debug, Clone, Copy)]
pub struct RegisteredProtector;

impl ProtectCallback for RegisteredProtector {
    fn protect(&self, fd: RawFd) -> io::Result<()> {
        protect_socket_via_callback(fd)
    }

    fn resolve_host(&self, host: &str) -> io::Result<Vec<IpAddr>> {
        resolve_host_via_callback(host)
    }
}

fn protect_callback_snapshot() -> Option<Arc<dyn ProtectCallback>> {
    let guard = registry_read();
    guard.as_ref().map(|registered| Arc::clone(&registered.callback))
}

pub fn has_protect_callback() -> bool {
    registry_read().is_some()
}

#[cfg(test)]
mod tests;
