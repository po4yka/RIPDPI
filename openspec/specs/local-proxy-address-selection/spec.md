# local-proxy-address-selection Specification

## Purpose

The local proxy selects a reachable address for a TCP request when it resolves the destination name on the device.

## Requirements

### Requirement: REQ-PRX-ADDRESS — Select a reachable address for a domain TCP request

The local proxy SHALL consider distinct DNS answers in both enabled address families, preserve routing and listener access rules for each candidate, and forward application data only on the selected connection. The local proxy SHALL keep numeric targets and remote DNS requests on their existing paths.

#### Scenario: First address is slow or unreachable
- **WHEN** the first address has not connected and another eligible address is reachable
- **THEN** the proxy starts a bounded additional connection attempt before the first attempt times out and uses the connected socket

#### Scenario: No allowed address can connect
- **WHEN** all eligible connections fail or the runtime stops
- **THEN** the proxy closes the attempts and reports the protocol-specific failure without sending client payload

#### Scenario: Address family is disabled
- **WHEN** IPv6 is disabled for local proxy name resolution
- **THEN** the proxy considers only IPv4 answers
