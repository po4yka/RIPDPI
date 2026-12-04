# RST-1796407513903195: Fix semantic findings in the diagnostics group

## Objective

The `diagnostics` group has zero `tangle`, `shallow-module`, and `field-leak` findings and is in `config/static/semantic-enforced-scopes.txt`, with no wire schema or behavior change.

## Ownership

One session owns `native/rust/crates/diagnostics/`. The wire schema and golden fixtures are read-only. `native/rust/Cargo.toml`, `Cargo.lock`, and the semantic enforced list are serialized through the integrator.

## Execution

- [ ] RST-1796407540032336 Separate the diagnostics-contracts serialized types from their helpers #chore @item:RST-1796407513903195
- [ ] RST-1796407540512098 Fix the shallow monitor-engine runtime state and contracts modules #chore @item:RST-1796407513903195
- [ ] RST-1796407541004165 Fix the shallow diagnostics-candidates config_builders module #chore @item:RST-1796407513903195
- [ ] RST-1796407541526417 Split the diagnostics-transport UDP dispatch, route experiment, and SOCKS5 code #chore @item:RST-1796407513903195

## Verification

For each crate: `check_structure_semantic.py`, workspace clippy with `-D warnings`, workspace tests with the CI filter, the golden contract tests without a bless, and `just ci-gates`. At the end: `check_structure_semantic.py --check` with `diagnostics` enforced and a green nightly semantic job.
