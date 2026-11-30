# ADR 0019: Relay stall code decisions

> Status: Accepted. Decision date: 2026-11-30.

## Context

On one Russian mobile segment in late November 2026, a TCP and TLS handshake completed, the client application got about one full TLS record, and then the path went silent with no RST and no FIN. The cut also acted from client to server. Many short connections passed while one long connection froze. These decisions explain how the proxy relay detects and ends such a stall. Paths are relative to `native/rust/crates/<group>/`.

## Decisions

### ripdpi-failure-classifier/src/connection_freeze.rs#classify_connection_freeze

Only silence (no data, no RST, no FIN) while data was expected is evidence of a cut. RST, FIN, and an HTTP error stay refusals and use other classifications. A stall after the server completed TLS records reports `FailureStage::PostHandshake`; every other stall reports `FailureStage::Relay`. The failure carries `stallDirection`, `stallEndMode=silence`, `bytesAtStall`, `stallWindows`, and, for a download over TLS, `tlsRecordsAtStall`, so that telemetry keeps the stall point.

### ripdpi-failure-classifier/src/connection_freeze.rs#FreezeStallPoint

`bytes` counts application bytes in the stalled direction. For a download it is the inbound bytes forwarded to the client. For an upload it is the bytes that the peer acknowledged. `tls_records` is `None` for an upload, because the relay does not parse outbound TLS records.

### ripdpi-privileged-ops/src/types.rs#TcpAckProgress

`bytes_acked` is `tcpi_bytes_acked` and `unacked_segments` is `tcpi_unacked`. A peer that closes its receive window gets zero-window probes, which `tcpi_unacked` does not count. Thus a slow reader has no segments in flight and is not an upload stall, while a silenced path keeps its data in flight.

### ripdpi-packets/src/tls/cursor.rs#TlsRecordCursor

The cursor follows TLS record boundaries in one direction of a stream. A record header with a type from 20 to 23 and a 0x03 major version (RFC 8446 section 5.1) is TLS; any other header marks the stream as not TLS for good, because an encrypted stream cannot be resynchronized. Data is in flight when the stream rests inside a record, or right after a record of at least 2^14 bytes, the largest TLS plaintext fragment. The proxy relay, the tunnel TCP splice, and the relay-core SOCKS relay share this one cursor.

### ripdpi-proxy-runtime/src/runtime/relay/stream_copy/freeze.rs#FreezeDetector

A window is stalled when fewer than `min_bytes` move in a direction that has data in flight. For a download, data is in flight when the stream rests inside a TLS record, or right after a record of at least 2^14 bytes (the largest TLS plaintext fragment, RFC 8446 section 5.1): a sender cuts a longer stream into full records, so more data almost always follows a full one. For an upload, data is in flight when the upstream socket has unacknowledged segments. An idle keepalive, a long poll, and a slow reader rest at a small record boundary with nothing unacknowledged, so they never count. A request that waits for its response is not data in flight, because a long poll looks the same. The first acknowledgement sample only sets the baseline, because an earlier window may have acknowledged data. The first response feeds the detector too, so that record tracking starts at the first server byte. A stream whose first bytes are not a TLS record header is not tracked.

A response whose plaintext is an exact multiple of 2^14 bytes, followed by an idle keepalive, also rests after a full record. Such a connection gets a reset after the stall windows. That case needs a response length that aligns with the record size, so it is rare, and the client reconnects.

### ripdpi-config/src/model/defaults.rs#RuntimeTimeoutSettings

Freeze detection is on by default: three stalled 5 s windows end a relay that stops while data is in flight. The detector counts only stalls with data in flight, so the default is safe for quiet flows. The `freezeDetectionEnabled` app setting was removed, because the UI never exposed it.

### ripdpi-proxy-runtime/src/runtime/relay/half_close.rs#HALF_CLOSE_LINGER

The linger bounds only a half-closed relay. After the peer EOF, a direction that neither sends nor closes holds its worker and client slot for at most about two idle timeouts. `RelayActivity` bounds a relay that is silent in both directions while neither side closed.

### ripdpi-proxy-runtime/src/runtime/relay/half_close.rs#RelayActivity

The relay ends after 120 s of silence in both directions while data is in flight, and after 600 s when nothing is in flight. The freeze detector normally ends a stalled relay first; the 120 s deadline bounds it when the detector is off. 600 s is longer than common HTTP pool idle times (OkHttp keeps 5 minutes), so only a connection that its owner forgot is closed. The timestamp and the in-flight flag are independent hints read on a read timeout; no other memory is published through them, so `Relaxed` ordering is enough. `touch` uses `fetch_max`, so a late update from the other half never moves the deadline back.

### ripdpi-proxy-runtime/src/runtime/relay/half_close.rs#RelayIdleEnd

A stalled relay ends with an RST to the client, so a truncated stream cannot look complete. An idle relay ends with a FIN on both sides.

### ripdpi-proxy-runtime/src/runtime/relay/stream_copy/copy_halves.rs#abort_frozen_client

The client gets an RST, because a FIN would make a truncated response look complete. Shutting the client read side wakes the outbound half without a FIN, and shutting the dead upstream wakes an outbound write that the peer never acknowledges. The zero linger turns the final close into the reset. A detected freeze records its stall point for the relay result.

### ripdpi-proxy-runtime/src/runtime/relay/stream_copy/mod.rs#relay_streams

A freeze wins over the error that the induced shutdown leaves on the other half: an upload freeze ends with the blocked upstream write failing, and that error must not hide the freeze.

### ripdpi-proxy-runtime/src/runtime/relay/execution.rs#record_relay_result

The relay accepted the first response before the freeze, and the per-connection rotation controller ends with the connection. Thus a freeze goes through `advance_route_for_failure`, which trains the route cache keyed on the target, before the next connection picks a group. This is also how IP-only flows learn. Host autolearn rejects IP addresses by design (`ripdpi-runtime-policy/src/runtime_policy/autolearn/host_filter.rs#normalize_learned_host`), so it stays host-only.
