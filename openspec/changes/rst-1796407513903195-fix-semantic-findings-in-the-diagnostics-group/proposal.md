# Change: Fix semantic findings in the diagnostics group

Task ID: `RST-1796407513903195`

## Why

Lane W2-4 (`RST-1796376283462360`) left the `diagnostics` group at 0 `tangle`, 8 `shallow-module`, and 0 `field-leak` findings on `0f6af0c071`. The fixes need redesigns, so the owner moved them to wave 3 of epic `EPC-1796024149053262` on 2026-12-04.

- `ripdpi-diagnostics-contracts`: the crate shows 55 of 89, `types` 31 of 56, `types::request` 11 of 21, and `util` 24 of 31. This is the crate's wide public API, and the wire schema must not change.
- `ripdpi-monitor-engine`: `engine::runtime::state` shows 16 of 18 (the `ExecutionRuntime` hub), and `execution::runtime::contracts` 20 of 32 (partly used by `ripdpi-monitor-proxy-runtime`).
- `ripdpi-diagnostics-candidates` `config_builders` shows 47 of 50.
- `ripdpi-diagnostics-transport` `transport::udp` shows 16 of 25. Its users are sibling modules, so it needs a real split of dispatch, route experiment, and SOCKS5 UDP code.

## What Changes

- Each crate fixes its shallow modules by giving the shown functions one owner.
- The `diagnostics` group is added to `config/static/semantic-enforced-scopes.txt`.
- No behavior change and no wire schema change.

## Capabilities

### New Capabilities

- `semantic-structure-diagnostics`: the `diagnostics` group has no `tangle`, `shallow-module`, or `field-leak` finding.

### Modified Capabilities

- None.

## Impact

- Crates in `native/rust/crates/diagnostics/`. Rust API changes stay inside the workspace.
- The diagnostics wire schema, its schema-version constants, and the golden contracts do not change. No JNI, protobuf, or storage contract changes.
