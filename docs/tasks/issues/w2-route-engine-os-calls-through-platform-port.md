---
id: RST-1796376195151323
title: Route engine OS calls through a platform port
kind: chore
status: backlog
area: rust-native
priority: high
owner: unassigned
parent: EPC-1796024149053262
blocked_by:
  - RST-1796376194966566
spec_mode: required
openspec_change: rst-1796376195151323-w2-route-engine-os-calls-through-platform-port
created: 2026-12-04
updated: 2026-12-04
---

## Goal

The crates in `dpi`, `runtime`, `tunnel`, and `diagnostics` reach the OS only through a port in `platform`. Lane W2-2b of epic EPC-1796024149053262.

## Acceptance criteria

The requirements, design, steps, and evidence are in `openspec/changes/rst-1796376195151323-w2-route-engine-os-calls-through-platform-port/`.
