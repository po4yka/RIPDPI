---
id: PRX-1796207109047618
title: Limit automatic retries for a silent target
kind: feature
status: done
area: proxy
priority: high
owner: Proxy runtime
parent: null
blocked_by: []
spec_mode: required
openspec_change: silent-target-retries
created: 2026-12-02
updated: 2026-12-02
closed_at: "2026-12-02T10:49:51Z"
closed_reason: All acceptance criteria and required evidence passed.
evidence_summary: The loopback SOCKS client sent 2, 2, 1 requests instead of 2, 2, 2. Runtime tests cover the one-minute witness, five-minute pause, recovery, handover, manual rechecks and capacity.
---

## Goal

Limit repeated automatic attempts to a silent target when another target recently answered on the same network.

## Acceptance criteria

Verify the two-series threshold, recent success on a different target, five-minute expiry, early recovery, network isolation, ordinary connections and explicit rechecks.

## Write ownership

The specification lane owns the task and OpenSpec documents until handoff. The integration owner owns runtime changes, validation and task closure.
