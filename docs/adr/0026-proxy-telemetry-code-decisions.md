# ADR 0026: proxy-telemetry code decisions

> Status: Accepted. Decision date: 2026-12-04.

## Context

Lane W2-4d of epic `EPC-1796024149053262` fixed semantic-gate findings in the `host` group. In `ripdpi-proxy-telemetry`, `ProxyTelemetryObserver` no longer updates the counters of `ProxyTelemetryState`; the state's event methods own them. The free `is_internet_target` moved from `observer.rs` to `routing.rs`, next to the `on_failure_classified` and `on_route_advanced` methods that call it. Its comment has no rename source for the comment ratchet, so it cannot move with the function. This file keeps the reason. The path is under `native/rust/crates/host/ripdpi-proxy-telemetry/src/`.

## Decisions

### routing.rs#is_internet_target

A failure or a route change for a private, loopback, link-local, unique-local, or unspecified address does not count toward the DNS, TLS, and connection failure-family warnings or toward `route_changes`. A closed port on a LAN device says nothing about the path to the internet. The total and network error counters, the last-failure strings, and the events still record every target.
