# ripdpi-hysteria2

**Responsibility:** the Hysteria2 relay transport — QUIC-based, with Salamander
obfuscation, port hopping, UDP relay, and connection migration.

## Stable identifiers / contracts

Selected by `relay_kind = "hysteria2"`. The Hysteria2 wire protocol (varint
framing, Salamander obfuscation, port-hopping scheme) is a fixed protocol
contract that must interoperate with external Hysteria2 servers.

## Dependency direction

**Upstream:** `ripdpi-native-protect` plus `quinn`, `tokio`, and `rustls`. **Downstream:**
`ripdpi-relay-core`, `ripdpi-masque`.

## Non-root fallback

No privileged operations — runs fully on non-rooted devices. See
[`ROOT_HELPER_CONTRACT.md`](../../../../../docs/architecture/ROOT_HELPER_CONTRACT.md).

## Extension checklist

1. Add Hysteria2 features (migration / port-hopping tuning) behind the existing
   protocol types.
2. Never change the wire protocol — it is an interop contract.

## Design notes

- `carrier::build_client_udp_socket` uses the address-family and low-port bind
  logic of `quic_transport`, which MASQUE also uses. It does not apply the
  Salamander key of `ClientSocketSpec`; `build_endpoint` and `rebind_endpoint`
  apply it.

---
See [`NATIVE_RUST.md`](../../../../../docs/architecture/NATIVE_RUST.md),
[`ROOT_HELPER_CONTRACT.md`](../../../../../docs/architecture/ROOT_HELPER_CONTRACT.md),
and [`FEATURE_EXTENSION_GUIDE.md`](../../../../../docs/architecture/FEATURE_EXTENSION_GUIDE.md).
