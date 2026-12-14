---
id: DNS-1795610829282002
title: Run the resolver survey with bounded concurrency
area: dns
priority: low
---

## Goal

`native/rust/crates/ripdpi-diagnostics-dns/src/resolver_panel.rs#ResolverSurveyRunner` queries one resolver after another. A deleted comment named bounded concurrency (8 in flight) as future work.

## Acceptance criteria

The survey runs at most a fixed number of resolvers at the same time, or the note is dropped by a recorded decision. A test proves the bound.

## Remaining steps

- [ ] Define implementation and verification
