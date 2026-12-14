# engine-platform-port Specification

## Purpose

Engine crates reach socket options, polling, and OS error codes only through one port that the platform group owns, so a new host platform has one place to implement.

## Requirements

### Requirement: REQ-W2PORT-OS-CALLS — Engine crates use the platform port

Production code of the crates in the `dpi`, `runtime`, `tunnel`, and `diagnostics` groups MUST NOT list `libc` or `nix` in `[dependencies]`. It MUST set socket options, poll descriptors, and classify OS errors through the port in the `platform` group.

#### Scenario: A direct OS dependency in an engine crate

- **WHEN** a crate in one of the four groups lists `libc` or `nix` in `[dependencies]`
- **THEN** the enforced platform-port gate fails and names the crate.

### Requirement: REQ-W2PORT-SAME-BEHAVIOR — The port keeps current results

Each call routed through the port MUST give the same result on Android and Linux as the direct call it replaces: the same socket option level, name, and value, the same poll outcome, and the same error classification.

#### Scenario: A read-only file system error

- **WHEN** an engine operation fails with `EROFS`
- **THEN** the port classifies it as before and the caller takes the same branch.
