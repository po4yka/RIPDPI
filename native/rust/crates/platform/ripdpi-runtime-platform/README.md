# ripdpi-runtime-platform

## Responsibility

The platform port — the runtime's single window onto OS-level networking. It
does **not** implement privileged syscalls itself; those live in
`ripdpi-privileged-ops`, `ripdpi-native-protect`, and the
`ripdpi-root-helper-*` crates. What this crate adds is *adaptation*: a stable,
organized public surface, non-root / non-Linux fallbacks, and the
root-helper-vs-local dispatch every privileged operation needs.

## Module taxonomy

Each public module is one platform capability. It owns its private adapter
modules and hides their Linux/Android and non-Linux fallback variants behind
one interface:

| Module | Private children | Role |
| --- | --- | --- |
| `capability` | `capabilities`, `process` | TTL capability probes; process, thread, and signal helpers |
| `name_lookup` | — | host-name and interface-index lookup |
| `protect` | — | re-export of the `ripdpi-native-protect` port and the `ripdpi-protect-registry` callback registry |
| `raw_packet` | `experimental`, `fake_send`, `ip_fragmentation`, `ipv4_ids`, `retransmit` | fake-packet and IP-fragment emission, tier-3 raw IP, SYN-hide, and ICMP-wrapped UDP (`experimental`; each through the root helper or local), IPv4 ID allocation, seqovl capability |
| `socket` | `bpf_timestamp`, `original_destination`, `os_error`, `readiness`, `socket_options` | socket-option syscalls, TCP Fast Open state, `MSG_PEEK` reads, `poll` readiness and the nonblocking flag, and `OsError`: named outcomes of an `io::Error` in place of errno numbers |
| `tcp` | — | `TCP_INFO` introspection and receive-side TTL; re-exports the retransmit capability from `raw_packet` |
| `udp_error_queue` | — | bounded UDP ICMP feedback from the socket error queue |
| `vpn` | — | `VpnService.protect` dispatch (`protect_socket`) |

`root_helper` (the process-wide helper registry) and `root_helper_client` (the
IPC client) sit below the modules that choose between the privileged root
helper and a local path at call time.

## What must not be added here

- Policy, strategy, or adaptive *decision* logic — those are L3.
- Runtime composition / wiring — that is L4.
- `jni` / `android-support` — this crate defines the platform **port**; the
  Android adapters implement the JNI side. It must stay JNI-free.
- Privileged syscall implementations — those belong in `ripdpi-privileged-ops`
  (`src/raw_packet/tests.rs` asserts there is no local `platform/linux` tree).

## Dependencies

- **Upstream:** `ripdpi-capabilities`, `ripdpi-ipfrag`,
  `ripdpi-native-protect`, `ripdpi-packets`, `ripdpi-privileged-ops`,
  `ripdpi-protect-registry`, `ripdpi-root-helper-protocol`; plus `libc`, `nix`,
  `serde`, `serde_json`, `tracing`.
- **Downstream (10 direct consumers):** `ripdpi-proxy-runtime-adapter`,
  `ripdpi-proxy-runtime-desync-adapter`, `ripdpi-tunnel-session`,
  `ripdpi-tunnel-intercept`, `ripdpi-monitor-engine`,
  `ripdpi-diagnostics-candidates`, `ripdpi-ws-bootstrap`, the Android
  platform/fetch adapters, and `ripdpi-tunnel-core`.

## Public API stability

High fan-in platform surface — the `capability`, `raw_packet`, `socket`,
`tcp`, and `udp_error_queue` facade modules are consumed across runtime, tunnel, and
diagnostics. Treat signature changes as breaking. Every privileged path must
preserve the non-root fallback (see the non-root baseline in
[`RUNTIME_MODES.md`](../../../../../docs/architecture/RUNTIME_MODES.md)).

## Follow-ups

Boundary cleanups identified during the L5 module audit but intentionally
deferred — none is a safe mechanical change today:

- **`process` under the `capability` facade.** `detected_parallelism` and
  `install_shutdown_signal_handlers` are process/thread/signal primitives, not
  capability detection; they are surfaced through `capability` for historical
  reasons. Splitting them into a dedicated facade module is a public-path
  change (`capability::detected_parallelism` → `process::detected_parallelism`)
  and would need every downstream caller updated plus a compatibility
  re-export.
- **`root_helper_client` visibility.** `pub mod root_helper_client` remains a
  public API because downstream raw-packet requirement tests call
  `RootHelperClient::socket_path` across the crate boundary and the API
  snapshot records the module. Runtime-adaptation modules still reach live
  clients through the `root_helper` registry; narrowing visibility would need a
  replacement public diagnostic helper or a test-boundary move first.
- **OS-primitive sub-crate.** The dispatch-free adapter modules
  (`capability`, `name_lookup`, `socket`, `tcp`, `udp_error_queue`) could move to a dedicated
  `ripdpi-os-primitives` crate, leaving this crate as pure runtime adaptation.
  Not worth the churn at the current size.

---
Part of the RIPDPI native Rust workspace — see
[`docs/architecture/NATIVE_RUST.md`](../../../../../docs/architecture/NATIVE_RUST.md)
for the full crate taxonomy and dependency-direction policy.
