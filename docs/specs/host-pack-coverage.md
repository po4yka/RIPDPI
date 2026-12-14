# host-pack-coverage Specification

## Purpose

TBD - created by archiving change host-pack-coverage. Update Purpose after archive.

## Requirements

### Requirement: REQ-PACK-001 — Preview domain rule changes

The editor SHALL show added and removed rules and distinguish a change of domain scope before the user applies a pack.

#### Scenario: Exact domain becomes a subtree

- **WHEN** Replace changes `^example.test` to `example.test`
- **THEN** the preview identifies the rule as matching subdomains as well

#### Scenario: Preserve manual rules

- **WHEN** Merge retains an existing exact rule or an exception
- **THEN** the preview reflects the retained rule and the names actually added

#### Scenario: Switch target or cancel

- **WHEN** the user changes the target list or apply mode
- **THEN** the preview updates and dismissal leaves the stored profile unchanged
