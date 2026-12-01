---
id: ENG-1796147172764309
title: Recognize Discord, XMPP and BitTorrent protocol stages
kind: feature
status: review
area: engine
priority: high
owner: Network engine
parent: null
blocked_by: []
spec_mode: required
openspec_change: recognize-protocol-stages
created: 2026-12-01
updated: 2026-12-01
---

## Goal

Report Discord UDP IP discovery, four XMPP negotiation elements, and the BitTorrent peer handshake over TCP or uTP.

## Acceptance criteria

Recognize complete signatures on the correct transport. Reject truncated and unrelated samples. Verify the stage names in Lua and scope each observation to its input bytes.

## Ownership

The XMPP writer owns the XMPP detector and its tests. The datagram writer owns Discord and BitTorrent detectors and their tests. The integration writer owns classifier dispatch, typed metadata, Lua, socket and TUN behavior, documentation, API snapshots and publication. Each writer uses a dedicated worktree.
