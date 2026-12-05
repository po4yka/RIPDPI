# RST-1796376283462360: Fix semantic structure findings in each Rust group

## Objective

Each Rust group that reaches zero `tangle`, `shallow-module`, and `field-leak` findings is in the semantic enforced list. Each remaining finding is owned by one wave-3 task: `RST-1796407335377565`, `RST-1796407413965236`, `RST-1796407446172123`, `RST-1796407475082009`, `RST-1796407513903195`, or `RST-1796407543326815`.

## Ownership

A group session owns its group directory under `native/rust/crates/`. `native/rust/Cargo.toml`, `Cargo.lock`, and the semantic enforced list are serialized through the integrator.

## Execution

- [x] RST-1796376302459562 Count the semantic findings for each group from a fresh index #chore @item:RST-1796376283462360
- [x] RST-1796376302994231 Fix the runtime and tunnel findings #chore @item:RST-1796376283462360
- [x] RST-1796376303601944 Fix the dpi, platform, and diagnostics findings #chore @item:RST-1796376283462360
- [x] RST-1796376304174545 Fix the foundation, dns, protocols, wireguard, and relay findings #chore @item:RST-1796376283462360
- [x] RST-1796376304765211 Fix the host, android, helpers, and dev findings #chore @item:RST-1796376283462360

## Verification

For each group: `check_structure_semantic.py` with the scope enforced, workspace tests with the CI filter, workspace clippy, and `just ci-gates`. At the end: `check_structure_semantic.py --check` with the groups at zero enforced, and the nightly semantic job.
