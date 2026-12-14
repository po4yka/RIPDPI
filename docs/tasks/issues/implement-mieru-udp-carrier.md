---
id: OUT-1793433244049580
title: Implement the Mieru UDP carrier
area: outbound
priority: medium
parent: EPC-1786264762917457
---

## Goal

A Mieru profile with `protocol=udp` connects through the Mieru UDP carrier and interoperates with the pinned upstream server, instead of being rejected with `MieruError::UdpUnsupported`.

## Acceptance criteria

- [ ] `native/rust/crates/ripdpi-mieru/PROTOCOL.md` records the UDP underlay and session ARQ semantics transcribed from a pinned upstream tag and commit.
- [ ] The UDP carrier delivers exact, ordered bytes over a lossy, reordering loopback path, protects every carrier socket, and fails closed on AEAD errors.
- [ ] The upstream Mieru CI oracle runs `udp_*` cases that pass, and only then do the Mieru capability registry rows report UDP support.

## Context

Follow-up of OUT-1786264762917513, whose REQ-OUT-1786264762917513-007 allowed moving the deferred UDP carrier into a follow-up task; the user approved that on 2026-10-31. A spec-only attempt on 2026-10-31 stopped because upstream `docs/protocol.md` at `155ebbd60f86e472586a60d7ffe58ec8f8682cb1` does not define the UDP payload nonce order, acknowledgement semantics, retransmission timing, window units, fragment reassembly, open/close retransmission, or server session keying and idle timeouts. Estimated size: about 2,000 to 2,500 lines of Rust; no new dependency.

## Remaining steps

- [ ] Transcribe the pinned upstream UDP underlay and session ARQ semantics into PROTOCOL.md
- [ ] Implement the UDP segment codec, protected UDP underlay and session ARQ with loss and reordering tests
- [ ] Add UDP cases to the upstream Mieru oracle, pass them, then enable Mieru UDP in the capability registries

## Spec changes on completion

Apply these to `docs/specs/` in the commit that finishes the task.

### `docs/specs/mieru-udp-carrier.md`

##### ADDED Requirements

###### Requirement: REQ-OUT-1793433244049580-001 — Documented UDP wire semantics

The repository MUST record the Mieru UDP carrier semantics transcribed from a pinned upstream release before any implementation relies on them.

####### Scenario: Semantics are traceable

- **WHEN** the UDP carrier is reviewed
- **THEN** `PROTOCOL.md` names the upstream tag and commit and defines the payload nonce order, acknowledgement meaning, retransmission timing, window units, fragment ordering and reassembly, and session keying and idle timeouts

###### Requirement: REQ-OUT-1793433244049580-002 — Reliable UDP carrier

A Mieru profile with `protocol=udp` MUST carry relay streams over a protected UDP socket with reliable, ordered delivery, and MUST fail closed on authentication or decryption errors.

####### Scenario: Lossy loopback transfer

- **WHEN** a 1 MiB stream crosses a loopback UDP path that drops and reorders packets
- **THEN** the receiver gets the exact bytes in order and every carrier socket was protected under the runtime's SocketProtectionPolicy

####### Scenario: Tampered packet

- **WHEN** a UDP segment fails AEAD verification
- **THEN** the carrier drops it without delivering data and does not reuse a nonce

###### Requirement: REQ-OUT-1793433244049580-003 — Upstream interoperability

The UDP carrier MUST interoperate with the pinned upstream Mieru server before Mieru is reported as UDP-capable.

####### Scenario: Pinned upstream server

- **WHEN** the outbound interop runner executes the `udp_*` Mieru cases against the pinned upstream server
- **THEN** every case passes, and only then do the Mieru capability registry rows report UDP support
