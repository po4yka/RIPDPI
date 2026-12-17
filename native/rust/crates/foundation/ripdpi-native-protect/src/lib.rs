//! VPN socket-protection contract for network code.
//!
//! [`ProtectCallback`] is the port to the platform's socket protector, and
//! [`SocketProtectionPolicy`] is the value a composition root passes to every
//! dialer. This crate holds no protector: an Android root supplies one from
//! `ripdpi-protect-registry`, and a missing protector under `VpnRequired`
//! fails closed. See `.claude/rules/vpnservice-protect-invariant.md`.

#![forbid(unsafe_code)]

use std::io;
use std::net::{IpAddr, SocketAddr};
use std::os::fd::RawFd;
use std::sync::Arc;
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

#[cfg(test)]
mod tests {
    use super::*;
    use std::sync::Mutex;
    use std::sync::atomic::{AtomicUsize, Ordering};

    fn resolve_within(protector: Arc<dyn ProtectCallback>, limit: Duration) -> io::Result<Vec<IpAddr>> {
        tokio::runtime::Builder::new_current_thread()
            .enable_time()
            .build()
            .expect("runtime")
            .block_on(resolve_host_within(protector, "relay.example".to_string(), limit))
    }

    static TEST_MUTEX: Mutex<()> = Mutex::new(());

    struct TestCallback;

    impl ProtectCallback for TestCallback {
        fn protect(&self, _fd: RawFd) -> io::Result<()> {
            Ok(())
        }

        fn resolve_host(&self, _host: &str) -> io::Result<Vec<IpAddr>> {
            Ok(vec![IpAddr::V4(std::net::Ipv4Addr::new(203, 0, 113, 7))])
        }
    }

    #[test]
    fn inactive_policy_allows_proxy_mode_without_callback() {
        let _lock = TEST_MUTEX.lock().expect("test mutex");

        assert!(SocketProtectionPolicy::Inactive.protect(42).is_ok());
    }

    #[test]
    fn vpn_required_policy_rejects_missing_callback() {
        let _lock = TEST_MUTEX.lock().expect("test mutex");

        let error =
            SocketProtectionPolicy::VpnRequired(Arc::new(MissingProtector)).protect(42).expect_err("must fail closed");
        assert_eq!(error.kind(), io::ErrorKind::NotConnected);
    }

    #[test]
    fn vpn_required_resolution_uses_the_carried_callback() {
        let _lock = TEST_MUTEX.lock().expect("test mutex");
        let runtime = tokio::runtime::Builder::new_current_thread().enable_time().build().expect("runtime");
        let addresses = runtime
            .block_on(SocketProtectionPolicy::VpnRequired(Arc::new(TestCallback)).resolve_host("relay.example", 443))
            .expect("protected resolution");

        assert_eq!(addresses, vec!["203.0.113.7:443".parse().expect("address")]);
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
        let callback = Arc::new(StalledResolverCallback { release: Mutex::new(stalled) });

        let started = std::time::Instant::now();
        let error = resolve_within(callback, Duration::from_millis(50)).expect_err("a stalled lookup must time out");

        assert_eq!(error.kind(), io::ErrorKind::TimedOut);
        assert!(started.elapsed() < Duration::from_secs(2), "waited {:?}", started.elapsed());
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

        let attempts = 12;
        for _ in 0..attempts {
            let started = std::time::Instant::now();
            let error = resolve_within(callback.clone(), Duration::from_millis(30)).expect_err("every lookup stalls");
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
        let queued_callback = callback.clone();
        let queued = std::thread::spawn(move || {
            ready_tx.send(()).expect("announce queued lookup");
            let result = resolve_within(queued_callback, Duration::from_secs(2));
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
        wait_for_no_lookup_threads();
    }

    #[test]
    fn vpn_required_resolution_without_callback_fails_closed() {
        let _lock = TEST_MUTEX.lock().expect("test mutex");

        let runtime = tokio::runtime::Builder::new_current_thread().enable_time().build().expect("runtime");
        let error = runtime
            .block_on(
                SocketProtectionPolicy::VpnRequired(Arc::new(MissingProtector)).resolve_host("relay.example", 443),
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
        let error =
            SocketProtectionPolicy::VpnRequired(Arc::new(RejectingCallback)).protect(42).expect_err("must fail closed");
        assert_eq!(error.kind(), io::ErrorKind::PermissionDenied);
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
