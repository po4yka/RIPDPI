---
id: RST-1796376194966566
title: Move the platform group above dpi
kind: chore
status: doing
area: rust-native
priority: high
owner: Architecture integrator
parent: EPC-1796024149053262
blocked_by: []
spec_mode: not-required
openspec_change: null
created: 2026-12-04
updated: 2026-12-04
spec_reason: mechanical-refactor
---

## Goal

The edge table in `native/rust/Cargo.toml` has `platform = ["foundation"]` and `dpi = ["foundation", "platform"]`, and `check_native_architecture_contracts.py` passes. Lane W2-2a of epic EPC-1796024149053262; the owner decided this order on 2026-12-04.

## Why

`platform` depends on `dpi` only for `ripdpi_config::IpIdMode` (12 uses), `ripdpi_desync::TcpSegmentHint` (3 uses), and the twelve `TCP_FLAG_*` constants, which `foundation/ripdpi-ipfrag` already defines too. Because of this edge, a port in `platform` cannot serve `dpi`, and lane `RST-1796376195151323` cannot start.

## Acceptance criteria

- `IpIdMode` and `TcpSegmentHint` are defined in `foundation/ripdpi-packets`, and their users import them from there. The platform crates take the TCP flags from `ripdpi-ipfrag`. No `pub use` is left in the old crates; `ripdpi-proxy-runtime-adapter` names `IpIdMode` in its `model::config` facade because its public `UdpGroupPacketSettings` holds it.
- `ripdpi-privileged-ops` and `ripdpi-runtime-platform` have no dependency on a `dpi` crate.
- The edge table and `docs/architecture/NATIVE_RUST.md` show the new order.
- Workspace `cargo check`, clippy, the tests of the changed crates, an `aarch64-linux-android` check of `platform`, and `just ci-gates` pass.
