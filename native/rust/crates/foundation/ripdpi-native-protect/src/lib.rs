//! Process-global VPN socket-protection callback registry.
//!
//! Holds at most one `ProtectCallback` — the JNI shim that calls
//! `VpnService.protect(int)` — in a process-global slot. `libripdpi.so` and
//! `libripdpi-warp.so` each link their own copy of this crate, so each `.so`
//! has an independent slot driven by its own `jniRegisterVpnProtect` /
//! `jniUnregisterVpnProtect` pair.
//!
//! ## Generation guard
//!
//! The slot is process-global, so an asymmetric register/unregister can let a
//! stale `unregister` from a torn-down VPN session clear a *newer* session's
//! callback (a "stale unregister"). Outbound sockets would then fail
//! [`protect_socket_via_callback`] and risk a routing loop into the TUN — see
//! `.claude/rules/vpnservice-protect-invariant.md`.
//!
//! [`register_protect_callback_versioned`] stamps the slot with a monotonic
//! [`ProtectGeneration`] and returns it; [`unregister_protect_callback_if`]
//! clears the slot only when the stored generation still matches, so a late
//! unregister from a superseded session becomes a no-op instead of clobbering
//! the live registration.
//!
//! Unlike the sibling root-helper registry
//! (`ripdpi-runtime-platform::root_helper`), this registry's register and
//! unregister are two *separate JNI calls* with no Rust object spanning them,
//! so the generation token round-trips through the JNI boundary:
//! `jniRegisterVpnProtect` returns it as a `jlong` and
//! `jniUnregisterVpnProtect(jlong)` takes it back. See
//! `docs/architecture/JNI_CONTRACT.md` §8.
//!
//! [`register_protect_callback`] / [`unregister_protect_callback`] remain as
//! unconditional back-compat wrappers for callers that do not race a later
//! session (a single active VPN session — the common case — is unaffected:
//! the generation increments and always matches on release).
//!
//! ## Presence-probing caveat
//!
//! [`has_protect_callback`] answers "is a callback registered *right now*?" and
//! is the Mechanism A/B selector documented in `JNI_CONTRACT.md` §10. It is not
//! a per-connection protection policy: between a probe and the paired
//! [`protect_socket_via_callback`] call a VPN session can start or stop, so a
//! probed skip can leave a socket unprotected while a TUN is coming up
//! (routing-loop window) and a probed hit can fail with
//! [`io::ErrorKind::NotConnected`] after teardown. Network code must receive an
//! explicit [`SocketProtectionPolicy`] from its composition root and never call
//! the registry; an Android root passes [`RegisteredProtector`].

#![forbid(unsafe_code)]

use std::io;
use std::net::{IpAddr, SocketAddr};
use std::os::fd::RawFd;
use std::sync::atomic::{AtomicU64, Ordering};
use std::sync::{Arc, RwLock};
use std::time::Duration;
use tokio::sync::{Semaphore, oneshot};

pub trait ProtectCallback: Send + Sync {
    fn protect(&self, fd: RawFd) -> io::Result<()>;

    /// Resolve `host` on the network that owns the protected socket path.
    fn resolve_host(&self, _host: &str) -> io::Result<Vec<IpAddr>> {
        Err(io::Error::new(io::ErrorKind::Unsupported, "protected hostname resolution is unavailable"))
    }
}

#[derive(Debug, Clone, Copy)]
pub struct MissingProtector;

impl ProtectCallback for MissingProtector {
    fn protect(&self, _fd: RawFd) -> io::Result<()> {
        Err(io::Error::new(io::ErrorKind::NotConnected, "VPN socket protector not supplied"))
    }

    fn resolve_host(&self, _host: &str) -> io::Result<Vec<IpAddr>> {
        Err(io::Error::new(io::ErrorKind::NotConnected, "VPN socket protector not supplied"))
    }
}

/// Per-runtime policy for outbound sockets created by a relay dialer.
///
/// The composition root builds this once and passes it down to every dialer.
/// `VpnRequired` carries the protector, so no dialer reads process-global state.
#[derive(Default, Clone)]
pub enum SocketProtectionPolicy {
    /// No TUN is active for this runtime, so outbound sockets connect directly.
    #[default]
    Inactive,
    /// A TUN is active; the carried callback must protect every non-loopback socket.
    VpnRequired(Arc<dyn ProtectCallback>),
}

