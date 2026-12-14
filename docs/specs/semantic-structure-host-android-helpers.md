# semantic-structure-host-android-helpers Specification

## Purpose

The `host`, `android`, and `helpers` groups keep deep modules, and the JNI and uid-0 boundaries each have one owner, checked each night.

## Requirements

### Requirement: REQ-W3HAH-ZERO — The host, android, and helpers groups are at zero semantic findings

The `host`, `android`, and `helpers` groups MUST have zero `tangle`, `shallow-module`, and `field-leak` findings and MUST be in the semantic enforced list. A fix MUST change the structure that the finding names; a widened baseline or allowlist, a `pub use` shim, a module nested into a neighbour, or a `misc` directory MUST NOT be the fix.

#### Scenario: A telemetry counter written from outside its owner

- **WHEN** code outside `ProxyTelemetryState` writes one of its counters
- **THEN** the code does not compile, because the counter is private.

### Requirement: REQ-W3HAH-CONTRACTS — The JNI and uid-0 contracts do not change

The change MUST NOT change a `Java_*` symbol, a JNI descriptor, a Kotlin class name, or the root-helper command protocol. Each raw fd adopted at the uid-0 boundary MUST have exactly one owner.

#### Scenario: A JNI call after the layout change

- **WHEN** Kotlin calls a `ripdpi-tunnel-android` native method
- **THEN** the same `Java_*` symbol runs, and the JNI contract tests pass.
