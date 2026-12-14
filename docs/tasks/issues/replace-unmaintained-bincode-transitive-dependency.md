---
id: RST-1786264762917563
title: Replace unmaintained bincode transitive dependency
area: rust-native
priority: low
---

## Goal

Remove the `RUSTSEC-2025-0141` waiver by upgrading or replacing the Arti `tor-netdir` to `typed-index-collections` path that still pulls `bincode 2.0.1`.

## Review deadline

Re-evaluate the waiver no later than 2026-11-02. The machine-checked expiry in `native/rust/advisory-waivers.toml` intentionally blocks CI on that date until this task is reviewed.

## Acceptance criteria

- `cargo metadata --locked --format-version 1 --manifest-path native/rust/Cargo.toml | jq -e '[.packages[] | select(.name == "bincode" and .version == "2.0.1")] | length == 0'` passes.
- The Tor relay retains equivalent directory and typed-index behavior after the upstream dependency change.
- `RUSTSEC-2025-0141` is removed from `native/rust/deny.toml` and `native/rust/advisory-waivers.toml`.
- `cargo deny --locked --manifest-path native/rust/Cargo.toml check advisories` and `python3 scripts/ci/check_rust_advisory_waivers.py` pass.

## Remaining steps

- [ ] Implement Replace unmaintained bincode transitive dependency and verify its portfolio acceptance criteria

## Spec changes on completion

Apply these to `docs/specs/` in the commit that finishes the task.

### `docs/specs/replace-unmaintained-bincode-transitive-dependency.md`

##### Purpose

Define the observable completion contract for Replace unmaintained bincode transitive dependency. Remove the RUSTSEC-2025-0141 waiver by upgrading or replacing the Arti tor-netdir to typed-index-collections path that still pulls bincode 2.0.1

##### ADDED Requirements

###### Requirement: REQ-RST-1786264762917563-001 — Implement Replace unmaintained bincode transitive dependency and verify its por…

The RIPDPI implementation MUST satisfy this portfolio criterion: Implement Replace unmaintained bincode transitive dependency and verify its portfolio acceptance criteria.

####### Scenario: Verify criterion 1

- **WHEN** the linked change is exercised under the conditions defined by the portfolio task
- **THEN** the observed result MUST demonstrate that Implement Replace unmaintained bincode transitive dependency and verify its portfolio acceptance criteria
