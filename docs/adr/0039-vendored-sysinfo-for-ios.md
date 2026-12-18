# ADR 0039: a vendored sysinfo 0.38.4 lets the Tor backend compile for iOS

> Status: Accepted. Decision date: 2026-12-17.

## Context

The network crates must compile for `aarch64-apple-ios` (the `ios-check` gate in [NATIVE_RUST.md](../architecture/NATIVE_RUST.md)). `ripdpi-tor` was the one exception. `arti-client` 0.49.0 depends on `tor-memquota` 0.49.0, which depends on `sysinfo ^0.38.4` with the `system` feature. `sysinfo` 0.38.4 calls `libc::proc_pidinfo` in code that macOS and iOS share, and `libc` does not define that function for iOS.

- `sysinfo` fixed this in 0.40.0 ([PR 1679](https://github.com/GuillaumeGomez/sysinfo/pull/1679)). 0.38.4 is the last 0.38.x release, so no version in the accepted range has the fix.
- Arti 0.49.0 is the latest release, and Arti `main` has the same requirement. Arti issues [2916](https://gitlab.torproject.org/tpo/core/arti/-/work_items/2916) and [2827](https://gitlab.torproject.org/tpo/core/arti/-/work_items/2827) are open with no milestone.
- The `sysinfo` dependency of `tor-memquota` is not optional, and `tor-memquota` is a mandatory dependency of `tor-cell` and `tor-proto`. No cargo feature removes it.

## Decision

`native/rust/network/vendor/sysinfo` is the published `sysinfo` 0.38.4 with PR 1679 backported (three files), and `[patch.crates-io] sysinfo` points at it. `ripdpi-tor` is in the `ios-check` list. `vendor/sysinfo/README.ripdpi.md` records the archive hash and the exact change.

## Alternative: vendor tor-memquota and move it to sysinfo 0.40

Rejected. It changes the `sysinfo` release that the Android build runs, and `sysinfo` 0.40 changed public signatures. The backport changes Apple-only code, so the Linux and Android code stays the same as upstream 0.38.4.

## Alternative: keep ripdpi-tor out of the iOS gate

Rejected by the owner. The gate then says nothing about the Tor backend, and a later Arti error for iOS stays hidden behind the `sysinfo` error.

## Consequences

- The repository carries about 150 third-party files (1.4 MB) that it must not edit except for this backport. `cargo deny` advisories for `sysinfo` 0.38.4 still apply to the copy; fixes from later 0.38-incompatible releases do not arrive on their own.
- On iOS `Process::open_files` returns `None`. Arti does not call it; `tor-memquota` reads only the total memory.
- The gate proves `cargo check` for `aarch64-apple-ios`. It does not prove that the Tor backend links or runs on iOS.
- Revisit trigger: an Arti release that accepts `sysinfo` 0.40 or later. Then remove the vendored directory and the patch entry in the commit that moves to that Arti release.
