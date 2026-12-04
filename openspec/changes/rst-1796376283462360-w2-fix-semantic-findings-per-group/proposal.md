# Change: Fix semantic structure findings in each Rust group

Task ID: `RST-1796376283462360`

## Why

`scripts/ci/check_structure_semantic.py` runs in report mode. The last report has 18 `tangle`, 42 `shallow-module`, and 53 `field-leak` findings; it has no counts for each group yet. Parent epic: `EPC-1796024149053262`, requirement `REQ-STRUCT-DEPTH`.

## What Changes

- Each Rust group fixes its semantic findings and adds its scope to the semantic enforced list.
- The nightly CI job from `CIC-1796376194545083` enforces the listed scopes.
- No behavior change.

## Capabilities

### New Capabilities

- `semantic-structure-groups`: each Rust group has no `tangle`, `shallow-module`, or `field-leak` finding.

### Modified Capabilities

- None.

## Impact

- All crates in `native/rust/crates/`. Public API changes stay inside the workspace.
- No JNI, protobuf, wire, or storage contract changes.
