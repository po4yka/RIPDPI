use std::ffi::{CStr, CString, c_char};
use std::io;
use std::net::IpAddr;
use std::sync::{Arc, LazyLock, Mutex};
use std::time::Duration;

use ripdpi_ffi_support::{HandleRegistry, ffi_boundary};
use ripdpi_native_protect::SocketProtectionPolicy;
use ripdpi_trojan::{TrojanAddr, TrojanClient, TrojanClientConfig, TrojanStream};
use tokio::io::{AsyncReadExt, AsyncWriteExt};
use tokio::net::TcpStream;
use tokio::runtime::Runtime;
use tokio_boring::SslStream;

#[cfg(test)]
mod tests;

pub const RIPDPI_OK: i32 = 0;
pub const RIPDPI_INVALID_ARGUMENT: i32 = 1;
pub const RIPDPI_CONNECT_FAILED: i32 = 2;
pub const RIPDPI_IO_FAILED: i32 = 3;
pub const RIPDPI_TIMED_OUT: i32 = 4;
pub const RIPDPI_INVALID_SESSION: i32 = 5;
pub const RIPDPI_PANIC: i32 = 6;

type Stream = TrojanStream<SslStream<TcpStream>>;

struct Session {
    stream: Mutex<Stream>,
    runtime: Runtime,
    timeout: Duration,
}

static SESSIONS: LazyLock<HandleRegistry<Session>> = LazyLock::new(HandleRegistry::new);

struct Failure {
    code: i32,
    message: String,
}

fn failure(code: i32, message: impl Into<String>) -> Failure {
    Failure { code, message: message.into() }
}

fn panicked() -> Result<(), Failure> {
    Err(failure(RIPDPI_PANIC, "panic in ripdpi-ios-proof"))
}

/// # Safety
///
/// `out_error` is null or points to a writable `*mut c_char`.
unsafe fn finish(out_error: *mut *mut c_char, result: Result<(), Failure>) -> i32 {
    if !out_error.is_null() {
        // SAFETY: the caller guarantees that a non-null `out_error` is writable.
        unsafe { *out_error = std::ptr::null_mut() };
    }
    let Err(failure) = result else {
        return RIPDPI_OK;
    };
    if !out_error.is_null() {
        let message = CString::new(failure.message.replace('\0', " ")).unwrap_or_default();
        // SAFETY: the caller guarantees that a non-null `out_error` is writable. Ownership of the
        // allocation moves to the caller, who returns it through `ripdpi_string_free`.
        unsafe { *out_error = message.into_raw() };
    }
    failure.code
}

/// # Safety
///
/// `value` is null or points to a NUL-terminated string that stays valid and unchanged for this call.
unsafe fn owned_string(value: *const c_char, name: &str) -> Result<String, Failure> {
    if value.is_null() {
        return Err(failure(RIPDPI_INVALID_ARGUMENT, format!("{name} is null")));
    }
    // SAFETY: `value` is non-null, and the caller guarantees a live NUL-terminated string.
    let text = unsafe { CStr::from_ptr(value) };
    text.to_str().map(str::to_owned).map_err(|_| failure(RIPDPI_INVALID_ARGUMENT, format!("{name} is not UTF-8")))
}

fn run<T>(id: u64, operation: impl AsyncFnOnce(&mut Stream) -> io::Result<T>) -> Result<T, Failure> {
    let session = SESSIONS.get(id).ok_or_else(|| failure(RIPDPI_INVALID_SESSION, "unknown session"))?;
    let mut stream =
        session.stream.lock().map_err(|_| failure(RIPDPI_PANIC, "session is poisoned by an earlier panic"))?;
    if !SESSIONS.get(id).is_some_and(|current| Arc::ptr_eq(&current, &session)) {
        return Err(failure(RIPDPI_INVALID_SESSION, "unknown session"));
    }
    let result = session
        .runtime
        .block_on(async { tokio::time::timeout(session.timeout, operation(&mut *stream)).await })
        .map_err(|_| failure(RIPDPI_TIMED_OUT, "operation timed out; the session is closed"))
        .and_then(|done| done.map_err(|error| failure(RIPDPI_IO_FAILED, format!("{error}; the session is closed"))));
    if result.is_err() {
        SESSIONS.remove(id);
    }
    result
}

