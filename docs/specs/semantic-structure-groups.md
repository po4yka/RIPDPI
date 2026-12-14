# semantic-structure-groups Specification

## Purpose

Each Rust group keeps deep modules: no tangles, no shallow modules, and no writes into the guarded fields of another module's struct, checked each night.

## Requirements

### Requirement: REQ-W2SEM-GROUPS — Each group at zero is enforced and each remaining finding has an owner

Each Rust group that has zero `tangle`, `shallow-module`, and `field-leak` findings MUST be in the semantic enforced list. Every remaining finding MUST be owned by one wave-3 task: `RST-1796407335377565` (`runtime`), `RST-1796407413965236` (`tunnel`, `platform`), `RST-1796407446172123` (`dpi`), `RST-1796407475082009` (`foundation`, `dns`), `RST-1796407513903195` (`diagnostics`), or `RST-1796407543326815` (`host`, `android`, `helpers`).

#### Scenario: A new field leak in an enforced group

- **WHEN** code outside a struct in an enforced group writes to a guarded field of that struct
- **THEN** `check_structure_semantic.py --check` fails and names the struct and the field.

#### Scenario: A remaining finding in a group that is not enforced

- **WHEN** the report lists a finding in a group outside the enforced list
- **THEN** the finding's crate is listed in the wave-3 task that owns its group.

### Requirement: REQ-W2SEM-NO-HIDING — A fix changes the structure

A fix MUST change the structure that the finding names. A moved `impl`, a re-export, a getter that returns a mutable reference, or a new subdirectory that keeps the same edges MUST NOT be the fix.

#### Scenario: A field leak hidden by a getter

- **WHEN** a lane replaces a field write with a call to a getter that returns `&mut` of the same field
- **THEN** the gate still reports the leak, and review rejects the change.
