# RST-1796407413965236: Fix semantic findings in the tunnel and platform groups

## Objective

The `tunnel` and `platform` groups have zero `tangle`, `shallow-module`, and `field-leak` findings and are in `config/static/semantic-enforced-scopes.txt`, with no behavior change.

## Ownership

One session owns `native/rust/crates/tunnel/ripdpi-tunnel-core` and `native/rust/crates/platform/`. `native/rust/Cargo.toml`, `Cargo.lock`, and the semantic enforced list are serialized through the integrator. Each group is added to the enforced list in its last commit.

## Execution

- [ ] RST-1796407441184206 Re-lay out tunnel-core io_loop and split the packet module #chore @item:RST-1796407413965236
- [ ] RST-1796407441840214 Move UDP association state and eviction into the registry #chore @item:RST-1796407413965236
- [ ] RST-1796407442441887 Re-lay out or narrow the runtime-platform socket module #chore @item:RST-1796407413965236

## Verification

For each crate: `check_structure_semantic.py` on a Linux index, workspace clippy with `-D warnings`, workspace tests with the CI filter, the Android cross-check for 4 ABIs, and `just ci-gates`. At the end: `check_structure_semantic.py --check` with `tunnel` and `platform` enforced and a green nightly semantic job.
