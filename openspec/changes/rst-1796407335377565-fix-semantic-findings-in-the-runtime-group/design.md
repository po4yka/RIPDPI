## Context

Wave 3 of epic `EPC-1796024149053262`. Lane W2-4 (`RST-1796376283462360`) fixed what it could without a redesign and left these findings, counted on `0f6af0c071` with a Linux index. W2-1 (`RST-1796376194777347`) already split `RuntimeState` into sub-contexts; the gate still sees most of the crate through it.

## Goals / Non-Goals

- Goal: the `runtime` group at zero findings and in the semantic enforced list.
- Non-goal: a behavior change.
- Non-goal: findings in other groups, which have their own wave-3 tasks.

## Decisions

- `ripdpi-proxy-runtime`: write the before and after structure first. Options to evaluate: (a) behavior modules take their sub-context and stop reaching through `RuntimeState`, so `RuntimeState` only composes; (b) the free functions that do not use `self` move to the module that owns their data. `routing::connect` leaves the tangle by one direction of calls between routing and state.
- `ripdpi-runtime-policy`: decide whether selection belongs to `RuntimePolicy` as methods or to a selection module that owns its own state. Fix `autolearn` with that decision; the two `RuntimePolicy` leaks follow from it.
- `ripdpi-proxy-runtime-desync-adapter`: a round-verdict snapshot plus one round-outcome method replaces the success, inconclusive, and failure methods. `ripdpi-proxy-runtime` changes its calls in the same series.
- `ripdpi-proxy-runtime-adapter`, `ripdpi-runtime-adaptive`, `ripdpi-runtime-api`: analyse each shallow module first, then pick the owner.
- The wide-directory limit (15 members) conflicts with splitting a shallow module where the directory is already at the limit. In that case design a re-layout of the directory; do not move a module up a level.
- Rejected: a widened baseline or allowlist, a `pub use` shim, nesting a module into a neighbour, and a `misc` directory.

## Contracts and ownership

- One session owns `native/rust/crates/runtime/`. The calls that other groups make into `runtime` change only when an API changes, and only in the same series.
- `native/rust/Cargo.toml`, `Cargo.lock`, and `config/static/semantic-enforced-scopes.txt` are serialized through the integrator. The group is added to the enforced list in the last commit.

## Risks / Trade-offs

- `RuntimeState` is the hub of the proxy runtime; a large move risks merge conflicts with other runtime work. Land it in small commits, each with workspace tests.
- One index build takes about 300 s and 8 GB, so the session runs it a few times and relies on the nightly job.

## Migration Plan

Each crate lands as its own series with `check_structure_semantic.py`, workspace clippy, the workspace tests with the CI filter, and `just ci-gates`. Rollback is a revert of the series. No data migration.
