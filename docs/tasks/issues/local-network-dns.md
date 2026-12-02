---
id: DNS-1796201205147475
title: Resolve local DNS names on a selected network
kind: feature
status: done
area: dns
priority: high
owner: Network runtime
parent: null
blocked_by: []
spec_mode: required
openspec_change: local-network-dns
created: 2026-12-02
updated: 2026-12-02
closed_at: "2026-12-02T10:17:33Z"
closed_reason: All acceptance criteria and required evidence passed.
evidence_summary: Six service tests and fourteen DNS screen tests passed. The API 37 arm64 emulator passed a native SOCKS exchange for printer. Rust routing and cancellation tests, Clippy, and just ci-gates passed.
---

## Goal

Let the user select a Wi-Fi network whose DNS the Android local proxy can use for private names.

## Acceptance criteria

Resolve printer using the selected physical network. Private names cannot reach public resolvers or remote DNS. Reject results after a handover or rule removal. Display the current resolver and selection in settings.

## Write ownership

- Proxy runtime and Android native callback: native lane, all native Rust and native contract snapshots.
- Network selection, storage, Android service, engine callback and relevant tests: Android lane, core modules and schema.
- Proxy/DNS settings UI, locales and UI tests: UI lane, app and translation export.
- Specification, integration, validation and NativeBridgeInstrumentedTest: integration owner.
