# AGENTS.md -- RIPDPI

## Project

RIPDPI is an offline-first Android network-path diagnostics and performance toolkit. Jetpack Compose provides the UI, Android services own VPN/proxy lifecycles, and repository-owned Rust modules implement the native data plane, diagnostics, relays, tunnels, and JNI adapters.

## Product principle

The standard is Linear's website or Apple Notes: a simple purpose, a simple architecture, a simple design, and a simple implementation.

Three people open every screen and every module: the user (UX), the developer who reads the code (DX), and the agent that edits it next (AX). A change must serve all three. A change that helps one by taking from another is not finished. "Simple" never means "broken": existing behavior, contracts, and gates stay intact.

- UX: cut taglines, helper text, and secondary labels. Remove any label that only explains the layout. If a screen needs a caption to make sense, the screen is broken: fix the layout, then delete the caption. Text that carries content, state, errors, consequences, or required disclosures stays; [DESIGN.md](DESIGN.md#product-principle) defines the boundary.
- DX: one name and one owner for each concept, no layer that only forwards calls, and code that a new reader can follow without a guide.
- AX: one source of truth for each fact, so an agent finds it with one search and does not edit a copy that disagrees.
- Removing UI text is a full change: delete the string from every locale in the same commit, keep the element's accessible name, and expect Roborazzi baseline changes, which need approval under `golden-bless-discipline.md`.

## Source of truth

- At task start and when you switch checkouts, run `just checkout-doctor` to discover the actual checkout root, branch, Git directories, worktree problems, and Rust-skill submodule state. Use its current paths instead of remembered checkout names. It is read-only; exit 1 means inspect the reported issue before proceeding. For a Git directory without a justfile, invoke `scripts/checkout_doctor.py` from an available checkout with the directory as its argument (`--json` lists every worktree).
- To locate guidance for a build, runtime, contract, UI, testing, release, or harness task, use the [task-based documentation index](docs/README.md#find-docs-by-task).
- For cross-module or architecture work, start at `docs/architecture/ARCHITECTURE.md` and follow its links (`NATIVE_RUST.md`, `JNI_CONTRACT.md`, `CONFIG_CONTRACTS.md`, `DIAGNOSTICS_ARCHITECTURE.md`, `FEATURE_EXTENSION_GUIDE.md`) as the change requires.
- Derive protocol and relay claims from current Kotlin/Rust registries, schemas, tests, and crate existence. Old plans, README prose, and rollout notes are not authoritative when code disagrees.
- Native build properties come from `gradle.properties`; dependency versions come from `gradle/libs.versions.toml`; Rust membership and dependencies come from `native/rust/Cargo.toml` and `cargo metadata --locked`.
- Generated artifacts and reports are regenerated through their owning task or script, never hand-edited.

## Setup

Requirements: JDK 21 (the Gradle daemon toolchain in `gradle/gradle-daemon-jvm.properties`; the code still targets Java 17 bytecode), the Android SDK level declared by `ripdpi.compileSdk` in `gradle.properties`, Android NDK `30.0.16248370`, the pinned Rust toolchain with Android targets, `just`, `lefthook`, and Android CLI 1.0+ (`android`). Install Android packages with slash notation such as `ndk/30.0.16248370` and `platforms/android-<compileSdk>`.

The Android build invokes the `ripdpi.android.rust-native` convention plugin from `:core:engine`, which builds the native workspace under `native/rust/`. Local non-release builds default to the host ABI; CI and releases build the full ABI set. For Gradle, KSP, sccache, worktree, and parallel-build tuning, see `docs/contributor/build-performance.md`.

## Build, test, and verification

`testDebugUnitTest` covers the library modules only; `:app` is flavored, so its unit tests run through `:app:testGithubDebugUnitTest`.

```bash
./gradlew assembleDebug
./gradlew assembleRelease
./gradlew testDebugUnitTest
./gradlew :app:testGithubDebugUnitTest
./gradlew :core:data:testDebugUnitTest
./gradlew staticAnalysis
./gradlew createModuleGraph
./gradlew :app:ciDevicesGroupGithubDebugAndroidTest
```

Use `just` recipes where they mirror CI. For Rust commands, pass `--locked` whenever Cargo resolves the workspace (for example `cargo test -p <crate> --locked` from `native/rust/`).

Local builds, unit tests, lint, formatting, and Cargo checks use disposable outputs and no production access; fix the failures your change causes.

For local emulator tests, UI inspection, screenshots, or acceptance, use the command-scoped pool lease in [Local Android emulator pool](docs/contributor/android-emulator-pool.md). Reuse a compatible idle slot; hold its lock through all device operations. Temporary AVDs need a test-specific reason and owner cleanup. Use the documented cleanup command for authorized removal of idle devices. Preserve active, foreign, and Gradle managed devices. The detached `scripts/ci/start-android-emulator.sh --fresh` launcher is restricted to isolated CI runners.

For explicitly authorized physical transport acceptance, use the direct adapter's exact serial, private LAN addresses, device lock, and fresh-install ownership receipt described in [local acceptance](test-lab/acceptance/README.md#owned-physical-transport-runs). Refuse unrelated installed applications before mutation. Loopback control forwarding cannot serve as evidence for a reachable direct-bypass sentinel. Keep installation receipts private and report local-device evidence separately from external-network coverage.

Match verification to risk. For a local change, run the narrowest gate that exercises it (the module's unit tests, `cargo test -p <crate> --locked`). Widen to `staticAnalysis`, workspace-wide Rust checks, or device tests when the change crosses modules, touches a JNI/protobuf/wire/storage contract, service lifecycle, or build logic, or when the user asks for a specific gate. Run the exact gate the user requests and report its actual result; a blocked or skipped gate is reported as such, never replaced by a weaker claim. Batch related edits, then validate once. A passing check stays valid until its inputs change: rerun it only after a relevant edit, a rebase that brings new commits, or a new failure. Clean or force-rerun Gradle or Cargo outputs only after you observe a stale-output failure. The pre-commit hooks lint only the staged crates, and CI runs the workspace-wide gates. Run `just ci-gates` before you integrate a change that touches Kotlin, Rust, strings, routes, or contracts: it runs the offline CI source gates (architecture health with `--check`, LoC and hotspot budgets, API snapshots, contracts, locale and translation exports) that lefthook skips.

Work is done when the requested change is implemented, its relevant gate passes (or its failure is reported with output), and any finished atomic unit is committed on the job branch. Then stop: do not widen the gate or add tests, reviews, or cleanup that this file does not require. Report what you did not check and any remaining risk.

## Non-negotiable project rules

- Never extend detekt, lint, LoC, or architecture-health baselines to hide a regression. Fix the underlying violation. Golden and performance baselines follow their explicit approval workflows and are not covered by this blanket prohibition.
- The app must work fully on non-rooted devices. Root-only features are opt-in behind `root_mode_enabled` and degrade gracefully when root is unavailable.
- Do not add a required backend service. Product features work offline and locally; external data is bundled or fetched from static user-visible sources, and user data leaves the device only through explicit export or the opt-in anonymous field report (`field_report_enabled`, off by default; reports go only through the active tunnel, and its network-hint request goes directly to the subscription's report host).
- Define verifiable success criteria (the test, gate, or artifact that will prove the change) before implementing. Reproduce a defect before fixing it; when no existing test catches it, keep the reproduction as its regression test. Surface undocumented JNI, protobuf, schema, activation, or migration contracts instead of guessing them.
- Add a test only for a behavior or regression that existing tests miss. Search the owning module's tests first and extend one when it fits; put the test in the module that owns the code. Assert observable results against independently derived values, not a copy of the implementation or a fake's recorded calls. Assert source text only for a repository-wide rule that no behavior test can reach (a forbidden API, a single owner, a layering boundary), never for local names or code shape. Temporary assertions and smoke scripts follow the same rule and are removed or turned into tests before commit. Do not add a production seam only to test trivial wiring.
- Removing quality gates, custom detekt rules, lint checks, or security enforcement is out of scope unless the user explicitly requests it.
- Never edit compiled `.so` files or generated JNI outputs. Change their Rust/Kotlin sources and rebuild.

## Change discipline

Load the `ponytail` skill at the start of every task that writes, fixes, or refactors code, and follow it at the `full` level unless the user picks another. It decides how little to build; this file decides what must be verified, so required tests, gates, contracts, and safety rules stay in scope. Use `ponytail-review` for a lean-code review of a diff and `ponytail-audit` for a whole-repository audit; neither replaces a required `pr-reviewer` pass (see Skills and subagents). Where Ponytail and this file differ, this file wins: an existing test that covers the behavior, or the gate above, meets Ponytail's "one small test or self-check", and a new test follows the test rule. The skills are vendored from upstream; see `.agents/vendor/ponytail/README.md` for source, license, and updates.

Investigate in proportion to the task's uncertainty and impact. Locate code with a targeted `git grep -n` or a known path, then read only the range you need from a large file instead of printing whole files. Bound command output (`| head`, `--stat`, `-l`, or a log file plus `tail`). Reuse findings while their inputs are unchanged: do not reread an unedited file or repeat a search. Wait for a background command's completion notice instead of polling its log. Delegate only independent, substantial work, such as a broad audit or a long test run; give the delegate the findings you already have, and do not repeat its search afterward.

## Decision boundaries

Proceed without asking for reversible, repository-local work: reading code, editing files in your worktree, running local builds and tests, and committing finished units on the job branch.

Ask first, and name the exact action, for anything that leaves the worktree or cannot be cheaply undone: integrating into `main`, pushing, deleting worktrees or branches, rewriting shared history, tags, releases and publishing (use the `ripdpi-release` skill), blessing golden fixtures (see `golden-bless-discipline.md`), CI secrets and signing material, and any external communication.

Plan before editing only where the approach is genuinely uncertain: cross-module or contract changes, concurrency or unsafe-code redesigns, migrations, and release procedures. `docs/tasks/README.md` defines when a change requires an OpenSpec specification.

## Locales

The app ships 10 locales: en, ru, es, de, fr, fa, ar, zh-CN, hi, and pt-BR. Any key added to or removed from app or service resources changes every locale in the same commit. A locale may split strings across multiple XML files, so String files are grouped by feature prefix (`strings_<feature>.xml`); put a new key in its feature's file. Validate parity with Android lint rather than a single-file grep:

```bash
./gradlew :app:lintGithubDebug :core:service:lintDebug
```

Put a new key in the feature's existing string file, then regenerate `config/i18n/translatable-keys.txt` with `scripts/ci/export-strings-for-translation.sh`; the CI export gate fails without it.

`language_name_*` values are native display names and remain identical across locales. Register new locales in `app/src/main/res/xml/locales_config.xml` and `LocalesConfigTest.kt`. README selector changes must keep `scripts/check-readme-selectors.sh` green.

## Worktree and commit workflow

Every job or feature that changes files runs in a dedicated git worktree, never directly in the `main` checkout; other agents share that checkout. Read-only investigation may run anywhere. Every writer needs isolated ownership, and parallel writers use separate worktrees. Prepare a new worktree once with `just setup` (the commit hooks need its task tools and Rust-skill submodule) and copy the ignored `local.properties` for Gradle.

Each atomic unit is a self-contained Conventional Commit with an imperative subject under 72 characters. Preserve unrelated dirty state and stage only the task slice.

Once integration is authorized (see [Decision boundaries](#decision-boundaries)), use this sequence:

1. In the job worktree, run `git fetch origin` and `git rebase origin/main`.
2. If the rebase brought in new commits, re-run the affected gates on the rebased job branch.
3. In the main checkout, run `git merge --ff-only <job-branch>`.
4. Push only when separately authorized.
5. Remove the worktree and branch only after successful integration and when authorized. `git worktree remove` refuses a worktree with an initialized submodule; confirm `git status` is clean, then use `--force`.

Do not run `git rebase <upstream> <job-branch>` from another checkout while the job branch is checked out in its worktree.

### Serialized high-risk files

Assign these to a single writer and validate them on the combined tree:

- `native/rust/Cargo.lock` and `gradle/libs.versions.toml`.
- `*.proto`, `EngineContract.kt`, Rust `wire.rs`, and diagnostics/relay schema-version constants.
- All locale resource sets.
- Baseline and architecture-health files.
- Golden fixtures.
- `RelayKindDescriptors` (`core/service/src/main/kotlin/com/poyka/ripdpi/service/relay/kind/RelayKindDescriptor.kt`) and relay-core kind/backend registries.

When multiple branches are in flight, prefer a PR merge queue. Before integration run `python3 scripts/ci/check_architecture_health.py`, `cargo metadata --manifest-path native/rust/Cargo.toml --locked`, and the area-specific locale, golden, or wire-contract gates.

## Architecture map

```text
:app (Compose UI)
  -> :core:service (VPN/proxy foreground services)
  -> :core:engine (JNI + Rust native build)
     -> :core:data:* (settings, runtime state, catalogs, protobuf)
:core:diagnostics (active/passive diagnostics; depends on :core:data:*, :core:detection, :core:engine-api)
  -> :core:diagnostics-data (diagnostics contracts)
```

Additional modules include `:quality:detekt-rules` and `:baselineprofile`. Convention plugins live in `build-logic/convention/`. Full module, crate, and CI inventories live in the architecture documents and machine-readable build configuration.

### Native artifacts

Repository-owned Android outputs include `libripdpi.so`, `libripdpi-tunnel.so`, `libripdpi-relay.so`, `libripdpi-warp.so`, `libripdpi-amneziawg.so`, and the `ripdpi-root-helper` executable. Helper executables `ripdpi-naiveproxy`, `ripdpi-cloudflare-origin`, and the prebuilt upstream `ripdpi-naive-chromium` ship as jniLibs; the artifact table in `docs/architecture/ARCHITECTURE.md` lists all native artifacts. Kotlin bridges live under `core/engine`; service-owned lifecycle integration lives under `core/service`. Supported ABIs are armeabi-v7a, arm64-v8a, x86, and x86_64.

Relay, diagnostics, VPN protection, root-helper IPC, candidate-family, and transport details are maintained in `docs/architecture/` and their source registries. Validate schema versions from code before changing both sides of a Kotlin/Rust contract.

## Task board

Repository tasks live under `docs/tasks/`; use the `repo-task-board` skill when creating, updating, triaging, executing, or closing work.

- `docs/tasks/issues/<slug>.md` is the portfolio source of truth with stable IDs.
- Simple execution lives in `docs/tasks/work/<TASK-ID>.md`; specification-driven execution lives in `openspec/changes/<change>/tasks.md`.
- `docs/tasks/board.md` is generated by `./taskctl generate-board` and read-only.
- `docs/tasks/README.md` defines the strict schema, OpenSpec risk rule, and two-commit closure lifecycle.

Use only `./taskctl` for task state, mdtask access, OpenSpec archival, validation, and closure. Direct upstream archive, `--no-validate`, manual task IDs, and deleting a task before its committed terminal state are forbidden. Shared-file ownership for parallel work must be recorded before writers start.

## Skills and subagents

Project skills live in `.agents/skills/` (Codex reads them there; `.claude/skills/` and `.github/skills/` are symlink mirrors). Rust engineering skills come from the pinned `.agents/vendor/rust-skills` submodule (`just setup` initializes it); never copy or fork its skill bodies.

Subagents are defined in `.claude/agents/` (Claude Code) and `.codex/agents/` (Codex) under the same names. Delegate when isolation helps, and do small or local work directly:

- Independent review before committing a substantial behavior change, a contract change, or a Rust diff that matches the gate in `llm-rust-prompts.md`: `pr-reviewer`; for unsafe Rust, JNI, or async changes add `unsafe-code-auditor`, `jni-bridge-verifier`, or `async-cancel-safety`. For a small or mechanical change, inspect your own diff instead.
- Long test or benchmark runs and their triage: `rust-test-runner`, `android-test-runner`, `packet-smoke-debugger`, `perf-profiler`.
- Baseline or fixture updates: `native-verifier` and `golden-blesser`, which write under isolation.

Audit and review agents never modify files. Changes to skills, subagents, rules, hooks, or these entry points follow `.claude/rules/harness-maintenance.md`.

## Path-scoped rules

File-area rules live in `.claude/rules/`. Claude Code loads them automatically when matching files are read; other tools should read the matching file when working in that area:

- `vpnservice-protect-invariant.md`: outbound non-loopback sockets while VPN protection is active.
- `android-vpn-lifecycle.md`: Android VPN/FGS and native tunnel lifecycle.
- `network-fingerprint-privacy.md`: remembered-network keys, identifiers, and privacy logging.
- `golden-bless-discipline.md`: golden fixtures and any blessing operation.
- `rust-toolchain-pin.md`: Rust toolchain, Cargo, and lockfile changes.
- `llm-rust-prompts.md`: authored or reviewed Rust changes.
- `compose-preview.md`: Compose preview rendering and generated images.
- `rds-spec.md`: Compose UI and RDS implementation.
- `android-app-and-rust-concurrency-gotchas.md`: Android/Kotlin and native concurrency-sensitive code.
- `harness-maintenance.md`: agent instructions, skills, subagents, rules, hooks, and their CI.
- `ansible-molecule.md`: only work against the sibling deployment repository's Ansible/Molecule files.

## Design sources

For UI work apply the [product principle](#product-principle) first, then use, in order, `DESIGN.md`, `docs/design-system.md`, the Compose theme implementation, and Roborazzi baselines. The `docs/design/rds/` preview deck is a visual reference for matching a screen (`rds-spec.md`). Implementation and verified baselines win when prose or the deck disagrees.

The local USB transport scenarios are a separate acceptance scope. They use the real VPN and native engines with a test-only datagram bridge. Do not claim direct device-to-LAN UDP or underlying-network bypass acceptance from this scope.
