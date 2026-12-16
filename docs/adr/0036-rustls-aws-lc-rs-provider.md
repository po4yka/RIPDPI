# ADR 0036: rustls uses the aws-lc-rs crypto provider

> Status: Accepted. Decision date: 2026-12-16.

## Context

rustls 0.23.48 deprecated `rustls::crypto::ring::default_provider()` because ring has no post-quantum key exchange, and 0.23.49 deprecated the process-default `ClientConfig::builder()` and `ServerConfig::builder()`. The workspace called the ring provider at about 130 sites, and clippy runs with `-D warnings`. aws-lc-rs was already linked on every Android ABI through russh, so it added no new native build.

## Decision

- Every rustls and quinn configuration uses `rustls::crypto::aws_lc_rs::default_provider()` through `builder_with_provider`. The workspace enables rustls with `aws-lc-rs` and quinn with `rustls-aws-lc-rs`; neither enables `ring`.
- The provider keeps its default key-exchange groups: `X25519MLKEM768`, `secp384r1`, `X25519`, `secp256r1`. rustls clients (DoH, DoT, DoQ, Hysteria2, TUIC, MASQUE, diagnostics probes) therefore send an X25519MLKEM768 key share first, as current Chrome does. The ClientHello grows by about 1.2 KB, and a QUIC Initial ClientHello takes two packets.
- The `ring` crate stays a direct dependency for digests, HMAC, and AEAD that do not go through rustls.

Rejected: keep ring and allow the deprecation in one shared helper. It keeps a provider that upstream has deprecated, and it keeps a ClientHello without a post-quantum share that differs from current browsers.

## Consequences

- Since rustls 0.23.47, a rustls server ranks P-384 above X25519 without regard to the key share the client sent. A client that offers P-384 in `supported_groups` with only an X25519 share gets a HelloRetryRequest. Test servers that must accept a probe ClientHello in one flight limit their groups to the shared one.
- Vendored quinn-proto still calls the deprecated `read_hs`. It is outside the workspace, so the clippy gate does not see the warning.

Revisit this decision when a field report shows that a censor blocks or slows the larger post-quantum ClientHello. Then remove `X25519MLKEM768` from the provider's `kx_groups` for the affected clients, not the provider.
