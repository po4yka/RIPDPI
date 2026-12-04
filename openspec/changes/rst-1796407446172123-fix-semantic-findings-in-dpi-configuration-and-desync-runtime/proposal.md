# Change: Fix semantic findings in dpi configuration and desync runtime

Task ID: `RST-1796407446172123`

## Why

Lane W2-4 (`RST-1796376283462360`) left the `dpi` group at 1 `tangle`, 7 `shallow-module`, and 0 `field-leak` findings on `0f6af0c071`. The fixes need redesigns, so the owner moved them to wave 3 of epic `EPC-1796024149053262` on 2026-12-04.

- `ripdpi-config` 1/5/0: `FilterSet` and `parse_profile_entries` form a tangle. Shallow modules: `model` shows 63 of 106 functions, `model::tcp` 32 of 62, `model::tcp::payload` 31 of 33, `parse::cli::helpers` 20 of 22, and `parse::fake_profiles` 8 of 11. `ripdpi-runtime-policy`, `ripdpi-tunnel-intercept`, `ripdpi-proxy-runtime-adapter`, and `ripdpi-runtime-adaptive` use the model, so the fix crosses groups.
- `ripdpi-desync-runtime` 0/2/0: `platform` shows 17 of 21 and `transport_io` 18 of 22.

## What Changes

- `ripdpi-config` parsing and filters get one direction of calls, and the model exposes fewer functions.
- `ripdpi-desync-runtime` `platform` and `transport_io` get owners that hide their helpers.
- The `dpi` group is added to `config/static/semantic-enforced-scopes.txt`.
- No behavior change.

## Capabilities

### New Capabilities

- `semantic-structure-dpi`: the `dpi` group has no `tangle`, `shallow-module`, or `field-leak` finding.

### Modified Capabilities

- None.

## Impact

- `native/rust/crates/dpi/ripdpi-config` and `native/rust/crates/dpi/ripdpi-desync-runtime`. A narrower model API changes calls in the `runtime` and `tunnel` crates that use it.
- The parsed configuration, its defaults, and the CLI syntax do not change. No JNI, protobuf, wire, or storage contract changes.
