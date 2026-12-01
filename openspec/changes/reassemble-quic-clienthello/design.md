## Context

QUIC orders CRYPTO data by byte offset within an encryption level. Packet and datagram boundaries do not delimit TLS messages. See [RFC 9000, section 19.6](https://www.rfc-editor.org/rfc/rfc9000.html#section-19.6) and [RFC 9001, section 4.3](https://www.rfc-editor.org/rfc/rfc9001.html#section-4.3).

## Goals / Non-Goals

Identify the complete outer ClientHello and its visible SNI on QUIC v1 and v2. Forward each original datagram as it arrives.

## Decisions

The packet crate owns decryption, CRYPTO stream coverage, connection isolation and resource limits. Runtime owners supply a flow identity and monotonic time. Each tracker holds up to 32 incomplete attempts for up to five seconds from the first fragment. All trackers share a limit of 128 attempts. Each attempt stores up to 64 KiB of CRYPTO data and an 8 KiB coverage map. When the shared limit is full, observers can still recognize a ClientHello that fits in one datagram.

Datagram-local layout remains the source of wire positions for packet editing.

## Risks / Trade-offs

Datagrams can be lost, reordered or repeated. A missing range leaves the server name unknown. A memory or time limit can end observation before completion. An observer can read only the outer name if the client uses ECH.

## Migration Plan

No configuration or data migration is required.
