---
id: RST-1786264762917304
title: Unpin russh after rsa advisory fix
area: rust-native
priority: low
---

## Motivation

`native/rust/Cargo.toml` pins russh at exactly `=0.62.5` and `native/rust/deny.toml` suppresses RUSTSEC-2023-0071 (rsa Marvin timing sidechannel) with the justification that:

1. rsa 0.9.10 enters via Arti 0.44.0 → ssh-key-fork-arti — RIPDPI uses Arti only as a Tor client backend and does not expose RSA private-key service operations.
2. the pre-release rsa line enters via the current russh 0.62.5 pin (ripdpi-ssh SSH outbound engine) — SSH publickey auth signs the session identifier (a transcript hash the client did not choose), not attacker-chosen plaintext, so the Marvin timing sidechannel is not practically exploitable.

No safe upgrade existed on either path at the time of pinning. The suppression is a placeholder, not a permanent decision.

## Review deadline

Re-evaluate the waiver no later than 2027-01-31. The machine-checked expiry in `native/rust/advisory-waivers.toml` intentionally blocks CI on that date until this task is reviewed.

## Trigger

A russh release that either:
- Drops the rsa dependency entirely, or
- Upgrades rsa to a version that resolves RUSTSEC-2023-0071 (i.e., a russh release compatible with rsa ≥ 0.10.0 stable with the fix applied).

Check periodically: https://github.com/Eugeny/russh/releases

## Proposed change

1. Bump `russh` in `native/rust/Cargo.toml` from the current `=0.62.5` pin to the new safe version (remove the exact pin or update it).
2. Remove the `RUSTSEC-2023-0071` suppression entry from `native/rust/deny.toml`.
3. Run `cargo deny check advisories` and confirm it passes without the suppression.
4. If russh still transitively pulls rsa but via Arti, and Arti has also updated, remove the Arti path suppression too.
5. Run `cargo nextest run --workspace --locked` to confirm nothing regressed.

## Acceptance criteria

- [ ] `cargo deny check advisories` exits 0 with the RUSTSEC-2023-0071 suppression removed from deny.toml.
- [ ] `cargo nextest run -p ripdpi-ssh --locked` green.
- [ ] `cargo nextest run --workspace --locked` green.
- [ ] The `=0.62.5` exact pin is removed or updated in Cargo.toml.
- [ ] Commit message references the russh release that resolved the rsa dependency.

## References

- `native/rust/deny.toml` lines 10-14 — current suppression with full rationale.
- `native/rust/Cargo.toml` — `russh = "=0.62.5"` exact pin at this review.
- RUSTSEC-2023-0071: https://rustsec.org/advisories/RUSTSEC-2023-0071.html
- russh releases: https://github.com/Eugeny/russh/releases

## Spec changes on completion

Apply these to `docs/specs/` in the commit that finishes the task.

### `docs/specs/unpin-russh-after-rsa-advisory-fix.md`

##### Purpose

Define the observable completion contract for Unpin russh after rsa advisory fix. native/rust/Cargo.toml pins russh at exactly =0.62.5 and native/rust/deny.toml suppresses RUSTSEC-2023-0071 (rsa Marvin timing sidechannel) with the justification that:

##### ADDED Requirements

###### Requirement: REQ-RST-1786264762917304-001 — cargo deny check advisories exits 0 with the RUSTSEC-2023-0071 suppression remo…

The RIPDPI implementation MUST satisfy this portfolio criterion: cargo deny check advisories exits 0 with the RUSTSEC-2023-0071 suppression removed from deny.toml.

####### Scenario: Verify criterion 1

- **WHEN** the linked change is exercised under the conditions defined by the portfolio task
- **THEN** the observed result MUST demonstrate that cargo deny check advisories exits 0 with the RUSTSEC-2023-0071 suppression removed from deny.toml

###### Requirement: REQ-RST-1786264762917304-002 — cargo nextest run -p ripdpi-ssh --locked green

The RIPDPI implementation MUST satisfy this portfolio criterion: cargo nextest run -p ripdpi-ssh --locked green.

####### Scenario: Verify criterion 2

- **WHEN** the linked change is exercised under the conditions defined by the portfolio task
- **THEN** the observed result MUST demonstrate that cargo nextest run -p ripdpi-ssh --locked green

###### Requirement: REQ-RST-1786264762917304-003 — cargo nextest run --workspace --locked green

The RIPDPI implementation MUST satisfy this portfolio criterion: cargo nextest run --workspace --locked green.

####### Scenario: Verify criterion 3

- **WHEN** the linked change is exercised under the conditions defined by the portfolio task
- **THEN** the observed result MUST demonstrate that cargo nextest run --workspace --locked green

###### Requirement: REQ-RST-1786264762917304-004 — The =0.62.5 exact pin is removed or updated in Cargo.toml

The RIPDPI implementation MUST satisfy this portfolio criterion: The =0.62.5 exact pin is removed or updated in Cargo.toml.

####### Scenario: Verify criterion 4

- **WHEN** the linked change is exercised under the conditions defined by the portfolio task
- **THEN** the observed result MUST demonstrate that The =0.62.5 exact pin is removed or updated in Cargo.toml

###### Requirement: REQ-RST-1786264762917304-005 — Commit message references the russh release that resolved the rsa dependency

The RIPDPI implementation MUST satisfy this portfolio criterion: Commit message references the russh release that resolved the rsa dependency.

####### Scenario: Verify criterion 5

- **WHEN** the linked change is exercised under the conditions defined by the portfolio task
- **THEN** the observed result MUST demonstrate that Commit message references the russh release that resolved the rsa dependency