impl PartialEq for SocketProtectionPolicy {
    fn eq(&self, other: &Self) -> bool {
        match (self, other) {
            (Self::Inactive, Self::Inactive) => true,
            (Self::VpnRequired(left), Self::VpnRequired(right)) => {
                std::ptr::addr_eq(Arc::as_ptr(left), Arc::as_ptr(right))
            }
            _ => false,
        }
    }
}

impl Eq for SocketProtectionPolicy {}

impl std::fmt::Debug for SocketProtectionPolicy {
    fn fmt(&self, f: &mut std::fmt::Formatter<'_>) -> std::fmt::Result {
        f.write_str(if self.is_vpn_required() { "VpnRequired" } else { "Inactive" })
    }
}

impl SocketProtectionPolicy {
    #[must_use]
    pub fn is_vpn_required(&self) -> bool {
        matches!(self, Self::VpnRequired(_))
    }

    /// Apply the configured policy before any connect, bind, or network I/O.
    pub fn protect(&self, fd: RawFd) -> io::Result<()> {
        match self {
            Self::Inactive => Ok(()),
            Self::VpnRequired(protector) => protector.protect(fd),
        }
    }

    /// Apply the configured policy, preserving the documented loopback exemption.
    pub fn protect_non_loopback(&self, fd: RawFd, target: SocketAddr) -> io::Result<()> {
        if target.ip().is_loopback() {
            return Ok(());
        }
        self.protect(fd)
    }

    /// Resolve a relay hostname without sending a DNS query through the app TUN.
    /// VPN mode delegates to the carried underlying-network callback and fails
    /// with [`io::ErrorKind::TimedOut`] after 10 s; non-VPN mode retains the
    /// ordinary system resolver.
    ///
    /// # Cancel safety
    ///
    /// cancel-safe: no caller-visible state spans an `.await`. A dropped
    /// resolution leaves at most one detached lookup thread, which exits when
    /// the platform resolver returns.
    pub async fn resolve_host(&self, host: &str, port: u16) -> io::Result<Vec<SocketAddr>> {
        if let Ok(ip) = host.parse::<IpAddr>() {
            return Ok(vec![SocketAddr::new(ip, port)]);
        }
        let addresses = match self {
            Self::Inactive => tokio::net::lookup_host((host, port)).await?.collect::<Vec<_>>(),
            Self::VpnRequired(protector) => {
                resolve_host_within(Arc::clone(protector), host.to_owned(), PROTECTED_RESOLVE_TIMEOUT)
                    .await?
                    .into_iter()
                    .map(|ip| SocketAddr::new(ip, port))
                    .collect()
            }
        };
        if addresses.is_empty() {
            Err(io::Error::new(io::ErrorKind::AddrNotAvailable, "relay hostname resolved to no addresses"))
        } else {
            Ok(addresses)
        }
    }

    /// Resolve a `host:port` authority through the policy-aware resolver.
    pub async fn resolve_authority(&self, authority: &str) -> io::Result<Vec<SocketAddr>> {
        if let Ok(address) = authority.parse::<SocketAddr>() {
            return Ok(vec![address]);
        }
        let (host, port) = authority
            .rsplit_once(':')
            .ok_or_else(|| io::Error::new(io::ErrorKind::InvalidInput, "relay authority must contain a port"))?;
        if !host.starts_with('[') && host.contains(':') {
            return Err(io::Error::new(
                io::ErrorKind::InvalidInput,
                "unbracketed IPv6 relay authority must use bracketed form",
            ));
        }
        let host = host.strip_prefix('[').and_then(|value| value.strip_suffix(']')).unwrap_or(host);
        let port = port
            .parse::<u16>()
            .map_err(|_| io::Error::new(io::ErrorKind::InvalidInput, "relay authority has an invalid port"))?;
        self.resolve_host(host, port).await
    }
}

