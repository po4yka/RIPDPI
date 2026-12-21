use std::io;
use std::net::IpAddr;
use std::os::fd::AsRawFd;

pub(crate) enum Route {
    Socks(IpAddr),
    DirectDns,
}

#[cfg(any(target_os = "ios", test))]
fn apple_route(route: Route, protect_path: Option<&str>) -> io::Result<()> {
    match route {
        Route::Socks(IpAddr::V4(_)) if protect_path.is_none() => Ok(()),
        _ => Err(io::Error::new(io::ErrorKind::NotConnected, "no excluded route for this socket")),
    }
}

#[cfg(target_os = "ios")]
pub(crate) fn prepare(_socket: &impl AsRawFd, route: Route, protect_path: Option<&str>) -> io::Result<()> {
    apple_route(route, protect_path)
}

// The provider excludes only the SOCKS server /32. Check the normalized address before UDP use.
#[cfg(any(target_os = "ios", test))]
pub(crate) fn check_apple_relay(proxy: IpAddr, relay: IpAddr) -> io::Result<()> {
    if proxy == relay {
        Ok(())
    } else {
        Err(io::Error::new(io::ErrorKind::PermissionDenied, "UDP relay outside the excluded SOCKS route"))
    }
}

#[cfg(not(target_os = "ios"))]
pub(crate) fn prepare(socket: &impl AsRawFd, route: Route, protect_path: Option<&str>) -> io::Result<()> {
    if matches!(route, Route::Socks(ip) if ip.is_loopback()) {
        return Ok(());
    }
    if ripdpi_protect_registry::has_protect_callback() {
        return ripdpi_protect_registry::protect_socket_via_callback(socket.as_raw_fd());
    }
    if matches!(route, Route::DirectDns) && protect_path.is_none() {
        return Err(io::Error::new(io::ErrorKind::NotConnected, "no protection for direct DNS socket"));
    }
    ripdpi_privileged_ops::protect_socket(socket, protect_path)
}

#[test]
fn apple_exclusion_only_covers_the_ipv4_socks_server() {
    use std::net::{Ipv4Addr, Ipv6Addr};
    let proxy = IpAddr::V4(Ipv4Addr::new(192, 0, 2, 1));
    apple_route(Route::Socks(proxy), None).expect("server route");
    check_apple_relay(proxy, proxy).expect("same address");
    for other in [IpAddr::V4(Ipv4Addr::new(192, 0, 2, 2)), Ipv4Addr::LOCALHOST.into(), Ipv6Addr::LOCALHOST.into()] {
        assert_eq!(check_apple_relay(proxy, other).unwrap_err().kind(), std::io::ErrorKind::PermissionDenied);
    }
    assert!(apple_route(Route::Socks(Ipv6Addr::LOCALHOST.into()), None).is_err());
    assert!(apple_route(Route::Socks(proxy), Some("/protect")).is_err());
    assert_eq!(apple_route(Route::DirectDns, None).unwrap_err().kind(), std::io::ErrorKind::NotConnected);
}

#[cfg(all(test, not(target_os = "ios")))]
mod tests {
    use std::net::{IpAddr, Ipv4Addr, Ipv6Addr, UdpSocket};
    use std::os::fd::RawFd;
    use std::sync::{Arc, Mutex};

    use ripdpi_native_protect::ProtectCallback;
    use ripdpi_protect_registry::{
        ProtectGeneration, register_protect_callback_versioned, unregister_protect_callback_if,
    };

    use super::{Route, prepare};

    struct Recorder(Mutex<Vec<RawFd>>);
    impl ProtectCallback for Recorder {
        fn protect(&self, fd: RawFd) -> std::io::Result<()> {
            self.0.lock().expect("recorder lock").push(fd);
            Ok(())
        }
    }
    struct Guard(ProtectGeneration);
    impl Drop for Guard {
        fn drop(&mut self) {
            // Superseded by another test's registration: nothing of ours to release.
            let _ = unregister_protect_callback_if(self.0);
        }
    }

    /// # Cancel safety:
    /// cancel-safe: the only await acquires the test lock before registration.
    #[tokio::test]
    async fn callback_failure_cannot_fall_back_to_unprotected_egress() {
        struct Deny;
        impl ProtectCallback for Deny {
            fn protect(&self, _: RawFd) -> std::io::Result<()> {
                Err(std::io::ErrorKind::PermissionDenied.into())
            }
        }
        let _lock = crate::PROTECT_CALLBACK_TEST_LOCK.lock().await;
        let _guard = Guard(register_protect_callback_versioned(Arc::new(Deny)));
        let socket = UdpSocket::bind((Ipv4Addr::LOCALHOST, 0)).expect("socket");
        for route in [Route::Socks(Ipv4Addr::new(192, 0, 2, 1).into()), Route::DirectDns] {
            assert_eq!(prepare(&socket, route, None).unwrap_err().kind(), std::io::ErrorKind::PermissionDenied);
        }
    }

    /// # Cancel safety:
    /// cancel-safe: the only await acquires the test lock before registration.
    #[tokio::test]
    async fn only_non_loopback_targets_go_through_protect() {
        let _protect_lock = crate::PROTECT_CALLBACK_TEST_LOCK.lock().await;
        let recorder = Arc::new(Recorder(Mutex::new(Vec::new())));
        let _guard = Guard(register_protect_callback_versioned(Arc::clone(&recorder) as Arc<dyn ProtectCallback>));
        let socket = UdpSocket::bind((Ipv4Addr::LOCALHOST, 0)).expect("socket");

        prepare(&socket, Route::Socks(IpAddr::V4(Ipv4Addr::LOCALHOST)), None).expect("loopback");
        prepare(&socket, Route::Socks(IpAddr::V6(Ipv6Addr::LOCALHOST)), None).expect("loopback v6");
        assert!(recorder.0.lock().expect("recorder lock").is_empty(), "loopback hops need no protect");

        prepare(&socket, Route::Socks(IpAddr::V4(Ipv4Addr::new(192, 0, 2, 1))), None).expect("protect");
        let fd = std::os::fd::AsRawFd::as_raw_fd(&socket);
        assert!(recorder.0.lock().expect("recorder lock").contains(&fd), "a non-loopback proxy must be protected");
    }
}
