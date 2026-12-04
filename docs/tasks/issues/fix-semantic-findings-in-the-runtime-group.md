---
id: RST-1796407335377565
title: Fix semantic findings in the runtime group
kind: chore
status: backlog
area: rust-native
priority: medium
owner: unassigned
parent: EPC-1796024149053262
blocked_by: []
spec_mode: required
openspec_change: rst-1796407335377565-fix-semantic-findings-in-the-runtime-group
created: 2026-12-04
updated: 2026-12-04
---

## Goal

The `runtime` group has zero `tangle`, `shallow-module`, and `field-leak` findings and is in `config/static/semantic-enforced-scopes.txt`. Wave 3 of epic EPC-1796024149053262; the findings come from lane W2-4 (RST-1796376283462360).

## Acceptance criteria

The requirements, design, steps, and evidence are in `openspec/changes/rst-1796407335377565-fix-semantic-findings-in-the-runtime-group/`.

## Counts on `0f6af0c071` (Linux index)

`tangle`/`shallow-module`/`field-leak`: `runtime` 2/11/18. `ripdpi-proxy-runtime` 1/5/15, `ripdpi-runtime-policy` 1/3/2, `ripdpi-proxy-runtime-desync-adapter` 0/0/1, and one shallow module each in `ripdpi-proxy-runtime-adapter`, `ripdpi-runtime-adaptive`, and `ripdpi-runtime-api`.
