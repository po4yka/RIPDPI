---
id: RST-1796376255351772
title: Move non-marshalling code from JNI crates to host
kind: chore
status: backlog
area: rust-native
priority: high
owner: unassigned
parent: EPC-1796024149053262
blocked_by: []
spec_mode: required
openspec_change: rst-1796376255351772-w2-move-non-marshalling-code-to-host
created: 2026-12-04
updated: 2026-12-04
---

## Goal

The `android` crates only marshal, and their logic is in `host` crates without `jni`. Lane W2-3 of epic EPC-1796024149053262.

## Acceptance criteria

The requirements, design, steps, and evidence are in `openspec/changes/rst-1796376255351772-w2-move-non-marshalling-code-to-host/`.
