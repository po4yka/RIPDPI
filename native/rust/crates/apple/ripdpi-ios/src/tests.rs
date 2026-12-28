mod dns;

use super::*;
use nix::sys::resource::{Resource, getrlimit, setrlimit};
use std::time::Duration;

#[test]
fn stop_releases_reader_and_rejects_stale_handles() {
    // SAFETY: The literal is a static C string.
    let open = || unsafe { ripdpi_start(c"127.0.0.1".as_ptr(), 1080) };
    let first = open();
    assert_ne!(first, 0);
    assert_eq!(ripdpi_queue_drops(first), 0);
    assert_eq!(ripdpi_udp_failure(first), RipdpiUdpFailure::default());
    TUNNELS.get(first).unwrap().udp_failure.lock().unwrap().record(UdpFailure::SetupTimeout);
    assert_eq!(ripdpi_udp_failure(first).code, 3);
    TUNNELS.get(first).unwrap().stats.tun.tun_queue_drops.fetch_add(3, std::sync::atomic::Ordering::Relaxed);
    assert_eq!(ripdpi_queue_drops(first), 3);
    let (done, result) = mpsc::channel();
    let reader = thread::spawn(move || {
        let mut packet = [0; MTU];
        // SAFETY: The reader owns all MTU initialized bytes for the call.
        done.send(unsafe { ripdpi_read(first, packet.as_mut_ptr(), packet.len()) }).unwrap();
    });
    assert_eq!(result.recv_timeout(Duration::from_millis(50)), Err(mpsc::RecvTimeoutError::Timeout));
    assert_eq!(ripdpi_stop(first), 0);
    assert_eq!(ripdpi_queue_drops(first), u64::MAX);
    assert_eq!(ripdpi_udp_failure(first), RipdpiUdpFailure::default());
    assert_eq!(result.recv_timeout(Duration::from_secs(2)), Ok(-1));
    reader.join().unwrap();
    let second = open();
    assert_ne!(second, 0);
    assert_ne!(second, first);
    assert_eq!(ripdpi_queue_drops(second), 0);
    assert_eq!(ripdpi_udp_failure(second), RipdpiUdpFailure::default());
    assert_eq!(ripdpi_stop(first), -1);
    assert_eq!(ripdpi_stop(second), 0);
}

#[test]
fn invalid_parameters_do_not_create_a_worker_or_access_buffers() {
    // SAFETY: All addresses are NUL-terminated and the buffers live for each call.
    unsafe {
        for host in [c"example.org", c"::", c"ff02::1", c"fe80::1", c"::ffff:192.0.2.1", c"255.255.255.255"] {
            assert_eq!(ripdpi_start(host.as_ptr(), 1080), 0);
            assert_eq!(
                ripdpi_start_trojan(host.as_ptr(), 443, c"edge.example".as_ptr(), c"test".as_ptr(), std::ptr::null()),
                0
            );
        }
        assert_eq!(ripdpi_start(c"127.0.0.1".as_ptr(), 0), 0);
        let id = ripdpi_start(c"127.0.0.1".as_ptr(), 1080);
        assert_ne!(id, 0);
        let mut buffer = [0; MTU + 1];
        assert_eq!(ripdpi_write(id, buffer.as_ptr(), buffer.len()), -1);
        assert_eq!(ripdpi_read(id, buffer.as_mut_ptr(), MTU - 1), -1);
        assert_eq!(ripdpi_stop(id), 0);
    }
}

#[test]
fn start_raises_a_low_open_file_limit() {
    let (_, hard) = getrlimit(Resource::RLIMIT_NOFILE).unwrap();
    setrlimit(Resource::RLIMIT_NOFILE, 256, hard).unwrap();
    // SAFETY: The literal is a static C string.
    let id = unsafe { ripdpi_start(c"127.0.0.1".as_ptr(), 1080) };
    assert_ne!(id, 0);
    let (soft, _) = getrlimit(Resource::RLIMIT_NOFILE).unwrap();
    assert_eq!(ripdpi_stop(id), 0);
    let udp_and_tcp_sockets = 512 * 2 + 128;
    assert!(soft > udp_and_tcp_sockets, "a full session table needs more than {soft} descriptors");
}

#[test]
fn trojan_requires_an_explicit_route_name_and_secret() {
    let open = |name: &CStr, password: &CStr| {
        // SAFETY: All three strings live through the call. The optional root is absent.
        unsafe { ripdpi_start_trojan(c"127.0.0.1".as_ptr(), 443, name.as_ptr(), password.as_ptr(), std::ptr::null()) }
    };
    assert_eq!(open(c"localhost", c""), 0);
    assert_eq!(open(c"bad..name", c"test"), 0);
    assert_eq!(open(c"bad/name", c"test"), 0);
    assert_eq!(open(c"cover.123", c"test"), 0);
    let worker = open(c"localhost", c"test");
    assert_ne!(worker, 0);
    assert_eq!(ripdpi_stop(worker), 0);
    assert_eq!(ripdpi_stop(worker), -1);
}
