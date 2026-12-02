---
id: UIX-1796228857614538
title: Preview domain coverage before applying a host pack
kind: feature
status: review
area: ui
priority: medium
owner: Android settings
parent: null
blocked_by: []
spec_mode: required
openspec_change: host-pack-coverage
created: 2026-12-02
updated: 2026-12-02
---

## Goal

Show how the selected host list will change before a curated pack is applied.

## Acceptance criteria

- Show additions, removals and changes between exact and subtree rules, including exceptions.
- Use the result of the selected merge or replace action and the selected list.
- Leave both lists and the active mode intact on cancel.

## Ownership

The integration writer owns catalog logic, data tests, task records and verification. The UI writer owns the dialog, app tests, all locales and the translation export in a separate worktree.
