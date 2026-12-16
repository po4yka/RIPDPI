---
id: RST-1786264762917304
title: Remove the rsa advisory waiver after Arti drops rsa 0.9
area: rust-native
priority: low
---

## Goal

`native/rust/deny.toml` and `native/rust/advisory-waivers.toml` ignore RUSTSEC-2023-0071 (rsa Marvin timing side channel). Since russh 0.66.2 the SSH relay uses the fixed rsa 0.10.0. The only remaining path is Arti 0.49.0: `tor-llcrypto` and `tor-key-forge` -> `ssh-key-fork-arti` 0.6.7 depend on rsa 0.9.10, which has no fix. Tor uses it for relay RSA identity signatures and key parsing, not for an RSA decryption service.

Trigger: an Arti release whose dependency graph no longer contains rsa below 0.10.0. Check https://gitlab.torproject.org/tpo/core/arti/-/releases when Arti is bumped.

The waiver expires 2027-01-31. Re-check Arti then, and extend the expiry with a current reason if Arti still pulls rsa 0.9.

## Acceptance criteria

- [ ] `cargo tree --locked -i rsa@0.9.10` in `native/rust/` finds no package.
- [ ] `cargo deny check advisories` exits 0 with the RUSTSEC-2023-0071 entries removed from `deny.toml` and `advisory-waivers.toml`.
- [ ] `cargo test -p ripdpi-tor --locked` passes.
