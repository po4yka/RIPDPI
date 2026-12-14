---
id: RST-1796376255351772
title: Move non-marshalling code from JNI crates to host
area: rust-native
priority: high
parent: EPC-1796024149053262
---

## Goal

The `android` crates only marshal, and their logic is in `host` crates without `jni`. Lane W2-3 of epic EPC-1796024149053262.

## Acceptance criteria

The requirements, design, steps, and evidence are in `openspec/changes/rst-1796376255351772-w2-move-non-marshalling-code-to-host/` (at revision `7d9364421d`).
