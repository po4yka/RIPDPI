# routing-rule-validation Specification

## Purpose

The native engine routes by destination and, in VPN mode, by app. One enabled rule that it cannot apply makes the whole policy unavailable, and the connection does not start. The app finds such a rule before the start.

## Requirements

### Requirement: REQ-RULE-SAVE — Refuse a rule that cannot be applied

The rule editor MUST use `DestinationRoutingPolicyCompiler` to check an enabled rule before it saves the rule. When the compiler rejects the rule, the editor MUST keep the stored rule unchanged and show the reason. A disabled rule can be saved.

#### Scenario: Wrong entry

- **WHEN** the user saves an enabled rule with a port, CIDR, or domain entry that is not valid
- **THEN** the rule is not saved
- **AND** the editor names the field and the line

### Requirement: REQ-RULE-UNSUPPORTED — Do not offer unsupported choices

The editor MUST NOT offer source ports, process names, or a specific server or group in a rule that does not contain them. Below Android 10, the editor MUST NOT offer apps in such a rule. When a stored rule contains one, the editor MUST show it so that the user can clear it.

#### Scenario: Stored rule with an app below Android 10

- **GIVEN** an enabled rule with an app, from an earlier version or a backup
- **WHEN** the user opens the rule
- **THEN** the editor shows the app selection and the reason
- **AND** the user can clear the app even when it is not installed
- **AND** the user can save the rule after the selection is empty

### Requirement: REQ-RULE-APPS — Apply a rule to selected apps

In VPN mode, a rule with apps MUST match only connections that one of these apps opened. The other matchers of the rule MUST also match. Apps that share one Android UID count as one app. The app MUST send opaque app tags to native code, not package names. The proxy does not apply app rules to a client that is not the VPN tunnel.

#### Scenario: Block one app

- **WHEN** the VPN runs with an enabled rule that blocks an app
- **THEN** connections of that app are blocked
- **AND** connections of other apps continue

#### Scenario: Unknown owner

- **WHEN** Android does not identify the owner of a VPN connection in 1 second and the other matchers of an app rule match
- **THEN** a block rule blocks the connection
- **AND** a direct rule keeps it in the tunnel
- **AND** a later block rule still applies

#### Scenario: DNS query for a domain in an app rule

- **WHEN** a direct rule contains apps and a domain
- **THEN** the DNS query for the domain stays in the tunnel, because the query has no app identity

#### Scenario: Custom packet strategy

- **WHEN** a custom strategy sends a packet itself, before the connection reaches the proxy
- **THEN** routing rules do not apply to that packet

### Requirement: REQ-RULE-LIST — Mark the rule that blocks the start

The rule list MUST mark each enabled rule that the compiler rejects by itself. It MUST also show a warning when the stored domain bypass list blocks the start. The app does not check limits across rules (256 rules, 1,024 entries in total) before the start.

### Requirement: REQ-DOMAIN-SYNTAX — Use one domain syntax

The domain bypass list MUST NOT save an entry or a number of entries that the compiler rejects. Both MUST reject `domain_regex:`, wildcards, and underscores.

#### Scenario: Regular expression in the bypass list

- **WHEN** a bypass draft contains a `domain_regex:` line and a valid domain
- **THEN** the valid domain is saved
- **AND** the editor shows an error for the `domain_regex:` line