/// Monotonic token identifying one [`register_protect_callback_versioned`]
/// call.
///
/// Returned by the versioned register and passed back to
/// [`unregister_protect_callback_if`] so a stale unregister cannot clear a slot
/// a later session re-registered. The raw [`token`](Self::token) value
/// round-trips across the JNI boundary as a `jlong`; only equality against a
/// value the registry handed out is meaningful. Token `0` is never issued, so
/// it is a safe sentinel for "no registration" / a failed JNI register.
#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub struct ProtectGeneration(u64);

impl ProtectGeneration {
    /// The raw token value, for round-tripping across the JNI boundary.
    #[must_use]
    pub const fn token(self) -> u64 {
        self.0
    }

    /// Reconstruct a generation from a token previously returned by
    /// [`register_protect_callback_versioned`]. A token the registry never
    /// issued (including `0`) simply never matches the stored generation, so
    /// [`unregister_protect_callback_if`] is then a safe no-op.
    #[must_use]
    pub const fn from_token(token: u64) -> Self {
        Self(token)
    }
}

/// The registered callback plus the generation that registered it.
struct RegisteredProtect {
    generation: ProtectGeneration,
    callback: Arc<dyn ProtectCallback>,
}

static PROTECT_CB: RwLock<Option<RegisteredProtect>> = RwLock::new(None);
static NEXT_GENERATION: AtomicU64 = AtomicU64::new(1);

/// Acquire the registry read guard, recovering from lock poison.
///
/// The registry is poison-recovering by policy: every slot write is a complete
/// assignment of an owned value, so a panic between writes can never leave torn
/// state and recovering the guard cannot observe a half-written slot. This
/// keeps the whole registry panic-free; fail-closed behavior lives in the
/// consumers — an empty (or poisoned-but-empty) slot still yields the typed
/// [`io::ErrorKind::NotConnected`] error instead of a fabricated callback.
fn registry_read() -> std::sync::RwLockReadGuard<'static, Option<RegisteredProtect>> {
    match PROTECT_CB.read() {
        Ok(guard) => guard,
        Err(poisoned) => poisoned.into_inner(),
    }
}

/// Acquire the registry write guard, recovering from lock poison.
///
/// Same rationale as [`registry_read`]: lifecycle writes are single owned
/// assignments, so recovery cannot observe torn state and register/unregister
/// calls stay panic-free even after a previous holder panicked.
fn registry_write() -> std::sync::RwLockWriteGuard<'static, Option<RegisteredProtect>> {
    match PROTECT_CB.write() {
        Ok(guard) => guard,
        Err(poisoned) => poisoned.into_inner(),
    }
}

/// Register the VPN protect callback and return the [`ProtectGeneration`]
/// stamped on the registry slot.
///
/// Prefer this over [`register_protect_callback`]: keep the returned
/// generation and release through [`unregister_protect_callback_if`] so a
/// stale unregister from a superseded VPN session cannot clobber a newer
/// session's callback.
#[must_use = "dropping the generation leaves this registration unpairable; keep it for unregister_protect_callback_if"]
pub fn register_protect_callback_versioned(cb: Arc<dyn ProtectCallback>) -> ProtectGeneration {
    // Relaxed: the counter only needs uniqueness, not ordering against the
    // slot write below — the write lock provides the happens-before edge.
    let generation = ProtectGeneration(NEXT_GENERATION.fetch_add(1, Ordering::Relaxed));
    let mut guard = registry_write();
    if let Some(previous) = guard.as_ref() {
        // A second register while the first callback is still live means two
        // VPN sessions raced their JNI registration; surface it, because the
        // first session's unregister is now guaranteed to land as stale.
        tracing::warn!(
            previous_generation = previous.generation.token(),
            generation = generation.token(),
            "vpn protect callback overwritten before unregister"
        );
    }
    *guard = Some(RegisteredProtect { generation, callback: cb });
    generation
}

/// Register the VPN protect callback.
///
/// Unconditional back-compat wrapper over
/// [`register_protect_callback_versioned`] that discards the generation.
/// Callers that may race a later session should use the versioned form
/// together with [`unregister_protect_callback_if`].
pub fn register_protect_callback(cb: Arc<dyn ProtectCallback>) {
    let _ = register_protect_callback_versioned(cb);
}

