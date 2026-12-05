# ADR 0032: foundation and dns shared API code decisions

> Status: Accepted. Decision date: 2026-12-05.

## Context

Wave 3 of epic `EPC-1796024149053262` (task `RST-1796407475082009`) narrowed the shared APIs that the semantic gate reported as shallow modules in the `foundation` and `dns` crate groups. Some functions were deleted or merged, so their comments have no rename source for the comment ratchet. This file keeps those decisions and records where each narrowed API now lives. Behavior, DNS and TLS bytes, and parse results are unchanged. Paths are under `native/rust/crates/`.

## Decisions

### dns/ripdpi-ech-dns/src/encrypted.rs#EncryptedDnsLookup

`EncryptedDnsLookup` is the one request API for encrypted-DNS lookups. It holds the endpoint, the transport, the exchange-timeout function, and the connect hooks, and it replaces the `resolve_*_via_encrypted_dns_*` variants and the `exchange_encrypted_dns_query*` functions. The connect hooks are a constructor argument, so the caller's socket policy (protected sockets, a direct TCP connector) reaches every exchange of a lookup, including each HTTPS alias hop. Callers with no socket policy pass `EncryptedDnsConnectHooks::new()`, which is what the removed variants used. `https_ech` covers both the abortable diagnostic lookup and the bootstrap lookup with hooks; the bootstrap path passes an abort check that never aborts. The variant that also returned the raw response had no caller and was removed.

### dns/ripdpi-dns-resolver/src/endpoints.rs

The resolver catalog, the endpoint spec builder, and the endpoint field parsers moved from `ripdpi-ech-dns` to `ripdpi-dns-resolver`, which owns `EncryptedDnsEndpoint` and `EncryptedDnsProtocol`. They configure encrypted DNS for VLESS and diagnostics and have no ECH logic. The diagnostics fallback resolver list moved with them because the catalog test checks the fallback hosts against their DoH URL hosts. The DNS wire module stays in `ripdpi-ech-dns`: the lookup builds its queries with it, and the response parsers stay next to the query builder.

### foundation/ripdpi-packets/src/tls/mutation/randomize.rs#randomize_tls_client_hello

`randomize_tls_client_hello` is the one entry point for fake-ClientHello randomization. It applies the SNI host, then the Random, Session ID, and key shares, then the Session ID copied from the original ClientHello, which is the order `ripdpi-desync` used. `padencap_tls_into` was removed: `ripdpi-desync` applies the `padencap_tls_like_c` result through `apply_tls_mutation`, which keeps the result only when the mutation succeeded and the output is still a ClientHello, the same rule the removed function applied.

### foundation/ripdpi-packets/src/tls/detect.rs#tls_server_hello_mismatch

`ripdpi-session` asked the same question in two places: is a response not a ServerHello that answers the ClientHello's session. `tls_server_hello_mismatch` answers it once; the session-ID comparison is crate-private.

### foundation/ripdpi-session

`ProxyReply` owns its encoders (`socks4`, `socks5`, `http_connect`) and moved next to `HttpConnectFailure`, which encodes its own reply. `ClientRequest::parse_socks4` and `ClientRequest::parse_socks5` replace the free parsers, and `TriggerEvent::detect` replaces `detect_response_trigger`.

### foundation/ripdpi-tls-profiles/src/ech.rs

`EchSetup` owns ECH resolution and backend configuration (`resolve`, `configure_boring`, `configure_rustls`), `OutboundEchConfig::configure_boring` applies one config list, `EchRetryState::prepare` owns the single retry, and `EchRejectedHandshake::from_boring` reads a BoringSSL rejection. A caller with an optional config applies it only when it is present, as `configure_boring_ech` did. `require_ech_backend_support` was removed: it had no production caller and accepted every backend.

### foundation/ripdpi-ws-transport-port

`TelegramDc::from_ip` and `TelegramDc::exact_from_ip` own the address-to-DC lookups. They replace `classify_target`, `WsTunnelDecision` (an `Option<TelegramDc>` carries the same decision), `is_telegram_ip`, and the free `dc_from_ip`, `dc_from_ipv6`, `exact_dc_from_ip`, `ws_host`, and `ws_url`. `ClientStream::as_tcp` and `ClientStream::set_nonblocking` were removed: the `Tcp` and `Unix` variants are part of the port contract, so the accept loop and the transparent-proxy path match on them. The port's API snapshot records the narrower contract.
