# Change: Fix semantic findings in the runtime group

Task ID: `RST-1796407335377565`

## Why

Lane W2-4 (`RST-1796376283462360`) left the `runtime` group at 2 `tangle`, 11 `shallow-module`, and 18 `field-leak` findings on `0f6af0c071`. The fixes need redesigns, so the owner moved them to wave 3 of epic `EPC-1796024149053262` on 2026-12-04.

- `ripdpi-proxy-runtime` 1/5/15: `runtime::state` shows 213 of its 333 functions, and `RuntimeState` alone shows 195 that the crate uses. `routing::connect` is in a tangle. 15 fields are written from outside their owner.
- `ripdpi-runtime-policy` 1/3/2: `RuntimePolicy` and the selection free functions form a tangle. `direct_path_learning`, `autolearn`, and `cache` are shallow. Two `RuntimePolicy` leaks depend on the autolearn and tangle redesign.
- `ripdpi-proxy-runtime-desync-adapter` 0/0/1: the `observed_round` leak.
- `ripdpi-proxy-runtime-adapter`, `ripdpi-runtime-adaptive`, `ripdpi-runtime-api`: one shallow module each, not analysed yet.

## What Changes

- Each crate fixes its findings by changing the structure the finding names.
- The `runtime` group is added to `config/static/semantic-enforced-scopes.txt`.
- No behavior change.

## Capabilities

### New Capabilities

- `semantic-structure-runtime`: the `runtime` group has no `tangle`, `shallow-module`, or `field-leak` finding.

### Modified Capabilities

- None.

## Impact

- Crates in `native/rust/crates/runtime/`. The desync-adapter round API changes the calls that `ripdpi-proxy-runtime` makes; public API changes stay inside the workspace.
- No JNI, protobuf, wire, or storage contract changes.
