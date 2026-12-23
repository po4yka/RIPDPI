# uix-1795615850526190-add-own-server-entry-to-onboarding-and-home Specification

## Purpose

Define the observable completion contract for Add an own-server entry point to onboarding and home. A new user who has their own VPN server finds how to add it in the Advanced onboarding flow and from the home and Connection screens.

## Requirements

### Requirement: REQ-UIX-1795615850526190-001 — Onboarding has an optional, skippable step that offers Paste link, Scan QR, Imp…

The RIPDPI implementation MUST satisfy this portfolio criterion: Onboarding has an optional, skippable step that offers Paste link, Scan QR, Import file, and Add manually.

The step is part of the Advanced flow and of the preset flow. The Guided flow goes from the traffic scope to the connection test. It MUST NOT show the DNS, background, or own-server step; a Guided user adds a server with the home action of REQ-UIX-1795615850526190-002.

#### Scenario: Verify criterion 1

- **WHEN** the linked change is exercised under the conditions defined by the portfolio task
- **THEN** the observed result MUST demonstrate that onboarding has an optional, skippable step that offers Paste link, Scan QR, Import file, and Add manually

#### Scenario: Server added

- **WHEN** at least one server is saved during onboarding
- **THEN** the scene of the own-server step MUST show the server as connected with a check, and the completion summary MUST state the number of saved servers

#### Scenario: Guided flow

- **WHEN** the user selects Guided and no preset is applied
- **THEN** onboarding MUST have six steps: welcome, privacy, persona, scope, connection test, and completion

### Requirement: REQ-UIX-1795615850526190-002 — The home screen shows an add-server action while no server is saved

The RIPDPI implementation MUST satisfy this portfolio criterion: The home screen shows an add-server action while no server is saved.

#### Scenario: Verify criterion 2

- **WHEN** the linked change is exercised under the conditions defined by the portfolio task
- **THEN** the observed result MUST demonstrate that the home screen shows an add-server action while no server is saved

### Requirement: REQ-UIX-1795615850526190-003 — The Connection tab has a visible Add server control that does not depend on the…

The RIPDPI implementation MUST satisfy this portfolio criterion: The Connection tab has a visible Add server control that does not depend on the diagram node.

#### Scenario: Verify criterion 3

- **WHEN** the linked change is exercised under the conditions defined by the portfolio task
- **THEN** the observed result MUST demonstrate that the Connection tab has a visible Add server control that does not depend on the diagram node

### Requirement: REQ-UIX-1795615850526190-004 — Onboarding copy does not claim that no remote server is used when the user adde…

The RIPDPI implementation MUST satisfy this portfolio criterion: Onboarding copy does not claim that no remote server is used when the user added one.

#### Scenario: Verify criterion 4

- **WHEN** the linked change is exercised under the conditions defined by the portfolio task
- **THEN** the observed result MUST demonstrate that onboarding copy does not claim that no remote server is used when the user added one

### Requirement: REQ-UIX-1795615850526190-005 — New strings exist in all ten locales and Roborazzi baselines are updated under…

The RIPDPI implementation MUST satisfy this portfolio criterion: New strings exist in all ten locales and Roborazzi baselines are updated under the bless workflow.

#### Scenario: Verify criterion 5

- **WHEN** the linked change is exercised under the conditions defined by the portfolio task
- **THEN** the observed result MUST demonstrate that new strings exist in all ten locales and Roborazzi baselines are updated under the bless workflow
