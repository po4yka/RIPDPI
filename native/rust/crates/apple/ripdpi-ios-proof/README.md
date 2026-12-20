# ripdpi-ios-proof

`ripdpi-ios-proof` is a static library that proves the network crates link and run on iOS. It puts a hand-written C ABI (`include/ripdpi_ios_proof.h`) over the `ripdpi-trojan` TCP client, so the proof covers a TLS handshake through the vendored BoringSSL. It is a proof, not the API of a future iOS application.

## Contract

- Each function returns a `RIPDPI_*` code. On failure a non-null `out_error` receives a message that the caller frees with `ripdpi_string_free`.
- A session is a `u64` id from the `HandleRegistry` of `ripdpi-ffi-support`. An unknown or closed id returns `RIPDPI_INVALID_SESSION`; it cannot reach freed memory.
- A session owns a current-thread tokio runtime. Each call drives it on the calling thread for at most `timeout_ms`. One session serves one call at a time; a second thread waits for the first call. A read or write that fails or times out closes the session, because the stream position is then unknown. Do not call from a thread that runs an async runtime.
- Each entry point contains a panic with `ffi_boundary` and returns `RIPDPI_PANIC`. This needs a profile with `panic = "unwind"` (`dev`, which `just ios-proof` uses); the `release` profile has `panic = "abort"` and aborts the process.
- Socket protection is `Inactive`: the proof has no packet tunnel provider, so it must not run inside one.

## Dependencies

- **Upstream:** `ripdpi-trojan`, `ripdpi-ffi-support`, `ripdpi-native-protect`.
- **Downstream:** the Swift package in `swift/` (a wrapper and an XCTest target).

## Checks

- Host: `cargo test -p ripdpi-ios-proof --locked` runs the C ABI against the Trojan loopback of `local-network-fixture`.
- iOS: `just ios-proof` builds the library for `aarch64-apple-ios-sim` and `aarch64-apple-ios`, packages `swift/build/RipdpiIosProofFFI.xcframework`, links the test bundle for a device, and runs the XCTest target on an existing simulator against `examples/trojan_loopback` on the loopback of the Mac. `RIPDPI_IOS_SIMULATOR=<UDID>` selects the simulator. The logs are `swift/build/device-link.log` and `swift/build/simulator-test.log`.
