# diagnostic-evidence-authority Specification

## Purpose

TBD - created by archiving change verified-diagnostic-evidence. Update Purpose after archive.

## Requirements

### Requirement: REQ-DGN-1795238144093160-001 — Direct-path learning requires current origin

The learner MUST accept a proxy observation only while its producing runtime and physical network generation remain current.

#### Scenario: The network changes before consumption

- **WHEN** a proxy reads an observation from its queue and the physical network changes before learning
- **THEN** the result does not change remembered direct-path policy

### Requirement: REQ-DGN-POLICY-REVISION — Bind session results to the applied policy

The app MUST assign a new row ID when a remembered policy changes for the same network and mode. Validation of identical content MUST keep the ID, add one success and retain the total failure count.

#### Scenario: A policy changes before a result arrives

- **GIVEN** a session used policy A and the app saved policy B for the same network and mode
- **WHEN** a late write or a replay delivers a result from A
- **THEN** B keeps its own counters, strategy signature and application time
- **AND** the app completes the terminal record with incomplete policy evidence and emits no failure handover for A

#### Scenario: A policy changes after publication

- **GIVEN** a pending handover references a policy revision that the app has since replaced
- **WHEN** the app acknowledges or discards that handover
- **THEN** the app removes the delivery and its verified dependency together
- **AND** an invalid delivery or policy ID cannot authorize removal of the dependency

### Requirement: REQ-DGN-1795238144093160-002 — A revoked VPN route cannot authorize a diagnosis

The app MUST retain measured facts from an in-path run with a revoked VPN route and mark route-dependent conclusions as inconclusive.

#### Scenario: The runtime changes on the same network

- **WHEN** the VPN route lease is revoked during a scan on unchanged Wi-Fi
- **THEN** the partial report cannot establish an in-path comparison or authorize policy updates

### Requirement: REQ-DGN-1795238144093160-003 — Interference claims require related evidence

The classifier MUST keep SNI observations on different targets separate.

#### Scenario: Different targets produce the observations

- **WHEN** the control succeeds on one target and another target fails
- **THEN** the app keeps the separate facts and does not infer a shared SNI cause

### Requirement: REQ-DGN-1795238144093160-004 — Automatic DNS updates require verified recovery

The app MUST require verified recovery for the same DNS question on the current path before it applies or remembers a resolver change.

#### Scenario: The same query recovers

- **WHEN** a completed scan verifies recovery for the affected DNS query through a trusted resolver on the current path
- **THEN** the app can apply the eligible DNS override and remember the verified path

### Requirement: REQ-DGN-SETTLED — Use settled results

#### Scenario: Use settled results

- **WHEN** a scan has a staged report or the service failed to recover
- **THEN** the app MUST exclude that scan from strategy activation and profile success counts

### Requirement: REQ-DGN-CONTEXT — Use the same probe context in history

#### Scenario: Use the same probe context in history

- **WHEN** TLS reachability confirms compatible CDN DNS variation
- **THEN** profile history MUST count the same healthy observation as the scan view

### Requirement: REQ-DGN-KEYLOG — Limit the lifetime of debug keys

#### Scenario: Limit the lifetime of debug keys

- **WHEN** a scan with diagnostic key logging ends or the process exits
- **THEN** the app MUST rotate the log after normal cleanup and remove abandoned logs at the first retention pass after 24 hours

### Requirement: REQ-DGN-QUALITY — Describe measurement repeatability

#### Scenario: Describe measurement repeatability

- **WHEN** measurements conflict or device constraints limit the evidence
- **THEN** the scan detail MUST distinguish conflict, insufficient evidence, probable results and repeated observations on multiple targets

### Requirement: REQ-DGN-STATS — Keep latency samples comparable

#### Scenario: Keep latency samples comparable

- **WHEN** a probe repeats for the same endpoint
- **THEN** the detail MUST show the median and range of available latency samples and show p95 only with at least 20 samples

### Requirement: REQ-DGN-PAIR — Compare saved runs

#### Scenario: Compare saved runs

- **WHEN** the user selects another run for the same profile
- **THEN** history MUST compare successful check counts only for completed runs with matching targets, probe counts and pack versions
- **AND** if neither run records a pack version, show only the observed counts with an explicit warning.

### Requirement: REQ-DGN-NODE-CONTEXT — Bind a node result to its server name

#### Scenario: Export the measured context

- **WHEN** the user selects the export with SNI
- **THEN** the app MUST sign the canonical server name and the measurement together in a separate context document. The deployment export retains schema v2.

### Requirement: Search retained history

#### Scenario: A match is older than the recent list

- **WHEN** a user searches or filters connections, diagnostic sessions or events
- **THEN** history MUST search all retained rows in bounded pages with stable ordering for equal timestamps.
- **AND** matching MUST include localized display labels. Clearing filters MUST restore the recent list.

#### Scenario: Only the event query changes

- **WHEN** the user edits an event filter with a saved scan open
- **THEN** the app MUST keep the rendered scan detail and connection rows. History projections MUST run on the background dispatcher and update on locale changes.
