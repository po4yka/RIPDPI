# ripdpi-tunnel-android

**Artifact:** `cdylib` → `libripdpi-tunnel.so` (loaded via `System.loadLibrary("ripdpi-tunnel")`).

## Boundary owner (Kotlin)

`Tun2SocksNativeBindings` (in
`external/android-libraries/core/engine/src/main/kotlin/com/poyka/ripdpi/core/Tun2SocksTunnel.kt`), wrapped
by the coroutine-facing `Tun2SocksTunnel`. Used in **VPN mode only**: it runs
the TUN-to-SOCKS bridge behind `jniCreate` / `jniStart(handle, tunFd)` /
`jniStop` / `jniGetStats` / `jniGetIcmpIngressPackets` / `jniGetTelemetry` /
`jniDestroy`, plus flow-attribution, direct-DNS binder, and PCAP bridge exports.

## Rust crates it calls

`ripdpi-tunnel-session` (session lifecycle, config, telemetry, and PCAP
capture sets), `ripdpi-tunnel-core` (direct-DNS binder),
`ripdpi-flow-app-attribution`, `ripdpi-ffi-support`, and `android-support`.

## JNI handle / error / panic / lifecycle expectations

- `JNI_OnLoad` (`src/lib.rs`) calls `android_support::on_load("ripdpi-tunnel-native")`;
  `catch_unwind` → `JNI_ERR` on panic.
- `src/session_result.rs` maps each `SessionError` variant to its Java
  exception class.
- `jniStart(handle, tunFd)` duplicates the Android-owned TUN fd, spawns the
  tunnel worker, and waits for its bounded readiness barrier before returning;
  packet I/O remains on the worker thread. `jniStop` cancels via
  `CancellationToken` and joins the worker.
- Sessions are `jlong` handles; every export goes through `ffi_boundary`
  (`jstring`→null, `jlong`→0 sentinels).
- `libripdpi-tunnel.so` forwards to the selected local SOCKS egress. That egress may be the proxy engine, relay runtime, WARP, or AmneziaWG composition; it is not inherently tied to `libripdpi.so`.

## Plane

**Control-plane** at the JNI seam. The data plane (TUN packet pump) runs on the
native worker thread inside `ripdpi-tunnel-core` with no JNI on the hot path.

---
See [`JNI_CONTRACT.md`](../../../../../docs/architecture/JNI_CONTRACT.md) for the
boundary contract and
[`NATIVE_RUST.md`](../../../../../docs/architecture/NATIVE_RUST.md) for the crate
taxonomy.
