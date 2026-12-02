---
id: DNS-1796194740828336
title: Share one DNS exchange between concurrent requests
kind: feature
status: done
area: dns
priority: high
owner: DNS resolver
parent: null
blocked_by: []
spec_mode: required
openspec_change: concurrent-dns-exchange
created: 2026-12-02
updated: 2026-12-02
closed_at: "2026-12-02T07:42:41Z"
closed_reason: All acceptance criteria and required evidence passed.
evidence_summary: Four native crates passed 1637 tests. Loopback fixtures verified upstream counts, response IDs, independent cancellation, fresh retries, signed responses and route isolation.
---

## Goal

Send one upstream exchange for overlapping equivalent DNS queries in the same resolver context.

## Acceptance criteria

Count upstream requests and check each client response ID. Verify independent cancellation, route isolation and a fresh exchange after completion.

## Ownership

Resolver core owns the shared exchange and admission key. The proxy integration owns bootstrap and handshake resolver lifetime. The test lane owns resolver integration fixtures. The integration owner owns pool and tunnel wiring, task records, documentation and final validation.
