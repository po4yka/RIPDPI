# localized-values-and-errors Specification

## Purpose

Show measured values and errors in the language and number format that the user selected.

## Requirements

### Requirement: REQ-VALUE-FORMAT — Use one format for each kind of value

User-facing text MUST take units from string resources and MUST use the digits and decimal separator of the app language. Speed MUST use decimal bits per second (bps, Kbps, Mbps). Sizes MUST use the Android short file size format. Evidence MAY show an exact byte count, and a protocol limit MAY use KiB. Exports, archives and logs MUST keep their machine-readable format.

#### Scenario: Speed at a unit boundary

- **WHEN** a speed would round to 1000 in its unit
- **THEN** the next larger unit shows it, so 999 950 bps reads as 1.0 Mbps.

#### Scenario: Language change

- **WHEN** the user selects a different app language
- **THEN** screens, widgets and notifications use the units, digits and dates of that language.

### Requirement: REQ-VALUE-ERROR — Explain an error without technical text

A connection failure MUST be shown as one complete translated sentence. An error code MUST have a translated label, and an unknown code MUST have a translated general label. Raw error text MUST stay available in logs and exports. The strategy editor MAY show parser detail as secondary technical text below the translated error.

#### Scenario: Native engine failure

- **WHEN** the native engine stops with an exception message
- **THEN** the user sees a translated sentence, and the exception message stays in the logs.

#### Scenario: Unknown error code

- **WHEN** a diagnostic returns a code that the app does not know
- **THEN** the user sees the general label, and the export keeps the code.
