# diagnostics/scan-admission Specification

## Purpose

Define admission behavior for native scans, DNS-corrected re-probes and background probes.

## Requirements

### Requirement: REQ-DGN-1790433094681403-001 — Reserve admission across re-probe handoff

The implementation MUST keep an active scan admission slot from primary completion until the DNS-corrected re-probe has reserved its hidden slot or the attempt has failed and cleaned up.

#### Scenario: Re-probe preparation suspends

- **WHEN** DNS-corrected re-probe preparation suspends after the primary report completes
- **THEN** manual and automatic starts still observe an active scan and cannot start concurrently

#### Scenario: Re-probe registration succeeds

- **WHEN** the hidden re-probe bridge is registered
- **THEN** the primary bridge is cleaned before the re-probe starts and the hidden slot remains active

#### Scenario: Preparation or registration fails

- **WHEN** re-probe startup fails or is canceled
- **THEN** the primary bridge is cleaned and no stale admission slot remains

### Requirement: REQ-DGN-1790433094681403-002 — Preserve the admitted native scan

A native diagnostics session MUST accept at most one concurrent start. A rejected start MUST preserve the active scan identifier, deadline, progress, cancellation state and unread report.

#### Scenario: Two callers start scans on one handle

- **WHEN** two callers start scans with different identifiers on the same idle handle
- **THEN** one start succeeds and passive events retain the identifier of the admitted scan.

### Requirement: REQ-DGN-1790433094681403-003 — Keep the active runtime during background probes

A background probe MUST NOT stop, restart or replace a proxy or VPN runtime. The implementation MUST check the runtime state again when the probe enters the raw path. A scan that the user starts keeps its own stop and resume policy.

#### Scenario: A network handover occurs while the VPN runs

- **WHEN** a handover or strategy failure schedules a background probe and the runtime is not halted
- **THEN** the probe waits and the runtime continues without a stop command
- **AND** the delivery ends without a probe if the runtime does not halt during the retry window

#### Scenario: The runtime starts after probe admission

- **WHEN** the runtime starts before the admitted probe enters the raw path
- **THEN** the probe fails without network traffic and the runtime continues

#### Scenario: The runtime starts while the probe scans

- **WHEN** the runtime starts before the probe stores its result
- **THEN** the probe MUST NOT apply a temporary resolver override to that runtime

#### Scenario: The runtime is halted

- **WHEN** the runtime is halted during the retry window
- **THEN** the background probe can run on the raw path and does not start the runtime
