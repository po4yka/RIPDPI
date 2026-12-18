---
id: EPC-1796024149053262
title: Epic - Deep modules, crate groups, and extraction readiness
area: epic
priority: high
---

## Goal

Each native crate is in one group directory with one table of allowed group edges. Structure gates (`wide-directory`, `module-cycle`, `tangle`, `field-leak`, `shallow-module`) enforce deep modules with no baseline and no allowlist. The network groups compile without the engine groups, the JNI crates only marshal, and the engine groups use platform ports. This prepares a separate network repository, an engine AAR, and an iOS host.

## Why now

The workspace has 114 crates in one directory and a dependency chain 15 crates deep. The layer rules live in three places. Line budgets cause mechanical splits because no gate measures module depth. The iOS application needs the Rust logic without JNI and without direct Linux calls.

## Key decisions

The design, the group table, the gate definitions, and the rollout rule are in the change `design.md`. In short:

- The directory is the group. One table lists the allowed edges.
- The gates are implemented in this repository. The ideas come from the MIT-licensed `deslop-please` linter.
- No baseline and no allowlist. A gate reports first, then enforces one scope at a time until all scopes are enforced.
- Each fix starts from the intended structure, with the before and after written down. A move that only hides a violation is rejected.

## Ownership and serialized lanes

- Each writer has its own worktree and `CARGO_TARGET_DIR`. No writer uses `git stash`. The integrator merges one branch at a time.
- Step A: new files `scripts/ci/check_structure.py`, its tests, and its fixtures.
- Step B: `ripdpi-ech-dns`, and the minimum edit in `ripdpi-diagnostics-contracts`, `ripdpi-diagnostics-transport`, and the crate that receives the moved code.
- Step C: the only writer in `native/rust` while it runs. Serialized lane: workspace `Cargo.toml`, `Cargo.lock`, the two layer scripts, `docs/architecture/NATIVE_RUST.md`, and the path entries in the current baseline and allowlist files.
- Step D: no tracked file.
- Wave 1 and later: a session owns its group directories or its Gradle module. Crate additions and removals are rebased one at a time by the integrator.

## Acceptance criteria

- [ ] `REQ-STRUCT-GROUPS`, `REQ-STRUCT-NET-ENGINE`: the native architecture gate enforces the edge table with zero exceptions.
- [ ] `REQ-STRUCT-WIDE-DIR`, `REQ-STRUCT-CYCLES`: enforced for `native/rust/crates`, `app`, and `core`.
- [ ] `REQ-STRUCT-DEPTH`: enforced for all Rust groups.
- [ ] `REQ-STRUCT-NO-EXCEPTIONS`: the scope switch is removed.
- [ ] `REQ-STRUCT-JNI-THIN`, `REQ-STRUCT-PLATFORM-PORT`: enforced.
- [ ] `REQ-STRUCT-BEHAVIOR`: JNI contract tests, golden contracts, and device smoke pass on the final tree.

## Wave 0 results (2026-11-30)

- Step A (`f4651d2f35`, `4949c31564`): `scripts/ci/check_structure.py` in report mode, 54 tests. Counts at `62b6612a08`: 101 wide directories (39 Rust, 32 `app`, 30 `core`) and 71 sibling cycles (63 Rust in 34 crates, 8 Kotlin). The gate does not catch a cycle that is hidden by moving one module below its sibling.
- scip verdict: the `rust-analyzer` index has no read or write role. It is sufficient for `tangle` and `shallow-module`. `field-leak` also needs the source tokens at each occurrence. One whole-workspace index takes about 280 s and 6.8 GB of memory, so the gate must index one time for each run.
- Step B (`14ee4ec018`): `ripdpi-ech-dns` depends only on `ripdpi-dns-resolver` and `ripdpi-tls-profiles`. No production edge goes from the network groups to the engine groups.
- Step D (no commit): 96 of 99 probed crates pass `cargo check` for `aarch64-apple-ios`. `ripdpi-tor`, `ripdpi-relay-tls-transports`, and `ripdpi-relay-core` are blocked only by the third-party crate `sysinfo` 0.38.4, which arrives through `tor-memquota`. Test binaries link when `IPHONEOS_DEPLOYMENT_TARGET` is set for Rust and the C builds. Nothing was run on a device or a simulator. No workspace crate has an iOS `cfg` branch; iOS gets the non-Linux fallbacks, and the socket-protection fallback reports success without an action.

