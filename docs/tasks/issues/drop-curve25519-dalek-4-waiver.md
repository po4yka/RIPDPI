---
id: RST-1796013415105180
title: Drop curve25519-dalek 4 waiver after crypto_box and boringtun upgrade
kind: chore
status: done
area: rust-native
priority: medium
owner: Native security maintainer
parent: null
blocked_by: []
spec_mode: not-required
openspec_change: null
created: 2026-11-30
updated: 2026-11-30
spec_reason: dependency-only
closed_at: "2026-11-30T05:42:18Z"
closed_reason: All acceptance criteria and required evidence passed.
evidence_summary: curve25519-dalek 4.1.3 and crypto_box left all three lockfiles (cargo tree -i curve25519-dalek@4.1.3 --locked exits 101); RUSTSEC-2026-0620 removed from deny.toml and advisory-waivers.toml; cargo-deny 0.20.2 check exits 0; check_rust_advisory_waivers.py passes; cargo test --locked for ripdpi-dns-resolver, local-network-fixture, ripdpi-dns-morph, ripdpi-vless, ripdpi-ssh, ripdpi-tor, ripdpi-warp-core passes (819 tests) with NaCl/libsodium DNSCrypt box vectors; vendored boringtun --lib tests pass (44); just ci-gates exits 0.
---

## Goal

`native/rust/deny.toml` ignores RUSTSEC-2026-0620 (curve25519-dalek AVX-512 scalar multiplication bug) for curve25519-dalek 4.1.3 only. The 5.x copy is upgraded to the patched 5.1.0. The 4.x line has no fix; it enters through `crypto_box` 0.9.1 (`ripdpi-dns-resolver`, `local-network-fixture`) and `x25519-dalek` 2.0.1 (vendored `boringtun`). On 4.x the affected backend is reachable only with a nightly compiler and runtime AVX-512 selection on x86_64; RIPDPI builds with the pinned stable toolchain, so shipped code uses the serial or AVX2 backend. When `crypto_box` 0.10 is stable, move both paths to curve25519-dalek 5.1+ and remove the waiver.

## Review deadline

Re-evaluate no later than 2027-02-28. The expiry in `native/rust/advisory-waivers.toml` blocks CI on that date until this task is reviewed.

## Acceptance criteria

- [x] `cargo tree -i curve25519-dalek@4.1.3 --locked --manifest-path native/rust/Cargo.toml` fails because the version is absent.
- [x] The RUSTSEC-2026-0620 entries are removed from `native/rust/deny.toml` and `native/rust/advisory-waivers.toml`.
- [x] `cargo deny --locked --manifest-path native/rust/Cargo.toml check` and `python3 scripts/ci/check_rust_advisory_waivers.py` pass.
- [x] `cargo test -p ripdpi-dns-resolver --locked` passes.
