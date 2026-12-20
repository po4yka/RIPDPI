use super::*;
use ripdpi_native_protect::SocketProtectionPolicy;
use std::sync::Mutex;
use std::sync::atomic::{AtomicBool, AtomicI32};

static TEST_MUTEX: Mutex<()> = Mutex::new(());

struct TestCallback {
    last_fd: AtomicI32,
}

impl TestCallback {
    fn new() -> Self {
        Self { last_fd: AtomicI32::new(-1) }
    }
}

impl ProtectCallback for TestCallback {
    fn protect(&self, fd: RawFd) -> io::Result<()> {
        self.last_fd.store(fd, Ordering::Release);
        Ok(())
    }

    fn resolve_host(&self, _host: &str) -> io::Result<Vec<IpAddr>> {
        Ok(vec![IpAddr::V4(std::net::Ipv4Addr::new(203, 0, 113, 7))])
    }
}

#[test]
fn no_callback_returns_error() {
    let _lock = TEST_MUTEX.lock().expect("test mutex");
    unregister_protect_callback();
    let result = protect_socket_via_callback(42);
    assert_eq!(result.expect_err("missing callback").kind(), io::ErrorKind::NotConnected);
}

#[test]
fn optional_protection_propagates_a_callback_failure_during_unregister() {
    struct ClearingCallback;

    impl ProtectCallback for ClearingCallback {
        fn protect(&self, _fd: RawFd) -> io::Result<()> {
            unregister_protect_callback();
            Err(io::Error::new(io::ErrorKind::NotConnected, "VPN stopped"))
        }
    }

    let _lock = TEST_MUTEX.lock().expect("test mutex");
    register_protect_callback(Arc::new(ClearingCallback));
    let error = protect_socket_if_registered(42).expect_err("must fail closed");
    assert_eq!(error.kind(), io::ErrorKind::NotConnected);
    protect_socket_if_registered(42).expect("no VPN on a later socket");
}

#[test]
fn registered_protector_fails_closed_on_an_empty_slot() {
    let _lock = TEST_MUTEX.lock().expect("test mutex");
    unregister_protect_callback();

    let policy = SocketProtectionPolicy::VpnRequired(Arc::new(RegisteredProtector));
    assert_eq!(policy.protect(42).expect_err("must fail closed").kind(), io::ErrorKind::NotConnected);
    assert_eq!(
        RegisteredProtector.resolve_host("relay.example").expect_err("must fail closed").kind(),
        io::ErrorKind::NotConnected
    );
}

#[test]
fn registered_protector_uses_the_registered_callback() {
    let _lock = TEST_MUTEX.lock().expect("test mutex");
    let callback = Arc::new(TestCallback::new());
    register_protect_callback(callback.clone());

    let policy = SocketProtectionPolicy::VpnRequired(Arc::new(RegisteredProtector));
    policy.protect(17).expect("protect through the slot");
    assert_eq!(callback.last_fd.load(Ordering::Acquire), 17);
    assert_eq!(
        RegisteredProtector.resolve_host("relay.example").expect("resolve through the slot"),
        [IpAddr::V4(std::net::Ipv4Addr::new(203, 0, 113, 7))]
    );
    unregister_protect_callback();
}

struct RejectingCallback;

impl ProtectCallback for RejectingCallback {
    fn protect(&self, _fd: RawFd) -> io::Result<()> {
        Err(io::Error::new(io::ErrorKind::PermissionDenied, "test rejection"))
    }
}

#[test]
fn registered_protector_propagates_callback_rejection() {
    let _lock = TEST_MUTEX.lock().expect("test mutex");
    register_protect_callback(Arc::new(RejectingCallback));

    let error =
        SocketProtectionPolicy::VpnRequired(Arc::new(RegisteredProtector)).protect(42).expect_err("must fail closed");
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
    assert_eq!(cb_ref.last_fd.load(Ordering::Acquire), 99);

    unregister_protect_callback();
    assert!(!has_protect_callback());
}

struct RegistryLockProbeCallback {
    lock_available: AtomicBool,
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
    let callback = Arc::new(RegistryLockProbeCallback { lock_available: AtomicBool::new(false) });
    let callback_ref = Arc::clone(&callback);
    register_protect_callback(callback);

    protect_socket_via_callback(99).expect("protect callback");

    assert!(callback_ref.lock_available.load(Ordering::Acquire));
    unregister_protect_callback();
}

#[test]
fn unregister_is_unconditional_for_overwritten_callbacks() {
    let _lock = TEST_MUTEX.lock().expect("test mutex");
    unregister_protect_callback();

    register_protect_callback(Arc::new(TestCallback::new()));
    register_protect_callback(Arc::new(TestCallback::new()));
    assert!(has_protect_callback());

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

#[test]
fn stale_unregister_does_not_clear_a_newer_callback() {
    let _lock = TEST_MUTEX.lock().expect("test mutex");
    unregister_protect_callback();

    let stale = register_protect_callback_versioned(Arc::new(TestCallback::new()));
    let current = register_protect_callback_versioned(Arc::new(TestCallback::new()));

    assert!(!unregister_protect_callback_if(stale));
    assert!(has_protect_callback());

    assert!(unregister_protect_callback_if(current));
    assert!(!has_protect_callback());
}

#[test]
fn current_generation_unregister_clears_the_callback() {
    let _lock = TEST_MUTEX.lock().expect("test mutex");
    unregister_protect_callback();

    let cb = Arc::new(TestCallback::new());
    let cb_ref = Arc::clone(&cb);
    let generation = register_protect_callback_versioned(cb);

    assert!(has_protect_callback());
    assert!(protect_socket_via_callback(7).is_ok());
    assert_eq!(cb_ref.last_fd.load(Ordering::Acquire), 7);

    assert!(unregister_protect_callback_if(generation));
    assert!(!has_protect_callback());
    assert!(!unregister_protect_callback_if(generation));
}

#[test]
fn unregister_with_unknown_token_is_a_safe_noop() {
    let _lock = TEST_MUTEX.lock().expect("test mutex");
    unregister_protect_callback();

    assert!(!unregister_protect_callback_if(ProtectGeneration::from_token(0)));

    let generation = register_protect_callback_versioned(Arc::new(TestCallback::new()));
    assert!(!unregister_protect_callback_if(ProtectGeneration::from_token(0)));
    assert!(has_protect_callback());

    assert!(unregister_protect_callback_if(generation));
}
