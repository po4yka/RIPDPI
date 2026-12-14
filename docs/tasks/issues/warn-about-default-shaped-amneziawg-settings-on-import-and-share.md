---
id: UIX-1795704986857984
title: Warn about default-shaped AmneziaWG settings on import and share
area: ui
priority: medium
blocked_by: [UIX-1795661310559744, TRN-1792776081374051]
---

## Goal

Importing or sharing an AmneziaWG config warns the user when its handshake looks like plain WireGuard, when its header values are defaults, or when its I1 packet equals a publicly known default.

## Context

A public write-up dated 2026-11-14 reports many servers that carry the same default I1 packet, which imitates a DNS response that no real resolver would return. Byte-identical packets across servers can become a one-rule signature. This is a risk assessment, not a measured block. The source is single and unverified here.

Server counterpart: `po4yka/ripdpi-vpn-deploy#ANS-1795705936932681` (server-side refusal of repeated or default signature packets).

Related work: UIX-1795661310559744 (share AmneziaWG servers) adds the exporter that this lint hooks into. TRN-1792776081374051 (header ranges and signature packets) defines the fields. DAT-1791479983861691 validates subscription cohort metadata and does not check obfuscation values.

Design level: the lint compares against a short bundled list of digests of known default packets. The list ships with the app and holds no packet bytes in docs or in logs.

## Acceptance criteria

- Import warns when the parsed handshake shape is identical to plain WireGuard because no obfuscation field is set.
- Import and share warn when the header values equal the documented defaults.
- Import and share warn when the I1 packet matches the digest of a publicly known default packet.
- Warnings are advisory: the user can continue, and the warning text and logs hold no packet bytes or key material.

## Ownership

Not assigned yet. Before a writer starts, record the owner of the AmneziaWG parser and exporter in core data and of the import and share UI, and serialize all locale resource sets.

## Spec changes on completion

Apply these to `docs/specs/` in the commit that finishes the task.

### `docs/specs/uix-1795704986857984-warn-about-default-shaped-amneziawg-settings-on-import-and-share.md`

##### Purpose

Define the observable completion contract for Warn about default-shaped AmneziaWG settings on import and share. Importing or sharing an AmneziaWG config warns the user when its handshake looks like plain WireGuard, when its header values are defaults, or when its I1 packet equals a publicly known default.

##### ADDED Requirements

###### Requirement: REQ-UIX-1795704986857984-001 — Import warns when the parsed handshake shape is identical to plain WireGuard be...

The RIPDPI implementation MUST satisfy this portfolio criterion: Import warns when the parsed handshake shape is identical to plain WireGuard because no obfuscation field is set.

####### Scenario: Verify criterion 1

- **WHEN** the linked change is exercised under the conditions defined by the portfolio task
- **THEN** the observed result MUST demonstrate that import warns when the parsed handshake shape is identical to plain WireGuard because no obfuscation field is set

###### Requirement: REQ-UIX-1795704986857984-002 — Import and share warn when the header values equal the documented defaults.

The RIPDPI implementation MUST satisfy this portfolio criterion: Import and share warn when the header values equal the documented defaults.

####### Scenario: Verify criterion 2

- **WHEN** the linked change is exercised under the conditions defined by the portfolio task
- **THEN** the observed result MUST demonstrate that import and share warn when the header values equal the documented defaults

###### Requirement: REQ-UIX-1795704986857984-003 — Import and share warn when the I1 packet matches the digest of a publicly known...

The RIPDPI implementation MUST satisfy this portfolio criterion: Import and share warn when the I1 packet matches the digest of a publicly known default packet.

####### Scenario: Verify criterion 3

- **WHEN** the linked change is exercised under the conditions defined by the portfolio task
- **THEN** the observed result MUST demonstrate that import and share warn when the I1 packet matches the digest of a publicly known default packet

###### Requirement: REQ-UIX-1795704986857984-004 — Warnings are advisory: the user can continue, and the warning text and logs hol...

The RIPDPI implementation MUST satisfy this portfolio criterion: Warnings are advisory: the user can continue, and the warning text and logs hold no packet bytes or key material.

####### Scenario: Verify criterion 4

- **WHEN** the linked change is exercised under the conditions defined by the portfolio task
- **THEN** the observed result MUST demonstrate that warnings are advisory: the user can continue, and the warning text and logs hold no packet bytes or key material
