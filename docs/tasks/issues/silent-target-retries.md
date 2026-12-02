---
id: PRX-1796207109047618
title: Limit automatic retries for a silent target
kind: feature
status: review
area: proxy
priority: high
owner: Proxy runtime
parent: null
blocked_by: []
spec_mode: required
openspec_change: silent-target-retries
created: 2026-12-02
updated: 2026-12-02
---

## Goal

Limit repeated automatic attempts to a silent target when another target recently answered on the same network.

## Acceptance criteria

Verify the two-series threshold, recent success on a different target, five-minute expiry, early recovery, network isolation, ordinary connections and explicit rechecks.

## Write ownership

The specification lane owns the task and OpenSpec documents until handoff. The integration owner owns runtime changes, validation and task closure.
