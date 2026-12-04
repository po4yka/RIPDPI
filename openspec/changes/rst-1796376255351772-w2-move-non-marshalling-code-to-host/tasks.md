# RST-1796376255351772: Move non-marshalling code from JNI crates to host

## Objective

Each `android` crate holds only JNI entry points, conversions, and port adapters; the logic is in `host` crates without `jni`, and the thin-JNI gate enforces the `android` group.

## Ownership

This lane owns `native/rust/crates/android/` and the new crates in `native/rust/crates/host/`. `native/rust/Cargo.toml`, `Cargo.lock`, and `config/static/structure-enforced-scopes.txt` are serialized through the integrator.

## Execution

- [ ] RST-1796376276716456 Move the telemetry adapter to host #chore !high @item:RST-1796376255351772
- [ ] RST-1796376277363803 Move the fetch logic to a host crate #chore !high @item:RST-1796376255351772
- [ ] RST-1796376277902360 Move or merge the tunnel session, configuration, and pcap code #chore !high @item:RST-1796376255351772
- [ ] RST-1796376278445665 Move the support events, proxy quality sink, and relay logic #chore !high @item:RST-1796376255351772
- [ ] RST-1796376278998118 Enforce the thin-JNI gate for the android group #chore !high @item:RST-1796376255351772

## Verification

For each area: crate tests, workspace clippy, and an `aarch64-linux-android` check. At the end: the thin-JNI gate in enforce mode, JNI contract tests, golden contracts, `just ci-gates`, `jni-bridge-verifier` review, and a device smoke run.
