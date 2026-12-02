# silent-target-retries Specification

## Purpose

Limit repeated automatic work for a silent TCP destination while ordinary connections and explicit rechecks remain available.

## Requirements

### Requirement: REQ-SILENT-TARGET — Limit automatic retries after repeated silence on a working network

The proxy SHALL pause expensive automatic retries for a target for five minutes after two completed series of attempts end without a reply due to timeout and another target has replied within the last minute on the same network. The pause SHALL allow ordinary first attempts and explicit user rechecks. A reply from the target SHALL clear its failure history and pause. The proxy SHALL keep retry state in bounded memory and isolate it across network changes.

#### Scenario: The target alone is silent

- **WHEN** two series for the same target end in timeout and another target has recently answered on that network
- **THEN** a subsequent connection can make its first attempt but cannot start an expensive automatic retry during the pause
- **AND** another target can use its normal retry policy

#### Scenario: Evidence is insufficient

- **WHEN** only one series has timed out, or no different target has replied on the same network in the last minute
- **THEN** automatic retries remain available within the existing connection budget

#### Scenario: The target recovers

- **WHEN** the target answers an ordinary connection or an explicit recheck during the pause
- **THEN** subsequent connections can retry automatically
- **AND** if the target stays silent, automatic retries become available again when the five minutes expire

#### Scenario: The network changes

- **WHEN** the client connects to the same target on a different network
- **THEN** it can use the normal retry policy without inheriting a pause or a recent success from the previous network
