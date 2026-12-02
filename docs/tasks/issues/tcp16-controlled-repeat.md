---
id: DGN-1796219181826371
title: Measure TCP16 transfers and verify stalls with a controlled repeat
kind: feature
status: review
area: diagnostics
priority: high
owner: diagnostics
parent: null
blocked_by: []
spec_mode: required
openspec_change: tcp16-controlled-repeat
created: 2026-12-02
updated: 2026-12-02
---

## Goal

Show what each TCP16 attempt sent and received, and whether the interruption recurred under comparable conditions.

## Acceptance criteria

- Report separate send and receive byte counts and phase times, with the unit and missing values.
- For an eligible threshold interruption, compare one fresh target attempt and an independent HTTPS control on the same network.
- Preserve the original observation in standalone, suite and Blockcheck results. A transfer observation alone cannot establish DPI.

## Parallel ownership

The domain scanner owns download measurement. The TCP16 request runner owns the HEAD train. The app owns presentation and translations. Integration owns confirmation, control transport, dependency injection and verification.
