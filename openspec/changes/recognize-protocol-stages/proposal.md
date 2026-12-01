# Recognize observable protocol stages

Task ID: `ENG-1796147172764309`

## Why

The shared classifier never returns the existing Discord, XMPP and BitTorrent protocol variants. Lua cannot distinguish the associated negotiation messages.

## What Changes

Classify Discord IP discovery requests and responses on UDP, four XMPP stages on TCP, and a complete BitTorrent peer handshake on TCP or in a uTP DATA packet. Report the stage for the matching bytes.

## Capabilities

### New Capabilities

- `protocol-stage-observation` defines stage recognition on the existing packet and socket paths.

## Impact

The native classifier, strategy metadata, Lua presentation and socket prefix handling change. No settings or network probes are added.
