# ADR 0024: proxy-runtime state code decisions

> Status: Accepted. Decision date: 2026-12-04.

## Context

Lane W2-1 of epic `EPC-1796024149053262` split `RuntimeState` in `ripdpi-proxy-runtime` into sub-contexts, each owned by one module of `runtime/state/`. A comment that moved alone into a new or existing file has no rename source for the comment ratchet, so it cannot stay in the code. These decisions moved out of those comments. The code keeps the behavior. This file keeps the reason. Paths are under `native/rust/crates/runtime/ripdpi-proxy-runtime/src/runtime/state/`.

## Decisions

### limits.rs#LimitsContext

The exit-IP limiter is `Arc`-backed, so every `RuntimeState` clone shares one session counter. The cap holds across all worker threads only because of that sharing. Outbound TCP sessions are counted under the transport id `tcp`.

`try_acquire_exit_session` returns a guard that releases the slot on drop, or `None` at the cap. `try_acquire_pass_through_sni_session` uses the fallback key, and `None` there is advisory: the caller proceeds without a slot instead of refusing the connection.

### limits.rs#CandidateRefusalTrials

The refusal trials are ephemeral, diagnostics-only accounting for failed upstream connection trials. The set holds keyed aliases only; neither host names nor aliases leave the runtime. Its mutex is never held together with another `RuntimeState` lock.

Both counters are independent diagnostic totals and use `Relaxed`: no state is published through them, the mutex alone decides whether a refusal is a duplicate, and a snapshot needs atomicity, not an order across the two fields.

### desync.rs#DesyncContext

`ttl_unavailable` is a session-level flag. Once one connection finds that the kernel rejects per-socket TTL changes (`EROFS` on Android), every later connection skips TTL desync actions at once.

### control.rs#ControlContext

`app_scope` is the identity of one control connection. It is never shared through the service handle. The reprobe tracker follows network scope key changes for the lightweight reprobe.

`for_background_probe` returns a copy for probes the user did not ask for, so their failures stay out of user-facing telemetry.

`warmup_runs_under_vpn` is true in VPN mode, where the system resolver is the resolver of the underlying network.

`note_application_traffic` does not count WS-tunnel (Telegram) traffic, because that traffic bypasses these relays. Add it when the totals must include it.

### relay.rs#ws_tunnel_fake_sni_active

The fake-SNI cover is active when the configured WS tunnel has a fake SNI and the operator opt-in is set, so the connection's SNI does not name the gateway. It drives the `fake_sni_active` telemetry counter.
