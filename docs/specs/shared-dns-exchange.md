# shared-dns-exchange Specification

## Purpose

Share an upstream DNS exchange among overlapping client queries while preserving the resolution context and each client transaction.

## Requirements

### Requirement: REQ-DNS-SHARE — Share eligible concurrent DNS queries

The resolver SHALL use one upstream exchange for overlapping equivalent standard queries in the same resolution context and return the correct transaction ID to each caller.

#### Scenario: Two clients request the same record
- **WHEN** clients submit identical eligible queries apart from the transaction ID while the first is pending
- **THEN** one upstream exchange serves both callers and each receives its own ID

#### Scenario: Requests use different semantics or routes
- **WHEN** the query type, wire options, selected upstream context or direct network generation differs
- **THEN** each request uses its own exchange

#### Scenario: A caller leaves
- **WHEN** one caller cancels while another still needs the response
- **THEN** the other caller can finish, and dropping the last caller releases pending work

#### Scenario: A previous exchange has finished
- **WHEN** a new request arrives after a success or failure
- **THEN** it can start a new exchange under the existing cache policy

#### Scenario: Another ID needs an authenticated response
- **WHEN** a pending reply has a transaction signature and another client requested a different ID
- **THEN** the first client receives the original bytes and the other client performs an independent exchange
