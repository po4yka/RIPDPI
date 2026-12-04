---
id: CIC-1796376194545083
title: Add platform-port and thin-JNI structure gates
kind: chore
status: doing
area: ci
priority: high
owner: unassigned
parent: EPC-1796024149053262
blocked_by: []
spec_mode: not-required
openspec_change: null
created: 2026-12-04
updated: 2026-12-04
spec_reason: tooling-only
---

## Goal

The structure gates report `REQ-STRUCT-PLATFORM-PORT` and `REQ-STRUCT-JNI-THIN` for each scope, and the semantic gate reports counts for each Rust group and runs each night in CI. Lane W2-0 of epic EPC-1796024149053262.

## Why

The wave 2 lanes `RST-1796376195151323` and `RST-1796376255351772` need a gate that measures their result, and `RST-1796376283462360` needs the semantic counts for each group. The semantic index takes about 300 s and 8 GB, so it cannot run in lefthook or on each pull request.

## Rules

- Platform port: no `libc` or `nix` in `[dependencies]` of a crate in `dpi`, `runtime`, `tunnel`, or `diagnostics`. `dev-dependencies` can keep them.
- Thin JNI: no `jni` dependency in `host` or the groups above it. Each production module of an `android` crate uses `jni` types, or holds only `mod` and `use` declarations, types, constants, `impl` blocks of traits from crates outside `android`, and `From` or `TryFrom` conversions.
- Both rules live in `scripts/ci/check_structure_boundary.py`, report `boundary`. Rule 5 of `check_native_architecture_contracts.py` already keeps `jni` out of every group but `android`.
- Each structure report has its own enforced-scope file, `config/static/<report>-enforced-scopes.txt`: no baseline, no allowlist. The structure and semantic reports no longer share one list, because the semantic findings are not fixed in the scopes that the structure report enforces.

## Acceptance criteria

- Both rules report on the current tree, with fixtures for each violation and for the hidden variants (re-export, moved `impl`).
- The semantic report lists counts for each Rust group.
- A nightly CI job runs the semantic gate and fails on a finding in an enforced scope.
- The script tests and `just ci-gates` pass.

## Results

The counts are in the epic, section "Wave 2 gate lane results". A manual run of the nightly workflow is not done yet.
