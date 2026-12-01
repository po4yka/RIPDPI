---
id: ENG-1796142469773520
title: Support exact hosts and exclusions in strategy profiles
kind: feature
status: review
area: engine
priority: high
owner: Network engine
parent: null
blocked_by: []
spec_mode: required
openspec_change: profile-filter-exceptions
created: 2026-12-01
updated: 2026-12-01
---

## Goal

Apply exact names, suffixes, local domain exceptions and network exclusions within one strategy profile.

## Acceptance criteria

- Verify first-entry duplicates and the most specific applicable domain rule.
- Verify included and excluded IPv4 and IPv6 networks under proxy group selection.
- Exercise the Android profile and YAML socket and TUN paths.

## Ownership

The primary writer owns the native group model, CLI and UI config conversion, policy, Cargo.lock, API snapshots, docs and task state. The strategy adapter writer owns the YAML loader, its manifest and its TUN and socket consumers. The Android writer owns existing host-list controls, host-pack handling and all locale resources. Review and test agents are read-only.
