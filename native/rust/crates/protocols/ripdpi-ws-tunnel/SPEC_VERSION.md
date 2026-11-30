# Spec Version

This crate has two distinct wire surfaces with different upstream sources.

## RFC-anchored surfaces

- **WebSocket framing:** RFC 6455 (via `tokio-tungstenite`)
- **HTTP/1.1 Upgrade (non-RFC-6455 variant):** custom, see `httpupgrade.rs`

## WebSocket dependency and API boundary

The workspace pins `tungstenite` and `tokio-tungstenite` to 0.30.0. The shared client uses the [repository source patch](../../../vendor/tungstenite/RIPDPI_PATCHES.md), which records its upstream commit, package checksum, and local changes.

The generic WS and raw HTTP Upgrade APIs compose with caller-owned TCP and TLS streams. Their caller owns TLS identity checks and backend selection. The `EarlyData` helpers encode request fields; the caller must provide the session driver and decide which application bytes, if any, go in the handshake.

## Telegram MTProto path

The Telegram-specific MTProto obfuscated2 init handling is pinned against Telegram's published protocol description rather than a reference implementation.

- **Upstream repo:** https://core.telegram.org/mtproto (Telegram protocol description)
- **Upstream tag:** n/a (no upstream tags; protocol is documentation-only)
- **Upstream commit:** n/a (not a git source)
- **Telegram DC IP table source:** https://core.telegram.org (data center listing)
- **Last reviewed:** 2026-05-15
- **Owner:** unassigned

## Scope

This crate implements:

- WSS connection to `kws{dc}.web.telegram.org/apiws` with optional fake-SNI cover
- 64-byte MTProto obfuscated2 init decryption + DC extraction
- WS tunnel relay for production Telegram DCs 1-5
- An HTTPUpgrade transport variant that deliberately skips RFC 6455 framing (see `transport.rs`, `httpupgrade.rs`)

## Drift policy

- RFC 6455 is stable; drift not expected.
- Telegram DC IP table is rotated by Telegram; review when Telegram publishes data-center range changes.
- Known Telegram IPv6 supernets map to their DC; unmatched IPv6 stays passthrough.
