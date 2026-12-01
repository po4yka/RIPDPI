# Recognize QUIC ClientHello across datagrams

Task ID: `ENG-1796144071009340`

## Why

A client's Initial flight can carry one TLS ClientHello in several UDP datagrams. Per-datagram parsing misses the server name on these connections.

## What Changes

Observe client Initial packets in the proxy and tunnel. Collect authenticated CRYPTO ranges until they cover a complete ClientHello. Publish its metadata on completion.

## Capabilities

### New Capabilities

- `quic-clienthello-observation` defines connection-scoped observation and resource limits.

## Impact

The native packet decoder, UDP proxy and TUN path gain transient per-session state. Existing settings and stored data keep their formats.
