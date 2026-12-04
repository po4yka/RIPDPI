# Change: Narrow foundation and dns shared APIs for the semantic gate

Task ID: `RST-1796407475082009`

## Why

Lane W2-4 (`RST-1796376283462360`) left `foundation` at 0 `tangle`, 5 `shallow-module`, and 0 `field-leak` findings and `dns` at 0/1/0 on `0f6af0c071`. Each finding is a shared API that shows most of its functions to callers in other groups, so the fix changes those callers. The owner moved them to wave 3 of epic `EPC-1796024149053262` on 2026-12-04.

- `ripdpi-ech-dns` crate root shows 21 of 41. The diagnostics crates (`-dns`, `-tls`, `-runner`, `-candidates`) use the four `resolve_*_via_encrypted_dns_*` variants, the `wire::*` parsers, `endpoints::*`, and `fallback::build_fallback_encrypted_dns_endpoints`. Tunnel-core, tunnel-config, and tunnel-session use `encrypted_dns_protocol` and `parse_url_host`. Masque uses `resolve_outbound_ech_config_via_encrypted_dns_async` and `supported_ech_config`; vless uses `encrypted_dns_endpoint_for_resolver_id`.
- `ripdpi-packets` `tls` shows 23 of 40 (detect, cursor, and alert parsers; callers in `dpi`, `runtime`, `tunnel`, `relay`, `diagnostics`, `wireguard`, and `protocols`). `tls::mutation` shows 8 of 13 (`key_share`, padding, randomize; callers `ripdpi-desync`, `ripdpi-diagnostics-runner`, `ripdpi-proxy-runtime-desync-adapter`).
- `ripdpi-session` crate root shows 17 of 29 (`HttpConnectHead`, `HttpConnectFailure`, reply encoders; callers `ripdpi-proxy-runtime`, `ripdpi-tunnel-core`, `ripdpi-diagnostics-runner`).
- `ripdpi-tls-profiles` `ech` shows 11 of 16 (callers in `runtime`, `tunnel`, `relay`, `dns`, `dpi`, `diagnostics`, and `protocols`).
- `ripdpi-ws-transport-port` crate root shows 26 of 38. It is the platform-port boundary crate and has an API snapshot, so a narrower API changes the port contract.

## What Changes

- `ripdpi-ech-dns` gets one request API in place of the four resolve variants; the diagnostic wire helpers move to their diagnostics callers.
- `ripdpi-packets` `tls` and `tls::mutation`, `ripdpi-session`, and `ripdpi-tls-profiles` `ech` expose fewer entry points, each owned by one type or module.
- `ripdpi-ws-transport-port` narrows its port API, with the API snapshot updated through its owning task.
- `foundation` and `dns` are added to `config/static/semantic-enforced-scopes.txt`.
- No behavior change.

## Capabilities

### New Capabilities

- `semantic-structure-shared-apis`: the `foundation` and `dns` groups have no `tangle`, `shallow-module`, or `field-leak` finding.

### Modified Capabilities

- None.

## Impact

- `native/rust/crates/foundation/` and `native/rust/crates/dns/ripdpi-ech-dns`, and the callers in the `diagnostics`, `tunnel`, `runtime`, `relay`, `dpi`, `wireguard`, and `protocols` groups.
- The `ripdpi-ws-transport-port` port contract and its API snapshot change. No JNI, protobuf, wire, or storage contract changes.