- Step C (`89640e13e4`, `afeb4945a4`, `e080a1fa73`): 114 crates are in 14 group directories. `[workspace.metadata.ripdpi.group-dependencies]` in `native/rust/Cargo.toml` is the table of allowed edges, and `check_native_architecture_contracts.py` enforces it with zero exceptions. The baseline and allowlist files changed in paths only. Not verified: a device or emulator run, the Linux-only lanes, and ABIs other than arm64-v8a. About 110 crate README files still carry an old `Layer: L0..L8` label; the group sessions remove it.

## Wave 1 lanes (2026-11-30)

Wave 1 removes sibling cycles and wide directories inside one lane. It merges no crates: a merge changes the manifests of consumers in other groups, so merges run later, one at a time. Report counts on the moved tree: 100 wide directories and 71 cycles.

First batch, each writer in its own worktree:

- `native/rust/crates/diagnostics/` (17 cycles, 5 wide directories).
- `native/rust/crates/runtime/` (9 cycles, 4 wide directories).
- `native/rust/network/crates/protocols/`, `relay/`, and `helpers/` (13 cycles, 9 wide directories).
- `core/service` (1 cycle, 2 wide directories; the largest holds 329 files).
- Gate lane: `scripts/ci/check_structure.py`, its tests, and the wiring in `justfile`, `lefthook.yml`, and `.github/workflows/`. This lane adds `tangle`, `shallow-module`, and `field-leak` in report mode.

Second batch: `dpi` with `platform`; `foundation` with `dns` and `wireguard`; `tunnel` with `android` and `dev`; `app`; `core/diagnostics` with `core/diagnostics-data` and `core/detection`; `core/data` with `core/engine` and `core/engine-api`.

Serialized files, resolved by the integrator on the combined tree: `config/static/structure-enforced-scopes.txt`, `config/comments/comment-ratchet-baseline.json`, `config/static/architecture-health-baseline.json`, the hotspot budget file, and `docs/tasks/`. A lane keeps its edits to these files in a separate last commit. A lane can change an import line in another lane's module when a moved item needs it, and nothing else there.

## Wave 1 first batch results (2026-11-30)

- `diagnostics` (22 findings), `protocols`, `relay`, and `helpers` (22 findings) are at zero and enforced. `runtime` is at one finding: `ripdpi-proxy-runtime/src/runtime/state` has 21 members, and its 13 other crates are enforced. The owner moved `state/` to wave 2; the options are in the runtime lane notes (own sub-contexts for `RuntimeState`, or move the functions that do not use `self` to `state::model`).
- The gate lane added `scripts/ci/check_structure_semantic.py` in report mode. Counts on `5d365e2543`: 23 `tangle`, 44 `shallow-module`, 59 `field-leak`. One index build takes about 300 s and 8 GB of memory, so the semantic gate is not in lefthook. On macOS the index does not read 45 Linux-only or Android-only files, 43 of them in `platform`.
- Combined tree after the merge: `cargo fmt`, `cargo check --workspace --all-targets`, and workspace clippy pass; 8535 workspace tests pass with the CI filter. `ripdpi-masque` `tests::h2_connect_to_a_silent_proxy_times_out` failed one time with `AddrInUse` under load: its `silent_proxy` helper binds UDP to the port number that the TCP listener got, and that helper is the same as on `main`. Three reruns passed.
- Not verified: Android cross-builds, device or emulator runs, the semantic CI job, and the Linux-only test lanes.

## Wave 1 second batch results (2026-12-01)

- `dpi`, `platform`, `foundation`, `dns`, `wireguard`, `tunnel`, `android`, and `dev` are at zero `module-cycle` and `wide-directory` findings and enforced. With the first batch, every Rust group is enforced except `runtime/ripdpi-proxy-runtime` (the `state/` directory, moved to wave 2).
- hyper 1.13.0 (`f3e6b3cb7a`) removed `Content-Length` from a parsed response that also has `Transfer-Encoding`, so the DoH and apps-script framing checks could not fire. The new `foundation/ripdpi-http1-framing` crate checks the raw head before hyper reads it, for manual DoH, the apps-script fronter, and the fetch adapter. The reqwest DoH path cannot be wrapped and stays open.
- `check_comment_ratchet.py` lost rename detection when a range changed more files than the git rename limit, and reported moved files as new comment lines. It now passes `-l0`.
- `core/service` is at zero findings and enforced. Its code now lives in the layered `com.poyka.ripdpi.service.*` tree; the manifest, WorkManager, and golden-test classes stay in `com.poyka.ripdpi.services`. `FlowOwnerResolution` moved with its JNI descriptor in `ripdpi-tunnel-android`. The layer split had raised the comment ratchet in 21 files (101 lines); those decisions moved to ADR 0021, and four cancel-safe KDoc blocks became `# Cancel safety` sections.
- Open from `core/service`: the architecture-health feature-spread rule names only `.../ripdpi/services/`; extending it to `.../ripdpi/service/` reports 12 findings. `app/src/main/baseline-prof.txt` and the Play Store `source-capture.json` name old paths and need regeneration on a device. The moved `FlowOwnerResolution` JNI call was not run on a device or emulator.
- Combined tree: Python gates, `just ci-gates`, workspace `cargo check` and clippy, fuzz check, an `aarch64-linux-android` check of the `android`, `platform`, and `tunnel` crates, 8539 workspace tests, and the `core/service`, `core/engine`, and `app` Gradle unit tests with `staticAnalysis` and lint passed. The Gradle run included `core/service`. Not verified: device or emulator runs.