/// Unregister the VPN protect callback only if the slot still carries
/// `generation`.
///
/// Returns `true` when the slot was cleared, and `false` — a safe no-op — when
/// a newer `register_protect_callback*` call has already superseded this
/// generation (the stale unregister is ignored) or when no callback is
/// registered at all. This is the safe release path for the paired JNI
/// register/unregister calls.
#[must_use = "a false return means the slot was not cleared (stale generation or empty); ignoring it hides an unpaired release"]
pub fn unregister_protect_callback_if(generation: ProtectGeneration) -> bool {
    let mut guard = registry_write();
    match guard.as_ref() {
        Some(registered) if registered.generation == generation => {
            *guard = None;
            true
        }
        // Stale generation (superseded by a newer session) or empty slot:
        // ignore the unregister so a live registration is never clobbered.
        Some(_) | None => false,
    }
}

/// Unregister the VPN protect callback.
///
/// Unconditional back-compat wrapper: clears whatever callback is in the slot.
/// Prefer [`unregister_protect_callback_if`] when a stale unregister could
/// otherwise clear a newer session's callback.
pub fn unregister_protect_callback() {
    let mut guard = registry_write();
    *guard = None;
}

/// Invoke a snapshot of the registered callback without holding the registry
/// lock across JNI or other blocking callback work.
pub fn protect_socket_via_callback(fd: RawFd) -> io::Result<()> {
    let callback = protect_callback_snapshot();
    callback
        .ok_or_else(|| io::Error::new(io::ErrorKind::NotConnected, "VPN protect callback not registered"))?
        .protect(fd)
}

/// Resolve through a snapshot of the registered callback without holding the
/// registry lock across JNI or blocking network work.
pub fn resolve_host_via_callback(host: &str) -> io::Result<Vec<IpAddr>> {
    protect_callback_snapshot()
        .ok_or_else(|| io::Error::new(io::ErrorKind::NotConnected, "VPN protect callback not registered"))?
        .resolve_host(host)
}

/// Reads the registry on every call: late-bound, and fail-closed on an empty slot.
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

/// Upper bound on one protected (underlying-network) hostname resolution.
/// `Network.getAllByName` cannot be cancelled and can retry for tens of seconds
/// when the underlying network has no working DNS.
const PROTECTED_RESOLVE_TIMEOUT: Duration = Duration::from_secs(10);

/// Most lookup threads alive at once. A thread outlives a timed-out waiter
/// until the platform lookup returns, so retries on a network with dead DNS
/// would otherwise add one stuck thread (and JNI attachment) per attempt.
const MAX_PROTECTED_RESOLVE_THREADS: usize = 4;

static RESOLVE_SLOTS: Semaphore = Semaphore::const_new(MAX_PROTECTED_RESOLVE_THREADS);

/// # Cancel safety:
/// cancel-safe: queued callers release their place on drop. After dispatch the
/// detached platform worker holds its own permit until the blocking lookup exits.
async fn resolve_host_within(
    protector: Arc<dyn ProtectCallback>,
    host: String,
    limit: Duration,
) -> io::Result<Vec<IpAddr>> {
    tokio::time::timeout(limit, async move {
        let slot = RESOLVE_SLOTS.acquire().await.map_err(|_| io::Error::other("protected DNS workers closed"))?;
        let (sender, receiver) = oneshot::channel();
        std::thread::Builder::new().name("ripdpi-protect-dns".to_string()).spawn(move || {
            let _slot = slot;
            let _ = sender.send(protector.resolve_host(&host));
        })?;
        receiver.await.map_err(|_| io::Error::other("protected DNS worker exited without a result"))?
    })
    .await
    .map_err(|_| io::Error::new(io::ErrorKind::TimedOut, "protected DNS lookup timed out"))?
}

fn protect_callback_snapshot() -> Option<Arc<dyn ProtectCallback>> {
    let guard = registry_read();
    guard.as_ref().map(|registered| Arc::clone(&registered.callback))
}