/// # Safety
///
/// `server_host`, `server_name`, `password`, and `target_host` point to NUL-terminated strings.
/// `root_certificate_pem` is null (system roots) or points to a NUL-terminated string. All strings
/// stay valid and unchanged for this call. `out_session` points to a writable `u64`. `out_error` is
/// null or points to a writable `char *`; on failure it receives a message that the caller frees
/// with `ripdpi_string_free`.
#[unsafe(no_mangle)]
pub unsafe extern "C" fn ripdpi_trojan_connect(
    server_host: *const c_char,
    server_port: u16,
    server_name: *const c_char,
    password: *const c_char,
    root_certificate_pem: *const c_char,
    target_host: *const c_char,
    target_port: u16,
    timeout_ms: u32,
    out_session: *mut u64,
    out_error: *mut *mut c_char,
) -> i32 {
    let connect = || {
        if out_session.is_null() {
            return Err(failure(RIPDPI_INVALID_ARGUMENT, "out_session is null"));
        }
        // SAFETY: the caller guarantees each string pointer per the function contract; a null
        // pointer becomes an error inside `owned_string`, and `root_certificate_pem` is checked here.
        let (config, target_host) = unsafe {
            let config = TrojanClientConfig {
                server_host: owned_string(server_host, "server_host")?,
                server_port,
                server_name: owned_string(server_name, "server_name")?,
                password: owned_string(password, "password")?,
                tls_fingerprint_profile: "chrome_stable".to_owned(),
                root_certificate_pem: if root_certificate_pem.is_null() {
                    None
                } else {
                    Some(owned_string(root_certificate_pem, "root_certificate_pem")?)
                },
                socket_protection: SocketProtectionPolicy::Inactive,
                outbound_bind_ip: None,
            };
            (config, owned_string(target_host, "target_host")?)
        };
        let target = match target_host.parse::<IpAddr>() {
            Ok(address) => TrojanAddr::from(address),
            Err(_) => TrojanAddr::Domain(target_host),
        };
        let timeout = Duration::from_millis(u64::from(timeout_ms));
        let runtime = tokio::runtime::Builder::new_current_thread()
            .enable_all()
            .build()
            .map_err(|error| failure(RIPDPI_IO_FAILED, format!("build runtime: {error}")))?;
        let stream = runtime
            .block_on(async {
                tokio::time::timeout(timeout, TrojanClient::connect_tcp(&config, &target, target_port, &[])).await
            })
            .map_err(|_| failure(RIPDPI_TIMED_OUT, "connect timed out"))?
            .map_err(|error| failure(RIPDPI_CONNECT_FAILED, error.to_string()))?;
        let session = SESSIONS.insert(Session { stream: Mutex::new(stream), runtime, timeout });
        // SAFETY: `out_session` is non-null, and the caller guarantees a writable `u64`.
        unsafe { *out_session = session };
        Ok(())
    };
    // SAFETY: the caller guarantees `out_error` per the function contract.
    unsafe { finish(out_error, ffi_boundary(panicked(), connect)) }
}

/// # Safety
///
/// `data` points to `len` readable bytes that stay valid and unchanged for this call. `out_error`
/// follows the contract of `ripdpi_trojan_connect`.
#[unsafe(no_mangle)]
pub unsafe extern "C" fn ripdpi_trojan_write(
    session: u64,
    data: *const u8,
    len: usize,
    out_error: *mut *mut c_char,
) -> i32 {
    let write = || {
        if data.is_null() || len > isize::MAX.unsigned_abs() {
            return Err(failure(RIPDPI_INVALID_ARGUMENT, "data is null or len is too large"));
        }
        // SAFETY: `data` is non-null and `len` fits `isize`; the caller guarantees `len` readable
        // bytes that no one mutates during the call. `u8` has alignment 1.
        let bytes = unsafe { std::slice::from_raw_parts(data, len) };
        run(session, async |stream| {
            stream.write_all(bytes).await?;
            stream.flush().await
        })
    };
    // SAFETY: the caller guarantees `out_error` per the function contract.
    unsafe { finish(out_error, ffi_boundary(panicked(), write)) }
}

/// # Safety
///
/// `buffer` points to `len` initialized bytes that this call can write and that no other code
/// accesses during the call. `out_error` follows the contract of `ripdpi_trojan_connect`.
#[unsafe(no_mangle)]
pub unsafe extern "C" fn ripdpi_trojan_read_exact(
    session: u64,
    buffer: *mut u8,
    len: usize,
    out_error: *mut *mut c_char,
) -> i32 {
    let read = || {
        if buffer.is_null() || len > isize::MAX.unsigned_abs() {
            return Err(failure(RIPDPI_INVALID_ARGUMENT, "buffer is null or len is too large"));
        }
        // SAFETY: `buffer` is non-null and `len` fits `isize`; the caller guarantees `len`
        // initialized bytes with exclusive access for the call. `u8` has alignment 1.
        let bytes = unsafe { std::slice::from_raw_parts_mut(buffer, len) };
        run(session, async |stream| stream.read_exact(bytes).await.map(drop))
    };
    // SAFETY: the caller guarantees `out_error` per the function contract.
    unsafe { finish(out_error, ffi_boundary(panicked(), read)) }
}

#[unsafe(no_mangle)]
pub extern "C" fn ripdpi_trojan_close(session: u64) -> i32 {
    ffi_boundary(RIPDPI_PANIC, || match SESSIONS.remove(session) {
        Some(_) => RIPDPI_OK,
        None => RIPDPI_INVALID_SESSION,
    })
}

/// # Safety
///
/// `message` is null or a pointer that this library wrote to an `out_error`, not freed before.
#[unsafe(no_mangle)]
pub unsafe extern "C" fn ripdpi_string_free(message: *mut c_char) {
    if message.is_null() {
        return;
    }
    // SAFETY: the caller guarantees that `message` came from `CString::into_raw` in `finish` and
    // that this is the only free.
    ffi_boundary((), || drop(unsafe { CString::from_raw(message) }));
}
