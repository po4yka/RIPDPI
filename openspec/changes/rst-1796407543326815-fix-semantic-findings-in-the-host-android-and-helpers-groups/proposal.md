# Change: Fix semantic findings in the host, android, and helpers groups

Task ID: `RST-1796407543326815`

## Why

Lane W2-4 (`RST-1796376283462360`) brought `host` to zero and left `android` and `helpers` at 0 `tangle`, 1 `shallow-module`, and 0 `field-leak` findings each on `0f6af0c071`. The fixes need redesigns, so the owner moved them to wave 3 of epic `EPC-1796024149053262` on 2026-12-04.

- `ripdpi-proxy-telemetry` (`host`): the `ProxyTelemetryState` counters are `pub(super)`, which is crate-wide, next to the owner event methods. Making them private needs the impl files to become children of `state`, and that trips `shallow-module` again (`crate::state` shows 36 of 45).
- `ripdpi-tunnel-android` (`android`): `crate::session` shows 12 of 16, the 12 `tunnel_*_entry` bodies behind the `Java_*` exports in `src/entry.rs`. `docs/architecture/JNI_CONTRACT.md` documents this entry and body split for all android adapters.
- `ripdpi-root-helper` (`helpers`): `crate::handlers` shows 13 of 25. Each command has a decode and fd-adoption adapter in `dispatch/*` (the `// SAFETY:` `OwnedFd::from_raw_fd` hand-off) and a handler in `handlers/*`.

## What Changes

- `ProxyTelemetryState` implements `RuntimeTelemetrySink`, its counters become private, and the forwarding `ProxyTelemetryObserver` is removed.
- The android crates get one JNI layout convention under the jni-thin rule, applied to `ripdpi-tunnel-android`.
- `ripdpi-root-helper` gets one owner for command routing and fd ownership at the uid-0 boundary.
- `android` and `helpers` are added to `config/static/semantic-enforced-scopes.txt`; `host` stays enforced.
- No behavior change.

## Capabilities

### New Capabilities

- `semantic-structure-host-android-helpers`: the `host`, `android`, and `helpers` groups have no `tangle`, `shallow-module`, or `field-leak` finding.

### Modified Capabilities

- None.

## Impact

- `native/rust/crates/host/ripdpi-proxy-telemetry` and its callers (`ripdpi-android-proxy-adapter` `lifecycle/start.rs`, `CompositeProxyTelemetrySink::new`, `ripdpi-proxy-runtime` `tests/tor_remote_dns.rs`); `native/rust/crates/android/`; `native/rust/crates/helpers/ripdpi-root-helper`.
- `Java_*` symbols, JNI descriptors, and Kotlin class names do not change. The root-helper IPC protocol does not change. `docs/architecture/JNI_CONTRACT.md` changes if the JNI layout convention changes.
