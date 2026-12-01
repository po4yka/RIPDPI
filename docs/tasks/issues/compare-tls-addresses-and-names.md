---
id: DGN-1796147865887665
title: Compare two TLS names on two addresses
kind: feature
status: review
area: diagnostics
priority: high
owner: Network diagnostics
parent: null
blocked_by: []
spec_mode: required
openspec_change: compare-tls-addresses-and-names
created: 2026-12-01
updated: 2026-12-01
---

## Goal

Compare verified TLS handshakes for two distinct IP addresses and two DNS names on TCP port 443. The user selects both endpoints.

## Acceptance criteria

- Keep a result for each address and name, including incomplete runs.
- Distinguish name and address patterns from certificate errors and mixed results.
- Show the four cells in local history. Keep endpoint identities out of ordinary exports.
- Preserve the one-endpoint hop comparison and its saved results.

## Work ownership

- Native diagnostics and Rust contracts: native lane.
- Android diagnostics models, safety, persistence and export: core lane.
- Compose input, results, locale resources and UI tests: app lane.
- Specification, integration, generated translation export and shared gates: integration lane.
