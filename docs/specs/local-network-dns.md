# local-network-dns Specification

## Purpose

Let the Android local proxy resolve private names with the DNS of a Wi-Fi network that the user selects.

## Requirements

### Requirement: REQ-LOCAL-DNS — Resolve local proxy names only on the selected Wi-Fi network

The Android local proxy SHALL use the system resolver of the selected Wi-Fi network for single-label names and local DNS zones. Settings SHALL show the selected resolver. Private names SHALL NOT fall back to encrypted public DNS or remote relay DNS on failure, absent permission, or network change.

#### Scenario: User selects the current network

- **WHEN** the user enables the rule on an identifiable Wi-Fi network and the client requests printer
- **THEN** the proxy uses that physical network to resolve the name and settings identifies the resolver

#### Scenario: Network changes during resolution

- **WHEN** the selected network is lost or the rule is disabled during a lookup
- **THEN** the proxy discards the result and sends no public DNS request