## Wave 1 Kotlin core modules (2026-12-02)

- `core/data` (with `model`, `settings`, `runtime-state`, `catalog`), `core/engine`, `core/engine-api`, `core/pcap-export`, `core/diagnostics`, `core/diagnostics-data`, and `core/detection` are at zero findings and enforced. ADR 0022 holds the 273 comment lines that the `core/data` file splits removed. Room entities, DAOs, and migrations of `core/diagnostics-data` moved to `data.diagnostics.schema`; `DiagnosticsDatabase` keeps its name, every entity sets `tableName`, and the exported schema files did not change.
- Merge on top of main: eight main commits had changed files that the lanes moved. The merge carried those edits to the new paths. The TLS matrix models from main now share `model.probe.tls` with the TLS hop comparison models. R8 on the branch and on main keeps the same 19,631 classes; the only change is that `DiagnosticsScanWorkflow.BackgroundAutoPersistRejectionReason` is now a top-level class.
- Checks on the final tree: all 57 debug Kotlin compile tasks, the unit tests of every changed module and `:app` (one run had `PluggableTransportReachabilityProbeTest.frontBeyondTargetLimitDoesNotOpenNetworkConnection` fail under load; the test and the probe are unchanged from main apart from the package, and the test passed alone three times and in the previous full run), `staticAnalysis`, lint, `just ci-gates`, and the structure, ratchet, and diagnostics boundary gates. Not verified: device or emulator runs, and the `xrayLinked` variant.
- Open: only `app` has structure findings (32 wide directories, 4 cycles).

## Wave 1 app module (2026-12-03)

- `app` is at zero findings and enforced (17 lane commits plus one commit that places the files main added during the lane). The lane rebased onto main twice; main's CIDR whitelist files, which the lane had moved, are deleted as on main. ADR 0023 records the app decisions.
- The screenshot test classes moved into feature packages, and their Roborazzi goldens moved with them: 363 renames with identical bytes, 447 PNG files before and after, no record or bless task. The owner approved this on 2026-12-02.
- Checks at the lane tip: nine debug Kotlin compile tasks, `verifyRoborazziGithubDebug` with no new or changed image, `:app:lintGithubDebug`, the structure, architecture-health, file LoC, and comment ratchet gates, `just ci-gates`, and R8 seeds equal to main (19,690 classes after package normalization). `:app:testGithubDebugUnitTest` has 3 failures and `staticAnalysis` 2 failed tasks; the lane ran each on main `a17a5d6418` and they fail there too (`UiModelStabilityContractTest`, `TerminologyCanonTest`, `AdvancedSettingsSectionsTest`, `verifyAppEngineBoundary`, `:core:service:detekt`). Not verified: device or emulator runs.
- Follow-up CIC-1796280420046833: the moved `app` and `core/service` files are outside the feature-spread rule until it lands.
- With this merge every Kotlin module and every Rust group is enforced, except `ripdpi-proxy-runtime/src/runtime/state` (wave 2).

## Wave 2 lanes (2026-12-04)

Counts at `19ef7e665c`. The structure gate reports one `wide-directory` and one `module-cycle`, both in `runtime/ripdpi-proxy-runtime`.

Inputs:

