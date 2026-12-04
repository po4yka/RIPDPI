# Change: Route engine OS calls through a platform port

Task ID: `RST-1796376195151323`

## Why

Production code in the `dpi`, `runtime`, `tunnel`, and `diagnostics` groups calls `libc` and `nix` directly. Lines with `libc::` or `nix::` in `src` at `19ef7e665c`, tests included: `ripdpi-proxy-runtime` 61, `ripdpi-diagnostics-transport` 32, `ripdpi-desync-runtime` 24, `ripdpi-proxy-runtime-adapter` 19, `ripdpi-tunnel-core` 18, `ripdpi-proxy-runtime-desync-adapter` 5, `ripdpi-diagnostics-probes` 1. Most are errno comparisons, `setsockopt` and `getsockopt`, and `poll`. An iOS host needs one place that owns these calls. Parent epic: `EPC-1796024149053262`, requirement `REQ-STRUCT-PLATFORM-PORT`.

## What Changes

- A socket and OS port in the `platform` group: socket options, `poll`, and classification of `io::Error`.
- The seven crates above use the port and drop `libc` and `nix` from `[dependencies]`. `dev-dependencies` can keep them.
- No behavior change on Android or Linux.

## Capabilities

### New Capabilities

- `engine-platform-port`: engine groups reach the OS only through the platform port.

### Modified Capabilities

- None.

## Impact

- Crates in `dpi`, `runtime`, `tunnel`, `diagnostics`, and `platform`; `native/rust/Cargo.toml` and `Cargo.lock` (serialized lane).
- No JNI, protobuf, wire, or storage contract changes.
