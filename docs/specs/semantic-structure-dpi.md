# semantic-structure-dpi Specification

## Purpose

The `dpi` group keeps deep modules: no tangles, no shallow modules, and no writes into the guarded fields of another module's struct, checked each night.

## Requirements

### Requirement: REQ-W3DPI-ZERO — The dpi group is at zero semantic findings

The `dpi` group MUST have zero `tangle`, `shallow-module`, and `field-leak` findings and MUST be in the semantic enforced list. A fix MUST change the structure that the finding names; a widened baseline or allowlist, a `pub use` shim, a module nested into a neighbour, or a `misc` directory MUST NOT be the fix.

#### Scenario: A tangle between filters and parsing returns

- **WHEN** `FilterSet` calls into profile parsing and profile parsing calls into `FilterSet` again
- **THEN** `check_structure_semantic.py --check` fails and names the tangle.

### Requirement: REQ-W3DPI-BEHAVIOR — The restructure keeps the configuration

The change MUST NOT change how a configuration is parsed or which desync steps it produces.

#### Scenario: A CLI profile parses after the change

- **WHEN** an existing CLI profile or fake profile is parsed
- **THEN** it produces the same model as before the change, and the `ripdpi-config` and golden contract tests pass.