/// Returns whether a protect callback is registered.
///
/// Fail **closed** on any registry anomaly that would otherwise look like
/// "absent": the skip-protect consumers that gate on
/// `if !has_protect_callback() { return Ok(()) }` never silently emit an
/// unprotected non-loopback connect/bind. The registry recovers from lock
/// poison (see `registry_read`) because slot writes are complete owned
/// assignments, so this accessor reports the actual stored state — under any
/// live VPN session that is `Some(callback)` — while a genuinely empty slot
/// still reports `false`, preserving desktop / VPN-down no-op semantics. A
/// consumer that races a concurrent teardown gets the typed
/// [`io::ErrorKind::NotConnected`] error from [`protect_socket_via_callback`]
/// instead of proceeding unprotected. See
/// `.claude/rules/vpnservice-protect-invariant.md`.
pub fn has_protect_callback() -> bool {
    registry_read().is_some()
}

#[cfg(test)]
mod tests {
    use super::*;
    use std::sync::Mutex;
    use std::sync::atomic::{AtomicI32, AtomicUsize};

    fn resolve_within(limit: Duration) -> io::Result<Vec<IpAddr>> {
        tokio::runtime::Builder::new_current_thread()
            .enable_time()
            .build()
            .expect("runtime")
            .block_on(resolve_host_within(Arc::new(RegisteredProtector), "relay.example".to_string(), limit))
    }

    static TEST_MUTEX: Mutex<()> = Mutex::new(());

    struct TestCallback {
        last_fd: AtomicI32,
        resolved: Vec<IpAddr>,
    }

    impl TestCallback {
        fn new() -> Self {
            Self { last_fd: AtomicI32::new(-1), resolved: vec![IpAddr::V4(std::net::Ipv4Addr::new(203, 0, 113, 7))] }
        }
    }

    impl ProtectCallback for TestCallback {
        fn protect(&self, fd: RawFd) -> io::Result<()> {
            // Release pairs with Acquire in the test assertion below.
            self.last_fd.store(fd, Ordering::Release);
            Ok(())
        }

        fn resolve_host(&self, _host: &str) -> io::Result<Vec<IpAddr>> {
            Ok(self.resolved.clone())
        }
    }

    #[test]
    fn no_callback_returns_error() {
        let _lock = TEST_MUTEX.lock().expect("test mutex");
        unregister_protect_callback();
        let result = protect_socket_via_callback(42);
        assert!(result.is_err());
        assert_eq!(result.expect_err("missing callback").kind(), io::ErrorKind::NotConnected);
    }

    #[test]
    fn inactive_policy_allows_proxy_mode_without_callback() {
        let _lock = TEST_MUTEX.lock().expect("test mutex");
        unregister_protect_callback();

        assert!(SocketProtectionPolicy::Inactive.protect(42).is_ok());
    }

    #[test]
    fn vpn_required_policy_rejects_missing_callback() {
        let _lock = TEST_MUTEX.lock().expect("test mutex");
        unregister_protect_callback();

        let error = SocketProtectionPolicy::VpnRequired(Arc::new(RegisteredProtector))
            .protect(42)
            .expect_err("must fail closed");
        assert_eq!(error.kind(), io::ErrorKind::NotConnected);
    }

    #[test]
    fn vpn_required_resolution_uses_registered_callback() {
        let _lock = TEST_MUTEX.lock().expect("test mutex");
        unregister_protect_callback();
        register_protect_callback(Arc::new(TestCallback::new()));

        let runtime = tokio::runtime::Builder::new_current_thread().enable_time().build().expect("runtime");
        let addresses = runtime
            .block_on(
                SocketProtectionPolicy::VpnRequired(Arc::new(RegisteredProtector)).resolve_host("relay.example", 443),
            )
            .expect("protected resolution");

        assert_eq!(addresses, vec!["203.0.113.7:443".parse().expect("address")]);
        unregister_protect_callback();
    }

    struct StalledResolverCallback {
        release: Mutex<std::sync::mpsc::Receiver<()>>,
    }

    impl ProtectCallback for StalledResolverCallback {
        fn protect(&self, _fd: RawFd) -> io::Result<()> {
            Ok(())
        }

