---
id: DGN-1796216862766947
title: Separate subnet transport and HTTPS evidence from network selectivity
kind: bug
status: review
area: diagnostics
priority: high
owner: diagnostics
parent: null
blocked_by: []
spec_mode: required
openspec_change: subnet-network-evidence
created: 2026-12-02
updated: 2026-12-02
---

## Goal

Show measured TCP reachability and HTTPS outcomes for sampled IPs. Use repeated independent HTTPS controls for a network-wide availability result.

## Acceptance criteria

- Three TLS errors and zero HTTPS responses retain transport evidence and establish no allowlist.
- An empty control, an interrupted run or failures confined to one provider cannot establish selectivity.
- A complete matrix can report stable differences across independent groups.

## Parallel ownership

The subnet worker owns the sample probe, CSV and core tests. The network worker owns the matrix launch action and retires the URL detector. The presentation worker owns subnet UI, translations and app presentation tests. Integration owns the native matrix summary, specification and final verification.
