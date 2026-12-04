# ripdpi-tunnel-core

`ripdpi-tunnel-core` owns the TUN-to-SOCKS runtime loop and composes tunnel config, TUN driver I/O, DNS, SOCKS, interception, and platform primitives.

## Dependencies

- **Upstream:** `ripdpi-tunnel-config`, `ripdpi-tunnel-intercept`, `ripdpi-flow-app-attribution`, `ripdpi-tun-driver`, `ripdpi-dns-resolver`, `ripdpi-runtime-platform`, `ripdpi-privileged-ops`, `ripdpi-socks5-core`, `ripdpi-packets`, `ripdpi-geo`.
- **Downstream:** `ripdpi-tunnel-session` and `ripdpi-tunnel-android`.

## Boundaries

- Tunnel runtime orchestration belongs here.
- The tunnel session lifecycle stays in `ripdpi-tunnel-session`; Android JNI stays in `ripdpi-tunnel-android` and the Kotlin service code.

## Checks

Run focused checks with `cargo test -p ripdpi-tunnel-core`.
