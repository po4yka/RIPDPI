# ripdpi-protect-registry

`ripdpi-protect-registry` owns the process-global slot that holds the Android `VpnService.protect` callback. Each `.so` that links this crate has its own slot, driven by its own `jniRegisterVpnProtect` / `jniUnregisterVpnProtect` pair.

## Boundaries

- Only Android composition roots, `ripdpi-runtime-platform`, and their host-side consumers depend on this crate. The network groups (`foundation`, `dns`, `protocols`, `wireguard`, `relay`) cannot: the `platform` group is not in their dependency rows.
- Network code receives a `SocketProtectionPolicy` from `ripdpi-native-protect`. An Android root builds `VpnRequired(Arc::new(RegisteredProtector))`, which reads the slot on each call and fails closed with `NotConnected` when the slot is empty.
- `register_protect_callback_versioned` returns a `ProtectGeneration`; `unregister_protect_callback_if` clears the slot only when the generation still matches, so a late unregister from a superseded VPN session cannot clear the live callback. The token crosses JNI as a `jlong`; `0` is never issued. See `docs/architecture/JNI_CONTRACT.md` §8.
- `has_protect_callback` is the Mechanism A/B selector of `JNI_CONTRACT.md` §10, not a per-connection policy: a session can start or stop between the probe and the protect call.
- The slot recovers from lock poison, because each write is one complete assignment. Callbacks run on a snapshot, never under the registry lock.

## Checks

Run focused checks with `cargo test -p ripdpi-protect-registry --locked`.
