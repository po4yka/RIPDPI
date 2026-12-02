---
id: PRX-1796184734691427
title: Select a reachable address for local proxy TCP connections
kind: feature
status: review
area: proxy
priority: high
owner: Native proxy
parent: null
blocked_by: []
spec_mode: required
openspec_change: prx-1796184734691427-proxy-address-selection
created: 2026-12-02
updated: 2026-12-02
---

## Goal

Select a reachable address when a local proxy client supplies a DNS name for a TCP connection.

## Acceptance criteria

A reachable alternate can serve the request before the first dial timeout. Only the selected socket receives client data. Address rules, local listener protection, and remote DNS remain effective.