        fn resolve_host(&self, _host: &str) -> io::Result<Vec<IpAddr>> {
            // Blocks like Network.getAllByName on an underlying network with dead DNS.
            let _ = self.release.lock().expect("release lock").recv();
            Ok(Vec::new())
        }
    }

    #[test]
    fn protected_resolution_times_out_while_the_platform_lookup_stalls() {
        let _lock = TEST_MUTEX.lock().expect("test mutex");
        let (release, stalled) = std::sync::mpsc::channel();
        register_protect_callback(Arc::new(StalledResolverCallback { release: Mutex::new(stalled) }));

        let started = std::time::Instant::now();
        let error = resolve_within(Duration::from_millis(50)).expect_err("a stalled lookup must time out");

        assert_eq!(error.kind(), io::ErrorKind::TimedOut);
        assert!(started.elapsed() < Duration::from_secs(2), "waited {:?}", started.elapsed());
        unregister_protect_callback();
        let _ = release.send(());
    }

    struct CountingStalledCallback {
        release: Mutex<std::sync::mpsc::Receiver<()>>,
        active: AtomicUsize,
        peak: AtomicUsize,
        entered: AtomicUsize,
    }

    impl ProtectCallback for CountingStalledCallback {
        fn protect(&self, _fd: RawFd) -> io::Result<()> {
            Ok(())
        }

        fn resolve_host(&self, _host: &str) -> io::Result<Vec<IpAddr>> {
            self.entered.fetch_add(1, Ordering::SeqCst);
            let now = self.active.fetch_add(1, Ordering::SeqCst) + 1;
            self.peak.fetch_max(now, Ordering::SeqCst);
            let _ = self.release.lock().expect("release lock").recv();
            self.active.fetch_sub(1, Ordering::SeqCst);
            Ok(vec![IpAddr::V4(std::net::Ipv4Addr::LOCALHOST)])
        }
    }

    fn wait_for_no_lookup_threads() {
        let deadline = std::time::Instant::now() + Duration::from_secs(5);
        while RESOLVE_SLOTS.available_permits() != MAX_PROTECTED_RESOLVE_THREADS {
            assert!(std::time::Instant::now() < deadline, "lookup threads did not exit");
            std::thread::sleep(Duration::from_millis(5));
        }
    }

    #[test]
    fn repeated_timeouts_do_not_grow_lookup_threads_past_the_cap() {
        let _lock = TEST_MUTEX.lock().expect("test mutex");
        wait_for_no_lookup_threads();
        let (release, stalled) = std::sync::mpsc::channel();
        let callback = Arc::new(CountingStalledCallback {
            release: Mutex::new(stalled),
            active: AtomicUsize::new(0),
            peak: AtomicUsize::new(0),
            entered: AtomicUsize::new(0),
        });
        register_protect_callback(callback.clone());

        let attempts = 12;
        for _ in 0..attempts {
            let started = std::time::Instant::now();
            let error = resolve_within(Duration::from_millis(30)).expect_err("every lookup stalls");
            assert_eq!(error.kind(), io::ErrorKind::TimedOut);
            assert!(started.elapsed() >= Duration::from_millis(30), "expired before the deadline");
        }
        // Let each stuck lookup reach the callback before reading the counters.
        std::thread::sleep(Duration::from_millis(50));

        let started_threads = callback.entered.load(Ordering::SeqCst);
        assert_eq!(started_threads, 4, "only 4 lookup threads may run at once");
        assert!(callback.peak.load(Ordering::SeqCst) <= 4);

        let (ready_tx, ready_rx) = std::sync::mpsc::sync_channel(0);
        let (resolved_tx, resolved_rx) = std::sync::mpsc::channel();
        let queued = std::thread::spawn(move || {
            ready_tx.send(()).expect("announce queued lookup");
            let result = resolve_within(Duration::from_secs(2));
            resolved_tx.send(result).expect("report queued lookup");
        });
        ready_rx.recv().expect("queued lookup started");
        assert!(matches!(
            resolved_rx.recv_timeout(Duration::from_millis(30)),
            Err(std::sync::mpsc::RecvTimeoutError::Timeout)
        ));
        drop(release);
        let addresses = resolved_rx
            .recv_timeout(Duration::from_secs(2))
            .expect("queued lookup completed")
            .expect("queued lookup succeeded");
        assert_eq!(addresses, [IpAddr::V4(std::net::Ipv4Addr::LOCALHOST)]);
        queued.join().expect("lookup thread");
        assert_eq!(callback.entered.load(Ordering::SeqCst), started_threads + 1);
        unregister_protect_callback();
        wait_for_no_lookup_threads();
    }

