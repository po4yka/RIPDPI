## Context

The diagnostics tools share IP address, port and server name validation. A dedicated tool measures handshake latency and cost without creating a node attestation.

## Goals / Non-Goals

Measure one pair of rounds. Keep the runtime connection policy independent of the experiment.

## Decisions

Use fresh TLS sessions, the same endpoint and trust policy, monotonic time, and a common deadline per round. Count TLS bytes at the TCP stream boundary in both directions. Report a time difference only when both rounds succeed.

## Risks / Trade-offs

The network can change between rounds. A single pair describes that observation only.

## Migration Plan

No settings or stored data require migration.
