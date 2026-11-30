---
id: EPC-1796024149053262
title: Epic - Deep modules, crate groups, and extraction readiness
kind: epic
status: doing
area: epic
priority: high
owner: Architecture integrator
parent: null
blocked_by: []
spec_mode: required
openspec_change: epc-1796024149053262-epic-deep-modules-crate-groups-extraction-readiness
created: 2026-11-30
updated: 2026-11-30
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

## Child tasks

Wave 0 runs as the execution steps of this epic. Wave 1 and later tasks are created when wave 0 lands and its reports give the real counts.

## Dependencies

None.
