# semantic-structure-shared-apis Specification

## Purpose

The `foundation` and `dns` groups keep deep modules: each shared API shows a small entry point and hides its helpers, checked each night.

## Requirements

### Requirement: REQ-W3SHA-ZERO — The foundation and dns groups are at zero semantic findings

The `foundation` and `dns` groups MUST have zero `tangle`, `shallow-module`, and `field-leak` findings and MUST be in the semantic enforced list. A fix MUST change the structure that the finding names; a widened baseline or allowlist, a `pub use` shim, a module nested into a neighbour, or a `misc` directory MUST NOT be the fix.

#### Scenario: A new resolve variant in ripdpi-ech-dns

- **WHEN** a change adds another public `resolve_*` function next to the request API
- **THEN** `check_structure_semantic.py --check` fails if the crate root again shows most of its functions.

### Requirement: REQ-W3SHA-BEHAVIOR — The narrower APIs keep behavior

The change MUST NOT change encrypted DNS resolution, TLS parsing or mutation, HTTP CONNECT handling, ECH selection, or the WebSocket transport. A change to the `ripdpi-ws-transport-port` contract MUST update its API snapshot in the same series.

#### Scenario: ECH config resolution after the request API

- **WHEN** masque resolves an outbound ECH config through encrypted DNS
- **THEN** it gets the same config as before the change, and the `ripdpi-ech-dns` and masque tests pass.
