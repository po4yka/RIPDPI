# Change: Fix semantic structure findings in each Rust group

Task ID: `RST-1796376283462360`

## Why

`scripts/ci/check_structure_semantic.py` runs in report mode. The counts on `52a24c3024` (Linux index) are 20 `tangle`, 46 `shallow-module`, and 75 `field-leak` findings in 14 groups. Parent epic: `EPC-1796024149053262`, requirement `REQ-STRUCT-DEPTH`.

## What Changes

- Each Rust group fixes the findings that need no redesign. A group that reaches zero is added to the semantic enforced list.
- Each remaining finding moves to one wave-3 task of the epic (owner decision, 2026-12-04).
- The nightly CI job from `CIC-1796376194545083` enforces the listed scopes.
- No behavior change.

## Capabilities

### New Capabilities

- `semantic-structure-groups`: each Rust group at zero `tangle`, `shallow-module`, and `field-leak` findings is enforced, and each remaining finding has a wave-3 owner.

### Modified Capabilities

- None.

## Impact

- All crates in `native/rust/crates/`. Public API changes stay inside the workspace.
- No JNI, protobuf, wire, or storage contract changes.
