# RST-1796407543326815: Fix semantic findings in the host, android, and helpers groups

## Objective

The `android` and `helpers` groups have zero `tangle`, `shallow-module`, and `field-leak` findings and are in `config/static/semantic-enforced-scopes.txt`; `host` stays at zero with private telemetry counters. No JNI, uid-0, or behavior change.

## Ownership

One session owns `native/rust/crates/host/ripdpi-proxy-telemetry`, `native/rust/crates/android/`, and `native/rust/crates/helpers/ripdpi-root-helper`. `native/rust/Cargo.toml`, `Cargo.lock`, `docs/architecture/JNI_CONTRACT.md`, and the semantic enforced list are serialized through the integrator.

## Execution

- [ ] RST-1796407577518601 Make the ProxyTelemetryState counters private behind RuntimeTelemetrySink #chore @item:RST-1796407543326815
- [ ] RST-1796407578026779 Decide the android JNI layout and fix the tunnel-android session module #chore @item:RST-1796407543326815
- [ ] RST-1796407578535251 Give root-helper command routing and fd ownership one owner #chore @item:RST-1796407543326815

## Verification

For each crate: `check_structure_semantic.py`, workspace clippy with `-D warnings`, workspace tests with the CI filter, the Android cross-check for 4 ABIs, and `just ci-gates`. For the JNI layout: the Gradle JNI contract tests and golden contracts. Reviews: `jni-bridge-verifier` and `unsafe-code-auditor`. At the end: `check_structure_semantic.py --check` with `host`, `android`, and `helpers` enforced and a green nightly semantic job.
