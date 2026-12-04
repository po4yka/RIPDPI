## Purpose

The `runtime` group keeps deep modules: no tangles, no shallow modules, and no writes into the guarded fields of another module's struct, checked each night.

## ADDED Requirements

### Requirement: REQ-W3RT-ZERO — The runtime group is at zero semantic findings

The `runtime` group MUST have zero `tangle`, `shallow-module`, and `field-leak` findings and MUST be in the semantic enforced list. A fix MUST change the structure that the finding names; a widened baseline or allowlist, a `pub use` shim, a module nested into a neighbour, or a `misc` directory MUST NOT be the fix.

#### Scenario: A new field leak in the runtime group

- **WHEN** code outside `RuntimeState` writes to a guarded field of `RuntimeState`
- **THEN** `check_structure_semantic.py --check` fails and names the struct and the field.

### Requirement: REQ-W3RT-BEHAVIOR — The restructure keeps behavior

The change MUST NOT change runtime behavior. The workspace tests of the `runtime` group and their consumers MUST pass unchanged apart from moved paths and the replaced round-outcome calls.

#### Scenario: A desync round outcome after the API change

- **WHEN** a desync round succeeds, is inconclusive, or fails
- **THEN** the runtime records the same outcome as before the change, and the existing desync adapter tests pass.
