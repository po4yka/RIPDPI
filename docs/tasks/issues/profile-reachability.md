---
id: PRX-1796223116161086
title: Warn about unreachable command-line profiles
kind: feature
status: review
area: proxy
priority: high
owner: Proxy engineering
parent: null
blocked_by: []
spec_mode: required
openspec_change: profile-reachability
created: 2026-12-02
updated: 2026-12-02
---

## Goal

Show which later groups a catch-all profile covers in the command-line editors.

## Acceptance criteria

- Identify the second group as the cause when it hides the third group.
- Clear the message when the catch-all moves to the end.
- Distinguish initial native selection from nfqws2 first-match selection. Preserve save and import.

## Ownership

The service writer owns nfqws2 analysis and its tests. The engine writer owns native group analysis, JNI and symbol records. The editor writer owns app surfaces, tests and all locales. The integration writer owns the shared service facade, portfolio, specification and combined verification.
