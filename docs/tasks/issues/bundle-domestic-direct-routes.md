---
id: RTE-1796459435769886
title: Apply domestic destination route rules from the bundle payload
area: routing
priority: high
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

## Remaining steps

- [ ] The bundle route parser maps domestic destination rules to direct DestinationRoutingRule entries and refuses unpinned rule sets, with golden tests
- [ ] Bundle destination rules apply after user and per-app rules and before the tunnel default, and matching names resolve outside the tunnel
- [ ] A per-profile switch turns off bundle destination rules without changing user rules
- [ ] A device test with a staging bundle shows a matching destination from the device address and another through the tunnel

## Spec changes on completion

Apply these to `docs/specs/` in the commit that finishes the task.

### `docs/specs/rte-1796459435769886-bundle-domestic-direct-routes.md`

##### Purpose

Apply bundle-provided domestic destination route rules, so ordinary requests to domestic platforms leave from the device's own address.

##### ADDED Requirements

###### Requirement: REQ-RTE-1796459435769886-001 — Bundle destination rules map to the routing policy

The RIPDPI implementation MUST map the domestic destination rules of a bundle (domain suffixes, IP ranges, or a pinned rule set) to `DestinationRoutingRule` entries with the direct action, and MUST refuse a remote rule set without a digest.

####### Scenario: rules present

- **WHEN** a bundle carries domestic destination rules
- **THEN** the imported profile holds direct destination rules with the same domains and ranges

####### Scenario: malformed rules

- **WHEN** a bundle carries a malformed rule or an unpinned remote rule set
- **THEN** the import reports a location-aware error and applies none of the bundle destination rules

###### Requirement: REQ-RTE-1796459435769886-002 — Rule order and DNS

The bundle rule MUST apply after user bypass rules and per-app rules and before the default tunnel action, and names that match it MUST resolve outside the tunnel.

####### Scenario: user rule conflicts

- **WHEN** a user rule sends a matching destination through the tunnel
- **THEN** the user rule wins

###### Requirement: REQ-RTE-1796459435769886-003 — Per-profile switch

The user MUST be able to turn off bundle-provided destination rules for a profile without changing user-defined rules.

####### Scenario: switch off

- **WHEN** the switch is off
- **THEN** every destination that no user rule matches goes through the tunnel

###### Requirement: REQ-RTE-1796459435769886-004 — Contract drift pin

The drift pin MUST match the vendored bundle contract that describes the new rules.

####### Scenario: contract changes upstream

- **WHEN** the vendored contract differs from the pinned digest
- **THEN** the contract gate fails

###### Requirement: REQ-RTE-1796459435769886-005 — Device evidence

A device test with a staging bundle MUST show a matching destination reached from the device address and another destination reached through the tunnel.

####### Scenario: staging bundle on a device

- **WHEN** the device connects with a staging bundle that carries the rule
- **THEN** an echo service on a matching destination reports the device address and an echo outside the rule reports the server address
