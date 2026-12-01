---
id: ENG-1796146745181240
title: Support DNS as a typed strategy profile condition
kind: feature
status: review
area: engine
priority: high
owner: Network engine
parent: null
blocked_by: []
spec_mode: required
openspec_change: dns-profile-condition
created: 2026-12-01
updated: 2026-12-01
---

## Goal

Select plaintext DNS with the typed strategy profile filter on socket and TUN paths.

## Acceptance criteria

YAML and TOML accept dns. Tests cover DNS queries and responses, unrelated traffic, and TCP packets before the DNS header arrives. Existing protocol filters keep their behavior.
