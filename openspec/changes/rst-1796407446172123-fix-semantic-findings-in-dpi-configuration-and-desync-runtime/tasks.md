# RST-1796407446172123: Fix semantic findings in dpi configuration and desync runtime

## Objective

The `dpi` group has zero `tangle`, `shallow-module`, and `field-leak` findings and is in `config/static/semantic-enforced-scopes.txt`, with no change to parsed configurations.

## Ownership

One session owns `native/rust/crates/dpi/`. Model consumers in `runtime` and `tunnel` change only in the same series, coordinated with `RST-1796407335377565`. `native/rust/Cargo.toml`, `Cargo.lock`, and the semantic enforced list are serialized through the integrator.

## Execution

- [ ] RST-1796407472347377 Remove the ripdpi-config FilterSet and profile parsing tangle #chore @item:RST-1796407446172123
- [ ] RST-1796407472840640 Fix the shallow ripdpi-config model and parse modules #chore @item:RST-1796407446172123
- [ ] RST-1796407473332004 Fix the shallow desync-runtime platform and transport_io modules #chore @item:RST-1796407446172123

## Verification

For each crate: `check_structure_semantic.py`, workspace clippy with `-D warnings`, workspace tests with the CI filter, the golden contract tests, and `just ci-gates`. At the end: `check_structure_semantic.py --check` with `dpi` enforced and a green nightly semantic job.
