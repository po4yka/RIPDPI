# Change: Move non-marshalling code from JNI crates to host

Task ID: `RST-1796376255351772`

## Why

The `android` group holds about 9,900 production lines in files that use no JNI type (heuristic at `19ef7e665c`): `ripdpi-tunnel-android` 3698 (`pcap.rs` 868 and `session/pcap.rs` 562), `ripdpi-android-fetch-adapter` 1818, `ripdpi-android-telemetry-adapter` 1551 (no `jni` dependency), `android-support` 1444, `ripdpi-android-proxy-adapter` 556, and `ripdpi-relay-android` 456. An iOS host cannot reuse logic that lives in a JNI crate. Parent epic: `EPC-1796024149053262`, requirement `REQ-STRUCT-JNI-THIN`.

## What Changes

- Session, configuration, fetch, telemetry, pcap, and event logic moves to crates in the `host` group that do not depend on `jni`.
- The `android` crates keep JNI entry points, type conversion, and Android adapters for ports.
- No behavior change. JNI symbols, descriptors, and Kotlin class names stay the same.

## Capabilities

### New Capabilities

- `thin-jni-crates`: the JNI crates only marshal, and the logic is in `host`.

### Modified Capabilities

- None.

## Impact

- Crates in `native/rust/crates/android/` and `native/rust/crates/host/`; `native/rust/Cargo.toml` and `Cargo.lock` (serialized lane).
- The JNI contract stays the same and is checked by the JNI contract tests and golden contracts.
