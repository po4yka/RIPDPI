# socks5-udp-association-contracts Specification

## Purpose
Keep SOCKS5 UDP association state valid across shutdown, peer replies, profile gates and datagram size limits.

## Requirements

### Requirement: REQ-UDP-SETUP-CANCEL — Cancel pending setup

The implementation MUST ensure that stop closes pending setup and joins its worker before returning.

#### Scenario: Cancel pending setup

- **WHEN** the upstream delays its handshake and the runtime stops
- **THEN** completing that handshake after stop cannot send the queued payload.

### Requirement: REQ-UDP-CONTROL-LIFETIME — Invalidate a closed upstream control

The implementation MUST ensure that proxy upstream and TUN client UDP bindings are not used after observed control EOF, reset, or unexpected control data. A later datagram MUST use a new association rather than the old relay socket.

#### Scenario: Invalidate a closed upstream control

- **WHEN** the upstream closes control while its UDP socket remains open
- **THEN** a later client datagram is not sent on that old binding.

#### Scenario: Reject a stale TUN downlink

- **WHEN** a TUN association receives a queued relay reply after control closure is observed
- **THEN** it does not deliver that reply to the TUN.

### Requirement: REQ-UDP-REPLY-AUTHORITY — Validate upstream reply authority

The implementation MUST ensure that an unexpected upstream reply peer is not mapped to the requested target.

#### Scenario: Validate upstream reply authority

- **WHEN** a reply names another IP or port
- **THEN** the reply is dropped instead of being relabelled as the requested peer.

### Requirement: REQ-UDP-UDP-GATE — Apply the profile UDP gate

The implementation MUST ensure that a disabled profile rejects UDP ASSOCIATE before opening or using a UDP association session.

#### Scenario: Apply the profile UDP gate

- **WHEN** udpEnabled is false for any relay kind
- **THEN** UDP ASSOCIATE is rejected without opening or using a UDP association session.

### Requirement: REQ-UDP-DATAGRAM-SIZE — Isolate oversized datagrams

The implementation MUST ensure that an oversized outgoing datagram is dropped without ending the association.

#### Scenario: Isolate oversized datagrams

- **WHEN** an SS2022 frame exceeds the carrier or operating-system size ceiling
- **THEN** the next small datagram still uses that association.

### Requirement: REQ-UDP-SOURCE-STABILITY — Keep a SOCKS association endpoint stable

The implementation MUST ensure that source-port rebind does not replace the endpoint within a pinned upstream SOCKS association.

#### Scenario: Keep a SOCKS association endpoint stable

- **WHEN** rebind policy is enabled with an upstream SOCKS hop
- **THEN** later datagrams continue to use a valid upstream association.

### Requirement: REQ-UDP-LOCAL-SESSION — Negotiate authenticated local UDP authority

An authenticated loopback diagnostic SOCKS client MUST prebind its UDP source and attempt the existing RUF1 association before sending payload. It MUST validate session response frames and correlate error frames with the requested destination. Only an explicit unsupported-command reply may select standard SOCKS fallback on a new control connection. External or unauthenticated standard SOCKS behavior MUST remain available.

#### Scenario: Managed Xray peer

- **WHEN** a local authenticated peer accepts the private command
- **THEN** the diagnostic client sends session-wrapped requests and accepts only correctly wrapped responses from its relay.

#### Scenario: Existing standard peer

- **WHEN** a local peer explicitly rejects the private command as unsupported
- **THEN** the client starts a new authenticated standard association; malformed or denied private replies do not downgrade.

### Requirement: REQ-VPN03-REPLY-OWNERSHIP — Retain accepted reply authority

The tunnel MUST retain the response identity of each admitted UDP destination until its destination lifetime ends. It MUST reject a new destination before sending when the destination limit is full. It MUST NOT remove a live reply mapping to admit another destination.

#### Scenario: Full destination table

- **WHEN** one source sends to more destinations than its bounded table permits
- **THEN** accepted destinations keep their response source addresses
- **AND** excess destinations are rejected before outbound delivery.

### Requirement: REQ-VPN03-LEASE-LIFETIME — Expire idle destinations independently

The tunnel MUST bound DNS mapping ownership per UDP source. An idle destination MUST release its mapping lease independently of activity at another destination. Queued responses from a retired destination MUST be rejected. A wire-late response MUST NOT use a synthetic mapping reassigned to a different authority. The contract does not distinguish late and new payloads for the same host, pinned IP, and port.

#### Scenario: Churn with one active destination

- **WHEN** old destinations expire while one destination remains active
- **THEN** old mapping leases become available for new DNS answers
- **AND** a queued old response cannot reach the TUN through a reassigned mapping.

### Requirement: REQ-VPN03-COMPLETE-DATAGRAM — Preserve complete normal UDP messages

The tunnel MUST distinguish a complete receive from a truncated frame. It MUST accept a complete exact-fit frame within the supported datagram limit. It MUST deliver large normal UDP replies as valid IPv4 or IPv6 packets no larger than the configured TUN MTU. Receive storage MUST have explicit aggregate bounds.

#### Scenario: Large reply and exact fit

- **WHEN** a valid UDP reply exceeds the TUN MTU or exactly fills the permitted receive size
- **THEN** the caller receives its complete payload with valid IP and UDP checksums
- **AND** no truncated prefix is delivered as a complete datagram.

### Requirement: REQ-VPN03-CHECKSUM — Validate UDP ingress checksums

The tunnel MUST discard invalid UDP checksums before admitting an association. IPv4 UDP checksum zero MUST remain permitted. IPv6 UDP checksum zero MUST be rejected in this path.

#### Scenario: Malformed IPv6 UDP

- **WHEN** an IPv6 UDP packet has a zero or incorrect checksum
- **THEN** no association is admitted and no payload reaches the upstream socket.

### Requirement: REQ-VPN03-DUPLEX — Give ready replies a turn

The worker MUST service both ready inbound and outbound datagrams without draining the complete outbound queue first. Cancellation MUST keep priority. A Pending poll MUST NOT retain one direction's permanent priority.

#### Scenario: Ready reply with queued outbound traffic

- **WHEN** a valid relay reply and the production outbound queue are both ready
- **THEN** the reply reaches the event channel before all outbound work drains
- **AND** cancellation can stop the worker while event delivery is blocked.
