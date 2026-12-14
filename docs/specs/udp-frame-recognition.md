# udp-frame-recognition Specification

## Purpose

TBD - created by archiving change validate-stun-dtls-datagrams. Update Purpose after archive.

## Requirements

### Requirement: REQ-UDP-001 — Distinguish a prefix from a complete datagram

The detector SHALL expose a tentative signature for a partial view. Socket and TUN protocol rules SHALL require complete STUN message framing or complete classic DTLS records.

#### Scenario: Incomplete UDP message

- **WHEN** a UDP datagram ends after only the STUN cookie or DTLS version
- **THEN** a prefix inspector can identify the signature but the corresponding protocol rule does not match

#### Scenario: Padded STUN attribute

- **WHEN** the attribute length and its four-byte padding fit inside a correctly framed message
- **THEN** the classifier recognizes STUN and rejects truncated or trailing bytes

#### Scenario: Multiple DTLS records

- **WHEN** a datagram contains multiple supported DTLS records
- **THEN** all records must end within the datagram and the last record must end at its boundary

#### Scenario: Encrypted handshake record

- **WHEN** an encrypted record begins with a byte that resembles a hello message
- **THEN** its handshake subtype remains unknown
