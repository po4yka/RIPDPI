---
id: EPC-1795615697939690
title: Guide new users from install to their own VPN server
area: epic
priority: high
---

## Goal

A new user without a preset VPN configuration can find, add, configure, start, monitor, and manage their own server.

## Context

Found in the 2026-11-25 on-device user-flow audit (Pixel 8 Pro, githubDebug at 66673515dd, clean install). Onboarding covers only local DPI mode, the path to add a server is hidden behind the Connection diagram, and the server list, editors, imports, and monitoring have the gaps listed in the child tasks.

## Acceptance criteria

- Every child task of this epic is done or dropped with a recorded reason.
- An on-device journey from a clean install to a connected own server passes against a real test server.

## Ownership

Child tasks own their files. Locale resources and Roborazzi baselines are serialized lanes: at most one child task changes them at a time. The `manage-all-servers-in-one-list` task fixes the server and preset terms; other UI tasks use them.

## Spec changes on completion

Apply these to `docs/specs/` in the commit that finishes the task.

### `docs/specs/epc-1795615697939690-epic-own-server-user-journey.md`

##### Purpose

Define the observable completion contract for Guide new users from install to their own VPN server. A new user without a preset VPN configuration can find, add, configure, start, monitor, and manage their own server.

##### ADDED Requirements

###### Requirement: REQ-EPC-1795615697939690-001 — Every child task of this epic is done or dropped with a recorded reason

The RIPDPI implementation MUST satisfy this portfolio criterion: Every child task of this epic is done or dropped with a recorded reason.

####### Scenario: Verify criterion 1

- **WHEN** the linked change is exercised under the conditions defined by the portfolio task
- **THEN** the observed result MUST demonstrate that every child task of this epic is done or dropped with a recorded reason

###### Requirement: REQ-EPC-1795615697939690-002 — An on-device journey from a clean install to a connected own server passes agai…

The RIPDPI implementation MUST satisfy this portfolio criterion: An on-device journey from a clean install to a connected own server passes against a real test server.

####### Scenario: Verify criterion 2

- **WHEN** the linked change is exercised under the conditions defined by the portfolio task
- **THEN** the observed result MUST demonstrate that an on-device journey from a clean install to a connected own server passes against a real test server
