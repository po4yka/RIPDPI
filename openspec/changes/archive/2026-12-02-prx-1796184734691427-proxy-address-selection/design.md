## Context

Diagnostics already supports multiple TCP address candidates. The proxy must also enforce its route, socket options, protection, and connection limits.

## Goals / Non-Goals

Resolve enabled families and select a usable address before forwarding client data. The feature applies to locally resolved domain TCP requests.

## Decisions

Keep each DNS result within its handshake. Interleave families and bound simultaneous socket attempts. Reuse the existing route and socket checks for candidates. Close unused connections and retain the selected route for relay. Keep explicit edge preferences and remote DNS ownership.

## Contracts and ownership

The DNS resolver owns answer validation. The proxy owns admission, routing, cancellation, and the success response. Wire and storage contracts stay compatible.

## Risks / Trade-offs

An extra SYN can reduce latency at a cost in sockets. Stagger and bound attempts, share the deadline and release losing permits. Protect each direct socket before connecting.

## Migration Plan

Ship in the native proxy with existing defaults. A revert restores single-address selection.
