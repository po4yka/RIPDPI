## Context

The shared detector classifies the available payload. Socket Lua can retain a short TCP prefix. TUN egress inspects one packet at a time.

## Goals / Non-Goals

Identify the visible negotiation stage on its expected transport. Forwarding and strategy policy keep their existing contracts.

## Decisions

Require the Discord IP discovery message layout. Require the full BitTorrent handshake and walk the uTP extension chain before testing its data. For XMPP, inspect the first XML element and distinguish stream, features, STARTTLS and proceed. Limit the size of an unfinished socket prefix. Lua uses the existing protocol names and receives the specific payload name.

The wire formats are defined by [Discord voice IP discovery](https://docs.discord.com/developers/topics/voice-connections#ip-discovery), [RFC 6120](https://www.rfc-editor.org/rfc/rfc6120), [BEP 3](https://www.bittorrent.org/beps/bep_0003.html) and [BEP 29](https://www.bittorrent.org/beps/bep_0029.html).

## Risks / Trade-offs

A payload can start in the middle of a message. An incomplete observation can remain unknown. A negotiation element does not establish that a voice session, TLS upgrade or file transfer succeeded.

## Migration Plan

Existing profile documents require no changes. Stage metadata does not store addresses, peer IDs or file hashes.