    #[test]
    fn vpn_required_resolution_without_callback_fails_closed() {
        let _lock = TEST_MUTEX.lock().expect("test mutex");
        unregister_protect_callback();

        let runtime = tokio::runtime::Builder::new_current_thread().enable_time().build().expect("runtime");
        let error = runtime
            .block_on(
                SocketProtectionPolicy::VpnRequired(Arc::new(RegisteredProtector)).resolve_host("relay.example", 443),
            )
            .expect_err("missing resolver callback must fail closed");

        assert_eq!(error.kind(), io::ErrorKind::NotConnected);
    }

    struct RejectingCallback;

    impl ProtectCallback for RejectingCallback {
        fn protect(&self, _fd: RawFd) -> io::Result<()> {
            Err(io::Error::new(io::ErrorKind::PermissionDenied, "test rejection"))
        }
    }

    #[test]
    fn vpn_required_policy_propagates_callback_rejection() {
        let _lock = TEST_MUTEX.lock().expect("test mutex");
        register_protect_callback(Arc::new(RejectingCallback));

        let error = SocketProtectionPolicy::VpnRequired(Arc::new(RegisteredProtector))
            .protect(42)
            .expect_err("must fail closed");
        assert_eq!(error.kind(), io::ErrorKind::PermissionDenied);
        unregister_protect_callback();
    }

    #[test]
    fn register_and_invoke() {
        let _lock = TEST_MUTEX.lock().expect("test mutex");
        let cb = Arc::new(TestCallback::new());
        let cb_ref = Arc::clone(&cb);
        register_protect_callback(cb);

        assert!(has_protect_callback());
        assert!(protect_socket_via_callback(99).is_ok());
        // Acquire pairs with Release in TestCallback::protect.
        assert_eq!(cb_ref.last_fd.load(Ordering::Acquire), 99);

        unregister_protect_callback();
        assert!(!has_protect_callback());
    }

    struct RegistryLockProbeCallback {
        lock_available: std::sync::atomic::AtomicBool,
    }

    impl ProtectCallback for RegistryLockProbeCallback {
        fn protect(&self, _fd: RawFd) -> io::Result<()> {
            self.lock_available.store(PROTECT_CB.try_write().is_ok(), Ordering::Release);
            Ok(())
        }
    }

    #[test]
    fn callback_runs_without_holding_registry_lock() {
        let _lock = TEST_MUTEX.lock().expect("test mutex");
        let callback =
            Arc::new(RegistryLockProbeCallback { lock_available: std::sync::atomic::AtomicBool::new(false) });
        let callback_ref = Arc::clone(&callback);
        register_protect_callback(callback);

        protect_socket_via_callback(99).expect("protect callback");

        assert!(callback_ref.lock_available.load(Ordering::Acquire));
        unregister_protect_callback();
    }

    /// Characterizes the unconditional back-compat wrapper: a single
    /// [`unregister_protect_callback`] clears whatever callback is in the slot,
    /// even one a *later* `register` installed. Generation-aware callers use
    /// [`unregister_protect_callback_if`] instead — see the tests below.
    #[test]
    fn unregister_is_unconditional_for_overwritten_callbacks() {
        let _lock = TEST_MUTEX.lock().expect("test mutex");
        unregister_protect_callback();

        // Session A registers, then session B overwrites the slot.
        register_protect_callback(Arc::new(TestCallback::new()));
        register_protect_callback(Arc::new(TestCallback::new()));
        assert!(has_protect_callback());

        // A single unconditional unregister clears session B's callback.
        unregister_protect_callback();
        assert!(!has_protect_callback());
    }

