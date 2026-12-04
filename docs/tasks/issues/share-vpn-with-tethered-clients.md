---
id: VPN-1796382217877379
title: Share the VPN tunnel with tethered clients in root mode
kind: feature
status: backlog
area: vpn
priority: medium
owner: VPN engineer
parent: null
blocked_by: []
spec_mode: required
openspec_change: root-tether-vpn-sharing
created: 2026-12-04
updated: 2026-12-04
---

## Goal

Let a rooted device route traffic from its tethering clients through the active VPN tunnel, with no direct path for those clients while sharing is on.

## Acceptance criteria

- A rooted-device spike confirms the routing approach, or the task is dropped with the recorded reason.
- With sharing on, a hotspot client's TCP, UDP, and DNS traffic uses the tunnel; IPv6 and tunnel loss do not open a direct path.
- Disconnect, turning the setting or root mode off, and process death restore the device's routing state.
- Per-app routing still blocks local apps; the default and non-root behavior is unchanged.
- The requirements in `openspec/changes/root-tether-vpn-sharing` pass on a physical rooted device.
