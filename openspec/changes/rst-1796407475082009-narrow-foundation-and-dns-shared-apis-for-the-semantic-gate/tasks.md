# RST-1796407475082009: Narrow foundation and dns shared APIs for the semantic gate

## Objective

The `foundation` and `dns` groups have zero `tangle`, `shallow-module`, and `field-leak` findings and are in `config/static/semantic-enforced-scopes.txt`, with no behavior change.

## Ownership

One session owns `native/rust/crates/foundation/` and `native/rust/crates/dns/ripdpi-ech-dns`. Caller edits in other groups are limited to the changed calls. `native/rust/Cargo.toml`, `Cargo.lock`, the API snapshot, and the semantic enforced list are serialized through the integrator.

## Execution

- [x] RST-1796407509881780 Replace the ripdpi-ech-dns resolve variants with one request API #chore @item:RST-1796407475082009
- [x] RST-1796407510446244 Narrow the ripdpi-packets tls and tls mutation APIs #chore @item:RST-1796407475082009
- [x] RST-1796407511092680 Narrow the ripdpi-session crate root API #chore @item:RST-1796407475082009
- [x] RST-1796407511685202 Narrow the ripdpi-tls-profiles ech API #chore @item:RST-1796407475082009
- [x] RST-1796407512170296 Narrow the ripdpi-ws-transport-port contract and its API snapshot #chore @item:RST-1796407475082009

## Verification

For each crate: `check_structure_semantic.py`, workspace clippy with `-D warnings`, workspace tests with the CI filter, the API snapshot check, and `just ci-gates`. At the end: `check_structure_semantic.py --check` with `foundation` and `dns` enforced and a green nightly semantic job.
