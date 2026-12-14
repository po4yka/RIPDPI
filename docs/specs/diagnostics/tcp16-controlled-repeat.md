# diagnostics/tcp16-controlled-repeat Specification

## Purpose

TBD - created by archiving change tcp16-controlled-repeat. Update Purpose after archive.

## Requirements

### Requirement: REQ-TCP16-CONTROLLED-REPEAT

Android diagnostics MUST report send and receive measurements separately with their byte basis and MUST check an eligible TCP16 interruption with a bounded target repeat and an independent control before it classifies reproducibility.

#### Scenario: The interruption recurs

- **WHEN** the target stalls again at a comparable point on the same network and an independent control completes
- **THEN** report the interruption as reproduced and retain the measurements from all three attempts

#### Scenario: The target recovers

- **WHEN** the comparable target retry and the independent control complete
- **THEN** report the initial interruption as isolated

#### Scenario: Evidence is insufficient

- **WHEN** the network changes, the retry is incomparable, or the independent control cannot be verified
- **THEN** report an inconclusive comparison, keep available observations and leave missing counters unknown

#### Scenario: A transfer completes

- **WHEN** the original transfer completes
- **THEN** show its directional measurements without starting confirmation requests
