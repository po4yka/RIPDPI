# profile-reachability Specification

## Purpose

TBD - created by archiving change profile-reachability. Update Purpose after archive.

## Requirements

### Requirement: REQ-REACH-001 — Warn about groups covered by a catch-all

The command-line editor SHALL show the one-based number of a proven catch-all and the affected later user groups. A warning SHALL allow editing and saving without changing the command.

#### Scenario: Catch-all before a specific profile

- **WHEN** the second nfqws2 profile is unrestricted and a third profile restricts destinations
- **THEN** the editor identifies the second profile as the reason the third profile cannot be selected

#### Scenario: Correction

- **WHEN** the text changes and the catch-all becomes the final profile
- **THEN** the editor clears the warning

#### Scenario: Native static selection

- **WHEN** a native catch-all covers a later user group during initial static selection
- **THEN** the editor states that scope and excludes retry-only groups from the affected set

#### Scenario: Local draft analysis

- **WHEN** a user opens saved settings, pastes a command or changes a draft
- **THEN** analysis uses the current text without running a command, probing the network or reading external rule files
