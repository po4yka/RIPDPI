---
id: RST-1796141890833128
title: Validate complete STUN and DTLS datagrams
kind: bug
status: review
area: rust-native
priority: high
owner: Native protocols
parent: null
blocked_by: []
spec_mode: required
openspec_change: validate-stun-dtls-datagrams
created: 2026-12-01
updated: 2026-12-01
---

## Goal

Use complete UDP framing before a STUN or DTLS rule can match a datagram.

## Acceptance criteria

- Distinguish a prefix hint from a confirmed datagram.
- Verify STUN attribute padding, DTLS record boundaries, and plaintext hello classification.
- Exercise IPv4 and IPv6 TUN and socket classifications and the allocation gate.
