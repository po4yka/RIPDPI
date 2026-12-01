## Context

The CLI, Android host editor and declarative strategy files accept domain lists. The proxy and TUN paths have the destination IP available when they select a strategy.

## Goals / Non-Goals

Give the same domain or CIDR entry the same meaning wherever a profile selects traffic. Keep bundled host packs and their import format compatible.

## Decisions

Parse domain and CIDR entries into the shared filter set when loading the profile. Preserve the first occurrence of each normalized domain. Use label boundaries and the most specific applicable rule for domains. Treat any excluded network as a veto. Check the domain and IP conditions together. A host hint supplies a missing name only when the route accepts opaque TCP payloads.

## Risks / Trade-offs

A domain rule requires an available name. An IP-only rule also works when a payload has no name. A generated UDP or fallback group inherits the profile filters so a retry cannot expand the profile.

TUN checks CIDR rules against the real destination from the local mapped DNS cache. A missing map entry prevents a CIDR match. Packet data and flow keys retain the original TUN address.

## Migration Plan

Existing suffix lists require no migration.
