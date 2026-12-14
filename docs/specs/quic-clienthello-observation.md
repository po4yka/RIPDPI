# quic-clienthello-observation Specification

## Purpose

TBD - created by archiving change reassemble-quic-clienthello. Update Purpose after archive.

## Requirements

### Requirement: REQ-QUIC-OBS-001 — Recognize complete client Initial flights

The observer SHALL recognize complete QUIC v1 and v2 ClientHello messages across UDP datagrams. It SHALL use authenticated Initial CRYPTO offsets, isolate flows and connection attempts, and bound the number, size and age of incomplete observations.

#### Scenario: Reordered or repeated datagrams

- **WHEN** authenticated CRYPTO ranges cover the same ClientHello in any order, including identical retransmissions
- **THEN** recognition succeeds only after every required byte has arrived

#### Scenario: Incomplete or unrelated traffic

- **WHEN** observations have different flow or connection identities, missing ranges, conflicting bytes, or invalid protection
- **THEN** the observer does not combine them into a confirmed ClientHello

#### Scenario: Optional server name

- **WHEN** a complete ClientHello has no SNI
- **THEN** the observer identifies it without publishing a hostname

#### Scenario: Runtime recognition

- **WHEN** a completing datagram reaches a proxy or TUN consumer
- **THEN** that consumer can use the confirmed name without delaying prior datagrams or treating handshake-relative offsets as positions in the current packet
