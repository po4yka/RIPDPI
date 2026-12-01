# Change: Validate STUN and DTLS framing

Task ID: `RST-1796141890833128`

## Why

A UDP payload can match a short protocol signature and still end before the message header. The socket and TUN classifiers receive full datagrams and currently select protocol rules on these prefixes.

## What Changes

Use the prefix as a hint. Check framing before returning a confirmed protocol. Identify DTLS hello messages only in plaintext handshake fragments.

## Capabilities

### New Capabilities

- `udp-frame-recognition` defines the confidence boundary for STUN and classic DTLS.

### Modified Capabilities

None.

## Impact

The Rust classifier and the Lua payload label consume the same evidence. Existing profiles and stored settings keep their format.
