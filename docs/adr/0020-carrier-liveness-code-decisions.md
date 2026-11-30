# ADR 0020: Carrier liveness code decisions

> Status: Accepted. Decision date: 2026-11-30.

## Context

On one Russian mobile segment in late November 2026, a connection went silent with no RST and no FIN after about one full TLS record, while many short connections passed. This suggests a per-connection packet or byte counter on the path. These decisions explain how tunnel and relay carriers detect such a stall and how pooled carriers rotate ahead of the counter. [ADR 0019](0019-relay-stall-code-decisions.md) covers the proxy relay. Paths are relative to `native/rust/crates/<group>/`.

## Decisions

### ripdpi-failure-classifier/src/confirm_good.rs#POST_THRESHOLD_STALL_MIN_RESPONSE_BYTES

A passive stall counts as confirm-good evidence with zero response bytes, or with at least 14336 response bytes. 14336 is one TLS record below the 16384-byte threshold: the cut lands after about one full record including headers. A flow that froze between 1 and 14335 response bytes is ambiguous and does not count.

### ripdpi-failure-classifier/src/connection_freeze.rs#TlsRecordCursor

The module re-exports `ripdpi-packets/src/tls/cursor.rs#TlsRecordCursor` because it owns the stall evidence that the cursor decides. A direct `ripdpi-packets` dependency would make `ripdpi-relay-core` an architecture dependency hub, and a root re-export in `lib.rs` would make the classifier root a broad facade.

### ripdpi-tunnel-core/src/session/tcp.rs#RELAY_STALL_TIMEOUT

The tunnel TCP splice ends a flow after 30 s of silence while data is in flight. Data is in flight when the proxy stream rests inside a TLS record or right after a full-size one, or when a write toward the proxy is stuck. A flow with nothing in flight keeps the longer read and write timeout. Detection latency is at most twice the window.

### ripdpi-tunnel-core/src/session/tcp.rs#RelayLiveness

A request that waits for its reply is not data in flight, because an HTTP long poll looks the same. A blocked write toward the local app is backpressure, not a cut: an app that stops reading, such as a paused media player with a full buffer, must keep its flow. While such a write is blocked, the relay also stops reading the proxy, so the cursor can rest inside a record without a network stall; the download rule then does not apply.

### ripdpi-relay-core/src/socks/connect.rs#RelayProgress

The relay-core SOCKS relay uses the same rule as the tunnel splice: a stuck write toward the carrier, or a carrier stream that rests inside a TLS record or after a full-size one while the client side is not blocked. The watchdog compares the shared byte total across ticks, so any read or write in either direction restarts both windows. Ticks are as long as the stall deadline, or the idle timeout when that is shorter, so detection latency stays below twice each window. Dropping the watchdog loses nothing, because it owns only counters.

### ripdpi-relay-core/src/socks/connect.rs#relay_bidirectional

A stall logs byte counts only, never addresses, and retires the pooled mux carrier. An idle timeout after a response is a quiet session, not a cut; only a zero-response timeout or a liveness stall is confirm-good evidence.

### ripdpi-relay-core/src/socks/telemetry.rs#RELAY_TCP_STALL_DEADLINE

A relayed TCP session ends after 30 s of silence while data is in flight. Idle sessions with nothing in flight keep the longer `RELAY_TCP_IDLE_TIMEOUT`.

### ripdpi-relay-mux/src/types.rs#CarrierBudget

The pool retires its cached carrier after a byte, lease, or age limit. A retired carrier takes no new leases, new leases go to a fresh carrier, and existing leases drain on the old one. Rotating ahead of a per-connection counter keeps one long carrier from freezing every stream on it. A `None` limit is not enforced, and the default enforces none. Bytes count stream bytes in both directions through `MuxStream`; datagram leases are not counted. `RelayPoolHealth.rotations` counts carriers retired by a budget or by `RelayMux::retire_carrier`.

### ripdpi-relay-mux/src/pool.rs#RelayMux::retire_carrier

A caller retires the cached carrier after a stall on one of its leases. The return value tells whether a carrier was cached. Active leases keep their own `Arc` and drain.

### ripdpi-relay-core/src/protocols/tor.rs#retire_carrier

Tor multiplexes through Arti's own circuits, not a relay-mux carrier, so it has nothing to retire and returns false.

### ripdpi-mieru/src/config.rs#MieruMux::carrier_rotation

Mieru rotates underlays by traffic volume upstream, and upstream publishes no thresholds. RIPDPI chooses them: Low 16 MiB, 64 streams, 5 minutes; Middle 64 MiB, 128 streams, 15 minutes; High 256 MiB, 256 streams, 30 minutes. A higher level multiplexes more, so it keeps a carrier longer. `Off` never shares a carrier. Every limit stays far below a long-lived single connection, so a per-connection counter cuts a carrier only after the pool has replaced it. `ripdpi-relay-core/src/runtime_validation.rs#mieru_carrier_budget` maps the level to the pool budget.

### ripdpi-relay-mux/src/wire_mux/mod.rs

The mux wire module has frame codecs for the yamux Ping and sing-mux KeepAlive frames, but no session driver. No keepalive is sent; carriers rely on the no-progress deadline.
