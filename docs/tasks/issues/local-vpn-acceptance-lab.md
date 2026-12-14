---
id: TST-1791477382746187
title: Build reproducible local VPN acceptance lab
area: testing
priority: high
---

Pending verification: Implementation is ready for review. Real Android TUN and packet-engine validation remain blocked by local disk capacity; required CI evidence is pending.

## Goal

Run reproducible local Android VPN acceptance against independent protocol peers,
with a Linux router for controlled faults and evidence that distinguishes native
interop, Android TUN traffic, packet fidelity, and external-provider acceptance.

## Acceptance criteria

- One manifest drives local and CI selection, required scenarios, peer versions,
  evidence levels, and explicit external-provider boundaries.
- A strict runner rejects missing, skipped, stale, or incomplete mandatory evidence
  and emits JSON and JUnit reports with source and artifact identities.
- A disposable ARM64 Lima VM hosts isolated Linux routing and protocol peers;
  TCP and UDP path controls prove that faults affect the selected data path.
- Android acceptance uses real native libraries, separate-UID traffic, peer
  receipts, positive and negative authentication, restart, and no-bypass checks.
- Existing independent Xray, AWG, SSH, Mieru, and AnyTLS peers are reused;
  supported local protocol and fault scenarios have executable adapters.
- Packet-fidelity checks run on Linux paths and never infer original packets
  from an emulator NAT or a TCP forwarding proxy.
- Local correctness, CI, Android, VM, and external-provider evidence remain
  separate. Missing runtime prerequisites fail visibly, never report success.

## Ownership

- Coordinator: portfolio/OpenSpec, test-lab/acceptance manifest and orchestration,
  shared evidence contracts, documentation, justfile, and CI integration.
- VM worker: test-lab/acceptance/vm/**, test-lab/lima/ripdpi-acceptance.yaml,
  existing ripdpi-netem.yaml readiness fix, and VM-specific tests.
- Android worker: scripts/ci/run-android-local-acceptance.py, Android acceptance
  adapters/tests, scripts/fixtures/xray-provider-peer/**, and their focused runner tests.
- Peer worker: test-lab/acceptance/peers/**, protocol peer adapters and tests, and Hysteria2 native interop tests.
- Each worker uses a separate worktree. The coordinator integrates commits.
  Shared manifests, task files, workflow files, Cargo.lock, dependency versions,
  schemas, and production registries have one coordinator writer.

## Remaining steps

- [ ] Implement real Android local acceptance and configurable peer endpoints
- [ ] Integrate CI documentation and observed combined validation

## Spec changes on completion

Apply these to `docs/specs/` in the commit that finishes the task.

### `docs/specs/local-vpn-acceptance.md`

##### Purpose

Provide reproducible local VPN acceptance with explicit protocol, Android, routing, and evidence boundaries.

##### ADDED Requirements

###### Requirement: REQ-LAB-CATALOG — Explicit coverage

The runner MUST validate unique scenario identities, protocol capabilities, evidence tiers, required artifacts, and executable adapters. External-provider requirements MUST remain distinct from local results.

####### Scenario: Explicit coverage control

- **WHEN** a manifest has unknown adapters, duplicate scenarios, or missing mandatory coverage
- **THEN** validation fails before execution.

###### Requirement: REQ-LAB-EVIDENCE — Strict evidence

The runner MUST bind results to the run ID, scenario, source revision, and artifact hashes; missing, skipped, stale, or failed mandatory evidence MUST prevent acceptance.

####### Scenario: Strict evidence control

- **WHEN** an adapter exits zero without complete matching evidence
- **THEN** the report records failure and the process exits nonzero.

###### Requirement: REQ-LAB-ROUTER — Controlled network path

The lab MUST create run-owned Linux routing and faults, prove TCP and UDP baseline/drop/recovery, and preserve unrelated network state during cleanup.

####### Scenario: Controlled network path control

- **WHEN** a fault is enabled on the selected path
- **THEN** counters identify the affected flow and removal restores service.

###### Requirement: REQ-LAB-ANDROID — Real Android traffic

Android acceptance MUST use real native libraries and separate-UID traffic with server receipts, wrong identity rejection, restart, and no direct bypass. Endpoint and ABI selection MUST support a native Mac ARM emulator and Linux CI.

####### Scenario: Real Android traffic control

- **WHEN** a required instrumentation test skips or a bad identity reaches the direct sentinel
- **THEN** acceptance fails.

###### Requirement: REQ-LAB-PEERS — Protocol peer execution

The lab MUST run existing independent Xray, AWG, SSH, Mieru, and AnyTLS peers and an independent Hysteria2 peer. Other local protocol contracts MUST identify their actual evidence tier.

####### Scenario: Protocol peer execution control

- **WHEN** a local protocol scenario runs
- **THEN** the result identifies the exact peer and tests executed without upgrading internal fixtures to independent interoperability.

###### Requirement: REQ-LAB-ISOLATION — Evidence and isolation boundaries

Packet fidelity MUST be measured on a Linux path before NAT or TCP forwarding. Runtime isolation and offline claims MUST require observed egress controls. Artifacts MUST exclude secrets and raw captures from public output.

####### Scenario: Evidence and isolation boundaries control

- **WHEN** only a host mock, NAT capture, or imported profile succeeds
- **THEN** the report does not claim Android, packet fidelity, or external-provider acceptance.

###### Requirement: REQ-LAB-AUTOMATION — Common entrypoint

Local commands and CI MUST consume the same manifest, report mandatory scenario results, and run cleanup after failures.

####### Scenario: Common entrypoint control

- **WHEN** a mandatory adapter times out or loses a fixture
- **THEN** the report names the failure and run-owned resources are cleaned.
