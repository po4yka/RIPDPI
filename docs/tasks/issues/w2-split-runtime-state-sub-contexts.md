---
id: RST-1796376194777347
title: Split RuntimeState into owned sub-contexts
kind: chore
status: backlog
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
