# RST-1796376195151323: Route engine OS calls through a platform port

## Objective

The crates in `dpi`, `runtime`, `tunnel`, and `diagnostics` reach socket options, `poll`, and OS error codes only through a port in `platform`, and the platform-port gate enforces the four groups.

## Ownership

This lane owns the port crate in `native/rust/crates/platform/` and the `libc` and `nix` call sites in `ripdpi-diagnostics-probes`, `ripdpi-proxy-runtime-desync-adapter`, `ripdpi-tunnel-core`, `ripdpi-desync-runtime`, `ripdpi-proxy-runtime-adapter`, `ripdpi-diagnostics-transport`, and `ripdpi-proxy-runtime`. `native/rust/Cargo.toml`, `Cargo.lock`, and `config/static/structure-enforced-scopes.txt` are serialized through the integrator.

## Execution

- [ ] RST-1796376236311784 Define the socket and OS port in the platform group #chore !high @item:RST-1796376195151323
- [ ] RST-1796376236910675 Migrate diagnostics-probes, proxy-runtime-desync-adapter, and tunnel-core #chore !high @item:RST-1796376195151323
- [ ] RST-1796376237437180 Migrate desync-runtime and proxy-runtime-adapter #chore !high @item:RST-1796376195151323
- [ ] RST-1796376237935045 Migrate diagnostics-transport and proxy-runtime #chore !high @item:RST-1796376195151323
- [ ] RST-1796376238538206 Enforce the platform-port gate for the four engine groups #chore !high @item:RST-1796376195151323

## Verification

For each crate: `cargo test -p <crate> --locked`, workspace clippy, and an `aarch64-linux-android` check. At the end: the platform-port gate in enforce mode, `just ci-gates`, JNI contract tests, and a device smoke run of proxy and VPN modes.
