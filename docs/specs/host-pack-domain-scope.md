# host-pack-domain-scope Specification

## Purpose

Preserve the scope of domain rules when a user imports or applies a host pack.

## Requirements

### Requirement: REQ-HOST-PACK-SCOPE — Keep source domain scope

The importer SHALL retain the scope of each supported domain through catalog storage and profile application.

#### Scenario: An exact domain is applied
- **WHEN** a bundled source contains `full:login.example` or a verified GeoSite entry contains a FULL rule for that name
- **THEN** the applied host list selects `login.example` only through that entry

#### Scenario: A source repeats a name with two scopes
- **WHEN** an exact and a subtree rule name the same host in either order
- **THEN** the resulting pack contains one subtree rule at the first position for the host

#### Scenario: A user merges a pack
- **WHEN** the current list already has a manual rule for an imported name
- **THEN** the merge keeps the existing text and appends only rules for missing names
