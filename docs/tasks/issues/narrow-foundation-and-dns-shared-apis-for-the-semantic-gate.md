---
id: RST-1796407475082009
title: Narrow foundation and dns shared APIs for the semantic gate
kind: chore
status: doing
area: rust-native
priority: medium
owner: Architecture integrator
parent: EPC-1796024149053262
blocked_by: []
spec_mode: required
openspec_change: rst-1796407475082009-narrow-foundation-and-dns-shared-apis-for-the-semantic-gate
created: 2026-12-04
updated: 2026-12-05
---

## Goal

The `foundation` and `dns` groups have zero `tangle`, `shallow-module`, and `field-leak` findings and are in `config/static/semantic-enforced-scopes.txt`. Wave 3 of epic EPC-1796024149053262; the findings come from lane W2-4 (RST-1796376283462360).

## Acceptance criteria

The requirements, design, steps, and evidence are in `openspec/changes/rst-1796407475082009-narrow-foundation-and-dns-shared-apis-for-the-semantic-gate/`.

## Counts on `0f6af0c071` (Linux index)

`tangle`/`shallow-module`/`field-leak`: `foundation` 0/5/0, `dns` 0/1/0. All six are shared APIs whose callers are mostly in other groups: `ripdpi-ech-dns` crate root, `ripdpi-packets` `tls` and `tls::mutation`, `ripdpi-session` crate root, `ripdpi-tls-profiles` `ech`, and `ripdpi-ws-transport-port` crate root.
