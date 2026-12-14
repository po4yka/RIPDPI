# dns-profile-condition Specification

## Purpose

TBD - created by archiving change dns-profile-condition. Update Purpose after archive.

## Requirements

### Requirement: REQ-DNS-MATCH-001 — Select classified DNS traffic

Strategy profiles SHALL accept `dns` as a `match.proto` value in YAML and TOML. Socket and TUN DNS selectors SHALL match only classified plaintext DNS and SHALL preserve the query or response subtype for Lua.

#### Scenario: DNS datagram

- **WHEN** a UDP datagram is classified as a DNS query or response and other profile filters match
- **THEN** the DNS rule matches that datagram

#### Scenario: TCP handshake and message

- **WHEN** a TCP connection on port 53 has sent no application data
- **THEN** the DNS selector does not match
- **WHEN** the socket stream prefix or the current TUN TCP payload contains a classifiable length-prefixed DNS header
- **THEN** the DNS selector matches

#### Scenario: Unrelated traffic

- **WHEN** the classifier reports another protocol or unknown traffic
- **THEN** the DNS selector does not match
