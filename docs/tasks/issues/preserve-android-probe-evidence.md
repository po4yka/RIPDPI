---
id: DGN-1796211158704779
title: Preserve diagnostic evidence in Android probe results
kind: bug
status: review
area: diagnostics
priority: high
owner: diagnostics
parent: null
blocked_by: []
spec_mode: required
openspec_change: preserve-android-probe-evidence
created: 2026-12-02
updated: 2026-12-02
---

## Goal

Keep the evidence from Android probes in suite verdicts, DoH bootstrap results, and subnet CSV exports.

## Acceptance criteria

- One transfer timeout cannot establish a suite DPI diagnosis. Keep the measured attempt.
- Keep all distinct DoH bootstrap addresses and their classifications. Present conflicting outcomes as mixed.
- Export the ASN, actual sample size, HTTPS responses and TLS failures for each subnet. Keep the existing CSV columns.
- Verify the three regression cases and preserve other diagnostic outcomes.

## Parallel ownership

The suite owner maintains suite verdicts, project task records and integration. The DNS owner maintains DoH bootstrap and its Android presentation and tests. The subnet owner maintains subnet sampling, CSV and its tests. The DNS owner has exclusive ownership of resources if needed.
