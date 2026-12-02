---
id: ENG-1796216031858069
title: Explain which profile group matches an address
kind: feature
status: review
area: engine
priority: high
owner: Network engine
parent: null
blocked_by: []
spec_mode: required
openspec_change: address-profile-lookup
created: 2026-12-02
updated: 2026-12-02
---

## Goal

Show which static profile group applies to the address supplied in the editor and which rule explains the result.

## Acceptance criteria

- Compare the preview with native selection for exact names, subtrees, explicit exclusions and network prefixes.
- Exercise ordering, port and protocol filters, invalid input and a destination with no matching group.
- Use the active editor settings and the values supplied by the user. Keep the check local and independent of connection history.

## Ownership

The native matcher writer owns Rust selection, explanations and matcher tests. The editor writer owns the app UI, UI tests, all locales and their translation export. The integration writer owns the Kotlin and JNI contracts, ABI records and integration gates. The portfolio writer owns the task, board and OpenSpec records.
