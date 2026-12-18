# golden-test-support

`golden-test-support` provides shared helpers for deterministic golden-file tests in the native Rust workspace, including fixture path resolution and blessing-aware write helpers.

## Boundaries

- Test-support crate only; production crates should not depend on it from normal dependencies.
- `network_fixture_path` is the one access point to `native/rust/network/contract-fixtures/`, the protocol vectors that network crates read. The crate resolves no path out of the network workspace; the application crate `repo-test-support` owns the helpers for the monorepo root.
- Keep environment-variable and fixture-path conventions centralized here instead of duplicating them across crate tests.

## Checks

Run focused checks with `cargo test -p golden-test-support`.
