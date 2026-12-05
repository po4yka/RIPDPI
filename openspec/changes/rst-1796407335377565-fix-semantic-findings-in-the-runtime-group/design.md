## Context

Wave 3 of epic `EPC-1796024149053262`. Lane W2-4 (`RST-1796376283462360`) fixed what it could without a redesign and left these findings, counted on `0f6af0c071` with a Linux index. W2-1 (`RST-1796376194777347`) already split `RuntimeState` into sub-contexts; the gate still sees most of the crate through it.

## Goals / Non-Goals

- Goal: the `runtime` group at zero findings and in the semantic enforced list.
- Non-goal: a behavior change.
- Non-goal: findings in other groups, which have their own wave-3 tasks.

## Decisions

- `ripdpi-proxy-runtime`: write the before and after structure first. Options to evaluate: (a) behavior modules take their sub-context and stop reaching through `RuntimeState`, so `RuntimeState` only composes; (b) the free functions that do not use `self` move to the module that owns their data. `routing::connect` leaves the tangle by one direction of calls between routing and state.
- `ripdpi-runtime-policy`: decide whether selection belongs to `RuntimePolicy` as methods or to a selection module that owns its own state. Fix `autolearn` with that decision; the two `RuntimePolicy` leaks follow from it.
- `ripdpi-proxy-runtime-desync-adapter`: a round-verdict snapshot plus one round-outcome method replaces the success, inconclusive, and failure methods. `ripdpi-proxy-runtime` changes its calls in the same series.
- `ripdpi-proxy-runtime-adapter`, `ripdpi-runtime-adaptive`, `ripdpi-runtime-api`: analyse each shallow module first, then pick the owner.
- The wide-directory limit (15 members) conflicts with splitting a shallow module where the directory is already at the limit. In that case design a re-layout of the directory; do not move a module up a level.
- Rejected: a widened baseline or allowlist, a `pub use` shim, nesting a module into a neighbour, and a `misc` directory.

## RuntimeState structure

Counts below are from a fresh index of `55083fbe08` (base) built with the pinned toolchain.

### Before

`RuntimeState` (in `runtime::state`) composes nine sub-contexts from W2-1 (ADR 0024): `control`, `listener`, `handshake`, `routes`, `desync`, `udp`, `relay`, `limits`, `silent_retries`. Every operation is still a `RuntimeState` method, written in `impl RuntimeState` blocks across `runtime/state/*.rs` and `runtime/probes/recheck.rs`, so the gate counts all of them in `runtime::state`: 195 `RuntimeState` functions used outside `runtime::state`, 213 of 333 functions shown. On top of that `runtime::state::learning::notes` was a second facade of free functions that only forwarded to those methods, and `runtime::state::model` re-exports adapter projections (35 of 52 functions shown).

- tangle: `RuntimeState` implemented `LearnedHostProbe` in `probes/recheck.rs` and called `routing::connect`, which takes `&RuntimeState`.
- field leaks: `RouteContext` fields were read by `impl RuntimeState` blocks; `FirstResponseReader`, `FirstOutboundSession`, `RelaySharedSession`, `UnixProxyListener`, and `CompiledRule` had their fields worked on by free functions next to them.

### After (landed in this change)

- `probes::recheck::HostRecheck` owns a `RuntimeState` clone and implements `LearnedHostProbe`; `RuntimeState` no longer knows the routing code, so the circle is gone.
- `learning::notes` is deleted; its few adaptations (optional attempts, the clock) moved into the `RuntimeState` methods it forwarded to.
- The read loop is a `FirstResponseReader` method; the first write and the steady-state desync send are `FirstOutboundSession` and `RelaySharedSession` methods; the listener and rule helpers are methods of their structs.
- `RouteContext` evaluates routes with its own fields; `RuntimeState` forwards to it.

### Target (not landed; see Remaining findings)

`runtime::state` stays shallow while it is the one place every behaviour module calls. The deep form moves each sub-context to the module that owns its behaviour, with the context's methods, and leaves `RuntimeState` as a composition root with no working methods (so it guards no fields and its accessors are not leaks):

| Sub-context | Target owner | Main callers today |
|---|---|---|
| `ListenerContext` | `runtime::listeners` | listeners, handshake |
| `HandshakeContext` | `runtime::handshake` | handshake, routing::connect, udp |
| `RouteContext` | `runtime::routing` | handshake::connect_relay, routing, udp |
| `UdpContext` | `runtime::udp` | udp |
| `RelayContext` | `runtime::relay` | relay, handshake::ws_tunnel |
| `DesyncContext` | new file module `runtime::desync` (`runtime/` has 14 of 15 members) | relay, udp, probes |
| `ControlContext`, `LimitsContext`, `SilentRetryContext`, failure classification, learning | stay in `runtime::state` | all |

Cross-context operations (for example `select_initial_route`, which needs the policy services and the route geo matcher) become free functions in the owning module that take `&RuntimeState`. The shared contexts that stay (`control` alone shows about 45 functions, the learning notes about 25) still exceed the gate, so the deep form also needs a narrower control surface, for example one telemetry event method in place of the `note_*` family; that depends on the `RuntimeTelemetrySink` redesign below.

## Remaining findings

These stay after this change; each needs a redesign that did not fit or that crosses a group boundary.

- `ripdpi-proxy-runtime` `runtime::state` (shallow-module): `RuntimeState` still carries every operation. The fix is the target layout above; it touches most of the 32k-line crate and was not landed.
- `ripdpi-proxy-runtime` `runtime::state::model` (shallow-module): the projection types and helpers are used by the `RuntimeState` methods in the parent module. They follow the sub-contexts to their owners in the target layout.
- `ripdpi-proxy-runtime` `runtime::relay::session` (shallow-module): `FirstOutboundSession` and `RelaySharedSession` each show 11 functions (26 of 47 shown). A deep form needs one first-response verdict method in place of the accept, defer, reject, and neutral family and one accepted-response method in place of the separate fake-TTL, evolution, and outcome calls.
- `ripdpi-proxy-runtime-adapter` `model::session` (shallow-module): its parsers and payload helpers are called from the `RuntimeState` methods in `runtime::state`; the owner follows from the `RuntimeState` redesign.
- `ripdpi-runtime-api` crate root (shallow-module): `RuntimeTelemetrySink` has 31 event methods. The deep form is one event method with an event enum; its implementers live in the `host` and `dev` groups (`ripdpi-proxy-telemetry`, `ripdpi-cli`), which other wave-3 tasks own, so the change needs the owner's approval and a coordinated series.

## Contracts and ownership

- One session owns `native/rust/crates/runtime/`. The calls that other groups make into `runtime` change only when an API changes, and only in the same series.
- `native/rust/Cargo.toml`, `Cargo.lock`, and `config/static/semantic-enforced-scopes.txt` are serialized through the integrator. The group is added to the enforced list in the last commit.

## Risks / Trade-offs

- `RuntimeState` is the hub of the proxy runtime; a large move risks merge conflicts with other runtime work. Land it in small commits, each with workspace tests.
- One index build takes about 300 s and 8 GB, so the session runs it a few times and relies on the nightly job.

## Migration Plan

Each crate lands as its own series with `check_structure_semantic.py`, workspace clippy, the workspace tests with the CI filter, and `just ci-gates`. Rollback is a revert of the series. No data migration.
