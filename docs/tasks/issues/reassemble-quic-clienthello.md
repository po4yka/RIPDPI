---
id: ENG-1796144071009340
title: Recognize QUIC ClientHello across UDP datagrams
kind: feature
status: review
area: engine
priority: high
owner: Network engine
parent: null
blocked_by: []
spec_mode: required
openspec_change: reassemble-quic-clienthello
created: 2026-12-01
updated: 2026-12-01
---

## Goal

Recognize a complete QUIC v1 or v2 ClientHello when its Initial CRYPTO bytes arrive in separate UDP datagrams.

## Acceptance criteria

- Recognize the expected SNI after complete coverage, including reordered and repeated fragments.
- Keep flows and connection attempts separate. Bound incomplete state by size, count and lifetime.
- Exercise the regular proxy and tunnel UDP paths and preserve single-datagram wire positions.

## Ownership

The packet decoder writer owns ripdpi-packets source and packet tests. The proxy writer owns runtime UDP session, policy and socket recognition. The integration writer owns both TUN consumers, task and architecture documents, API snapshots, integration checks and publication.
