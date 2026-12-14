---
id: RST-1796376195151323
title: Route engine OS calls through a platform port
area: rust-native
priority: high
parent: EPC-1796024149053262
blocked_by: [RST-1796376194966566]
---

## Goal

The crates in `dpi`, `runtime`, `tunnel`, and `diagnostics` reach the OS only through a port in `platform`. Lane W2-2b of epic EPC-1796024149053262.

## Acceptance criteria

The requirements, design, steps, and evidence are in `openspec/changes/rst-1796376195151323-w2-route-engine-os-calls-through-platform-port/` (at revision `7d9364421d`).
