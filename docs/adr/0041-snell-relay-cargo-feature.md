# ADR 0041: the Snell relay backend is behind a cargo feature

> Status: Accepted. Decision date: 2026-12-19.

## Context

`ripdpi-snell` is a port of sagernet/sing-snell and is GPL-3.0-or-later ([LICENSING.md](../../LICENSING.md)). `ripdpi-relay-tls-transports` had a mandatory dependency on it, so each consumer of `ripdpi-relay-core` linked GPL code. [ADR 0040](0040-network-cargo-workspace.md) listed this as a known leak: an iOS consumer, or a build under the commercial license, must not link the crate. [ADR 0038](0038-tor-relay-cargo-feature.md) solved the same problem for Tor.

## Decision

- `ripdpi-relay-tls-transports` has a `snell` cargo feature, off by default. It makes the `ripdpi-snell` dependency optional.
- `SnellSessionFactory` and `SnellSession` exist with the feature on and off. With the feature off, `src/snell/disabled.rs` supplies them: `SnellSessionFactory::new` returns `io::ErrorKind::Unsupported` with the message "Snell relay support is not compiled into this build", and the two types have no value.
- `ripdpi-relay-core` and `ripdpi-relay-session` each have a `snell` feature that only forwards to the crate below. `ripdpi-relay-android` enables it, so `libripdpi-relay.so` has the same relay kinds and the same behavior as before.
- The relay kind table, the transport descriptor, `RelayBackendConfig::Snell`, the wire contract, and the exported `contract-fixtures/relay_transport_descriptors.json` do not change with the feature. The export lists Snell always; the feature gates only the runtime. One table stays the source of truth for the Kotlin `RelayKindDescriptors` drift test and for `relay_transport_descriptor_export_matches_the_registry`. A Snell configuration in a build without the feature parses, then fails at backend construction in `ripdpi-relay-core` with the `Unsupported` error. It does not panic and it is not skipped.
- `ripdpi-relay-core` enables the feature for its own tests through the dev-dependency on itself that already enables `tor`.
- `ripdpi-snell` is not in the `ios-check` list. `[workspace.metadata.ripdpi.ios-check] forbidden` names it, and `native/rust/network/check_ios_crates.py` (`just check-ios`, CI job `rust-ios-check`) fails when the normal dependencies of a listed crate reach a forbidden crate for `aarch64-apple-ios`.
- The CI step `Check relay crates (tor and snell OFF)` runs the tests of `ripdpi-relay-tls-transports` with the feature off, fails when `ripdpi-relay-session` reaches `ripdpi-snell` without the feature, and fails when `ripdpi-relay-android` does not reach it. The native build jobs continue to require the GPL notice of the crate in the shipped Rust notices.

## Alternative: remove the Snell kind from relay-core when the feature is off

Rejected for the reason in ADR 0038: two shapes of the relay kind table, and an exported descriptor file that depends on the build.

## Consequences

- In `native/rust/network`, `cargo tree --locked -e normal -p ripdpi-relay-core -i ripdpi-snell` prints no path. In `native/rust`, the same query for `ripdpi-relay-session` and `ripdpi-ios-proof` matches no package, and for `ripdpi-relay-android` it prints the path through the three relay crates.
- A host that wants Snell enables `ripdpi-relay-session/snell` (or `ripdpi-relay-core/snell`) and accepts the GPL terms. A host that does not must not offer the Snell relay kind in its UI, because the refusal comes only at backend construction.
- `ripdpi-snell` stays a member of the network workspace, so `cargo test --workspace` tests it and both `deny.toml` files keep its license exception. A copy of the network directory still contains the GPL source; only the link is optional.
- `snell/disabled.rs` repeats the signatures of `snell/enabled.rs`. A change to the public Snell API of `ripdpi-relay-tls-transports` changes both files; the feature-off CI step fails if they diverge in a way that `ripdpi-relay-core` uses.
