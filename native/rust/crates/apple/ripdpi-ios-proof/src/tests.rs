use std::ffi::{CStr, CString, c_char};
use std::ptr;

use local_network_fixture::TrojanLoopback;

use super::*;

const PASSWORD: &str = "ios proof password";
const TIMEOUT_MS: u32 = 10_000;

fn start_fixture() -> TrojanLoopback {
    tokio::runtime::Builder::new_current_thread()
        .build()
        .expect("fixture start runtime")
        .block_on(TrojanLoopback::start(PASSWORD))
        .expect("start trojan fixture")
}

fn connect(fixture: &TrojanLoopback, root_pem: Option<&str>, session: &mut u64, error: &mut *mut c_char) -> i32 {
    connect_with_timeout(fixture, root_pem, TIMEOUT_MS, session, error)
}

fn connect_with_timeout(
    fixture: &TrojanLoopback,
    root_pem: Option<&str>,
    timeout_ms: u32,
    session: &mut u64,
    error: &mut *mut c_char,
) -> i32 {
    let host = CString::new("127.0.0.1").expect("host");
    let server_name = CString::new(fixture.server_name()).expect("server name");
    let password = CString::new(PASSWORD).expect("password");
    let root_pem = root_pem.map(|pem| CString::new(pem).expect("pem"));
    // SAFETY: every string is a live `CString`, and both out pointers come from `&mut`.
    unsafe {
        ripdpi_trojan_connect(
            host.as_ptr(),
            fixture.port(),
            server_name.as_ptr(),
            password.as_ptr(),
            root_pem.as_ref().map_or(ptr::null(), |pem| pem.as_ptr()),
            host.as_ptr(),
            fixture.target_port(),
            timeout_ms,
            session,
            error,
        )
    }
}

fn take_error(error: *mut c_char) -> String {
    assert!(!error.is_null(), "a failure must set the error message");
    // SAFETY: `error` is the non-null message this library just wrote; it is freed once, here.
    unsafe {
        let message = CStr::from_ptr(error).to_str().expect("utf-8 message").to_owned();
        ripdpi_string_free(error);
        message
    }
}

#[test]
fn round_trip_over_tls_through_the_c_abi() {
    let fixture = start_fixture();
    let mut session = 0_u64;
    let mut error = ptr::null_mut();
    let code = connect(&fixture, Some(fixture.certificate_pem()), &mut session, &mut error);
    assert_eq!(code, RIPDPI_OK, "connect: {}", if error.is_null() { String::new() } else { take_error(error) });
    assert_ne!(session, 0);

    let payload = b"round trip through the C ABI";
    let mut echoed = [0_u8; 28];
    // SAFETY: both buffers are live arrays of the passed length, and `error` comes from `&mut`.
    unsafe {
        assert_eq!(ripdpi_trojan_write(session, payload.as_ptr(), payload.len(), &mut error), RIPDPI_OK);
        assert_eq!(ripdpi_trojan_read_exact(session, echoed.as_mut_ptr(), echoed.len(), &mut error), RIPDPI_OK);
    }
    assert_eq!(&echoed, payload);
    assert_eq!(fixture.observed().sni.as_deref(), Some(fixture.server_name()));
    assert_eq!(fixture.observed().target_port, Some(fixture.target_port()));

    assert_eq!(ripdpi_trojan_close(session), RIPDPI_OK);
    assert_eq!(ripdpi_trojan_close(session), RIPDPI_INVALID_SESSION);
    // SAFETY: the buffer is a live array of the passed length, and `error` comes from `&mut`.
    let code = unsafe { ripdpi_trojan_read_exact(session, echoed.as_mut_ptr(), echoed.len(), &mut error) };
    assert_eq!(code, RIPDPI_INVALID_SESSION);
    assert_eq!(take_error(error), "unknown session");
}

#[test]
fn timed_out_read_closes_the_session() {
    let fixture = start_fixture();
    let mut session = 0_u64;
    let mut error = ptr::null_mut();
    let code = connect_with_timeout(&fixture, Some(fixture.certificate_pem()), 1_000, &mut session, &mut error);
    assert_eq!(code, RIPDPI_OK);

    let mut byte = [0_u8; 1];
    // SAFETY: the buffer is a live array of the passed length, and `error` comes from `&mut`.
    let code = unsafe { ripdpi_trojan_read_exact(session, byte.as_mut_ptr(), byte.len(), &mut error) };
    assert_eq!(code, RIPDPI_TIMED_OUT);
    assert_eq!(take_error(error), "operation timed out; the session is closed");
    assert_eq!(ripdpi_trojan_close(session), RIPDPI_INVALID_SESSION);
}

#[test]
fn queued_write_cannot_use_a_session_after_a_read_timeout() {
    let fixture = start_fixture();
    let mut id = 0;
    let mut error = ptr::null_mut();
    assert_eq!(connect_with_timeout(&fixture, Some(fixture.certificate_pem()), 1_000, &mut id, &mut error), RIPDPI_OK);
    let session = SESSIONS.get(id).expect("open session");
    let reader = std::thread::spawn(move || run(id, async |stream| stream.read_u8().await).unwrap_err().code);
    let deadline = std::time::Instant::now() + Duration::from_secs(5);
    while session.stream.try_lock().is_ok() {
        assert!(std::time::Instant::now() < deadline, "read did not start");
        std::thread::yield_now();
    }
    let queued = run(id, async |stream| stream.write_all(b"stale").await);
    assert_eq!(reader.join().expect("reader"), RIPDPI_TIMED_OUT);
    assert_eq!(queued.unwrap_err().code, RIPDPI_INVALID_SESSION);
}

#[test]
fn untrusted_certificate_is_a_connect_failure_with_a_message() {
    let fixture = start_fixture();
    let mut session = 0_u64;
    let mut error = ptr::null_mut();
    let code = connect(&fixture, None, &mut session, &mut error);
    assert_eq!(code, RIPDPI_CONNECT_FAILED);
    assert!(take_error(error).contains("TLS"));
    assert_eq!(session, 0);
}

#[test]
fn null_argument_is_rejected_and_a_null_error_slot_is_accepted() {
    let mut session = 0_u64;
    let mut error = ptr::null_mut();
    // SAFETY: null strings are part of the contract under test; out pointers come from `&mut`.
    let code = unsafe {
        ripdpi_trojan_connect(
            ptr::null(),
            1,
            ptr::null(),
            ptr::null(),
            ptr::null(),
            ptr::null(),
            1,
            1,
            &mut session,
            &mut error,
        )
    };
    assert_eq!(code, RIPDPI_INVALID_ARGUMENT);
    assert_eq!(take_error(error), "server_host is null");
    // SAFETY: a null buffer and a null error slot are part of the contract under test.
    let code = unsafe { ripdpi_trojan_write(1, ptr::null(), 0, ptr::null_mut()) };
    assert_eq!(code, RIPDPI_INVALID_ARGUMENT);
    // SAFETY: freeing null is part of the contract under test.
    unsafe { ripdpi_string_free(ptr::null_mut()) };
}
