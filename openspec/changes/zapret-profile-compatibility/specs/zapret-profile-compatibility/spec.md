## ADDED Requirements

### Requirement: REQ-COMPAT-001 — Report imported steps for the selected mode

The editor SHALL identify the strategy and step and explain how the selected execution path handles it before launch.

#### Scenario: Socket and packet differences

- **WHEN** the user opens the same profile in ordinary proxy mode and in a VPN mode with packet access
- **THEN** the report distinguishes socket byte and ordering guarantees from conditional packet operations

#### Scenario: Unknown or invalid input

- **WHEN** a draft contains an unknown operation, a custom Lua script or invalid input
- **THEN** the report identifies uncertainty or invalid input without running code or opening files

#### Scenario: Command line

- **WHEN** the user inspects an nfqws2 command
- **THEN** the report identifies its backend requirements and individual Lua calls
