## Context

Wave 3 of epic `EPC-1796024149053262`. Lane W2-4 (`RST-1796376283462360`) left six shallow modules in `foundation` and `dns`, counted on `0f6af0c071` with a Linux index. Each is a shared API; most callers are in other groups, so each fix changes code that other wave-3 tasks own.

## Goals / Non-Goals

- Goal: `foundation` and `dns` at zero findings and in the semantic enforced list.
- Non-goal: a behavior change in DNS, TLS, session, ECH, or WebSocket code.
- Non-goal: new crates; the APIs narrow in place.

## Decisions

- `ripdpi-ech-dns`: one request API (a request value with the target, the resolver, and sync or async mode) replaces the four `resolve_*_via_encrypted_dns_*` variants. The `wire::*` parsers and the `endpoints` and `fallback` helpers that only diagnostics uses move to their diagnostics callers. Options to evaluate for the tunnel and protocol callers: keep `encrypted_dns_protocol`, `parse_url_host`, `supported_ech_config`, and `encrypted_dns_endpoint_for_resolver_id` as the crate API, or move them to their owner.
- `ripdpi-packets` `tls`: one parser type owns detect, cursor, and alert parsing; callers use its methods. `tls::mutation`: one mutation entry point with `key_share`, padding, and randomize as private steps.
- `ripdpi-session`: `HttpConnectHead` owns its reply encoders; `HttpConnectFailure` stays the error type.
- `ripdpi-tls-profiles` `ech`: list the functions each caller uses, then keep one owner type for ECH selection.
- `ripdpi-ws-transport-port`: decide the narrower port contract first and record it; update the API snapshot through its owning gate, not by hand.
- The wide-directory limit (15 members) conflicts with splitting a shallow module where the directory is already at the limit. Design a re-layout; do not move a module up a level.
- Rejected: a widened baseline or allowlist, a `pub use` shim, nesting a module into a neighbour, and a `misc` directory.

## Contracts and ownership

- One session owns `native/rust/crates/foundation/` and `native/rust/crates/dns/ripdpi-ech-dns`. Caller edits in other groups are limited to the changed calls and are coordinated with the owning wave-3 task.
- The `ripdpi-ws-transport-port` API snapshot is a contract file: change it only with the port change and review.
- `native/rust/Cargo.toml`, `Cargo.lock`, and `config/static/semantic-enforced-scopes.txt` are serialized through the integrator.

## Risks / Trade-offs

- The callers span seven groups, so the series conflicts easily with other wave-3 work. Land one crate at a time, rebased on the current tree.
- TLS parsing sits on the data path; a moved parser must keep its error cases. Keep the existing parser tests unchanged.

## Migration Plan

Each crate lands as its own series with `check_structure_semantic.py`, workspace clippy, the workspace tests with the CI filter, the API snapshot check, and `just ci-gates`. Rollback is a revert of the series. No data migration.
