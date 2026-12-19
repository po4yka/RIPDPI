# ripdpi-relay-tls-transports

**Responsibility:** relay-core adapters for TLS-shaped relay transports.

This crate is the adapter layer between protocol clients and `ripdpi-relay-core` factories. It exposes session factories and relay-stream wrappers for AnyTLS, Shadowsocks, ShadowTLS, Tor, Trojan, Mieru, and SSH so relay-core can build pooled backends without duplicating protocol-specific connection code.

**Upstream:** `ripdpi-relay-mux`, `ripdpi-anytls`, `ripdpi-shadowtls`, `ripdpi-shadowsocks`, `ripdpi-tor`, `ripdpi-trojan`, `ripdpi-mieru`, `ripdpi-ssh`, `ripdpi-network-time`, `ripdpi-vless`, and `ripdpi-native-protect`. **Downstream:** `ripdpi-relay-core`.

## Exported Adapters

- AnyTLS: `AnyTlsSessionFactory`, `AnyTlsSession`, `AnyTlsUdpSession`, and helper target conversion.
- Shadowsocks: `ShadowsocksSessionFactory`, `ShadowsocksSession`, `ShadowsocksUdpSession`, and helper target conversion.
- ShadowTLS: `ShadowTlsSessionFactory`, `ShadowTlsClientConfig`, and inner-relay configuration.
- Tor: `TorRelayBackend`, `TorRelayStream`, `TorRelayTarget`, bridge/PT config DTOs, and pluggable-transport config DTOs. The `tor` cargo feature (off by default) compiles `ripdpi-tor`; without it `src/tor_disabled.rs` supplies the same types and `TorRelayBackend::from_bridge_pt_config` returns `io::ErrorKind::Unsupported` ([ADR 0038](../../../../../docs/adr/0038-tor-relay-cargo-feature.md)).
- Snell: `SnellSessionFactory` and `SnellSession`. The `snell` cargo feature (off by default) links `ripdpi-snell` (GPL-3.0-or-later); without it `src/snell/disabled.rs` supplies the same types and `SnellSessionFactory::new` returns `io::ErrorKind::Unsupported` ([ADR 0041](../../../../../docs/adr/0041-snell-relay-cargo-feature.md)).
- Trojan: `TrojanSessionFactory`, `TrojanSession`, `TrojanUdpSession`, and helper target conversion.
- Mieru and SSH: TCP session factories with protected-connect adapters.

## Boundaries

- NaiveProxy is not adapted here because it is supervised as an external helper subprocess.
- WebTunnel is an in-repository Rust pluggable-transport helper, while Snowflake and obfs4 are external pluggable transports; Kotlin service code manages all three outside relay-core TLS transport adapters.
- VLESS Reality and xHTTP live in their own crates because they have dedicated Reality/xHTTP behavior and Finalmask interactions.
