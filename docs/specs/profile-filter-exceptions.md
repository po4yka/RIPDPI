# profile-filter-exceptions Specification

## Purpose

TBD - created by archiving change profile-filter-exceptions. Update Purpose after archive.

## Requirements

### Requirement: REQ-FILTER-001 — Match domain and network rules within one profile

The Android editor, native CLI and YAML/TOML strategies SHALL support exact names, domain subtrees and local exceptions. Groups that require both a domain and a network SHALL check both conditions.

#### Scenario: Select the closest applicable name

- **WHEN** the profile contains `example.test`, `!private.example.test` and `^one.private.example.test`
- **THEN** the private subtree is excluded except for the exact name `one.private.example.test`

#### Scenario: Duplicate domain rules

- **WHEN** two rules specify the same domain after case, marker and terminal dot normalization
- **THEN** the first rule supplies both scope and inclusion

#### Scenario: Exclude an IPv4 or IPv6 range

- **WHEN** an address belongs to an excluded network
- **THEN** an included range of any prefix length cannot select that address

#### Scenario: Address without an observed domain

- **WHEN** a destination has no known name
- **THEN** a network-only filter can select it and a domain-constrained profile requires a matching name
