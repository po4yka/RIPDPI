# ADR 0042: separate Apple adapters and shared FFI support

> Status: Accepted. Decision date: 2026-12-20.

## Context

The iOS link test and the shared handle registry belonged to the `host`
group. The group allowed both crates to import host services and
session code. It also let JNI adapters depend on the iOS library.

## Decision

Keep both crates in the application workspace. Put `ripdpi-ffi-support`
in `ffi` so Android and Apple adapters can share handles, error payloads
and panic boundaries without importing host services. Put `ripdpi-ios-proof`
in `apple` so the workspace can restrict its direct dependencies to the
network primitives, protocol clients and shared FFI support.

## Consequences

Each platform owns its ABI. The architecture gate rejects production
dependencies between the two platform groups. A new Apple adapter that
needs another group requires an explicit change to the
[dependency table](../architecture/NATIVE_RUST.md#3-dependency-direction)
and its regression test.
