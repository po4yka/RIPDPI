# tls-fallback-measurement Specification

## Purpose

TBD - created by archiving change tls-fallback-measurement. Update Purpose after archive.

## Requirements

### Requirement: REQ-TLS-FALLBACK-001 — Measure one delayed backup TLS connection

The tool SHALL compare two fresh rounds on the same endpoint and report the time to a verified handshake, socket count, and TLS stream byte counts.

#### Scenario: Fast primary

- **WHEN** the primary finishes before the backup delay
- **THEN** the comparison uses one connection in each round

#### Scenario: Slow or silent primary

- **WHEN** the primary remains pending at the backup delay
- **THEN** at most one backup starts, the first verified success wins, and all connections close by the deadline or cancellation

#### Scenario: TLS alert

- **WHEN** the peer sends a fatal TLS alert
- **THEN** the report records that outcome separately and does not treat it as silence or success