- `proxy-runtime/src/runtime/state` has 21 members. `state.rs` has 986 lines, and `RuntimeState` has about 45 fields. The behavior files (`desync`, `handshake`, `listener`, `udp`, `relay`, `silent_retries`, `warmup`) are parts of the one object. `state/routing.rs` and `runtime/routing/` use the same name for two concepts. The cycle: `state/warmup/recheck.rs` calls `routing::connect_target_candidates_with_policy`, and each `routing/*` module uses `RuntimeState`.
- Production lines in files without JNI types in the `android` group: about 9,900. `tunnel-android` 3698 (`pcap.rs` 868 and `session/pcap.rs` 562, next to the `tunnel/ripdpi-pcap` crate), `android-fetch-adapter` 1818, `android-telemetry-adapter` 1551 (no `jni` dependency), `android-support` 1444, `android-proxy-adapter` 556, `relay-android` 456.
- Lines with `libc::` or `nix::` in `src`, tests included: `proxy-runtime` 61, `diagnostics-transport` 32, `desync-runtime` 24, `proxy-runtime-adapter` 19, `tunnel-core` 18, `proxy-runtime-desync-adapter` 5, `diagnostics-probes` 1. Most are errno comparisons, `setsockopt`/`getsockopt`, and `poll`.
- `platform` depends on `dpi` only for `IpIdMode`, `TcpSegmentHint`, and the TCP flag constants, which `ripdpi-ipfrag` already defines. Because of this edge, a port in `platform` cannot serve `dpi`.

Decisions (owner, 2026-12-04):

- `platform` moves above `dpi` in the edge table.
- The fail-closed socket protection on targets without a protect callback moves to wave 3.
- `REQ-STRUCT-JNI-THIN` and `REQ-STRUCT-PLATFORM-PORT` use the W2-0 rules below. The rule checks `[dependencies]` only, so `dev-dependencies` can keep `libc` and `nix`.
- The semantic gate runs each night in CI, not on each pull request.
- CIC-1796280420046833 stays a separate task outside the wave 2 lanes.

Lanes:

- W2-0, gate lane, first. Report mode for `REQ-STRUCT-PLATFORM-PORT` (no `libc` or `nix` in `[dependencies]` of the `dpi`, `runtime`, `tunnel`, and `diagnostics` crates) and `REQ-STRUCT-JNI-THIN` (no `jni` dependency in `host` and the groups above it; each production module of an `android` crate uses `jni` types or holds only port `impl` blocks and `From`/`TryFrom` conversions). Both are in `check_structure_boundary.py` with its own `boundary-enforced-scopes.txt`. The semantic report adds counts for each group and runs in a nightly CI job.
- W2-1, `proxy-runtime` state. `RuntimeState` is split into sub-contexts with private fields (listener and handshake, desync, UDP, relay and WS, limits, telemetry and control). Each behavior module owns its sub-context, and `RuntimeState` composes them. `warmup` moves next to `routing`, which removes the cycle. `state/routing.rs` gets one name or merges into its owner. The lane writes the before and after structure first.
- W2-2a, edge table. `IpIdMode` and `TcpSegmentHint` move to `foundation/ripdpi-packets`; the platform crates take the TCP flags from `foundation/ripdpi-ipfrag`. The table becomes `platform = ["foundation"]` and `dpi = ["foundation", "platform"]`; the other rows do not change.
- W2-2b, platform port, after W2-2a. A socket and OS port in `platform`: socket options, `poll`, and `io::Error` classification in place of `libc::E*` comparisons. Order: `diagnostics-probes`, `proxy-runtime-desync-adapter`, `tunnel-core`, `desync-runtime`, `proxy-runtime-adapter`, `diagnostics-transport`, `proxy-runtime`. Review: `unsafe-code-auditor`.
- W2-3, `host` group and thin JNI crates. `android-telemetry-adapter` moves to `host`. The fetch logic moves to a `host` crate. The tunnel session, configuration, and pcap code move to `host`; the lane first checks whether `pcap.rs` repeats `tunnel/ripdpi-pcap`, and merges if it does. Then `android-support` (events and tracing), `android-proxy-adapter` (`quality_sink`), and `relay-android`. `Java_*` symbols, JNI descriptors, and Kotlin class names do not change. Review: `jni-bridge-verifier`. Checks: JNI contract tests and golden contracts.
- W2-4, semantic findings for each group, after W2-1 to W2-3. A fresh index gives the counts for each group; each group owner fixes its findings and adds its scope to the enforced list.

Order: W2-0 and W2-2a first; then W2-1, W2-2b, and W2-3 in parallel worktrees, with `Cargo.toml` and `Cargo.lock` merged by the integrator one branch at a time; then W2-4.

## Wave 2 gate lane results (2026-12-04)

