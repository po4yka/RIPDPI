## Purpose

Apply bundle-provided domestic destination route rules, so ordinary requests to domestic platforms leave from the device's own address.

## ADDED Requirements

### Requirement: REQ-RTE-1796459435769886-001 — Bundle destination rules map to the routing policy

The RIPDPI implementation MUST map the domestic destination rules of a bundle (domain suffixes, IP ranges, or a pinned rule set) to `DestinationRoutingRule` entries with the direct action, and MUST refuse a remote rule set without a digest.

#### Scenario: rules present

- **WHEN** a bundle carries domestic destination rules
- **THEN** the imported profile holds direct destination rules with the same domains and ranges

#### Scenario: malformed rules

- **WHEN** a bundle carries a malformed rule or an unpinned remote rule set
- **THEN** the import reports a location-aware error and applies none of the bundle destination rules

### Requirement: REQ-RTE-1796459435769886-002 — Rule order and DNS

The bundle rule MUST apply after user bypass rules and per-app rules and before the default tunnel action, and names that match it MUST resolve outside the tunnel.

#### Scenario: user rule conflicts

- **WHEN** a user rule sends a matching destination through the tunnel
- **THEN** the user rule wins

### Requirement: REQ-RTE-1796459435769886-003 — Per-profile switch

The user MUST be able to turn off bundle-provided destination rules for a profile without changing user-defined rules.

#### Scenario: switch off

- **WHEN** the switch is off
- **THEN** every destination that no user rule matches goes through the tunnel

### Requirement: REQ-RTE-1796459435769886-004 — Contract drift pin

The drift pin MUST match the vendored bundle contract that describes the new rules.

#### Scenario: contract changes upstream

- **WHEN** the vendored contract differs from the pinned digest
- **THEN** the contract gate fails

### Requirement: REQ-RTE-1796459435769886-005 — Device evidence

A device test with a staging bundle MUST show a matching destination reached from the device address and another destination reached through the tunnel.

#### Scenario: staging bundle on a device

- **WHEN** the device connects with a staging bundle that carries the rule
- **THEN** an echo service on a matching destination reports the device address and an echo outside the rule reports the server address
