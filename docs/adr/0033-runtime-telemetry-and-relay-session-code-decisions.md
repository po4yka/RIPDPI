# ADR 0033: runtime telemetry event and relay session code decisions

> Status: Accepted. Decision date: 2026-12-05.

## Context

Wave 3 of epic `EPC-1796024149053262` (task `RST-1796407335377565`, continuation) folded the 31 observation methods of `RuntimeTelemetrySink` into one `on_event` method and settled relay sessions through verdicts. The fold removed doc comments from `ripdpi-runtime-api/src/telemetry_sink.rs` that described the default-body compatibility rule, which no longer exists, and the module `ripdpi-runtime-api/src/network_snapshot.rs` was folded into `EmbeddedProxyControl` with its module comment. The decisions they carried moved here. The code keeps the behavior. This file keeps the reason. Paths are under `native/rust/crates/runtime/`.

## Decisions

### ripdpi-runtime-api/src/telemetry_sink.rs#RuntimeTelemetryEvent

`RuntimeTelemetryEvent` is `#[non_exhaustive]`. Every sink outside the crate must keep a wildcard arm, so a new observation point is a non-breaking change for existing sinks. This replaces the earlier rule that every method past the required core had a default empty body. A sink that does not match a variant ignores it, which is what the empty default bodies did, including for `RuntimeDecisionSnapshot`.

The event is `Copy` and borrows its strings, failure, error, and snapshot, so the runtime builds it on the stack at the call site and a composite sink hands the same value to each inner sink.

### ripdpi-proxy-runtime/src/runtime/relay/session.rs#FirstResponseVerdict

`FirstResponseVerdict::Accepted` credits the evolver attempt and keeps it in the session, and `Neutral` discards a copy of the attempt and also keeps it, as the replaced accept and neutral calls did. `Abandoned` takes the attempt out of the session before it discards it; the first-write retry without TCP Fast Open and the error exit of the first-response read use it, because the session ends there.

### ripdpi-proxy-runtime/src/runtime/relay/session.rs#ResponseVerdict

`ResponseVerdict` keeps the order of the replaced calls: `Forwarded` observes the payload, claims the fake-TTL response only when it carries payload, settles the evolution ledger, and then publishes `Accepted`; `Neutral` publishes the outcome before it settles the evolution ledger; `Rejected` settles the ledger first. A forwarded response is visible to the client only after `Accepted` is published.

`observe_inbound_payload` and `observe_outbound_payload` return rotation eligibility, and check it only when the caller has a rotation controller. They read it after they release the session-state lock, so the rule that the session never nests its locks still holds.

### ripdpi-proxy-runtime/src/runtime/relay/stream_copy/observers.rs#observe_rotation_transport_failure

The transport-failure path reads only `observed_round_retrans_baseline` under the rotation lock. Building a full `RoundVerdict` there copied the request and response buffers while the lock was held, and the path used only the baseline.

### ripdpi-runtime-api/src/embedded_control.rs#EmbeddedProxyControl

`EmbeddedProxyControl` keeps the live network snapshot in an `ArcSwap` slot that all clones share. Reads are wait-free on the per-connection hot path. The slot is a private field, so it never widens the crate's API surface; the separate crate-private `NetworkSnapshotState` wrapper only forwarded to it and is gone.
