# tls-address-name-matrix Specification

## Purpose

TBD - created by archiving change compare-tls-addresses-and-names. Update Purpose after archive.

## Requirements

### Requirement: REQ-TLS-MATRIX-001 — Compare two addresses and two names

The manual direct-network diagnostic SHALL accept two distinct IP literals and two distinct DNS names and attempt four fresh TLS connections on port 443. Each attempt SHALL connect to its specified address and verify the peer for its specified name.

#### Scenario: Four connections succeed

- **WHEN** both endpoints present trusted certificates for both names
- **THEN** the result shows four successful handshakes.

#### Scenario: One name or one address behaves differently

- **WHEN** the two cells for one name or the two cells for one address succeed and the opposite cells fail
- **THEN** the result identifies the observed axis only when the evidence supports it. A failure before the name is sent cannot support a name pattern.

#### Scenario: The observations do not identify an axis

- **WHEN** an attempt reports a certificate error, the scan stops early, or its network scope changes
- **THEN** the result retains the cell observations and withholds a name or address conclusion.

#### Scenario: Report export

- **WHEN** the user exports a redacted report
- **THEN** it can contain the four cell outcomes without either IP address or DNS name.

#### Scenario: Existing single-endpoint run

- **WHEN** the user supplies only the original endpoint and two names
- **THEN** the original TLS hop comparison remains available and its saved reports remain readable.
