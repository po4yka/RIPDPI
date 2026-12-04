## Context

Wave 3 of epic `EPC-1796024149053262`. Lane W2-4 (`RST-1796376283462360`) fixed the `diagnostics` tangles and field leaks and left eight shallow modules, counted on `0f6af0c071` with a Linux index. `ripdpi-diagnostics-contracts` defines types that the wire schema serializes.

## Goals / Non-Goals

- Goal: the `diagnostics` group at zero findings and in the semantic enforced list.
- Non-goal: a wire schema change, a golden bless, or a probe behavior change.
- Non-goal: Kotlin diagnostics modules.

## Decisions

- `ripdpi-diagnostics-contracts`: separate the serialized types (the contract) from the helpers that build or inspect them. Options to evaluate: (a) helpers become methods of the type they read; (b) helpers move to the crate that is their only caller. Serde names and field order stay as they are.
- `ripdpi-monitor-engine` `engine::runtime::state`: `ExecutionRuntime` keeps its state private and offers the operations the engine uses. `execution::runtime::contracts`: keep the traits that `ripdpi-monitor-proxy-runtime` implements as the API, and move the rest to their owner.
- `ripdpi-diagnostics-candidates` `config_builders`: one builder type per candidate family, or one builder with private steps; pick the shape that the callers need.
- `ripdpi-diagnostics-transport` `transport::udp`: split dispatch, route experiment, and SOCKS5 UDP code into owners, each with a small API to the sibling modules.
- The wide-directory limit (15 members) conflicts with splitting a shallow module where the directory is already at the limit. Design a re-layout; do not move a module up a level.
- Rejected: a widened baseline or allowlist, a `pub use` shim, nesting a module into a neighbour, and a `misc` directory.

## Contracts and ownership

- One session owns `native/rust/crates/diagnostics/`. The diagnostics wire schema and golden fixtures are read-only for this task.
- `native/rust/Cargo.toml`, `Cargo.lock`, and `config/static/semantic-enforced-scopes.txt` are serialized through the integrator. The group is added to the enforced list in the last commit.

## Risks / Trade-offs

- Moving a serialized type can change a serde path or a default. The golden contract tests catch this; a golden failure stops the series, it is not blessed.
- `ripdpi-diagnostics-transport` uses raw and IPv6 sockets; some of its tests fail in containers without them. Compare such failures with the base commit.

## Migration Plan

Each crate lands as its own series with `check_structure_semantic.py`, workspace clippy, the workspace tests with the CI filter, the golden contract tests, and `just ci-gates`. Rollback is a revert of the series. No data migration.
