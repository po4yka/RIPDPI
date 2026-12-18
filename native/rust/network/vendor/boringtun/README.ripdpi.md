# RIPDPI boringtun patch

The source is the published boringtun 0.7.1 crate:

- Archive: `https://static.crates.io/crates/boringtun/boringtun-0.7.1.crate`
- SHA-256: `15dd6a8a89cbe8997f37ca0cf035e6ea4d64cd2ecea4aed83ffb9f99f7126939`.
- Upstream revision: `051c9d47dc9c5cb36e461b7d36dcd673820dc98b`.
- License: BSD-3-Clause. `LICENSE.md` is copied from that upstream revision.

This package stays outside the application workspace. Its separate workspace and
lockfile let Cargo run the upstream and local backend tests without adding its
benchmark and test dependencies to the Android dependency graph. Production uses
the application workspace lockfile and does not enable `mock-instant`.

Local changes:

- `noise/awg.rs` supplies an opt-in AWG timer policy and event deadlines.
- `noise/mod.rs` connects authenticated protocol events and send/receive expiry to
  that policy. It recognizes authenticated all-zero AWG keepalives so they reset
  idle timers. The original constructor retains ordinary WireGuard behavior.
- `noise/session.rs` adds zero padding inside AEAD. The optional `TransportPadding`
  policy in `noise/mod.rs` covers data, queued packets, and automatic keepalives.
  Buffer checks precede handshake consumption and nonce advancement.
- Plain WireGuard defaults to 16-byte padding. Runtime callers install an
  MTU-bounded policy; explicit AWG padding policies still take precedence.
- Transport counters trigger rekey at the WireGuard message limit and reject
  exhausted send and receive nonces before wraparound or replay-state changes.
- Plain WireGuard samples 0–333 ms of retry jitter once per initiation. AWG
  retains its configured retry range and uses the same bounded jitter source.
- Cookie secrets rotate on the specified two-minute boundary.
- Cookie retry tests advance mock monotonic time with the timer state, so fresh
  initiation timestamps remain strictly increasing with `mock-instant` enabled.
- `NoiseParams` Debug output redacts the optional preshared key as well as the
  private key and shared secret.
- `ReceiveOutcome` separates generated output from peer authentication. All-zero
  AWG payloads are empty transport; malformed IP consumes replay state without
  updating readiness, receive timers, or the UDP window. IPv4 length and IHL
  checks reject truncated headers and invalid total lengths.
- `noise/awg_cookies.rs` bounds expensive handshake attempts and cookie challenges
  per peer. `rate_limiter.rs` applies MAC1 first and source-bound MAC2 under load;
  DisableCookies bypasses only that MAC2 branch. UDP binds address and port, while
  a connected carrier uses an opaque connection identifier.
- `noise/timers.rs` selects the AWG policy only when configured, and contains real
  encrypted-peer regression tests with deterministic elapsed time.
- `noise/handshake.rs` and `noise/rate_limiter.rs` compare keys and MACs with
  `subtle`, because ring deprecated `constant_time`. `serialization.rs` compiles
  only for the `device` and `ffi-bindings` features and uses the base64 `Engine` API.
- `x25519-dalek` is 3.x (curve25519-dalek 5.1+, RUSTSEC-2026-0620). Secrets come
  from its `getrandom` feature (`random()`) instead of `random_from_rng(OsRng)`.

The contract and independent expected outcomes are in
`openspec/changes/archive/2026-10-30-awg31-behavior-parity/design.md` at repository revision `7d9364421d`. Ambiguous-candidate handling remains a separate execution step.

From `native/rust`, run:

```sh
build-gate --lane ripdpi -- cargo test --manifest-path vendor/boringtun/Cargo.toml --lib --locked --jobs 4
build-gate --lane ripdpi -- cargo test -p ripdpi-warp-core --locked --jobs 4
```

On an upstream update, verify the published archive checksum, compare the source,
and reapply only the listed local changes. Preserve license notices. Review timer
and session semantics again, run both test sets and the pinned-peer matrix, and
confirm that default WireGuard behavior still passes. The existing
`scripts/ci/run-rust-workspace-tests.sh` runs this package's tests explicitly.
Do not change only the
package version or copy registry build outputs into this directory.

The root lockfile was regenerated with Cargo 1.98.1 and a targeted update of
boringtun 0.7.1. Cargo also chose existing compatible getrandom and Windows
packages for several dependency edges. No registry package version was added or
removed. These resolver changes are not hand-written lockfile edits.

Plain WireGuard and AWG runtime callers use `decapsulate_from` with the observed
UDP source or the carrier connection identity. Both cookie paths bind the proof
to that full source. The legacy IP-only APIs, including `RateLimiter::verify_packet`,
represent the UDP source port as zero and cannot prove a port binding. RIPDPI
production receives use the source-aware entry point.
