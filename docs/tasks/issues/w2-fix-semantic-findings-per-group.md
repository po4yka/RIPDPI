---
id: RST-1796376283462360
title: Fix semantic structure findings in each Rust group
kind: chore
status: done
area: rust-native
priority: medium
owner: unassigned
parent: EPC-1796024149053262
blocked_by: [CIC-1796376194545083, RST-1796376194777347, RST-1796376195151323, RST-1796376255351772]
spec_mode: required
openspec_change: rst-1796376283462360-w2-fix-semantic-findings-per-group
created: 2026-12-04
updated: 2026-12-05
closed_at: "2026-12-05T11:36:16Z"
closed_reason: All acceptance criteria and required evidence passed.
evidence_summary: check_structure_semantic.py --check passes on the wave-3 tree with android, dev, diagnostics, helpers, host, platform, protocols, relay, tunnel, and wireguard enforced (total 0/12/0); remaining findings are owned by RST-1796407335377565, RST-1796407446172123, and RST-1796407475082009; Rust CI on b8546443f4 green; owner accepted local evidence in place of the nightly semantic job
---

## Goal

Each Rust group that reaches zero semantic findings is enforced by the nightly job, and each remaining finding has a wave-3 owner. Lane W2-4 of epic EPC-1796024149053262.

## Acceptance criteria

The requirements, design, steps, and evidence are in `openspec/changes/rst-1796376283462360-w2-fix-semantic-findings-per-group/`.

## Counts on `52a24c3024` (Linux index)

`tangle`/`shallow-module`/`field-leak`: `runtime` 3/12/23, `tunnel` 3/4/9, `diagnostics` 5/8/4, `dpi` 1/7/7, `host` 1/2/14, `relay` 2/1/5, `protocols` 2/0/6, `dns` 3/2/0, `wireguard` 0/0/5, `foundation` 0/5/0, `platform` 0/2/0, `android` 0/2/0, `helpers` 0/1/1, `dev` 0/0/1; total 20/46/75 in 44 crates. The largest crates: `ripdpi-proxy-runtime` 1/5/15, `ripdpi-proxy-telemetry` 0/0/13, `ripdpi-tunnel-core` 3/4/9, `ripdpi-runtime-policy` 1/3/5.

## Results on `0f6af0c071` (Linux index)

Owner decision (2026-12-04): the findings that need a redesign move to wave 3, and this lane closes partially.

`tangle`/`shallow-module`/`field-leak`, before → after: `runtime` 3/12/23 → 2/11/18, `tunnel` 3/4/9 → 0/2/2, `dpi` 1/7/7 → 1/7/0, `platform` 0/2/0 → 0/1/0, `diagnostics` 5/8/4 → 0/8/0, `host` 1/2/14 → 0/0/0, `relay` 2/1/5 → 0/0/0, `protocols` 2/0/6 → 0/0/0, `dns` 3/2/0 → 0/1/0, `wireguard` 0/0/5 → 0/0/0, `foundation` 0/5/0 → 0/5/0, `android` 0/2/0 → 0/1/0, `helpers` 0/1/1 → 0/1/0, `dev` 0/0/1 → 0/0/0; total 20/46/75 → 3/37/20.

Enforced: `dev`, `host`, `protocols`, `relay`, `wireguard`. ADRs 0025 and 0026 record the lane decisions.

Wave-3 owners: RST-1796407335377565 (`runtime`), RST-1796407413965236 (`tunnel`, `platform`), RST-1796407446172123 (`dpi`), RST-1796407475082009 (`foundation`, `dns`), RST-1796407513903195 (`diagnostics`), RST-1796407543326815 (`host`, `android`, `helpers`).
