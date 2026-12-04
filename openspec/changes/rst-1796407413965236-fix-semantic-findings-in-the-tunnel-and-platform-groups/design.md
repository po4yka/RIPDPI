## Context

Wave 3 of epic `EPC-1796024149053262`. Lane W2-4 (`RST-1796376283462360`) fixed the tangles and most leaks in `tunnel` and left these findings, counted on `0f6af0c071` with a Linux index. Its attempts showed that each simple split hits the wide-directory limit.

## Goals / Non-Goals

- Goal: `tunnel` and `platform` at zero findings and in the semantic enforced list.
- Non-goal: a behavior change.
- Non-goal: the `ripdpi-tunnel-android` session layout, which belongs to the android task.

## Decisions

- `io_loop::packet`: the reply builders need their own module, but `io_loop` would have 18 members and the crate `src/` has 15. Design a re-layout of `io_loop` (for example, group the packet path and the reply path under one owner each) before moving code. Options to evaluate: split by direction (inbound parse, outbound reply) or by protocol (TCP, UDP, ICMP).
- `udp_assoc`: the registry owns the eviction heap, destination expiry, lease retirement, and QUIC hello tracking, and `entries` and `quic_hellos` become private to it. One activity-clock type replaces the three free functions. The test fixtures change to build state through the registry.
- `ripdpi-runtime-platform` `socket`: options to evaluate: (a) a re-layout of `src` so `name_lookup` and `udp_error_queue` get their own owners while `src` stays at 15 members or fewer; (b) remove 3 shown functions, which changes the API that the `runtime` consumers call. Pick one before the move and write the before and after structure.
- The wide-directory limit (15 members) conflicts with splitting a shallow module where the directory is already at the limit. Design a re-layout; do not move a module up a level.
- Rejected: a widened baseline or allowlist, a `pub use` shim, nesting a module into a neighbour, and a `misc` directory.

## Contracts and ownership

- One session owns `native/rust/crates/tunnel/ripdpi-tunnel-core` and `native/rust/crates/platform/`. Calls in the `runtime` crates change only if option (b) is chosen, in the same series.
- `native/rust/Cargo.toml`, `Cargo.lock`, and `config/static/semantic-enforced-scopes.txt` are serialized through the integrator. Each group is added to the enforced list in its last commit.

## Risks / Trade-offs

- The registry change rewrites many test fixtures; a fixture that builds a different state than before can hide a behavior change. Keep the assertions unchanged.
- `platform` has Linux-only and Android-only files that a macOS index does not read; check this group on Linux and with the Android cross-check.

## Migration Plan

Each crate lands as its own series with `check_structure_semantic.py`, workspace clippy, the workspace tests with the CI filter, the Android cross-check for `platform` and `tunnel`, and `just ci-gates`. Rollback is a revert of the series. No data migration.
