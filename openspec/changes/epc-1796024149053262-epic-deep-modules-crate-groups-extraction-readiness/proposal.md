# Change: Enforce deep modules and crate groups

Task ID: `EPC-1796024149053262`

## Why

The native workspace has 114 crates in one directory and a dependency chain 15 crates deep. The layer rules live in three places: a prose table and two sets of crate names in CI scripts. The current gates measure size and dependency direction. They do not measure whether a module hides more than it shows, so line budgets cause mechanical splits. The Rust network logic must become reusable by an iOS application and movable to separate repositories. That needs enforced group boundaries, thin JNI crates, and platform ports without direct OS calls.

## What Changes

- Move each workspace crate into one group directory under `native/rust/crates/`. The directory is the only record of the group.
- Replace the crate-name sets in the layer scripts with one table of allowed group edges.
- Add structure gates: `wide-directory`, `module-cycle`, and, for Rust, `tangle`, `field-leak`, and `shallow-module`.
- Use no baseline and no allowlist for these gates. Each violation is fixed at its cause.
- Limit the Android JNI crates to marshalling. Platform-neutral session logic moves to a `host` group.
- Remove direct `libc` and `nix` calls from the engine groups. They use the platform ports.
- No behavior change, no JNI symbol change, and no wire or storage schema change.

## Capabilities

### New Capabilities

- `deep-module-structure`: group boundaries and structure gates for the Rust workspace and the Kotlin modules.

### Modified Capabilities

- None.

## Impact

- All crates under `native/rust/crates/`, the workspace `Cargo.toml`, and each file that contains a crate path.
- `scripts/ci/check_native_architecture_contracts.py`, `scripts/ci/check_runtime_crate_boundaries.py`, and a new structure gate script.
- `docs/architecture/NATIVE_RUST.md` and the path entries in the current baseline and allowlist files.
- Kotlin packages in `:app`, `:core:service`, `:core:diagnostics`, and `:core:data`.
- Later child tasks own the Rust profile-import crate, the engine AAR, and the Apple platform work. Each one has its own change.
