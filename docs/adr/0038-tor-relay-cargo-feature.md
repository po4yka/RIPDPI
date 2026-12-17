# ADR 0038: the Tor relay backend is behind a cargo feature

> Status: Accepted. Decision date: 2026-12-17.

## Context

`ripdpi-tor` wraps `arti-client`, which brings `arti-client` plus 36 `tor-*` crates. `ripdpi-relay-tls-transports` had a mandatory dependency on `ripdpi-tor`, so `ripdpi-relay-core` and each crate above it compiled Arti although Tor is an opt-in relay kind. [ADR 0002](0002-tor-feasibility.md) named a cargo feature as the first mitigation. The network set (`foundation`, `dns`, `protocols`, `wireguard`, `relay`) must build for a host that does not ship Tor.

## Decision

- `ripdpi-relay-tls-transports` has a `tor` cargo feature, off by default. It makes the `ripdpi-tor` dependency optional.
- The public Tor types of that crate (`TorBridgePtRelayConfig`, `TorPluggableTransportConfig`, `TorRelayBackend`, `TorRelayTarget`, `TorRelayStream`) exist with the feature on and off. With the feature off, `src/tor_disabled.rs` supplies them: `TorRelayBackend::from_bridge_pt_config` and `TorRelayTarget::new` return `io::ErrorKind::Unsupported`, and the backend, target, and stream types have no value.
- `ripdpi-relay-core` and `ripdpi-relay-session` each have a `tor` feature that only forwards to the crate below. `ripdpi-relay-android` enables it, so `libripdpi-relay.so` has the same relay kinds and the same errors as before.
- The relay kind table, the transport descriptor, `RelayBackendConfig::Tor`, and the wire contract do not change with the feature. A Tor configuration in a build without the feature parses, then fails at backend construction in `ripdpi-relay-core` with an `io::Error`. The relay-core builder wraps each Tor construction error with `io::Error::other`, with the feature on and off, so the kind at that level is `Other` and the `Unsupported` error is its source; the message is "Tor relay support is not compiled into this build". It does not panic and it is not skipped.
- `ripdpi-relay-core` enables the feature for its own tests through a dev-dependency on itself, as `ripdpi-tls-profiles` does for `boring` ([ADR 0037](0037-tls-profiles-boring-feature.md)).
- CI runs the tests of `ripdpi-relay-tls-transports` and checks `ripdpi-relay-core` and `ripdpi-relay-session` with the feature off (`Check relay crates (tor OFF)`), because a workspace build unifies features and always compiles the feature-on form.

## Alternative: remove the Tor kind from relay-core when the feature is off

Rejected. `#[cfg]` on `RelayBackend::Tor`, the descriptor row, the config variant, and each `match` over them touches about 30 places and gives two shapes of the relay kind table. The Kotlin `RelayKindDescriptors` table and the wire contract would then disagree with a feature-off native build. One refusal point gives the same dependency result.

## Consequences

- With the feature off, `cargo tree -e normal -i arti-client -p ripdpi-relay-core` finds no path.
- A host that wants Tor enables `ripdpi-relay-session/tor` (or `ripdpi-relay-core/tor`). A host that does not must not offer the Tor relay kind in its UI, because the refusal comes only at backend construction.
- `tor_disabled.rs` repeats the signatures of `tor.rs`. A change to the public Tor API of `ripdpi-relay-tls-transports` changes both files; the feature-off CI step fails if they diverge in a way that `ripdpi-relay-core` uses.
