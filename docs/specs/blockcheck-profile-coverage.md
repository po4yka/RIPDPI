# blockcheck-profile-coverage Specification

## Purpose

TBD - created by archiving change blockcheck-all-target-profiles. Update Purpose after archive.

## Requirements

### Requirement: REQ-BLOCKCHECK-COVERAGE-001 — Report confirmed all-target profiles

Blockcheck SHALL show and export every observed profile that succeeded on all domains captured at run start. It SHALL identify partial measurement and use the same target set after edits or cancellation.

#### Scenario: All targets succeed

- **WHEN** a profile has a successful result on every distinct target
- **THEN** the screen and JSON report identify the profile

#### Scenario: Incomplete or conflicting observations

- **WHEN** a profile has an unmeasured target, a failure, or a DNS-tampered result
- **THEN** it does not qualify, even if another target has repeated successes

#### Scenario: Input changes after the run starts

- **WHEN** the user edits the input or cancels a run
- **THEN** the report uses the original targets and available observations

#### Scenario: Apply a measured profile

- **WHEN** a run ends normally
- **THEN** only profiles with clean success on all captured targets qualify for application or recommendation.
- **WHEN** a run is cancelled
- **THEN** the ranking stays visible and application is disabled.

#### Scenario: Activation fails

- **WHEN** the runtime rejects the strategy
- **THEN** Blockcheck restores the previous strategy if the user has not replaced it.

#### Scenario: Two activations overlap

- **WHEN** a second activation arrives before a failed reload has rolled back
- **THEN** the second activation waits for the rollback and can then apply its own strategy.
