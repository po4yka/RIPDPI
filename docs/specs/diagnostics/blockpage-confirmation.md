# diagnostics/blockpage-confirmation Specification

## Purpose

TBD - created by archiving change independent-blockpage. Update Purpose after archive.

## Requirements

### Requirement: REQ-INDEPENDENT-BLOCKPAGE

The reachability scanner MUST require independent HTTP evidence to report a confirmed block page. It MUST preserve DNS observations and control availability.

#### Scenario: A repeated address appears in a redirect

- **WHEN** two names return the same UDP address and a page redirects to that address without a verified signature
- **THEN** the suite reports an inconclusive result when no other evidence establishes interference, including when encrypted DNS is unavailable

#### Scenario: A verified page is served

- **WHEN** the response matches a specific block page signature independently of DNS
- **THEN** the suite reports the detected page and the measurement identifies the evidence
