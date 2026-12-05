## Context

Wave 3 of epic `EPC-1796024149053262`. Lane W2-4 (`RST-1796376283462360`) fixed the tangles and most leaks in `tunnel` and left these findings, counted on `0f6af0c071` with a Linux index. Its attempts showed that each simple split hits the wide-directory limit.

## Goals / Non-Goals

- Goal: `tunnel` and `platform` at zero findings and in the semantic enforced list.
- Non-goal: a behavior change.
- Non-goal: the `ripdpi-tunnel-android` session layout, which belongs to the android task.

## Decisions

- `io_loop::packet`: the reply builders need their own module, but `io_loop` would have 18 members and the crate `src/` has 15. Design a re-layout of `io_loop` (for example, group the packet path and the reply path under one owner each) before moving code. Options to evaluate: split by direction (inbound parse, outbound reply) or by protocol (TCP, UDP, ICMP).
- `udp_assoc`: the registry owns the eviction heap, destination expiry, lease retirement, and QUIC hello tracking, and `entries` and `quic_hellos` become private to it. One activity-clock type replaces the three free functions. The test fixtures change to build state through the registry.
- `ripdpi-runtime-platform` `socket`: options to evaluate: (a) a re-layout of `src` so `name_lookup` and `udp_error_queue` get their own owners while `src` stays at 15 members or fewer; (b) remove 3 shown functions, which changes the API that the `runtime` consumers call. Pick one before the move and write the before and after structure.
- The wide-directory limit (15 members) conflicts with splitting a shallow module where the directory is already at the limit. Design a re-layout; do not move a module up a level.
- Rejected: a widened baseline or allowlist, a `pub use` shim, nesting a module into a neighbour, and a `misc` directory.

## Contracts and ownership

- One session owns `native/rust/crates/tunnel/ripdpi-tunnel-core` and `native/rust/crates/platform/`. Calls in the `runtime` crates change only if option (b) is chosen, in the same series.
- `native/rust/Cargo.toml`, `Cargo.lock`, and `config/static/semantic-enforced-scopes.txt` are serialized through the integrator. Each group is added to the enforced list in its last commit.

## Risks / Trade-offs

- The registry change rewrites many test fixtures; a fixture that builds a different state than before can hide a behavior change. Keep the assertions unchanged.
- `platform` has Linux-only and Android-only files that a macOS index does not read; check this group on Linux and with the Android cross-check.

## Migration Plan

Each crate lands as its own series with `check_structure_semantic.py`, workspace clippy, the workspace tests with the CI filter, the Android cross-check for `platform` and `tunnel`, and `just ci-gates`. Rollback is a revert of the series. No data migration.

## Outcome (2026-12-05)

Fresh Linux indexes with the pinned toolchain (rust-analyzer 1.100.0): base `55083fbe08` tunnel 0/2/2 and platform 0/1/0; after the series both groups are 0/0/0 and no other scope gained a finding (workspace totals 3/37/20 → 3/34/18).

- `io_loop` (15 members before and after): `LoopState` and `RetransmitTracker` are used only by the driver (setup, phases, wait, shutdown), so `io_loop/state{,.rs}` and `packet/retransmit.rs` moved under `io_loop/driver/`. That frees the two slots for `io_loop/reply{,.rs}`, which owns the outbound builders (`build_tcp_reset`, `build_ipv6_option_error`, `build_udp_response`, `build_udp_response_fragments`, `UdpErrorQuote`). `io_loop::packet` keeps inbound parsing and shows 7 functions. `endpoint_to_socketaddr` serves only the TCP accept path and moved into `tcp_accept.rs` beside its inverse `socketaddr_to_listen_endpoint`.
- `udp_assoc` (15 → 13 members): `udp_assoc/registry.rs` holds `UdpAssociations` and `UdpAssociationKey`. The registry owns the eviction heap (the `LoopState.udp_eviction_heap` field and its parameter on every forwarding and event function are gone), destination expiry, association retirement (`retire`), shutdown takeover (`take_tasks`), and QUIC hello tracking (`record_quic_hello`); `entries` and `quic_hellos` are private. One `release` function does the per-association cleanup for both retirement and shutdown. `ActivityClock` in `association_state/activity.rs` replaces `now_millis`, `touch_udp_activity`, and `udp_association_is_idle` (and their test-only `_at` variants). `association_state` keeps the per-association types. `eviction.rs`, `destination_expiry.rs`, `association_removal.rs`, and `forwarding/quic_sni.rs` are gone; `association_state/scope_tests.rs` moved to `tests/association_scope.rs`.
- `ripdpi-runtime-platform` (option a, `src` at 15 members): `name_lookup` and `udp_error_queue` are top-level capabilities. To make room, tier-3 raw-IP emission joined the raw packet capability as `raw_packet::experimental`, and receive-side TTL (`enable_recv_ttl`, `read_chunk_with_ttl`) joined `tcp`. `socket` keeps socket options and poll readiness and shows 9 functions of 7 things. Call sites changed: `ripdpi-diagnostics-transport` (`transport/address.rs`), `ripdpi-proxy-runtime` (`udp/flow.rs`, `udp/remote_feedback.rs`, `handshake/udp_feedback.rs`), `ripdpi-proxy-runtime-adapter` (`platform.rs`), and `ripdpi-tunnel-intercept` (`egress.rs`, `ingress.rs`). The public API snapshot changed only by these paths (34 lines moved).
- Rejected: merging `protect.rs` into `vpn.rs` and flattening `capability/`. Both would add comment lines to existing files, which the comment ratchet forbids, and the first one edits call sites in host and android crates that other wave-3 sessions own.
