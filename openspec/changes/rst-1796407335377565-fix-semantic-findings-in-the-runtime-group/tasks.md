# RST-1796407335377565: Fix semantic findings in the runtime group

## Objective

The `runtime` group has zero `tangle`, `shallow-module`, and `field-leak` findings and is in `config/static/semantic-enforced-scopes.txt`, with no behavior change.

## Ownership

One session owns `native/rust/crates/runtime/`. `native/rust/Cargo.toml`, `Cargo.lock`, and the semantic enforced list are serialized through the integrator. The group is added to the enforced list in the last commit, after its last finding is fixed.

## Execution

- [ ] RST-1796407393237671 Fix the ripdpi-proxy-runtime state, routing tangle, and field leaks #chore @item:RST-1796407335377565
- [x] RST-1796407393999611 Fix the ripdpi-runtime-policy selection tangle, shallow modules, and leaks #chore @item:RST-1796407335377565
- [x] RST-1796407394566338 Replace the desync-adapter observed_round leak with a round outcome #chore @item:RST-1796407335377565
- [ ] RST-1796407395169860 Fix the shallow modules in proxy-runtime-adapter, runtime-adaptive, and runtime-api #chore @item:RST-1796407335377565

## Verification

For each crate: `check_structure_semantic.py`, workspace clippy with `-D warnings`, workspace tests with the CI filter, and `just ci-gates`. At the end: `check_structure_semantic.py --check` with `runtime` enforced and a green nightly semantic job.
