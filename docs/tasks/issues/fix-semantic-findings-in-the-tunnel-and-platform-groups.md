---
id: RST-1796407413965236
title: Fix semantic findings in the tunnel and platform groups
area: rust-native
priority: medium
parent: EPC-1796024149053262
---

## Goal

The `tunnel` and `platform` groups have zero `tangle`, `shallow-module`, and `field-leak` findings and are in `config/static/semantic-enforced-scopes.txt`. Wave 3 of epic EPC-1796024149053262; the findings come from lane W2-4 (RST-1796376283462360).

## Acceptance criteria

The requirements, design, steps, and evidence are in `openspec/changes/rst-1796407413965236-fix-semantic-findings-in-the-tunnel-and-platform-groups/` (at revision `7d9364421d`).

## Counts on `0f6af0c071` (Linux index)

`tangle`/`shallow-module`/`field-leak`: `tunnel` 0/2/2, `platform` 0/1/0. `ripdpi-tunnel-core` has the two shallow modules `io_loop::packet` and `udp_assoc::association_state` and the two `UdpAssociations` leaks; `ripdpi-runtime-platform` has the shallow `socket`.
