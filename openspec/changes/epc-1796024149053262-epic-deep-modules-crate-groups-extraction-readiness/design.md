## Context

Measured at `80f5320a2c`:

- 114 crates in `native/rust/crates/`, 349,000 production lines, longest dependency chain 15.
- Only the 13 Android crates reach `jni`. 76 crates contain no OS-specific code.
- Direct `libc::` paths outside the platform crates: `ripdpi-proxy-runtime` 100, `ripdpi-diagnostics-transport` 41, `ripdpi-failure-classifier` 26, `ripdpi-tunnel-core` 21.
- Directories with more than 15 members: 37 in Rust, 62 in Kotlin (largest 329), and `crates/` itself.
- Sibling module cycles, lower bound from a syntax scan: 57 in 36 Rust crates, 9 in Kotlin.
- `tangle`, `field-leak`, and `shallow-module` are not measured. They need resolved names.

## Goals / Non-Goals

- Goal: one group for each crate, one table of allowed edges, and structure gates with no exceptions.
- Goal: the network groups compile without the engine groups, and the JNI crates only marshal.
- Non-goal: a repository split, an AAR release, an Apple platform crate, or Rust profile import. Child tasks own these.
- Non-goal: a behavior change. `REQ-STRUCT-BEHAVIOR` applies to each step.

## Decisions

### Groups

The directory `native/rust/crates/<group>/<crate>` is the record of the group. The table is ordered: a group can depend only on groups above it, and only where the last column allows it.

| Group | Crates (package names without the `ripdpi-` prefix unless shown in full) | Allowed dependencies |
|---|---|---|
| `foundation` | packets, ipfrag, tls-profiles, socks5-core, session, session-limit, network-time, native-protect, subprocess-protect, ws-transport-port, failure-classifier | none |
| `dns` | dns-resolver, ech-dns, dns-morph | foundation |
| `protocols` | vless, xhttp, trojan, shadowtls, anytls, mieru, snell, ssh, shadowsocks, tor, hysteria2, tuic, masque, apps-script-core, ws-tunnel | foundation, dns |
| `wireguard` | warp-core, wireguard-ws | foundation |
| `relay` | relay-mux, relay-tls-transports, relay-core | foundation, protocols |
| `platform` | runtime-platform, privileged-ops, root-helper-protocol, capabilities | foundation |
| `dpi` | config, proxy-config, strategy-config, strategy-trait, strategy-core, strategy-http, strategy-ipv6, strategy-lua, strategy-udp, strategy-window, strategy-registry, desync, desync-runtime, protocol-detect, shared-priors | foundation, platform |
| `runtime` | runtime-api, runtime-policy, runtime-adaptive, runtime-strategy, runtime-services, runtime-decision-ports, runtime-decision-engine, proxy-runtime, proxy-runtime-adapter, proxy-runtime-desync-adapter, ws-bootstrap, runtime-dns-cache, telemetry, geo | foundation, dns, dpi, platform |
| `tunnel` | tunnel-core, tunnel-config, tunnel-intercept, tun-driver, flow-app-attribution, pcap | foundation, dns, dpi, platform, runtime |
| `diagnostics` | all `diagnostics-*` and `monitor-*` crates | foundation, dns, dpi, platform, runtime |
| `host` | quality, and the session crates that leave the JNI crates | all groups above |
| `android` | `android-support` and each crate with `android` in its name | all groups above |
| `helpers` | root-helper, naiveproxy, cloudflare-origin, webtunnel | foundation, protocols, platform |
| `dev` | `feature-contract-harness`, `golden-test-support`, `native-soak-support`, `quic-mtu-test-util`, `local-network-fixture`, `soundness-canaries`, bench, protocol-loopback, cli | any, as a development dependency only |

A script checked this table against `cargo metadata --locked`. Each group has 15 crates or fewer. One edge pair is against the table: `ripdpi-ech-dns` depends on `ripdpi-diagnostics-contracts` and `ripdpi-diagnostics-transport`. Step B removes it before the move.

Wave 2 decision (2026-12-04): `platform` moves above `dpi` so that the `dpi` crates can use the platform port. Wave 1 had `platform` depend on `dpi` only for `IpIdMode`, `TcpSegmentHint`, and the TCP flags; lane W2-2a moves the two types to `foundation/ripdpi-packets`, takes the flags from `foundation/ripdpi-ipfrag`, and changes the edge table in `native/rust/Cargo.toml`.

The network set is `foundation`, `dns`, `protocols`, `wireguard`, and `relay`. All other groups are the engine set.

Rejected alternative: keep one flat directory and record groups in workspace metadata. That gives two records for one fact and leaves `crates/` wider than 15.

### A crate needs a reason

