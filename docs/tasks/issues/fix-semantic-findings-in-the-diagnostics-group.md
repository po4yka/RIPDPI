---
id: RST-1796407513903195
title: Fix semantic findings in the diagnostics group
kind: chore
status: backlog
area: rust-native
priority: medium
owner: unassigned
parent: EPC-1796024149053262
blocked_by: []
spec_mode: required
openspec_change: rst-1796407513903195-fix-semantic-findings-in-the-diagnostics-group
created: 2026-12-04
updated: 2026-12-04
---

## Goal

The `diagnostics` group has zero `tangle`, `shallow-module`, and `field-leak` findings and is in `config/static/semantic-enforced-scopes.txt`. Wave 3 of epic EPC-1796024149053262; the findings come from lane W2-4 (RST-1796376283462360).

## Acceptance criteria

The requirements, design, steps, and evidence are in `openspec/changes/rst-1796407513903195-fix-semantic-findings-in-the-diagnostics-group/`.

## Counts on `0f6af0c071` (Linux index)

`tangle`/`shallow-module`/`field-leak`: `diagnostics` 0/8/0. `ripdpi-diagnostics-contracts` 4, `ripdpi-monitor-engine` 2, `ripdpi-diagnostics-candidates` 1, `ripdpi-diagnostics-transport` 1.
