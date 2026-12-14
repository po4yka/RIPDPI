# learned-host-actions Specification

## Purpose

Let users inspect, recheck and forget one host on one network.

## Requirements

### Requirement: REQ-LEARNED-HOST — Inspect and correct a single learned host decision

Settings SHALL show the host, network scope and available evidence for the decision. The user SHALL be able to forget that exact record and request a bounded recheck of the selected learned host on its active network. Other records SHALL keep their learned state.

#### Scenario: Forget one record

- **WHEN** the user forgets a host in one scope
- **THEN** only that record is removed and an old runtime flush cannot restore it

#### Scenario: Recheck a mistaken decision

- **WHEN** the user rechecks a listed host on its active network
- **THEN** the runtime obtains fresh evidence for that host and reports the outcome
- **AND** a late result cannot replace a deletion or cross a network handover

#### Scenario: The record or active network is unavailable

- **WHEN** the selected record no longer exists or its network is unavailable for recheck
- **THEN** the operation reports the state and preserves the other records
