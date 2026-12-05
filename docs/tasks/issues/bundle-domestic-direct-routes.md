---
id: RTE-1796459435769886
title: Apply domestic destination route rules from the bundle payload
kind: feature
status: backlog
area: routing
priority: high
owner: Android routing engineer
parent: null
blocked_by: []
spec_mode: required
openspec_change: rte-1796459435769886-bundle-domestic-direct-routes
created: 2026-12-05
updated: 2026-12-05
---

## Goal

When a server bundle carries destination route rules that send domestic destinations direct, RIPDPI applies them, so ordinary requests to domestic platforms leave from the device's own address and not from the server's egress address. Today `SingBoxRouteRulesParser` keeps only `package_name` rules from `route.rules`, so these rules would be ignored.

Server counterpart: `po4yka/ripdpi-vpn-deploy#SCR-1796189050566292` (the emitter adds the domestic rule, its pinned dataset, a direct resolver and a per-device opt-out). Public reports from August to November 2026 describe blocks of the server address that sources traffic toward domestic platforms; the server task records them as unverified datapoints.

## Acceptance criteria

- The bundle route parser maps the domestic destination rules (domain suffixes, IP ranges, or the pinned rule set the server emits) to `DestinationRoutingRule` entries with the direct action; golden tests cover present, absent and malformed rules.
- The bundle rule applies after user bypass rules and per-app rules and before the default tunnel action; names that match it resolve outside the tunnel.
- The user can turn off bundle-provided destination rules for a profile; user-defined rules keep precedence in every case.
- The drift pin matches the vendored bundle contract that describes the new rules.
- A device test with a staging bundle shows a matching destination reached from the device address and another destination reached through the tunnel.
- The rule does not hide the VPN from an application that inspects interfaces; UID admission (`VPN-1786264762917166`) stays the boundary for applications that bind to the tunnel.
