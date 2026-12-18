---
id: EPC-1786264762917455
title: Epic - Protocol conformance and regression tests
area: epic
priority: medium
---

## Goal

Lock the on-wire correctness of RIPDPI's transport stack with golden-fixture conformance tests, cross-stack chain tests, throughput benchmarks, and protocol-behavior regression tests. These guard the *wire contract* layer; the completed orchestration-test epic remains available in git history.

## Why now

The conformance tasks share one infrastructure substrate (`contract-fixtures/`, the `local-network-fixture` loopback crates, and the `protocol-throughput` Criterion bench group). VLESS Reality mux and cross-stack coverage have landed; upstream-pinned Salamander vectors remain the external fixture gap.

## Key decisions

- **Separate from orchestration/lifecycle failure injection.** Wire conformance is a different test layer; the completed orchestration epic is retained in git history.
- **Golden fixtures are pinned to upstream tags.** Capture reference vectors from the upstream project at a named tag and commit under `native/rust/network/contract-fixtures/<proto>/<tag>/`, governed by `golden-bless-discipline.md`.
- **Cross-stack chain tests use the real backends over loopback**, not mocks, so a per-crate change that breaks a stacked combination fails the chain test even when per-crate tests pass.

## Scope

- **In scope:** VLESS mux golden conformance + multi-stream interleave (now folded into the cross-stack task), Hysteria2 Salamander obfuscation vectors, QUIC path-MTU discovery regression, cross-stack VLESS-over-xHTTP-over-Reality chains, and per-transport throughput benchmarks with CI baseline capture.
- **Out of scope:** fuzz targets (already landed for the xHTTP FinalMask decoder), orchestration/lifecycle injection (its own epic), and live on-device network probes (operator/device-gated).

## Child tasks

- VLESS cross-stack and Reality mux coverage — **done**: the sing-mux/yamux carrier, multi-stream interleave, and relay-core Reality mux fixture are covered by current tests; the former audit task is closed in git history.
- [[add-hysteria2-salamander-obfuscation-conformance-fixtures]] — **done** (2026-10-31): nine upstream app/v2.13.0 vectors passed encode, decode, and mutation checks.
- QUIC PMTUD regression — **done** (2026-07-16), task closed (git history is the audit trail): Hysteria 2, TUIC, and MASQUE/H3 exercise the production clients against `MtuDropSocket`; MASQUE covers IPv4/IPv6 CONNECT-UDP payload integrity, typed datagram sizing, black-hole detection, recovery telemetry, and redacted drop evidence.
- Per-transport throughput benchmarks — **done** (2026-06-11), task closed (no issue file; git history is the audit trail): 7/7 benches wired; the `protocol-throughput/*` baseline was captured on the CI reference runner and committed to `scripts/ci/rust-bench-baseline.json`, arming the nightly enforced lane (see the Ship-definition item below).

## Ship definition

- [ ] Every transport has at least eight upstream-pinned golden fixtures where a conformance bar applies, each round-tripped.
- [x] The cross-stack chain test covers single-stream and VLESS Reality mux/multi-stream behavior.
- [x] Throughput baselines for all seven transports are captured in `scripts/ci/rust-bench-baseline.json` and enforced. **Done 2026-06-11** (reference-runner capture; nightly enforced lane armed).
- [ ] A deliberate framing/behavior regression in any covered layer fails a named test. Salamander, VLESS mux, and QUIC PMTUD checks now run. See the fixture and WS throughput gaps below.

## Risks / open questions

- VLESS wire-mux is no longer a blocker.
- Sourcing upstream reference vectors (Hysteria2 Salamander) depends on external repos at pinned tags.

## References

- `golden-bless-discipline.md`, `contract-fixtures/README.md`, `diagnostics-system` skill.
- Completed orchestration-test epic: available in git history.

## Acceptance gaps on 2026-11-24

The upstream fixture pin check passes. The Salamander child landed nine
upstream Hysteria 2 app/v2.13.0 vectors with encode/decode and a mutation
check. VLESS has eight pinned sing-mux encoder comparisons. A round-trip
through a compatible decoder for those eight records has yet to be shown.
The committed throughput baseline covers seven benchmarks. The scheduled
hard gate excludes `ws_tunnel_1MiB` because variance on the shared runner
exceeds its threshold. Closure requires repeatable WS measurements with
an enforced result and evidence for the outstanding fixture checks.

## Remaining steps

- [ ] A deliberate framing/behavior regression in any covered layer fails a named test. Partial: VLESS mux, QUIC PMTUD, and throughput gates contribute; full coverage still awaits Salamander fixtures

## Spec changes on completion

Apply these to `docs/specs/` in the commit that finishes the task.

### `docs/specs/epic-protocol-conformance-tests.md`

##### Purpose

Define the observable completion contract for Epic - Protocol conformance and regression tests. Lock the on-wire correctness of RIPDPI's transport stack with golden-fixture conformance tests, cross-stack chain tests, throughput benchmarks, and protocol-behavior regression tests. These guard the wire contract layer; the completed orchestration-test epic remains available in git history

##### ADDED Requirements

###### Requirement: REQ-EPC-1786264762917455-001 — Every transport has at least eight upstream-pinned golden fixtures where a conf…

The RIPDPI implementation MUST satisfy this portfolio criterion: Every transport has at least eight upstream-pinned golden fixtures where a conformance bar applies, each round-tripped.

####### Scenario: Verify criterion 1

- **WHEN** the linked change is exercised under the conditions defined by the portfolio task
- **THEN** the observed result MUST demonstrate that Every transport has at least eight upstream-pinned golden fixtures where a conformance bar applies, each round-tripped

###### Requirement: REQ-EPC-1786264762917455-002 — The cross-stack chain test covers single-stream and VLESS Reality mux/multi-str…

The RIPDPI implementation MUST satisfy this portfolio criterion: The cross-stack chain test covers single-stream and VLESS Reality mux/multi-stream behavior.

####### Scenario: Verify criterion 2

- **WHEN** the linked change is exercised under the conditions defined by the portfolio task
- **THEN** the observed result MUST demonstrate that The cross-stack chain test covers single-stream and VLESS Reality mux/multi-stream behavior

###### Requirement: REQ-EPC-1786264762917455-003 — Throughput baselines for all seven transports are captured in scripts/ci/rust-b…

The RIPDPI implementation MUST satisfy this portfolio criterion: Throughput baselines for all seven transports are captured in scripts/ci/rust-bench-baseline.json and enforced. Done 2026-06-11 (reference-runner capture; nightly enforced lane armed).

####### Scenario: Verify criterion 3

- **WHEN** the linked change is exercised under the conditions defined by the portfolio task
- **THEN** the observed result MUST demonstrate that Throughput baselines for all seven transports are captured in scripts/ci/rust-bench-baseline.json and enforced. Done 2026-06-11 (reference-runner capture; nightly enforced lane armed)

###### Requirement: REQ-EPC-1786264762917455-004 — A deliberate framing/behavior regression in any covered layer fails a named tes…

The RIPDPI implementation MUST satisfy this portfolio criterion: A deliberate framing/behavior regression in any covered layer fails a named test. Partial: VLESS mux, QUIC PMTUD, and throughput gates contribute; full coverage still awaits Salamander fixtures.

####### Scenario: Verify criterion 4

- **WHEN** the linked change is exercised under the conditions defined by the portfolio task
- **THEN** the observed result MUST demonstrate that A deliberate framing/behavior regression in any covered layer fails a named test. Partial: VLESS mux, QUIC PMTUD, and throughput gates contribute; full coverage still awaits Salamander fixtures
