## Context

Resolver clones can share transports. The proxy also needs a common resolver owner for concurrent name lookups. The tunnel can select a direct upstream from the current network.

## Goals / Non-Goals

Reduce duplicate network requests while preserving DNS wire semantics, health accounting, isolation and cancellation. Keep existing cache policies.

## Decisions

Use the wire request without its ID as the identity for eligible queries. Keep distinct endpoint and transport contexts separate. The direct route also distinguishes the network generation and candidate list. Share the selected upstream outcome and restore the caller ID in its own response. Bypass operations that cannot share safely.

## Risks / Trade-offs

Unrelated requests must progress independently. A caller that leaves must release its interest. Completed results and abandoned requests must leave the pending table. Keep the number of pending entries bounded.

## Migration Plan

Ship the native change without new user settings or persistent data.
