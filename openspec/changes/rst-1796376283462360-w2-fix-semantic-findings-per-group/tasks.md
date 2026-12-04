# RST-1796376283462360: Fix semantic structure findings in each Rust group

## Objective

Every Rust group has zero `tangle`, `shallow-module`, and `field-leak` findings and is in the semantic enforced list, checked by the nightly job.

## Ownership

A group session owns its group directory under `native/rust/crates/`. `native/rust/Cargo.toml`, `Cargo.lock`, and the semantic enforced list are serialized through the integrator.

## Execution

- [ ] RST-1796376302459562 Count the semantic findings for each group from a fresh index #chore @item:RST-1796376283462360
- [ ] RST-1796376302994231 Fix the runtime and tunnel findings #chore @item:RST-1796376283462360
- [ ] RST-1796376303601944 Fix the dpi, platform, and diagnostics findings #chore @item:RST-1796376283462360
- [ ] RST-1796376304174545 Fix the foundation, dns, protocols, wireguard, and relay findings #chore @item:RST-1796376283462360
- [ ] RST-1796376304765211 Fix the host, android, helpers, and dev findings #chore @item:RST-1796376283462360

## Verification

For each group: `check_structure_semantic.py` with the scope enforced, workspace tests with the CI filter, workspace clippy, and `just ci-gates`. At the end: a green nightly semantic job with all groups enforced.
