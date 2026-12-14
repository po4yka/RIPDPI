---
id: DGN-1795868945773730
title: Sign filtered-side node address checks for deploy admission
area: diagnostics
priority: high
---

Pending verification: Producer, screen and v2 tests are implemented; awaiting PR review and device acceptance. The full app unit suite ran out of test heap locally.

## Goal

An operator runs a RIPDPI diagnostics address check on a device in the filtered network against a new node listener. The check completes a TCP connect, a TLS handshake and a bulk transfer on that connection and exports one signed attestation in the deploy contract `node-address-check` version 2. The deployer uses the attestation to admit the node address into RIPDPI bundles. Server counterpart: `po4yka/ripdpi-vpn-deploy#OPS-1795704918170150`.

## Context

- The deploy gate is on in every RIPDPI bundle path: `make emit-bundle`, device issuance, device migration and subscription token delivery. It refuses when no trusted, fresh attestation for the exact address exists. Until this producer ships, the operator cannot produce an admissible attestation, so these paths refuse for every node.
- The contract source of truth is `contract/node-address-check.schema.json` with the signed fixture `contract/node-address-check.golden.json` in ripdpi-vpn-deploy. The deploy `contract-sync` job fails on main since PR 777 because `core/data/src/test/resources/contract/` here does not contain these two files.
- Deploy rules that the producer must satisfy: `vantage.side` is always `filtered`; `probes.tls` is `not_run` when `probes.tcp` did not pass; `probes.bulk` is a post-handshake transfer on the same TLS connection of an exact body of at least 65536 bytes each way and is `not_run` when `probes.tls` did not pass; the deployer admits an address only when tcp, tls and bulk all pass; an ICMP result is a hint only and never admits an address; the signature is Ed25519 over the record; the deployer trusts one public key per vantage device and ignores attestations older than seven days.

## Acceptance criteria

- The two contract files are vendored byte-for-byte, `vendored-deploy-contracts.sha256` is updated, and the deploy `contract-sync` job passes.
- A diagnostics action runs a TCP connect, a TLS handshake and a bulk transfer of an exact 65536-byte body in each direction on that connection to an operator-entered address and port and records each probe result by stage, with ICMP recorded only as a hint.
- The app generates one Ed25519 key per device, keeps its seed sealed by a non-exportable Android Keystore key, shows the public key for the operator trust file, and never exports the private key.
- The app exports one attestation file that validates against the vendored schema; a test signs a record and checks it against the vendored golden fixture format, and a tampered record fails verification.
- The attestation carries no data about the user network beyond the fields that the schema requires, and the action is not part of automatic diagnostics or field reports.

## Ownership

Diagnostics owns the probe and the export; the vendored contract directory is a serialized lane shared with other contract tasks.

## Remaining steps

- [ ] The app exports one attestation file that validates against the vendored schema, and a tampered record fails signature verification in a test
- [ ] The attestation carries only the fields that the schema requires, and the action is not part of automatic diagnostics or field reports

## Spec changes on completion

Apply these to `docs/specs/` in the commit that finishes the task.

### `docs/specs/node-address-check-producer.md`

##### Purpose

Define the observable completion contract for Sign filtered-side node address checks for deploy admission. An operator runs a diagnostics address check from a device in the filtered network and exports one signed attestation in the deploy contract node-address-check version 2, so the deployer can admit a new node address into RIPDPI bundles.

##### ADDED Requirements

###### Requirement: REQ-DGN-1795868945773730-001 — The two node-address-check contract files are vendored byte-for-byte, vendore...

The RIPDPI implementation MUST satisfy this portfolio criterion: The two node-address-check contract files are vendored byte-for-byte, vendored-deploy-contracts.sha256 is updated, and the deploy contract-sync job passes.

####### Scenario: Verify criterion 1

- **WHEN** the linked change is exercised under the conditions defined by the portfolio task
- **THEN** the observed result MUST demonstrate that the two node-address-check contract files are vendored byte-for-byte, vendored-deploy-contracts.sha256 is updated, and the deploy contract-sync job passes

###### Requirement: REQ-DGN-1795868945773730-002 — A diagnostics action runs a TCP connect, a TLS handshake and a bulk transfer ...

The RIPDPI implementation MUST satisfy this portfolio criterion: A diagnostics action runs a TCP connect, a TLS handshake and a bulk transfer of an exact 65536-byte body in each direction on that connection to an operator-entered address and port and records each probe result by stage, with ICMP recorded only as a hint.

####### Scenario: Verify criterion 2

- **WHEN** the linked change is exercised under the conditions defined by the portfolio task
- **THEN** the observed result MUST demonstrate that a diagnostics action runs a TCP connect and a TLS handshake to an operator-entered address and port and records each probe result by stage, with ICMP recorded only as a hint

###### Requirement: REQ-DGN-1795868945773730-003 — The app generates one Ed25519 key per device, keeps its seed sealed by a non-...

The RIPDPI implementation MUST satisfy this portfolio criterion: The app generates one Ed25519 key per device, keeps its seed sealed by a non-exportable Android Keystore key, shows the public key for the operator trust file, and never exports the private key.

####### Scenario: Verify criterion 3

- **WHEN** the linked change is exercised under the conditions defined by the portfolio task
- **THEN** the observed result MUST demonstrate that the app generates one Ed25519 key per device in Android Keystore or an equivalent hardware-backed store, shows the public key for the operator trust file, and never exports the private key

###### Requirement: REQ-DGN-1795868945773730-004 — The app exports one attestation file that validates against the vendored sche...

The RIPDPI implementation MUST satisfy this portfolio criterion: The app exports one attestation file that validates against the vendored schema, and a tampered record fails signature verification in a test.

####### Scenario: Verify criterion 4

- **WHEN** the linked change is exercised under the conditions defined by the portfolio task
- **THEN** the observed result MUST demonstrate that the app exports one attestation file that validates against the vendored schema, and a tampered record fails signature verification in a test

###### Requirement: REQ-DGN-1795868945773730-005 — The attestation carries only the fields that the schema requires, and the act...

The RIPDPI implementation MUST satisfy this portfolio criterion: The attestation carries only the fields that the schema requires, and the action is not part of automatic diagnostics or field reports.

####### Scenario: Verify criterion 5

- **WHEN** the linked change is exercised under the conditions defined by the portfolio task
- **THEN** the observed result MUST demonstrate that the attestation carries only the fields that the schema requires, and the action is not part of automatic diagnostics or field reports
