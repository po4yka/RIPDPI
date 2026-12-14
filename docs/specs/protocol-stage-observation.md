# protocol-stage-observation Specification

## Purpose

TBD - created by archiving change recognize-protocol-stages. Update Purpose after archive.

## Requirements

### Requirement: REQ-PROTO-STAGE-001 — Recognize observable negotiation messages

The shared classifier SHALL identify Discord IP discovery on UDP, XMPP stream, features, STARTTLS and proceed on TCP, and a full BitTorrent peer handshake over TCP or uTP DATA. Lua SHALL report the observed stage without marking later unrelated payloads as that stage.

#### Scenario: Complete negotiation messages

- **WHEN** the corresponding stage is present on the expected transport
- **THEN** the classifier and Lua report its protocol and stage

#### Scenario: Insufficient or unrelated traffic

- **WHEN** a capture lacks the required header or uses an invalid message layout
- **THEN** the detector does not confirm that stage

#### Scenario: Initial TCP prefix and subsequent writes

- **WHEN** recognizable initial bytes arrive in multiple socket writes within the observation limit
- **THEN** classification waits for the required bytes
- **WHEN** later XMPP negotiation elements follow a recognized XMPP opening
- **THEN** the socket path can report their individual stages
