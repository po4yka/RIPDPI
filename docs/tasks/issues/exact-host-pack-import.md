---
id: DAT-1796190394782303
title: Preserve exact names in imported host packs
kind: feature
status: review
area: data
priority: medium
owner: Host catalog
parent: null
blocked_by: []
spec_mode: required
openspec_change: exact-host-pack-import
created: 2026-12-02
updated: 2026-12-02
---

## Goal

Keep the exact or subtree scope of a domain from the source pack through profile application.

## Acceptance criteria

A full name selects only that name. A root name selects its subtree. Both refresh and bundled packs retain scope. Merge preserves existing manual rules.

## Ownership

Catalog logic, service tests, integration and task records belong to the host catalog owner. The generator lane owns the Python sync tool, its tests and the bundled asset. The copy lane owns locale text and the host-pack guide.
