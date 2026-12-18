# ADR 0025: tunnel-core stats and strategy hash code decisions

> Status: Accepted. Decision date: 2026-12-04.

## Context

Lane W2-4 of epic `EPC-1796024149053262` fixed semantic-gate findings in the `tunnel` and `runtime` groups. In `ripdpi-tunnel-core`, `Stats` now owns five sub-structs (`TunCounters`, `DnsStats`, `DhtTriggers`, `PacketTap`, `TelemetryCallbacks`), and the forwarding methods on `Stats` are gone. In `ripdpi-runtime-strategy`, the free `canonical_combo_hash` in `strategy_evolver/shared_priors.rs` became `StrategyCombo::canonical_hash` in `strategy_evolver/types/identity.rs`, next to the dimension discriminants it reads. The comments on the removed forwarders and on the moved hash have no rename source for the comment ratchet, so they cannot stay in the code. These decisions moved out of those comments. The code keeps the behavior. This file keeps the reason. Tunnel paths are under `native/rust/crates/tunnel/ripdpi-tunnel-core/src/`; the strategy path is under `native/rust/crates/runtime/ripdpi-runtime-strategy/src/`.

## Decisions

### stats/observer.rs#TelemetryCallbacks

Install the DNS latency, SOCKS5-connect quality, and loss observers before the tunnel starts running. The DNS latency observer gets the resolver latency in milliseconds on every successful resolution. The quality observer gets every SOCKS5-connect attempt, success or failure, as a `TcpConnectObservation` with the connect round-trip time. The loss observer gets the TCP-retransmit-derived loss percentage (0.0 to 100.0) every `LOSS_EMIT_INTERVAL` loop iterations.

`emit_tcp_connect` and `emit_loss_pct` stay `pub(crate)`, so only code inside `ripdpi-tunnel-core` (the `io_loop` internals and `TcpSession::run_with_proxy`) can create observations. External callers cannot fake them.

### stats/observer.rs#PacketTap

`PacketTap::set` installs a packet observer that runs on every packet at the TUN drain (inbound, from `phases::drain_tun`) and the TUN flush (outbound, from `bridge::flush_device_tx_queue`). It replaces any earlier observer atomically with respect to later calls. The observer must be synchronous and bounded, because the `io_loop` hot path calls it once per packet on the calling tokio worker. `PacketObserver` holds the contract.

With no observer installed, `on_inbound` and `on_outbound` cost one gate check and no allocation or callback. `PacketTap::clear` removes the observer before its capture resources are retired.

### strategy_evolver/types/identity.rs#StrategyCombo::canonical_hash

`canonical_hash` is the stable key of a combo in shared-priors bundles. It does not use `std::hash::Hasher`, whose algorithm can change between Rust versions; it is FNV-1a over a fixed byte form. The first 14 bytes keep the original 7-dimension wire form. The timing and OOB dimensions are appended only when one of them is selected, so the hashes of older combos do not change.

`fake_ttl` is a raw TTL, not an enum discriminant. 0xFF marks an absent dimension, so `Some(255)` cannot be written as is. It is written as absent and followed by the escape tail `[5, 0x00]`. Clamping it would collide with 254. Every other value hashes as before.

## W2-4c relay decisions

Lane W2-4c moved the ShadowTLS version-mismatch check from `ripdpi-relay-core` into `ripdpi-relay-tls-transports` to keep the transport facade within its root-export limit. The comments that explained the check and the removed `ripdpi_shadowtls` re-export had no rename source for the comment ratchet. Paths are under `native/rust/network/crates/relay/`.

### ripdpi-relay-tls-transports/src/shadowtls.rs#is_shadowtls_version_mismatch

The check walks the whole error source chain, not only the top error. A chain-relay failure reaches the classifier wrapped in the chain layer's hop-tagged payload, and the typed `ShadowTlsHandshakeError` is that payload's source. A check of the top error alone would miss a ShadowTLS hop inside a chain, and the failure would surface as a generic TLS handshake error instead of `FailureClass::ShadowTlsVersionMismatch` with its server-upgrade hint.

### ripdpi-relay-core/src/protocols/shadowtls.rs#classify_shadowtls_handshake_error

`ripdpi-relay-core` must not depend on `ripdpi-shadowtls` outside its tests. It reaches every TLS-family transport through the `ripdpi-relay-tls-transports` facade, and the transport crate owns the knowledge of its handshake error types. relay-core asks only whether an error is a version mismatch and maps it to the failure class. `ripdpi-shadowtls` stays a dev-dependency of relay-core for the v2-reject loopback server and for building the typed error in tests.
