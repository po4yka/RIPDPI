---
id: PRX-1796209133322311
title: Inspect, recheck or forget a learned host
kind: feature
status: done
area: proxy
priority: high
owner: Proxy runtime
parent: null
blocked_by: []
spec_mode: required
openspec_change: learned-host-actions
created: 2026-12-02
updated: 2026-12-02
closed_at: "2026-12-02T11:53:31Z"
closed_reason: All acceptance criteria and required evidence passed.
evidence_summary: Verified feature commit 9a62af3faf on the API 37 arm64 emulator, with scoped deletion across shutdown, TLS recheck tests, Android settings tests and source gates.
---

## Goal

Let the user see why a group is preferred, check one learned host again, and forget one entry.

## Acceptance criteria

A host operation preserves other hosts and the same host on other networks. A live deletion survives shutdown. Recheck reports the outcome of a bounded check for the selected host and network.

## Write ownership

- Native policy, runtime, JNI exports, Rust tests and Rust API snapshots: native lane.
- Kotlin core contracts, JNI binding and service lifecycle: service lane.
- App settings, unit tests, locale resources and translation export: UI lane.
- Specification, integration, device acceptance and publication: integration owner.
