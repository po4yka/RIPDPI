# Change: Fix semantic findings in the tunnel and platform groups

Task ID: `RST-1796407413965236`

## Why

Lane W2-4 (`RST-1796376283462360`) left `tunnel` at 0 `tangle`, 2 `shallow-module`, and 2 `field-leak` findings and `platform` at 0/1/0 on `0f6af0c071`. The fixes need redesigns, so the owner moved them to wave 3 of epic `EPC-1796024149053262` on 2026-12-04.

- `ripdpi-tunnel-core` `io_loop::packet` shows 17 of its 27 functions. Moving the reply builders to `io_loop/reply/` gave `io_loop` 18 members (limit 15), and the crate `src/` already has 15.
- `ripdpi-tunnel-core` `udp_assoc::association_state` shows 23 of 25, and `UdpAssociations` leaks on `entries` and `quic_hellos`.
- `ripdpi-runtime-platform` `socket` shows 14 of 23. Moving `name_lookup` and `udp_error_queue` to the top level gives `src` 17 members (limit 15).

## What Changes

- `io_loop` gets a new layout that keeps each directory at 15 members or fewer.
- The UDP association registry owns the eviction heap, destination expiry, lease retirement, and QUIC hello tracking. One activity-clock type replaces three free functions.
- `ripdpi-runtime-platform` `socket` gets a new layout or a narrower API.
- `tunnel` and `platform` are added to `config/static/semantic-enforced-scopes.txt`.
- No behavior change.

## Capabilities

### New Capabilities

- `semantic-structure-tunnel-platform`: the `tunnel` and `platform` groups have no `tangle`, `shallow-module`, or `field-leak` finding.

### Modified Capabilities

- None.

## Impact

- `native/rust/crates/tunnel/ripdpi-tunnel-core` and `native/rust/crates/platform/ripdpi-runtime-platform`. Many `udp_assoc` test fixtures change. A narrower `socket` API changes calls in the `runtime` crates.
- No JNI, protobuf, wire, or storage contract changes.
