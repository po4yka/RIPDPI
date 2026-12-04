---
id: RST-1796376283462360
title: Fix semantic structure findings in each Rust group
kind: chore
status: doing
area: rust-native
priority: medium
owner: unassigned
parent: EPC-1796024149053262
blocked_by: [CIC-1796376194545083, RST-1796376194777347, RST-1796376195151323, RST-1796376255351772]
spec_mode: required
openspec_change: rst-1796376283462360-w2-fix-semantic-findings-per-group
created: 2026-12-04
updated: 2026-12-04
---

## Goal

Every Rust group has zero semantic findings and is enforced by the nightly job. Lane W2-4 of epic EPC-1796024149053262.

## Acceptance criteria

The requirements, design, steps, and evidence are in `openspec/changes/rst-1796376283462360-w2-fix-semantic-findings-per-group/`.

## Counts on `52a24c3024` (Linux index)

`tangle`/`shallow-module`/`field-leak`: `runtime` 3/12/23, `tunnel` 3/4/9, `diagnostics` 5/8/4, `dpi` 1/7/7, `host` 1/2/14, `relay` 2/1/5, `protocols` 2/0/6, `dns` 3/2/0, `wireguard` 0/0/5, `foundation` 0/5/0, `platform` 0/2/0, `android` 0/2/0, `helpers` 0/1/1, `dev` 0/0/1; total 20/46/75 in 44 crates. The largest crates: `ripdpi-proxy-runtime` 1/5/15, `ripdpi-proxy-telemetry` 0/0/13, `ripdpi-tunnel-core` 3/4/9, `ripdpi-runtime-policy` 1/3/5.
