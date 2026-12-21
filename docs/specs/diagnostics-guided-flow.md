# diagnostics-guided-flow Specification

## Purpose

Make local diagnostics understandable, cancellable, and actionable while preserving the limits of measured evidence.

## Requirements

### Requirement: REQ-UX-CONTROLS — Stable run controls

The app MUST expose quick analysis and a stop action for the complete Home analysis, and MUST preserve the active scan profile identity.

#### Scenario: Stop a composite run

- **WHEN** the user stops an active Home analysis
- **THEN** the complete run stops and no later stage starts.

#### Scenario: Select a profile during a run

- **WHEN** a scan is active
- **THEN** a profile change cannot alter the running scan or its progress labels.

### Requirement: REQ-UX-OWNERSHIP — Full-run admission ownership

The diagnostics runtime MUST hold one Home run lease through teardown and MUST reject unrelated manual or automatic scan admission and profile mutation while the lease is held.

#### Scenario: Admit a scan between composite stages

- **WHEN** the Home lease is active and no native session is running
- **THEN** only a stage with the same owner ID can start; unrelated scans and profile mutation are rejected.

#### Scenario: Release a stopped Home run

- **WHEN** cancellation teardown completes
- **THEN** the lease is released and new manual scans can start.

### Requirement: REQ-UX-ACTIONS — Honest next actions

The app MUST use the saved persona for disclosure and MUST describe each recommendation action according to its actual effect.

#### Scenario: Review a recommended change

- **WHEN** the user selects a recommendation
- **THEN** the app shows the concrete configuration and measurement scope before any connection change.

#### Scenario: Recheck a result

- **WHEN** the user requests a recheck
- **THEN** the app starts a measured check and keeps changed-network evidence distinct.

### Requirement: REQ-UX-EVIDENCE — Readable and complete results

The app MUST show run controls before catalogs, concise result groups before attempts, and preserve transfer and stage evidence in explicit local copy operations.

#### Scenario: Inspect a matrix result

- **WHEN** results are available
- **THEN** the summary is visible and the target attempts and catalog can be expanded.

#### Scenario: Copy partial evidence

- **WHEN** a partial transfer or connection result is copied
- **THEN** measured values, reason, scope, and unknown states are retained without a fabricated cause.

### Requirement: REQ-UX-CAUSE — Bounded classification

The app MUST NOT claim an IP or SNI blocking mechanism from one transport failure without comparative evidence.

#### Scenario: A connection is refused or reset

- **WHEN** Blockcheck has only one failed connection observation
- **THEN** it reports the observation with an unknown mechanism.

### Requirement: Identify the checked node

#### Scenario: The operator edits a target

- **WHEN** the address, port or server name changes during a check
- **THEN** the app discards the result for the previous target and does not offer its export.

#### Scenario: Node check key unavailable

- **WHEN** the key store fails
- **THEN** the screen reports the error and permits another check.

#### Scenario: Command mode is enabled

- **WHEN** command settings are active
- **THEN** both Home and Diagnostics prevent Home analysis from starting.

#### Scenario: Custom domains do not apply

- **WHEN** only Telegram or DNS availability probes are selected
- **THEN** invalid custom domains do not prevent the run.

#### Scenario: Display a node result

- **WHEN** a signed node result is available
- **THEN** the screen translates stage outcomes and preserves their wire values in the signed document.

#### Scenario: Inspect the checked server name

- **WHEN** the app displays a node attestation
- **THEN** the local result shows the checked address, port and SNI. The external version 2 attestation covers the address and port only.

### Requirement: Manage private diagnostic data

#### Scenario: Remove one category

- **WHEN** the user opens diagnostic data in advanced settings
- **THEN** the app shows estimated payload sizes and retention for history, remembered networks, cached archives, packet captures and TLS key logs.
- **WHEN** the user confirms deletion of one category while idle
- **THEN** only that category is cleared. Exported copies outside the app remain intact.
- **WHEN** the runtime, a scan, a capture or an export is active
- **THEN** the app refuses deletion and permits a retry after the operation ends.

### Requirement: Periodic diagnostics retention

#### Scenario: An archive expires while the process stays alive

- **WHEN** periodic retention runs without a new export
- **THEN** the archive owner MUST remove ZIP files older than 72 hours and their records, reconcile prepared exports and clean packet captures under the export lock.
- **AND** scheduled cleanup MUST work without loading the native scan engine.

#### Scenario: Retain history independently of runtime sampling

- **WHEN** the monitor saves telemetry
- **THEN** the sample MUST NOT trigger history cleanup.
- **WHEN** daily maintenance runs or the saved retention period changes to a positive number of days
- **THEN** the worker MUST use the latest period and skip history deletion if retention is disabled.
- **WHEN** a pending terminal outbox or raw path settlement protects records
- **THEN** the worker MUST preserve them, clean expired files and request at most three retries before the next daily pass.
