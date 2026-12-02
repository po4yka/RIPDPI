---
id: UIX-1796230496656872
title: Report imported zapret2 profile compatibility
kind: feature
status: review
area: ui
priority: high
owner: Android settings
parent: null
blocked_by: []
spec_mode: required
openspec_change: zapret-profile-compatibility
created: 2026-12-02
updated: 2026-12-02
---

## Goal

Explain each imported strategy step for the selected proxy or VPN mode before startup.

## Acceptance criteria

- Classify each step and explain byte, order and packet guarantees.
- Update the report after editing the profile or changing service mode and authorization.
- Do not load scripts, access referenced files, enable root or start a service for inspection.

## Ownership

Native writer owns the Rust inspection, engine binding and native snapshots. Editor writer owns the app UI, locale resources, translation export and app tests. Integration writer owns the service facade, command-line inspection, task records and combined validation.
