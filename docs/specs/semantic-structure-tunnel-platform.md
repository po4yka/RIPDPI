# semantic-structure-tunnel-platform Specification

## Purpose

The `tunnel` and `platform` groups keep deep modules: no tangles, no shallow modules, and no writes into the guarded fields of another module's struct, checked each night.

## Requirements

### Requirement: REQ-W3TP-ZERO — The tunnel and platform groups are at zero semantic findings

The `tunnel` and `platform` groups MUST have zero `tangle`, `shallow-module`, and `field-leak` findings and MUST be in the semantic enforced list. A fix MUST change the structure that the finding names; a widened baseline or allowlist, a `pub use` shim, a module nested into a neighbour, or a `misc` directory MUST NOT be the fix.

#### Scenario: A new write into the UDP association registry

- **WHEN** code outside `UdpAssociations` writes to `entries` or `quic_hellos`
- **THEN** `check_structure_semantic.py --check` fails and names the struct and the field.

### Requirement: REQ-W3TP-BEHAVIOR — The restructure keeps behavior

The change MUST NOT change tunnel or socket behavior. UDP association eviction, destination expiry, lease retirement, and QUIC hello tracking MUST keep their current results.

#### Scenario: An idle UDP association expires

- **WHEN** a UDP association stays idle past its timeout
- **THEN** the registry evicts it at the same time as before the change, and the `udp_assoc` tests pass.
