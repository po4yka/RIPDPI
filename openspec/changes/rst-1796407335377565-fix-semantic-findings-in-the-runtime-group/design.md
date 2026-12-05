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

Counts are from a fresh index of `dbf4c770a6` on branch `claude/w3-runtime-semantic-2`. The second session closed `runtime::relay::session` (one verdict method on each session, private adaptive fields, a steady-state send that takes only caller-owned fields) and the `ripdpi-runtime-api` crate root (one `on_event` method with a non-exhaustive `RuntimeTelemetryEvent`, approved by the owner, and the network snapshot slot owned by `EmbeddedProxyControl`); see ADR 0033. The group stands at 0/3/0. These three stay:

- `ripdpi-proxy-runtime` `runtime::state` (shallow-module, 190 of 292 functions shown, `RuntimeState` shows 165). The telemetry fold replaced 25 `note_*` forwarders with one `emit`, which took the count down from 212. The rest needs the target layout above, and three gate rules make that layout one atomic change rather than a series:
  - Field-leak: while `RuntimeState` keeps any working method that uses its fields, every caller that reaches a sub-context through an accessor (for example `state.routes().connect_policy(..)` in place of the nine route forwarders) is a field leak of `RuntimeState`. So the nine forwarders in `state/route_selection.rs`, and the forwarders of every other context, can only go in the same change that leaves `RuntimeState` with no working method (all 248 functions in its `impl` blocks, about 650 call sites).
  - The same rule applies inside: a context that gains working methods may no longer hand its fields to another context through a getter. `ControlContext` hands out the services handle, telemetry, and the embedded control to route selection, learning, and desync, so each of those owners must hold its own clone of the handle it uses (the services handle and the telemetry sink are `Arc`s).
  - Shallow-module: what stays in `runtime::state` must show at most 7 functions per thing and at most 7 things, or hide more than it shows. The table keeps control, limits, silent retries, failure classification, and learning in `state`. Today control shows about 25 functions, learning about 30, and the static failure classifiers about 20 (each a separate thing as a free function). So the deep form also moves learning to the owners of what is learned (route selection, UDP flows, direct path), moves the failure classifiers next to the failures they build, and splits control into owners of at most 7 operations each (telemetry, shutdown and network snapshot, DNS lookups, reprobe and warmup).
- `ripdpi-proxy-runtime` `runtime::state::model` (shallow-module, 35 of 53 shown, 20 things). The `Runtime*` projection types and `runtime_*` helpers mirror adapter types for the `RuntimeState` methods in the parent module. They follow the sub-contexts to their owners, and the mirrors that only convert (for example `RuntimeSessionState` around `SessionState`) go away, which needs the same atomic change.
- `ripdpi-proxy-runtime-adapter` `model::session` (shallow-module, 19 of 29 shown, 15 things). Three of the things are the free-function facade in `model/session/state.rs` over `ripdpi_session::SessionState` methods, which `RuntimeState` wraps a second time; they go with the `RuntimeSessionState` mirror above. The other twelve are SOCKS and payload types and five free SOCKS wire functions used only by `ripdpi-proxy-runtime`. Their owner is the SOCKS wire code in the `foundation` group (`ripdpi-socks5-core`, `ripdpi-session`), which another wave-3 task owns, or the proxy-runtime handshake and UDP modules after the redesign; moving them is not a fix inside this crate.

## Contracts and ownership

- One session owns `native/rust/crates/runtime/`. The calls that other groups make into `runtime` change only when an API changes, and only in the same series.
- `native/rust/Cargo.toml`, `Cargo.lock`, and `config/static/semantic-enforced-scopes.txt` are serialized through the integrator. The group is added to the enforced list in the last commit.

## Risks / Trade-offs

- `RuntimeState` is the hub of the proxy runtime; a large move risks merge conflicts with other runtime work. Land it in small commits, each with workspace tests.
- One index build takes about 300 s and 8 GB, so the session runs it a few times and relies on the nightly job.

## Migration Plan

Each crate lands as its own series with `check_structure_semantic.py`, workspace clippy, the workspace tests with the CI filter, and `just ci-gates`. Rollback is a revert of the series. No data migration.
