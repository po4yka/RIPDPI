## Why

A delayed second TLS connection can shorten a slow handshake. It also consumes a socket and sends more bytes.

## What Changes

Add a manual comparison for a selected endpoint in diagnostics. Show both results and the measured cost.

## Capabilities

### New Capabilities

- `tls-fallback-measurement` measures one delayed backup handshake.

## Impact

The tool runs only on request. It uses the selected IP address, port and TLS server name.

Task ID: `DGN-1796233485960454`
