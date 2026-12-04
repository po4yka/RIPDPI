## Purpose

Each Rust group keeps deep modules: no tangles, no shallow modules, and no writes into the guarded fields of another module's struct, checked each night.

## ADDED Requirements

### Requirement: REQ-W2SEM-GROUPS — Each Rust group is at zero semantic findings

Each Rust group MUST have zero `tangle`, `shallow-module`, and `field-leak` findings and MUST be in the semantic enforced list.

#### Scenario: A new field leak in an enforced group

- **WHEN** code outside a struct in an enforced group writes to a guarded field of that struct
- **THEN** the nightly semantic job fails and names the struct and the field.

### Requirement: REQ-W2SEM-NO-HIDING — A fix changes the structure

A fix MUST change the structure that the finding names. A moved `impl`, a re-export, a getter that returns a mutable reference, or a new subdirectory that keeps the same edges MUST NOT be the fix.

#### Scenario: A field leak hidden by a getter

- **WHEN** a lane replaces a field write with a call to a getter that returns `&mut` of the same field
- **THEN** the gate still reports the leak, and review rejects the change.
