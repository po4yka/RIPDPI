---
id: DGN-1796233485960454
title: Measure the benefit of one delayed TLS fallback
kind: feature
status: review
area: diagnostics
priority: high
owner: Android diagnostics
parent: null
blocked_by: []
spec_mode: required
openspec_change: tls-fallback-measurement
created: 2026-12-02
updated: 2026-12-02
---

## Goal

Compare one TLS handshake with a run that starts at most one delayed backup to the same endpoint.

## Acceptance criteria

- Measure the time to the first verified handshake, attempted connections and TLS stream bytes for both runs.
- Report peer TLS alerts separately, and close all sockets on success, failure, timeout and cancellation.
- Verify fast, delayed, silent and alerting endpoints on loopback.

## Ownership

The measurement writer owns the TLS experiment and loopback tests under core/service/check/tlsfallback. The UI writer owns the node address diagnostics UI, view model, translations, export and UI tests. The integration writer owns the protected service entry point, task records, combined checks and publication.
