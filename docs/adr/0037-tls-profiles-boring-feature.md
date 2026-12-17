# ADR 0037: ripdpi-tls-profiles gates BoringSSL behind a cargo feature

> Status: Accepted. Decision date: 2026-12-17.

## Context

`ripdpi-tls-profiles` has 24 dependent crates. It held two kinds of code in one crate with a mandatory `boring` dependency: data and rustls code (the profile catalog, record choreography, profile rotation, server-name and KEM-group normalization, ECH policy types, the rustls certificate blocklist), and the BoringSSL connector code. `ProfileConfig` stored its TLS version bounds as `boring::ssl::SslVersion`, so the catalog itself needed BoringSSL. Seven dependents (`ripdpi-desync`, `ripdpi-diagnostics-transport`, `ripdpi-shadowtls`, `ripdpi-tuic`, `ripdpi-hysteria2`, `ripdpi-wireguard-ws`, `ripdpi-apps-script-core`) call no BoringSSL API and reached `boring-sys` only through this crate. That blocks a build of those crates for a target without the vendored BoringSSL, and it blocks moving the network crates to a separate repository.

## Decision

- `ripdpi-tls-profiles` stays one crate. The `boring` dependency is optional behind the `boring` cargo feature, which is off by default.
- The feature gates `configure_builder`, `build_connector`, `apply_kem_groups`, `cert_blocklist::install_cert_blocklist`, `EchSetup::configure_boring`, `OutboundEchConfig::configure_boring`, `EchRejectedHandshake::from_boring`, and `Error::Ssl`.
- `ProfileConfig` stores its version bounds as the crate's own `TlsVersion`; the builder maps it to `SslVersion`.
- A dependent enables the feature only when it calls a gated item. The crate's own tests enable it through a dev-dependency on itself.
- CI checks the crate with the feature off (`Check ripdpi-tls-profiles (boring OFF)`), because a workspace build unifies features and always compiles the feature-on form.

## Alternative: a separate data crate

Rejected. Almost every module would move, 24 crates would change their import paths, the inherent `configure_boring` and `from_boring` methods would become free functions or an extension trait, and `Error` would split in two. The dependency result is the same as the feature gives: a crate that does not enable `boring` does not build `boring-sys`.

## Consequences

- A workspace build compiles the feature-on form for every crate, so a dependent that calls a gated item without declaring the feature still passes `cargo check --workspace`. It fails only when it is built alone (`cargo check -p <crate>`). Check a changed dependent alone when it starts to use a gated item.
- If the gated surface grows until most of the crate is behind the feature, split the crate then.
