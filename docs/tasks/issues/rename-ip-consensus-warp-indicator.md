---
id: DGN-1795610467280740
title: Rename IpConsensus warpIndicator to an ASN-difference name
area: diagnostics
priority: low
---

## Goal

`core/detection` `IpConsensusBuilder.kt` exposes `warpIndicator`. A deleted KDoc said that it is a legacy name for an ASN difference and does not prove WARP or an underlay route.

## Acceptance criteria

The field has a name that says ASN difference, all callers and serialized forms are updated, and no UI text claims WARP from this field.

## Remaining steps

- [ ] Define implementation and verification
