## Context

Both TUN egress and the socket adapter supply full UDP payloads. A prefix alone is useful when inspecting bounded samples.

## Goals / Non-Goals

Confirm record framing without allocating, recording payloads, or parsing negotiated keys.

## Decisions

Keep tentative signatures separate from the protocol type consumed by rules. Walk STUN attributes with padding and DTLS records in wire order. Only plaintext handshake headers carry observable handshake types.

## Risks / Trade-offs

Longer payloads take time proportional to the number of attributes or records. The detector uses bounded slices and does not allocate. The classic DTLS versions retain their existing scope.

## Migration Plan

No settings migration is required.
