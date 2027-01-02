# ripdpi-relay-android

**Artifact:** `cdylib` → `libripdpi-relay.so`.

## Boundary owner (Kotlin)

`RipDpiRelayNativeBindings` (in `external/android-libraries/core/engine/.../core/RipDpiRelay.kt`). It runs
the encrypted relay transports behind `jniCreate` / `jniStart` / `jniStop` /
`jniPollTelemetry` / `jniDestroy`, plus
`jniRegisterReadinessListener` / `jniUnregisterReadinessListener`. The relay runtime ships as its **own** `.so`,
separate from `libripdpi.so`.

## Rust crates it calls

`ripdpi-relay-telemetry` collects snapshots. `ripdpi-relay-session`
selects `ripdpi-relay-core` (shared relay backend and capability surface) or
`ripdpi-apps-script-core` (the Google Apps Script relay path), plus
`android-support`, `ripdpi-ssh`, `ripdpi-native-protect`, and `ripdpi-protect-registry` for the host-key probe and the JNI-backed `VpnService.protect` callback. `ripdpi-relay-core` in turn pulls the relay transport stack through `ripdpi-relay-tls-transports` and related crates, including VLESS/xHTTP, TUIC, Hysteria2, MASQUE, ShadowTLS, Shadowsocks, Trojan, AnyTLS, Tor, Mieru, SSH, and relay chaining.

## JNI handle / error / panic / lifecycle expectations

- `JNI_OnLoad` runs `lifecycle::jni_on_load_entry(vm)` under `catch_unwind`
  (→ `JNI_ERR` on panic).
- A relay session is a `jlong` handle; lifecycle is
  `create → start → stop → destroy`. `jniStart` returns an `Int` status
  (non-zero = failure); `jniPollTelemetry` returns a `jstring`.
- `jniRegisterVpnProtect` / `jniUnregisterVpnProtect` own the relay library's protect slot. Kotlin additionally carries `socketProtection=inactive|vpn_required` in the session JSON: proxy mode never requires the callback, while VPN mode fails closed if registration is absent or protection is rejected.
- Exports use `ripdpi_ffi_support::ffi_boundary` with the standard sentinels.

## Plane

**Control-plane** at the JNI seam. Relay transport (the data plane) runs natively
inside `libripdpi-relay.so`'s linked-in transport crates; transport failures must
surface as relay errors without ending the relay runtime. An unexpected exit of
the relay runtime stops the proxy or VPN service.

---
See [`JNI_CONTRACT.md`](../../../../../docs/architecture/JNI_CONTRACT.md) for the
boundary contract and
[`NATIVE_RUST.md`](../../../../../docs/architecture/NATIVE_RUST.md) for the crate
taxonomy.
