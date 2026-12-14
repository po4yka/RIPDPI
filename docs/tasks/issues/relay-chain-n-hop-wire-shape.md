---
id: RLY-1795610464611997
title: Encode chain hops beyond two in the relay wire config
area: relay
priority: low
---

## Goal

`core/engine-api/src/main/kotlin/com/poyka/ripdpi/core/RelayNativeConfig.kt#toResolvedConfig` sends a chain relay through two flat hop slots. A deleted source comment said that hops three and four cannot be encoded and that N-hop composition is the next task.

## Acceptance criteria

A chain with more than two hops reaches the native relay config without loss, or the import path rejects it with a typed error. A test covers a three-hop chain.

## Remaining steps

- [ ] Define implementation and verification
