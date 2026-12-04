## Context

Lane W2-3 of epic `EPC-1796024149053262`. The `host` group exists and holds `ripdpi-quality`. The table allows `host` to depend on every group except `android`, `helpers`, and `dev`. The gate comes from `CIC-1796376194545083`.

## Goals / Non-Goals

- Goal: the thin-JNI scope enforced for all `android` crates.
- Non-goal: a new JNI API, an Apple host crate, or a behavior change.

## Decisions

- `ripdpi-android-telemetry-adapter` has no `jni` dependency, so it moves to `host` with a name without `android`.
- The fetch logic (`http`, `native_ech`, `dns`) moves to one `host` crate.
- The tunnel session, configuration, and pcap code move to `host`. First the lane compares `pcap.rs` and `session/pcap.rs` with `tunnel/ripdpi-pcap`. If they repeat it, they merge into it instead of moving.
- Then `android-support` (events and tracing; the Android logger stays), `ripdpi-android-proxy-adapter` (`quality_sink`), and `ripdpi-relay-android`.
- A new `host` crate needs a reason from the design rule "a crate needs a reason": a different consumer set from the JNI crate. The `host` group stays at 15 crates or fewer.
- Rejected: `pub use` re-exports in the JNI crates for the moved items.

## Contracts and ownership

- The lane owns `native/rust/crates/android/` and the new `host` crates. `Cargo.toml` and `Cargo.lock` are serialized through the integrator.
- The JNI contract in `docs/architecture/JNI_CONTRACT.md` does not change. Review with `jni-bridge-verifier`.

## Risks / Trade-offs

- A move can change panic or thread-attach paths at the boundary. The JNI tests and `jni-bridge-verifier` check this.
- The moved code was not run on an emulator or device by the earlier waves. A device smoke run is required.

## Migration Plan

One commit for each moved area. Each commit runs the crate tests, the six Android JNI tests, and an `aarch64-linux-android` check. The last commit enforces the thin-JNI scope. Rollback is a revert of one commit. No data migration.
