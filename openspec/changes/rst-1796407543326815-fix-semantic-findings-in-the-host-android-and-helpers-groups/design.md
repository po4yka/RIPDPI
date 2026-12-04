## Context

Wave 3 of epic `EPC-1796024149053262`. Lane W2-4 (`RST-1796376283462360`) brought `host` to zero and enforced it; ADR 0026 records the proxy-telemetry decisions of that lane. The `android` and `helpers` findings sit at the JNI boundary and the uid-0 boundary, where the current layout is a documented convention.

## Goals / Non-Goals

- Goal: `android` and `helpers` at zero findings and in the semantic enforced list; `host` stays at zero with private telemetry counters.
- Non-goal: a change to `Java_*` symbols, JNI descriptors, Kotlin class names, or the root-helper protocol.
- Non-goal: a behavior change.

## Decisions

- `ripdpi-proxy-telemetry`: implement `RuntimeTelemetrySink` on `ProxyTelemetryState` and drop the forwarding `ProxyTelemetryObserver`, so the event methods own the counters and the counters become private without making the impl files children of `state`. Update `ripdpi-android-proxy-adapter` `lifecycle/start.rs`, `CompositeProxyTelemetrySink::new`, and `ripdpi-proxy-runtime` `tests/tor_remote_dns.rs` in the same series.
- `ripdpi-tunnel-android`: decide one JNI layout convention for all android crates under the jni-thin rule. Options to evaluate: (a) each `Java_*` export calls a method on one session owner type, so `session` shows one type; (b) the entry bodies live next to their exports and `session` keeps only the state. Record the decision in `docs/architecture/JNI_CONTRACT.md`. Review: `jni-bridge-verifier`.
- `ripdpi-root-helper`: one owner for each command takes the decoded request and the adopted fds, so routing and fd ownership are in one place at the uid-0 boundary. Options to evaluate: merge each `dispatch/*` adapter with its `handlers/*` handler, or one dispatcher that adopts fds and passes owned values to handlers. Review: `unsafe-code-auditor`.
- The wide-directory limit (15 members) conflicts with splitting a shallow module where the directory is already at the limit; `dispatch` and `handlers` are near it. Design a re-layout; do not move a module up a level.
- Rejected: a widened baseline or allowlist, a `pub use` shim, nesting a module into a neighbour, and a `misc` directory.

## Contracts and ownership

- One session owns `native/rust/crates/host/ripdpi-proxy-telemetry`, `native/rust/crates/android/`, and `native/rust/crates/helpers/ripdpi-root-helper`.
- JNI symbols, descriptors, and Kotlin names are fixed; the JNI contract tests and golden contracts guard them. `docs/architecture/JNI_CONTRACT.md` changes only with the layout decision.
- `native/rust/Cargo.toml`, `Cargo.lock`, and `config/static/semantic-enforced-scopes.txt` are serialized through the integrator.

## Risks / Trade-offs

- A JNI layout change across android crates touches every adapter; apply it to `ripdpi-tunnel-android` first and to the others only where the gate reports a finding.
- The root-helper runs as uid 0 and adopts raw fds; a double close or a leaked fd is a security defect. Keep each `// SAFETY:` hand-off in one place and audit it.
- The Gradle JNI tests and device runs are the only end-to-end check of the JNI layout.

## Migration Plan

Each crate lands as its own series with `check_structure_semantic.py`, workspace clippy, the workspace tests with the CI filter, the Android cross-check for 4 ABIs, the JNI contract tests, and `just ci-gates`. Rollback is a revert of the series. No data migration.
