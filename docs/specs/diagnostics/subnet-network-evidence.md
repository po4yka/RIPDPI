# diagnostics/subnet-network-evidence Specification

## Purpose

TBD - created by archiving change subnet-network-evidence. Update Purpose after archive.

## Requirements

### Requirement: REQ-SUBNET-NETWORK-EVIDENCE

The tools MUST keep IP transport reachability, HTTPS results and network selectivity separate.

#### Scenario: Only transport is reachable

- **WHEN** three sampled addresses encounter TLS failures after connecting and no HTTPS response arrives
- **THEN** the subnet result shows the measured counts and cannot assert allowlist membership

#### Scenario: Inadequate controls

- **WHEN** comparison targets are missing, the run is interrupted or all failed controls belong to one provider
- **THEN** the network check retains the observations and reports insufficient evidence to establish selectivity

#### Scenario: Independent and repeatable contrast

- **WHEN** independent declared groups consistently succeed and independent comparison groups consistently fail at the same transport stage across complete repeats
- **THEN** the matrix can report observed selective availability without assigning a cause