    #[test]
    fn versioned_register_hands_out_distinct_generations() {
        let _lock = TEST_MUTEX.lock().expect("test mutex");
        unregister_protect_callback();
        let first = register_protect_callback_versioned(Arc::new(TestCallback::new()));
        let second = register_protect_callback_versioned(Arc::new(TestCallback::new()));
        assert_ne!(first, second);
        unregister_protect_callback();
    }

    /// A stale unregister from a superseded VPN session must not clear the
    /// newer session's callback — the core stale-unregister hazard.
    #[test]
    fn stale_unregister_does_not_clear_a_newer_callback() {
        let _lock = TEST_MUTEX.lock().expect("test mutex");
        unregister_protect_callback();

        // Session A registers, then session B supersedes it before A's
        // unregister runs.
        let stale = register_protect_callback_versioned(Arc::new(TestCallback::new()));
        let current = register_protect_callback_versioned(Arc::new(TestCallback::new()));

        // A's late unregister carries a generation the slot no longer holds —
        // it is ignored and session B's callback survives.
        assert!(!unregister_protect_callback_if(stale));
        assert!(has_protect_callback());

        // B's own unregister carries the matching generation and clears it.
        assert!(unregister_protect_callback_if(current));
        assert!(!has_protect_callback());
    }

    /// The current generation's unregister clears the callback it registered.
    #[test]
    fn current_generation_unregister_clears_the_callback() {
        let _lock = TEST_MUTEX.lock().expect("test mutex");
        unregister_protect_callback();

        let cb = Arc::new(TestCallback::new());
        let cb_ref = Arc::clone(&cb);
        let generation = register_protect_callback_versioned(cb);

        assert!(has_protect_callback());
        assert!(protect_socket_via_callback(7).is_ok());
        // Acquire pairs with Release in TestCallback::protect.
        assert_eq!(cb_ref.last_fd.load(Ordering::Acquire), 7);

        assert!(unregister_protect_callback_if(generation));
        assert!(!has_protect_callback());

        // Releasing an already-cleared generation is a harmless no-op.
        assert!(!unregister_protect_callback_if(generation));
    }

    /// A token the registry never issued — including `0`, which a failed JNI
    /// register hands back — is a safe no-op and never clears a live slot.
    #[test]
    fn unregister_with_unknown_token_is_a_safe_noop() {
        let _lock = TEST_MUTEX.lock().expect("test mutex");
        unregister_protect_callback();

        // Empty slot: unregistering any token is a no-op.
        assert!(!unregister_protect_callback_if(ProtectGeneration::from_token(0)));

        // Live slot: an unknown token does not clear it.
        let generation = register_protect_callback_versioned(Arc::new(TestCallback::new()));
        assert!(!unregister_protect_callback_if(ProtectGeneration::from_token(0)));
        assert!(has_protect_callback());

        // The genuine generation still clears it.
        assert!(unregister_protect_callback_if(generation));
    }
}

#[cfg(test)]
mod bare_ipv6_rejection_tests {
    use super::*;

    /// Regression test (audit H4 siblings): a bare IPv6 authority must be
    /// rejected with `InvalidInput` instead of reaching the resolver as a
    /// corrupted host (`"2001:db8:"`).
    #[test]
    fn resolve_authority_rejects_bare_ipv6_authority() {
        let error = tokio::runtime::Builder::new_current_thread()
            .build()
            .expect("test runtime")
            .block_on(SocketProtectionPolicy::Inactive.resolve_authority("2001:db8::1"))
            .expect_err("bare IPv6 authority must be rejected");
        assert_eq!(error.kind(), io::ErrorKind::InvalidInput);
    }

    #[test]
    fn resolve_authority_accepts_bracketed_ipv6_authority() {
        let addresses = tokio::runtime::Builder::new_current_thread()
            .build()
            .expect("test runtime")
            .block_on(SocketProtectionPolicy::Inactive.resolve_authority("[2001:db8::1]:443"))
            .expect("bracketed IPv6 authority parses without DNS");
        assert_eq!(addresses, vec![SocketAddr::new("2001:db8::1".parse().expect("ipv6"), 443)]);
    }
}
