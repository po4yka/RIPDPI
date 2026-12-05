# ADR 0030: runtime group semantic redesign code decisions

> Status: Accepted. Decision date: 2026-12-05.

## Context

Wave 3 of epic `EPC-1796024149053262` (task `RST-1796407335377565`) fixed semantic-gate findings in the `runtime` crate group. Two changes removed comments that have no rename source for the comment ratchet: the direct-path learning lock moved from `ripdpi-runtime-services` into `ripdpi-runtime-policy`, and the `learning::notes` facade in `ripdpi-proxy-runtime` was deleted. These decisions moved out of those comments. The code keeps the behavior. This file keeps the reason. Paths are under `native/rust/crates/runtime/`.

## Decisions

### ripdpi-runtime-policy/src/direct_path_learning/port.rs#DirectPathLearning

`DirectPathLearning` owns the `RwLock` around the direct-path learning state and implements `DirectPathLearningPort`; `ripdpi-runtime-services` only delegates to it. Every UDP-associate loop iteration calls `emit_due_direct_path_learning_timeouts`, so the method first checks for due timeouts under the shared read lock and takes the exclusive lock only when something is due.

### ripdpi-proxy-runtime/src/runtime/state/learning

Policy-heavy learning and capability decisions live behind `ripdpi-runtime-decision-ports`. The proxy runtime no longer keeps a separate facade of free functions in front of the `RuntimeState` learning methods: transport code calls those methods directly, and the methods take the optional fake-TTL attempt and read the clock themselves.
