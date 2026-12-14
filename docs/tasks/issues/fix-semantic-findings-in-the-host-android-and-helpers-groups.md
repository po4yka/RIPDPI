---
id: RST-1796407543326815
title: Fix semantic findings in the host, android, and helpers groups
area: rust-native
priority: medium
parent: EPC-1796024149053262
---

## Goal

The `android` and `helpers` groups have zero `tangle`, `shallow-module`, and `field-leak` findings and are in `config/static/semantic-enforced-scopes.txt`, and `host` stays at zero with private telemetry counters. Wave 3 of epic EPC-1796024149053262; the findings come from lane W2-4 (RST-1796376283462360).

## Acceptance criteria

The requirements, design, steps, and evidence are in `openspec/changes/rst-1796407543326815-fix-semantic-findings-in-the-host-android-and-helpers-groups/` (at revision `7d9364421d`).

## Counts on `0f6af0c071` (Linux index)

`tangle`/`shallow-module`/`field-leak`: `host` 0/0/0 (enforced), `android` 0/1/0, `helpers` 0/1/0. `ripdpi-tunnel-android` `crate::session` and `ripdpi-root-helper` `crate::handlers` are shallow. In `ripdpi-proxy-telemetry` the `ProxyTelemetryState` counters are `pub(super)`, which is crate-wide.
