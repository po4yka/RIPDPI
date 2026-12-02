# Diagnostic probe evidence

## ADDED Requirements

### Requirement: REQ-SUITE-TIMEOUT

The suite MUST retain a transfer timeout as a measurement. A single timeout MUST NOT establish a DPI verdict.

#### Scenario: One response stalls

- **WHEN** one transfer stops in the threshold range and the other attempts succeed
- **THEN** the suite reports an inconclusive result and retains the failed attempt

### Requirement: REQ-BOOTSTRAP-ANSWERS

The tool MUST preserve the classification of each distinct bootstrap address for a provider.

#### Scenario: Returned addresses have different outcomes

- **WHEN** the resolver returns both an expected address and a local address in either order
- **THEN** the result shows both addresses with their outcomes and indicates that the set is mixed

### Requirement: REQ-SUBNET-CSV

The CSV MUST include the ASN, actual sample size, HTTPS response count and TLS failure count for each subnet.

#### Scenario: Only TLS errors were observed

- **WHEN** three of 25 addresses return TLS errors and the others time out
- **THEN** the row identifies the subnet ASN, 25 probes, zero HTTPS responses and three TLS failures
