# ADR 0040: the network crates have their own Cargo workspace

> Status: Accepted. Decision date: 2026-12-18.

## Context

The owner plans to move the network crates (groups `foundation`, `dns`, `protocols`, `wireguard`, and `relay`) into their own repository and to use them from an iOS application. Before this decision all crates were members of one workspace at `native/rust/Cargo.toml`. That workspace gave the network crates their dependency versions, their lints, their `[patch.crates-io]` table, and their vendored forks. A copy of the network directories alone did not resolve.

This decision is a rehearsal inside the monorepo. It does not publish a crate, create a repository, or change a version or an API.

## Decision

`native/rust/network/` is a Cargo workspace with its own `Cargo.toml` and `Cargo.lock`. It holds:

- `crates/foundation`, `crates/dns`, `crates/protocols`, `crates/wireguard`, `crates/relay`: the 35 network crates.
- `crates/dev` (`local-network-fixture`, `golden-test-support`, `ripdpi-protocol-loopback`) and `crates/host/ripdpi-native-log`: the test and log helpers that network crates use as dev-dependencies. They have no JNI dependency.
- `vendor/`: all vendored forks. The dependency closure of the network crates reaches each of the 12 forks.
- Copies of `rust-toolchain.toml`, `clippy.toml`, `rustfmt.toml`, `deny.toml`, and `.config/nextest.toml`.

`native/rust/Cargo.toml` is the application workspace. It excludes `network`, and its `[workspace.dependencies]` names each network crate by path (`network/crates/<group>/<crate>`). The fuzz workspace (`native/rust/fuzz`) uses the same paths.

Cargo applies only the `[patch.crates-io]` table of the workspace that it resolves. Thus each workspace that consumes the network crates repeats the entries that it needs, with paths into `network/vendor/`.

## Rules that the gate enforces

`scripts/ci/check_native_architecture_contracts.py` (pre-commit hook `native-contracts`, `just ci-gates`, CI) fails when one of these rules is broken:

- A `path` value in a manifest under `native/rust/network/` (the vendored forks excluded) points out of that directory.
- A Rust source file of a network crate names a path that points out of that directory (`include_str!`, `include_bytes!`, `#[path]`, a `..` path joined to `CARGO_MANIFEST_DIR`) or calls `repo_root()`. The rule has no exceptions.
- A crate that the network workspace patches is in the lock file of the application or fuzz workspace, and that workspace does not patch it to the same fork directory.
- `rust-toolchain.toml`, `clippy.toml`, `rustfmt.toml`, `deny.toml`, or `.config/nextest.toml` is different between the two workspaces.
- `[workspace.package]` (except for `version`) or `[workspace.lints]` is different between the two manifests.
- A `[workspace.dependencies]` entry that the two manifests share is different (the `network/` path prefix excluded).
- A crate that is in the two lock files has no version in common.
- A network group row in `group-dependencies` names a group that is not a network group, or one group has a row in the two manifests.

## How to change a dependency

Change the network manifest and lock file in [ripdpi-network](https://github.com/po4yka/ripdpi-network).
Update the [source pin](../architecture/ANDROID_LIBRARIES.md#update-a-library), the shared dependency in the application manifest and the application lock file together. Update the fuzz lock file if it holds the crate. Dependency bots exclude the imported trees.

## Consequences

- A cargo command that names a network crate with `-p` runs with `--manifest-path native/rust/network/Cargo.toml` or from `native/rust/network`. Cargo does not test or lint a path dependency from the application workspace. The lint, test, turmoil, Miri, mutation, and coverage scripts run each workspace in turn.
- A network crate compiles one time for each workspace, because the two lock files give the build different package sets. With a shared `CARGO_TARGET_DIR` the artifacts do not collide.
- `cargo-llvm-cov` measures only members of the workspace that it runs in. Coverage of a network crate comes only from the tests of the network workspace. `scripts/ci/run-rust-coverage.sh` adds the line totals of the two runs before it applies the threshold.
- The network lock file was made from the application lock file, so the two files hold the same versions for each shared crate at the time of the split.
- Code outside the network directory reaches network-owned data through a declared access point, not through a file path. Rust tests enable the `test-support` feature of `ripdpi-packets` from `[dev-dependencies]` and use `ripdpi_packets::test_support` (packet fixtures and seed builders); a release build does not enable the feature. Gradle resolves each network file from the `ripdpi.nativeNetworkWorkspaceDir` property in `gradle.properties`: the QUIC fixtures for the `:app` instrumentation assets and `blockpage_fingerprints.csv`, which `ripdpi-failure-classifier` owns and `:core:diagnostics` packages as a JVM resource. A fact that a test outside the network directory compares against is data, not source text: a Rust application test calls the crate API (`FailureClass::ALL`, `relay_transport_descriptor`), and a Kotlin test or a Python gate reads a file in `contract-fixtures/` (`relay_transport_descriptors.json`, `reality_hook_vector.json`) through the Gradle property or `NETWORK_CONTRACT_FIXTURES` in `scripts/ci/_common.py`. A test in the owning network crate fails when such a file and the code differ. A check whose two sides are both network files is a test of a network crate (the pinned fixture tags), and a tool that maintains a network file lives next to it (`ca-bundle/refresh.sh`).
- `golden-test-support` resolves no path out of the network workspace. It holds golden comparison and `network_fixture_path()` for `native/rust/network/contract-fixtures/`. The helpers that resolve the monorepo root (`repo_root()`, `contract_fixture_path()`, `assert_contract_fixture()` for `contract-fixtures/` at the repository root) are in the application crate `repo-test-support` (`native/rust/crates/dev`), which compares through `golden_test_support::assert_golden_file`.

## Independent checkout

Run `python3 scripts/ci/library_sources.py checkout network "$destination"` with a new destination.
The archive contains the workspace, its lock file, forks, licenses and tests.
Run `python3 test_workspace.py` and `cargo test --workspace --locked` there.
On macOS with the iOS SDK and the Rust target installed, run `python3 check_ios_crates.py`.
CI runs that check from a Git archive outside the application checkout.
The Android linker settings in the parent Cargo configuration belong to the application.

Keep the checkout at `native/rust/network` when the application and fuzz workspaces consume it.
Pin the same revision for both workspaces. A new Cargo consumer must set the patches
from the network manifest at its own workspace root. Cargo ignores patches in dependencies.

## Alternative: move no files and add a second manifest in `native/rust/`

Rejected. A package belongs to the nearest workspace root above it. Two roots in one directory are not possible, and a root in a sibling directory needs paths that go out of the network directory.

## Alternative: keep the forks in `native/rust/vendor`

Rejected. The network manifest then points out of its directory, which is the property that this decision removes. The application workspace has no fork that the network crates do not use.