A crate stays separate only if it has a different heavy dependency, a different platform, a different consumer set, or it is an artifact root or a port. A line budget is not a reason. Merge candidates for the group sessions: the five `strategy-*` crates with one consumer, `runtime-dns-cache`, `session-limit`, and `monitor-lane-adapter` (36 lines, it exists only to pass a direct-dependency rule). `tun-driver` stays: it is a port and the Apple host needs a second implementation.

### Gate definitions

- `wide-directory`: more than 15 members in a source directory under `native/rust/crates`, `app`, or `core`. `scripts/` enters the scope in the last wave.
- `module-cycle`: sibling Rust modules or sibling Kotlin packages that use each other in a circle. Use through a re-export counts at the home of the item.
- `tangle`: items that know each other in a circle across more than one module, or more than 7 items in one circle.
- `field-leak`: code outside a struct that writes to, borrows, indexes, or calls a method on a field of a struct that guards its fields. A read of a plain value is not a leak.
- `shallow-module`: a crate, or a module with child modules, that shows more than 7 functions to outside code and shows as many functions as it hides.
- `long-file` has no new gate. `check_file_loc_limits.py` owns file length and its baseline is empty.

The ideas come from the MIT-licensed `deslop-please` linter. The repository implements them itself and does not depend on that tool.

### Implementation

- Structural gates are Python scripts in `scripts/ci` with tests in `scripts/tests`, as the other gates.
- The Rust semantic gates read a `rust-analyzer scip` index. `rust-analyzer` is a pinned toolchain component. Step A verified the index: it gives references, enclosing items, and method calls, which is sufficient for `tangle` and `shallow-module`. It has no read or write role, so `field-leak` also reads the source tokens at each occurrence. The gate indexes the workspace one time for each run.
- Kotlin has `wide-directory` and `module-cycle` first. `field-leak` and `tangle` for Kotlin wait until the Rust gates are proven.
- Each gate has fixture variants: the same violation hidden by a moved `impl`, a re-export, a getter, or a new subdirectory. The gate must fail on each variant.

### Rollout without a baseline

A gate starts in report mode. One file lists the enforced scopes (a group or a Gradle module). A session adds its scope to the list in the commit that brings the scope to zero. The list holds no file names and no violation identifiers. When all scopes are in the list, the switch is removed and the gate enforces everywhere. Rejected alternative: a long-lived integration branch, because each other branch must then rebase across every move.

### Waves

- Wave 0: A report-mode gate and index check; B remove the `ech-dns` edge; C move the crates into groups; D probe an `aarch64-apple-ios` build. B then C are serial. A and D run in parallel with them.
- Wave 1: one session for each Rust group set and each Kotlin module: remove cycles and wide directories, merge crates, add the scope to the enforced list. The semantic gate is written in parallel.
- Wave 2: platform ports, the `host` group and thin JNI crates, semantic fixes for each group.
- Wave 3: `scripts/` layout, engine AAR by version, Apple platform (with socket protection that fails closed on a target without a protect callback). Child tasks with their own changes.

## Contracts and ownership

- Each writer has its own worktree and its own `CARGO_TARGET_DIR`. No writer uses `git stash`. The integrator merges one branch at a time.
- Step A owns new files only: `scripts/ci/check_structure.py`, its tests, and its fixtures.
- Step B owns `ripdpi-ech-dns`, and the minimum edit in `ripdpi-diagnostics-contracts`, `ripdpi-diagnostics-transport`, and the crate that receives the moved code.
- Step C is the only writer in `native/rust` while it runs. It owns the workspace `Cargo.toml`, `Cargo.lock`, the two layer scripts, `docs/architecture/NATIVE_RUST.md`, and the path entries in `config/static/architecture-health-baseline.json` and `ci/*-allowlist.toml`. It changes paths only: it adds and removes no entry.
- Step D writes no tracked file.
- After step C a group session owns its group directories. A session that adds or removes a crate edits the workspace `Cargo.toml` and `Cargo.lock`; the integrator rebases these one at a time.
- A Kotlin class that declares an `external fun` keeps its fully qualified name. So does a class whose name is in the manifest, in an R8 keep rule, or in stored data.
- A move of a Kotlin test class can rename a Roborazzi golden file. That follows `golden-bless-discipline.md` and needs approval.

## Risks / Trade-offs

- The scip index has no read or write role. `field-leak` needs a token reader on top of the index; `syn` is the fallback if the token reader is too weak.
- A wide directory can be "fixed" with empty subdirectories. Each session writes the before and after structure first, and review rejects a move that hides a violation.
- Each Rust worktree needs its own build directory of several gigabytes. The integrator checks free disk space before a wave starts and limits the number of sessions that build at one time.
- The cycle counts are lower bounds. The real gate can find more.
- The cost of step B is unknown until the code is read.

## Migration Plan

Step B and step C land on `main` in that order with the architecture gates green on the combined tree. Each later session rebases on `main`, runs the gates of its scope and `just ci-gates`, and lands alone. Rollback of a move is a revert of one commit. No schema version, JNI symbol, or stored data changes, so no data migration exists.
