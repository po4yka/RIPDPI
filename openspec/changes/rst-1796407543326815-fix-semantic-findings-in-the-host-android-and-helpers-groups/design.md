## Context

Wave 3 of epic `EPC-1796024149053262`. Lane W2-4 (`RST-1796376283462360`) brought `host` to zero and enforced it; ADR 0026 records the proxy-telemetry decisions of that lane. The `android` and `helpers` findings sit at the JNI boundary and the uid-0 boundary, where the current layout is a documented convention.

## Goals / Non-Goals

- Goal: `android` and `helpers` at zero findings and in the semantic enforced list; `host` stays at zero with private telemetry counters.
- Non-goal: a change to `Java_*` symbols, JNI descriptors, Kotlin class names, or the root-helper protocol.
- Non-goal: a behavior change.

## Decisions

- `ripdpi-proxy-telemetry`: `ProxyTelemetryState` implements `RuntimeTelemetrySink` in `src/state/sink.rs`; the event bodies are the trait methods, so no inherent method forwards to them. `events.rs` and `snapshot.rs` moved under `state`, so the fields of `ProxyTelemetryState` and `TelemetryStrings` are private to `state`. `ProxyTelemetryObserver`, `set_autolearn_state`, `mark_running`, and the other inherent event methods are gone; `CompositeProxyTelemetrySink::new` takes `Arc<ProxyTelemetryState>`. The adapter's text-only error path is `record_client_error(String)`, a distinct name, because `on_client_error` of the trait takes an `io::Error`. Call sites updated: `ripdpi-android-proxy-adapter` `lifecycle/start.rs` and `lifecycle/create.rs`, `ripdpi-proxy-runtime` `tests/tor_remote_dns.rs`. The trait's functions are not counted by the shallow-module check, so `state` with children shows only its owner API.
- `ripdpi-tunnel-android`, JNI layout convention: `entry.rs` holds every `Java_*` export and its panic sentinel; the facade calls the JNI marshalling bodies directly in leaf modules grouped by concern, and no module only re-exports bodies from its children. The relay, warp, and AmneziaWG crates already follow it (`lifecycle.rs`, `vpn_protect.rs`, `telemetry.rs`); tunnel-android now has `session.rs` (`Tun2SocksNativeBindings`, `TunForwardingEvidenceNativeBindings`) and `pcap.rs` (`PcapBridge`), plus `session_result.rs` for the `SessionError` to Java exception mapping and the shared entry outcome handling (which keeps `session.rs` inside its hotspot LoC budget) (the native-contracts adapter rule keeps `session.rs` to `*_entry` functions), in place of the `session/` facade over `entries.rs` and `pcap_entries.rs`. The entry/body split of `JNI_CONTRACT.md` is unchanged; its extension checklist now states the leaf-module rule and the table rows point at `src/session.rs`. Option (a), one session owner type with a method per export, still shows more than 7 functions of one thing; option (b), bodies next to the exports, would change the documented split in every android crate. Neither is needed. `Java_*` symbols, descriptors, and Kotlin names are unchanged.
- `ripdpi-root-helper`: `dispatch` is the one owner of command routing and descriptor ownership. `handle_connection` passes the received `OwnedFd` in and gets the reply `OwnedFd` back; `dispatch.rs` routes each command through `with_socket` (`TcpStream`/`UdpSocket` via the safe `From<OwnedFd>`), `routed`, or `without_fd`. The bodies moved from `handlers/*` into `dispatch/` as `fake_tcp.rs`, `fragmentation.rs`, `raw_send.rs`, `capabilities.rs`, `fragment_error.rs`, and `wait_bounds.rs` (7 members); the per-command `dispatch_*` adapters, `handlers/`, `fd_adoption.rs`, `close_received_fd`, and the `unsafe` `from_raw_fd` adoptions in dispatch, handlers, and `main` are gone. Each descriptor is closed once, on drop, on every rejection and error path, and the reply descriptor is the one the socket holds when the handler returns it, as before. The IPC wire format did not change.
- Comments that lost their rename source are in `docs/adr/0027-host-android-helpers-code-decisions.md`.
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