- `scripts/ci/check_structure_boundary.py` reports `platform-port` and `jni-thin`; lefthook, `just ci-gates`, and the CI structure step run it with `--check`. Each structure report reads its own `config/static/<report>-enforced-scopes.txt`; the boundary and semantic lists start empty.
- Counts on `dc1964cacb`: 8 `platform-port` findings in the 7 crates of lane W2-2b (`ripdpi-proxy-runtime-adapter` has `libc` and `nix`). 76 `jni-thin` modules: `ripdpi-tunnel-android` 28, `ripdpi-android-fetch-adapter` 21, `ripdpi-android-telemetry-adapter` 12, `android-support` 7, two each in `ripdpi-android-platform-adapter`, `ripdpi-android-proxy-adapter`, and `ripdpi-relay-android`, one each in `ripdpi-android-bridge-support` and `ripdpi-android-diagnostics-adapter`.
- Semantic counts on `dc1964cacb` (Linux index), `tangle`/`shallow-module`/`field-leak`: `android` 1/3/14, `dev` 0/0/1, `diagnostics` 5/8/4, `dns` 3/2/0, `dpi` 1/7/7, `foundation` 0/5/0, `helpers` 0/1/1, `platform` 0/1/0, `protocols` 2/0/6, `relay` 2/1/5, `runtime` 3/12/19, `tunnel` 3/4/9, `wireguard` 0/0/5; total 20/44/71.
- The `structure-semantic` CI job runs only in the `23 3 * * *` schedule, with `--check`.
- Not verified: a manual run of the nightly workflow.

## Wave 2 W2-4 results (2026-12-04)

- Counts on `0f6af0c071` (Linux index), `tangle`/`shallow-module`/`field-leak`: total 20/46/75 → 3/37/20. `runtime` 2/11/18, `tunnel` 0/2/2, `dpi` 1/7/0, `platform` 0/1/0, `diagnostics` 0/8/0, `foundation` 0/5/0, `dns` 0/1/0, `android` 0/1/0, `helpers` 0/1/0. `dev`, `host`, `protocols`, `relay`, and `wireguard` are at zero and enforced.
- The lanes recorded their decisions in ADR 0025 (tunnel-core stats) and ADR 0026 (proxy telemetry).
- Owner decision (2026-12-04): the remaining findings need redesigns and move to wave 3; W2-4 (RST-1796376283462360) closes partially.
- Checks on the integrated trees: workspace clippy with `-D warnings`, `just ci-gates`, `check_structure_semantic.py --check` with the five groups enforced, the Android cross-check for 4 ABIs, and the per-crate cargo tests. The only test failures need IPv6 or raw sockets and also fail on the base commit.
- Not verified: the IPv6-only tests in this container, the Gradle JNI tests, and device or emulator runs.

## Child tasks

Wave 0 runs as the execution steps of this epic. Wave 1 and later tasks are created when wave 0 lands and its reports give the real counts.

Wave 2 (created 2026-12-04):

- W2-0: CIC-1796376194545083, platform-port and thin-JNI gates, semantic counts for each group, nightly job.
- W2-1: RST-1796376194777347, `RuntimeState` sub-contexts and the routing and state cycle.
- W2-2a: RST-1796376194966566, `platform` above `dpi`.
- W2-2b: RST-1796376195151323, platform port; blocked by W2-2a.
- W2-3: RST-1796376255351772, thin JNI crates and the `host` group.
- W2-4: RST-1796376283462360, semantic findings for each group; blocked by W2-0, W2-1, W2-2b, and W2-3.
- Separate task, not a wave 2 lane: CIC-1796280420046833.

Wave 3 (created 2026-12-04):

- The fail-closed socket protection on targets without a protect callback (owner decision, wave 2 lanes).
- RST-1796407335377565, semantic findings in `runtime`.
- RST-1796407413965236, semantic findings in `tunnel` and `platform`.
- RST-1796407446172123, semantic findings in `dpi` configuration and desync runtime.
- RST-1796407475082009, narrower `foundation` and `dns` shared APIs.
- RST-1796407513903195, semantic findings in `diagnostics`.
- RST-1796407543326815, semantic findings in `host`, `android`, and `helpers`.

## Dependencies

None.

## Remaining steps

- [ ] Enforce wide-directory and module-cycle in every Rust group
- [ ] Enforce wide-directory and module-cycle in every Kotlin module
- [ ] Add the Rust semantic gate and enforce it in every Rust group
- [ ] Move session logic from the JNI crates to the host group
- [ ] Remove direct libc and nix calls from the engine groups
- [ ] Remove the scope switch and verify contracts on the final tree

