---
id: AND-1795939460486188
title: Fix confirmed app audit defects
kind: bug
status: doing
area: android
priority: high
owner: Android maintenance
parent: null
blocked_by: []
spec_mode: required
openspec_change: confirmed-app-audit-fixes
created: 2026-11-29
updated: 2026-11-29
---

## Goal

Repair the confirmed failures from the Android and Rust audit.

## Acceptance criteria

- JNI initialization follows the JVM ABI. Native errors cannot appear as successful strategy validation.
- Imports, sharing, and reset obey their data-access boundaries.
- VPN and relay cleanup retain ownership until stop succeeds. Readiness and subprocess cleanup honor cancellation and time limits.
- Local socket protection checks peer identity. Privileged requests cannot bypass the active socket protection policy.
- Regression checks cover each corrected failure. Record local, hosted, and device results with the source revision.
