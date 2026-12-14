---
id: DAT-1795704964813672
title: Skip non-surviving bundle entries when allowlist mode is detected
area: data
priority: medium
blocked_by: [DGN-1795704952088416]
---

## Goal

When allowlist mode is detected, failover skips bundle entries whose allowlist-regime survivability label says they do not survive, and treats unlabeled entries as neutral.

## Context

Server counterpart: `po4yka/ripdpi-vpn-deploy#SCR-1795705796387934`. The server adds an optional per-entry allowlist-survivability label to bundle v3. This task consumes it after the bundle v3 consumer (DAT-1795085420746769) lands and after the allowlist verdict (DGN-1795704952088416) exists.

Decision 2026-11-26: amend v3, no v4. Values are `yes`, `no` and `unknown`, the default is `unknown`, and a non-`unknown` value comes only from field evidence. Both repositories vendor the changed contract before either ships v3.

Serialized lane: the vendored contract fixtures and their drift pin are touched by one writer only.

## Acceptance criteria

- The bundle parser reads the survivability label per entry, and golden tests cover labeled, unlabeled and malformed values.
- In allowlist mode, failover ordering excludes entries labeled as not surviving and keeps unlabeled entries neutral.
- Outside allowlist mode, the label does not change ordering.
- The drift pin matches the vendored schema that carries the label.

## Ownership

Not assigned yet. Before a writer starts, record one owner for the vendored bundle contract fixtures and the endpoint-health ordering code that DAT-1795085420746769 changes.

## Spec changes on completion

Apply these to `docs/specs/` in the commit that finishes the task.

### `docs/specs/dat-1795704964813672-skip-non-surviving-bundle-entries-when-allowlist-mode-is-detected.md`

##### Purpose

Define the observable completion contract for Skip non-surviving bundle entries when allowlist mode is detected. When allowlist mode is detected, failover skips bundle entries whose allowlist-regime survivability label says they do not survive, and treats unlabeled entries as neutral.

##### ADDED Requirements

###### Requirement: REQ-DAT-1795704964813672-001 — The bundle parser reads the survivability label per entry, and golden tests cov...

The RIPDPI implementation MUST satisfy this portfolio criterion: The bundle parser reads the survivability label per entry, and golden tests cover labeled, unlabeled and malformed values.

####### Scenario: Verify criterion 1

- **WHEN** the linked change is exercised under the conditions defined by the portfolio task
- **THEN** the observed result MUST demonstrate that the bundle parser reads the survivability label per entry, and golden tests cover labeled, unlabeled and malformed values

###### Requirement: REQ-DAT-1795704964813672-002 — In allowlist mode, failover ordering excludes entries labeled as not surviving...

The RIPDPI implementation MUST satisfy this portfolio criterion: In allowlist mode, failover ordering excludes entries labeled as not surviving and keeps unlabeled entries neutral.

####### Scenario: Verify criterion 2

- **WHEN** the linked change is exercised under the conditions defined by the portfolio task
- **THEN** the observed result MUST demonstrate that in allowlist mode, failover ordering excludes entries labeled as not surviving and keeps unlabeled entries neutral

###### Requirement: REQ-DAT-1795704964813672-003 — Outside allowlist mode, the label does not change ordering.

The RIPDPI implementation MUST satisfy this portfolio criterion: Outside allowlist mode, the label does not change ordering.

####### Scenario: Verify criterion 3

- **WHEN** the linked change is exercised under the conditions defined by the portfolio task
- **THEN** the observed result MUST demonstrate that outside allowlist mode, the label does not change ordering

###### Requirement: REQ-DAT-1795704964813672-004 — The drift pin matches the vendored schema that carries the label.

The RIPDPI implementation MUST satisfy this portfolio criterion: The drift pin matches the vendored schema that carries the label.

####### Scenario: Verify criterion 4

- **WHEN** the linked change is exercised under the conditions defined by the portfolio task
- **THEN** the observed result MUST demonstrate that the drift pin matches the vendored schema that carries the label
