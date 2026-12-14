# zapret-profile-compatibility Specification

## Purpose

TBD - created by archiving change zapret-profile-compatibility. Update Purpose after archive.

## Requirements

### Requirement: REQ-COMPAT-001 — Report imported steps for the selected mode

The editor SHALL identify the strategy and step and explain how the selected execution path handles it before launch.

#### Scenario: Socket and packet differences

- **WHEN** the user opens the same profile in ordinary proxy mode and in a VPN mode with packet access
- **THEN** the report distinguishes socket byte and ordering guarantees from conditional packet operations

#### Scenario: Unknown or invalid input

- **WHEN** a draft contains an unknown operation, a custom Lua script or invalid input
- **THEN** the report identifies uncertainty or invalid input without running code or opening files

### Requirement: REQ-COMPAT-002 — Restrict Extended command inspection to Extended

Only Extended SHALL inspect per-step behavior of commands for the privileged helper.

#### Scenario: Extended command line

- **WHEN** the user inspects an nfqws2 command in Extended
- **THEN** the report identifies its backend requirements and individual Lua calls

#### Scenario: Unsupported command in Play

- **WHEN** the user inspects a command that Play cannot run
- **THEN** the editor reports invalid configuration without a per-step command report
- **AND** the Play APK excludes the Extended command analyzer, privileged helper request code, and related messages
