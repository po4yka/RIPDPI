# routing-rule-validation Specification

## Purpose

The native engine routes by destination only. One enabled rule that it cannot apply makes the whole policy unavailable, and the connection does not start. The app finds such a rule before the start.

## Requirements

### Requirement: REQ-RULE-SAVE — Refuse a rule that cannot be applied

The rule editor MUST use `DestinationRoutingPolicyCompiler` to check an enabled rule before it saves the rule. When the compiler rejects the rule, the editor MUST keep the stored rule unchanged and show the reason. A disabled rule can be saved.

#### Scenario: Wrong entry

- **WHEN** the user saves an enabled rule with a port, CIDR, or domain entry that is not valid
- **THEN** the rule is not saved
- **AND** the editor names the field and the line

### Requirement: REQ-RULE-UNSUPPORTED — Do not offer unsupported choices

The editor MUST NOT offer source ports, process names, apps, or a specific server or group in a rule that does not contain them. When a stored rule contains one, the editor MUST show it so that the user can clear it.

#### Scenario: Stored rule with an app

- **GIVEN** an enabled rule with an app, from an earlier version or a backup
- **WHEN** the user opens the rule
- **THEN** the editor shows the app selection and the reason
- **AND** the user can clear the app even when it is not installed
- **AND** the user can save the rule after the selection is empty

### Requirement: REQ-RULE-LIST — Mark the rule that blocks the start

The rule list MUST mark each enabled rule that the compiler rejects by itself. It MUST also show a warning when the stored domain bypass list blocks the start. The app does not check limits across rules (256 rules, 1,024 entries in total) before the start.

### Requirement: REQ-DOMAIN-SYNTAX — Use one domain syntax

The domain bypass list MUST NOT save an entry or a number of entries that the compiler rejects. Both MUST reject `domain_regex:`, wildcards, and underscores.

#### Scenario: Regular expression in the bypass list

- **WHEN** a bypass draft contains a `domain_regex:` line and a valid domain
- **THEN** the valid domain is saved
- **AND** the editor shows an error for the `domain_regex:` line