## Spec changes on completion

Apply these to `docs/specs/` in the commit that finishes the task.

### `docs/specs/deep-module-structure.md`

##### Purpose

Keep the Rust workspace and the Kotlin modules as deep modules with narrow interfaces, with group boundaries that let the network code move to a separate repository and an iOS host.

##### ADDED Requirements

###### Requirement: REQ-STRUCT-GROUPS — Crate groups and allowed edges

Each workspace crate MUST be in exactly one group directory under `native/rust/crates/`. A production dependency between two groups MUST be in the single table of allowed group edges. The gate MUST fail on an edge that is not in the table.

####### Scenario: Forbidden group edge

- **WHEN** a crate in `dns` adds a production dependency on a crate in `diagnostics`
- **THEN** the native architecture gate fails and names the two crates

###### Requirement: REQ-STRUCT-NET-ENGINE — Network groups do not use engine groups

The groups `foundation`, `dns`, `protocols`, `wireguard`, and `relay` MUST NOT have a production dependency on a crate in another group, except on each other in the allowed direction.

####### Scenario: Network crate uses an engine crate

- **WHEN** a crate in `relay` adds a production dependency on a crate in `runtime`
- **THEN** the gate fails

###### Requirement: REQ-STRUCT-WIDE-DIR — Directory width

A source directory in scope MUST contain no more than 15 members. A member is a source file or a subdirectory that contains source files. Test code counts.

####### Scenario: Directory with too many members

- **WHEN** a source directory in an enforced scope has 16 members
- **THEN** the structure gate fails and prints the directory and the count

###### Requirement: REQ-STRUCT-CYCLES — No sibling cycles

Sibling Rust modules in one crate MUST NOT use each other in a circle. Sibling Kotlin packages in one Gradle module MUST NOT import each other in a circle.

####### Scenario: Two sibling modules use each other

- **WHEN** module `a` names an item of sibling module `b` and `b` names an item of `a`
- **THEN** the structure gate fails and prints the members of the circle

####### Scenario: Cycle hidden by a re-export

- **WHEN** the same two modules reach each other through a re-export in the parent module
- **THEN** the structure gate still fails

###### Requirement: REQ-STRUCT-DEPTH — Deep Rust modules

For Rust code in an enforced scope, the gate MUST fail on a `tangle`, a `field-leak`, and a `shallow-module`, as `design.md` defines them.

####### Scenario: Field used outside its type

- **WHEN** code outside a struct writes to, indexes, or calls a method on a field that the struct guards, directly or through a getter
- **THEN** the structure gate fails and prints the field and each use

###### Requirement: REQ-STRUCT-NO-EXCEPTIONS — No baseline and no allowlist

The structure gates MUST NOT read a baseline file or an allowlist file. A scope is either enforced or reported. When the epic closes, all scopes MUST be enforced and the scope switch MUST be removed.

####### Scenario: Attempt to record an exception

- **WHEN** a change adds a file or an option that exempts one violation from a structure gate
- **THEN** the gate self-test fails

###### Requirement: REQ-STRUCT-JNI-THIN — JNI crates only marshal

A crate in the `android` group MUST contain only JNI entry points, type conversion, and Android adapters for ports. Session state, protocol logic, and configuration logic MUST be in a crate that does not depend on `jni`.

####### Scenario: Session logic in a JNI crate

- **WHEN** a crate in `android` defines a session state machine
- **THEN** review rejects the change and the logic moves to the `host` group

###### Requirement: REQ-STRUCT-PLATFORM-PORT — Engine groups use platform ports

Production code in the groups `dpi`, `runtime`, `tunnel`, and `diagnostics` MUST NOT call `libc` or `nix` directly. It MUST use a port that the `platform` group owns.

####### Scenario: Direct OS call in an engine crate

- **WHEN** production code in `runtime` contains a `libc::` path
- **THEN** the gate fails and names the file

###### Requirement: REQ-STRUCT-BEHAVIOR — Behavior and contracts stay the same

The structure work MUST NOT change JNI symbol names, wire formats, storage schemas, or user-visible behavior.

####### Scenario: Kotlin class with a native method

- **WHEN** a Kotlin class that declares an `external fun` is in a package that the work reorganizes
- **THEN** the class keeps its fully qualified name, or the Rust export changes in the same commit and the JNI contract tests pass
