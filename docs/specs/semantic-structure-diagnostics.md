# semantic-structure-diagnostics Specification

## Purpose

The `diagnostics` group keeps deep modules: no tangles, no shallow modules, and no writes into the guarded fields of another module's struct, checked each night.

## Requirements

### Requirement: REQ-W3DGN-ZERO — The diagnostics group is at zero semantic findings

The `diagnostics` group MUST have zero `tangle`, `shallow-module`, and `field-leak` findings and MUST be in the semantic enforced list. A fix MUST change the structure that the finding names; a widened baseline or allowlist, a `pub use` shim, a module nested into a neighbour, or a `misc` directory MUST NOT be the fix.

#### Scenario: A new helper in the candidate builders

- **WHEN** a change adds public helpers to `config_builders` that only one sibling uses
- **THEN** `check_structure_semantic.py --check` fails and names the shallow module.

### Requirement: REQ-W3DGN-WIRE — The restructure keeps the wire schema

The change MUST NOT change the diagnostics wire schema, its schema-version constants, or a probe result.

#### Scenario: A scan report after the restructure

- **WHEN** an existing diagnostics scan is serialized
- **THEN** it matches the existing golden contract fixtures without a bless.
