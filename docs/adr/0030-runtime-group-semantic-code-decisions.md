# ADR 0030: runtime group semantic redesign code decisions

> Status: Accepted. Decision date: 2026-12-05.

## Context

Wave 3 of epic `EPC-1796024149053262` (task `RST-1796407335377565`) fixed semantic-gate findings in the `runtime` crate group. Three changes removed comments that have no rename source for the comment ratchet: the direct-path learning lock moved from `ripdpi-runtime-services` into `ripdpi-runtime-policy`, the `learning::notes` facade in `ripdpi-proxy-runtime` was deleted, and the route-failure feedback call in `ripdpi-proxy-runtime/src/runtime/routing/failure/feedback.rs` became infallible, which made its note about propagating `?` obsolete. These decisions moved out of those comments. The code keeps the behavior. This file keeps the reason. Paths are under `native/rust/crates/runtime/`.

## Decisions

### ripdpi-runtime-policy/src/direct_path_learning/port.rs#DirectPathLearning

`DirectPathLearning` owns the `RwLock` around the direct-path learning state and implements `DirectPathLearningPort`; `ripdpi-runtime-services` only delegates to it. Every UDP-associate loop iteration calls `emit_due_direct_path_learning_timeouts`, so the method first checks for due timeouts under the shared read lock and takes the exclusive lock only when something is due.

### ripdpi-proxy-runtime/src/runtime/state/learning

Policy-heavy learning and capability decisions live behind `ripdpi-runtime-decision-ports`. The proxy runtime no longer keeps a separate facade of free functions in front of the `RuntimeState` learning methods: transport code calls those methods directly, and the methods take the optional fake-TTL attempt and read the clock themselves.

### ripdpi-proxy-runtime-desync-adapter/src/tcp_rotation.rs#round_verdict

`round_verdict` reads `response_is_inconclusive()` once per round. The replaced success, inconclusive, and failure calls read it up to three times, so at the inspection-timeout boundary they could disagree between the classification and the inconclusive flag. One read removes that race; every other outcome is unchanged.
