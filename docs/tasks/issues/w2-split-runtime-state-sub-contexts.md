---
id: RST-1796376194777347
title: Split RuntimeState into owned sub-contexts
kind: chore
status: doing
area: rust-native
priority: high
owner: unassigned
parent: EPC-1796024149053262
blocked_by: []
spec_mode: not-required
openspec_change: null
created: 2026-12-04
updated: 2026-12-04
spec_reason: regression-tested-single-module
---

## Goal

`ripdpi-proxy-runtime/src/runtime/state` has 15 members or fewer, the `runtime::routing` and `runtime::state` cycle is gone, and the crate is in `config/static/structure-enforced-scopes.txt`. Lane W2-1 of epic EPC-1796024149053262.

## Why

`state/` has 21 members. `state.rs` has 986 lines, and `RuntimeState` has about 45 fields. The behavior files (`desync`, `handshake`, `listener`, `udp`, `relay`, `silent_retries`, `warmup`) are parts of one object. `state/warmup/recheck.rs` calls `routing::connect_target_candidates_with_policy`, and each `routing/*` module uses `RuntimeState`. `state/routing.rs` and `runtime/routing/` use one name for two concepts.

## Design

- Split `RuntimeState` into sub-contexts with private fields: listener and handshake, desync, UDP, relay and WS, limits (`exit_ip`, `same_sni`, refusal trials), telemetry and control. Each behavior module owns its sub-context, and `RuntimeState` composes them.
- `warmup` uses routing and is not state, so it moves next to `routing`. The cycle ends: warmup, then routing, then state.
- `state/routing.rs` gets one name or merges into its owner.
- Rejected: a subdirectory that only holds files, a `pub use` shim, and moving a module below its sibling.

## Acceptance criteria

- The before and after structure is in the work file before the code changes.
- `check_structure.py` reports zero findings, and the crate scope is enforced.
- `cargo test -p ripdpi-proxy-runtime --locked`, workspace clippy, and `just ci-gates` pass, with no behavior change.
- `check_comment_ratchet.py --against <base>` passes; moved decisions go to an ADR.

## Results (2026-12-04)

- `runtime/state/` went from 26 members to 15; `state.rs` from 986 to 850 lines (480 of them tests); `RuntimeState` from 49 fields to nine sub-contexts. `check_structure.py --check` reports zero `wide-directory` and zero `module-cycle` findings in every area, with `ripdpi-proxy-runtime` enforced.
- The learned-host recheck is `runtime/probes/recheck.rs`; `state/routing.rs` is `state/route_selection.rs`. The test constructor now shares `RuntimeState::compose` with the production constructor instead of copying it.
- Six comment blocks that moved without a rename source are decisions in ADR 0024; `check_comment_ratchet.py --against e0660fda04` passes, and the baseline fell from 45000 to 44969 lines.
- Workspace `cargo clippy --all-targets --locked -D warnings`, `cargo check -p ripdpi-proxy-runtime --features loom --all-targets --locked`, and `just ci-gates` pass; the Rust API snapshots do not change.
- `cargo test -p ripdpi-proxy-runtime --locked --no-fail-fast`: 23 failures in the lib, `listener_coverage`, `network_e2e`, and `remote_icmp_tun` targets. All also fail on `e0660fda04` in this container (no IPv6: `Address family not supported`, and raw-socket limits). `socks5_udp_round_trip_reaches_fixture` is flaky on the base too (6 of 40 runs fail).
- Not verified: Android cross-builds, IPv6 test paths, device runs, and the semantic structure gate.
