# semantic-structure-runtime Specification

## Purpose

The semantic check covers all Rust runtime crates, including the proxy, its adapter, and the runtime API. It runs nightly and when the network revision or the enforced scopes change.

## Requirements

### Requirement: REQ-W3RT-ZERO — The runtime group has zero semantic findings

The `runtime` group MUST be in `config/static/semantic-enforced-scopes.txt`. It MUST have zero `tangle`, `shallow-module`, and `field-leak` findings. Fixes MUST change ownership or dependencies. A re-export, a directory change, or a wider baseline or allowlist alone MUST NOT count as a fix.

#### Scenario: A new field leak in the runtime group

- **WHEN** code outside the owner of `RuntimeState` writes to one of its guarded fields
- **THEN** `check_structure_semantic.py --check` fails and identifies the struct and the field.

### Requirement: REQ-W3RT-BEHAVIOR — Runtime behavior stays the same

The runtime and its consumers MUST preserve connection handling, retry decisions, and observable telemetry. Existing tests MUST retain their assertions when call sites move.

#### Scenario: A desync round ends

- **WHEN** a desync round succeeds, fails, or gives an inconclusive result
- **THEN** the runtime records the same outcome and the desync adapter tests pass.

#### Scenario: The proxy records an upstream connection

- **WHEN** the Android adapter enables the process quality window and a connection attempt ends
- **THEN** the session records the result once, the quality window counts failures as loss, and only a successful connection with a measured round-trip time adds a latency sample.
