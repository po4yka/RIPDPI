---
id: RST-1796407446172123
title: Fix semantic findings in dpi configuration and desync runtime
area: rust-native
priority: medium
parent: EPC-1796024149053262
---

## Goal

The `dpi` group has zero `tangle`, `shallow-module`, and `field-leak` findings and is in `config/static/semantic-enforced-scopes.txt`. Wave 3 of epic EPC-1796024149053262; the findings come from lane W2-4 (RST-1796376283462360).

## Acceptance criteria

The requirements, design, steps, and evidence are in `openspec/changes/rst-1796407446172123-fix-semantic-findings-in-dpi-configuration-and-desync-runtime/` (at revision `7d9364421d`).

## Counts on `0f6af0c071` (Linux index)

`tangle`/`shallow-module`/`field-leak`: `dpi` 1/7/0. `ripdpi-config` 1/5/0 and `ripdpi-desync-runtime` 0/2/0.
