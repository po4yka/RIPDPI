# address-profile-lookup Specification

## Purpose

TBD - created by archiving change address-profile-lookup. Update Purpose after archive.

## Requirements

### Requirement: REQ-LOOKUP-001 — Explain native static group selection

The editor SHALL accept a destination name, IP address, port and protocol. The local preview SHALL use the native runtime's static group order and filter semantics. It SHALL identify the selected group and the matching condition or explain why an exclusion skipped a group. It SHALL distinguish a configuration with no eligible group from invalid input.

#### Scenario: Exact and subtree rules

- **WHEN** an exact rule selects `example.test` and a subtree rule selects `api.example.test`
- **THEN** the preview identifies the selected group and the applicable rule for each input

#### Scenario: Excluded target

- **WHEN** a group includes a domain subtree but excludes `private.example.test`
- **THEN** the preview identifies the exclusion and reports the next eligible group or the absence of a match

#### Scenario: Network, port and protocol filters

- **WHEN** groups select destinations by IP prefix, port and protocol
- **THEN** the preview applies the available input to each condition and respects native group order

#### Scenario: Offline input

- **WHEN** the user checks a new destination without a running proxy or a recorded connection
- **THEN** the preview uses the supplied values without resolving the name, sending a probe or changing selection state
