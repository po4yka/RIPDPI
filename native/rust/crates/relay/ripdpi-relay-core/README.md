# ripdpi-relay-core

**Responsibility:** the shared relay backend — orchestration, the relay-session
abstraction, the connection pool, the capability surface, and the SOCKS bridge
that fronts the transports.

Relay-core ties the concrete transport crates together: it owns the
`RelaySession` abstraction (including `open_datagram` for datagram-capable
transports), runtime/config wiring, runtime validation, and the telemetry
surface. It rejects unsupported relay/mode combinations early rather than
dropping them silently. NaiveProxy is registered with `builder = None` and
`fallback_mode = "subprocess"` because Kotlin supervises the helper process
outside relay-core. WebTunnel is an in-repository Rust pluggable-transport
helper binary, while Snowflake and obfs4 are external pluggable-transport
binaries; none of those PT helpers are relay-core descriptor rows.

## Stable identifiers / contracts

The `RelaySession` trait and the relay runtime-config shape are the contract
the Android relay bridge depends on. Relay selection is keyed by the
`relay_kind` string in `app_settings.proto` (see [`CONFIG_CONTRACTS.md`](../../../../../docs/architecture/CONFIG_CONTRACTS.md) §5).

## Dependency direction

**Upstream:** `ripdpi-failure-classifier`, `ripdpi-relay-mux`,
`ripdpi-relay-tls-transports`, `ripdpi-hysteria2`, `ripdpi-masque`,
`ripdpi-tuic`, `ripdpi-vless`, and `ripdpi-xhttp`. The other protocol crates
(`ripdpi-anytls`, `ripdpi-shadowtls`, `ripdpi-shadowsocks`, `ripdpi-tor`,
`ripdpi-trojan`, `ripdpi-mieru`, `ripdpi-ssh`) come through
`ripdpi-relay-tls-transports`. **Downstream:**
`ripdpi-relay-android` → `libripdpi-relay.so`.

## Non-root fallback

Relay runs fully on non-rooted devices and calls no privileged operations — see
[`ROOT_HELPER_CONTRACT.md`](../../../../../docs/architecture/ROOT_HELPER_CONTRACT.md)
for the privileged path it does not use.

## Extension checklist

1. Implement the transport in its own crate behind the `RelaySession` contract.
2. Register it in relay-core's `backend` / `runtime` wiring.
3. Adding a new **relay kind** (a new `relay_kind` string) is a cross-cutting
   change — follow [`FEATURE_EXTENSION_GUIDE.md`](../../../../../docs/architecture/FEATURE_EXTENSION_GUIDE.md) §2.

## Tor backend

The Tor relay backend landed as `RelayBackendConfig::Tor`, `RelayKind::Tor`,
`RelayBackend::Tor`, and the `ripdpi-tor` crate. It wraps Arti (`arti-client`)
and adapts `TorClient::connect((host, port)) -> DataStream` to relay-core's
`connect_tcp(target) -> BoxedIo`. The backend is compiled only with the `tor` cargo feature (off by default, enabled by `ripdpi-relay-android` through `ripdpi-relay-session`); without it a Tor configuration fails at backend construction with an `io::Error` whose source has `io::ErrorKind::Unsupported` ([ADR 0038](../../../../../docs/adr/0038-tor-relay-cargo-feature.md)). The tests of this crate enable the feature through a dev-dependency on the crate itself.

Non-goals for this backend are UDP over Tor (`udp_capable=false`), running a Tor relay or onion service, replacing the fast proxy relays as the default, custom Tor path policy, and bundling PT implementations inside Arti. In censored profiles, Tor bootstrap must start through configured bridges plus external PT binaries; direct directory bootstrap is not an acceptable fallback for the bridge+PT profile path.

## Transport-descriptor seam

`RelayTransportDescriptor` (`src/transport_descriptor.rs`, re-exported from the
crate root with private `RELAY_TRANSPORT_REGISTRATIONS` and the public lookup)
is the `relay_kind`-keyed **source of truth** for a relay transport's generic
capability profile: one row per `relay_kind`, carrying the static facts — kind
string, label, SOCKS capability profile (TCP / UDP / connection reuse), and
outbound-bind-IP support.

`runtime_validation` resolves the generic capability decisions through this table: `planned_backend_capabilities` reads TCP / UDP / reuse from it, and the outbound-bind-IP validation gate reads `supports_outbound_bind_ip`. Runtime construction dispatches through `RELAY_TRANSPORT_REGISTRATIONS`; each registration binds a descriptor to its builder. The
`relay_transport_registry_is_consistent` and
`relay_planned_capabilities_are_pinned_for_every_kind` crate tests pin the
table against every `RelayKind`. Finalmask support, pool tuning, chain-relay
upstream description, and the NaiveProxy subprocess fallback are intentionally
**excluded** from the descriptor — they vary with a transport sub-mode (VLESS
Reality's `xhttp`) or are backend-specific, not keyed by the `relay_kind` string alone.

## Design notes

- `error::to_io_error` keeps the `io::ErrorKind` of an `io::Error` found in the
  source chain. An error that shows a timeout only in its display text (a quinn
  connection error) becomes `TimedOut`. The XUDP idle-timeout check and the
  relay termination classification read that kind.
- `runtime_validation::MAX_CONCURRENT_SOCKS_SESSIONS` bounds the accepted client
  sockets and the tracked tasks for the full SOCKS session lifetime.

---
See [`NATIVE_RUST.md`](../../../../../docs/architecture/NATIVE_RUST.md),
[`ROOT_HELPER_CONTRACT.md`](../../../../../docs/architecture/ROOT_HELPER_CONTRACT.md),
and [`FEATURE_EXTENSION_GUIDE.md`](../../../../../docs/architecture/FEATURE_EXTENSION_GUIDE.md).
