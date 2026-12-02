---
id: DGN-1796215120779600
title: Confirm block pages with independent HTTP evidence
kind: bug
status: review
area: diagnostics
priority: high
owner: diagnostics
parent: null
blocked_by: []
spec_mode: required
openspec_change: independent-blockpage
created: 2026-12-02
updated: 2026-12-02
---

## Goal

Report a confirmed block page only when the HTTP response provides independent evidence.

## Acceptance criteria

- Preserve distinct DNS observations and their encrypted controls.
- A redirect to a repeated IP without a known page signature stays inconclusive.
- Recognize verified page evidence on HTTP and HTTPS and show the source to the user.

## Parallel ownership

The DNS worker owns DNS models and their tests. The HTTP worker owns the reachability scanner, catalog resource wiring and scanner tests. The app worker owns presentation, localized resources and app tests. Integration owns this task, its specification and the cross-probe regression test.
