## Context

Portfolio task `DGN-1795868945773730` owns this change. An operator runs a diagnostics address check from a device in the filtered network and exports one signed attestation in the deploy contract node-address-check version 2, so the deployer can admit a new node address into RIPDPI bundles. The deployer refuses version 1 and refuses every new node address until a client produces version 2.

## Goals / Non-Goals

- Goal: deliver `Sign filtered-side node address checks for deploy admission` with observable evidence.
- Non-goal: automatic or background address checks, field-report integration, and any change to the deploy admission rule.

## Decisions

- The deploy contract is the source of truth; this repository vendors it and does not change it. The producer writes exactly the schema members and nothing else.
- Probes run in `services.nodecheck`: TCP connect, TLS handshake, then `POST /__throttle_probe?bytes=65536` on the same TLS session with the canonical `vpn-deploy-payload-v1:` SHA-256 counter body. Bulk passes only when the 200 response carries the same 65536 bytes. Bytes moved each way and the end mode (complete, silence, rst, fin) stay in the in-memory `BulkTransfer`; the attestation holds the stage verdict only. `NodeProbeOutcome` rejects a tls or bulk verdict after a stage that did not pass, so the gating is a type invariant.
- The handshake does not validate the node certificate: the operator enters an IP literal that the certificate cannot name, and the body is public. ICMP uses `InetAddress.isReachable` and is recorded as a hint only.
- The check refuses to run while a VPN is the active network, and derives `network_type` from the active network's transport, because an attestation from inside a tunnel is not a filtered-side measurement.
- Signing key: Ed25519 is a Keystore algorithm only from API 33 and `minSdk` is 27. One 32-byte seed per device is sealed by a non-exportable AES-GCM key in Android Keystore and stored in `noBackupFilesDir`; signing uses Tink `Ed25519Sign`. The seed is never displayed or exported; the public key is shown for the operator trust file. A lost Keystore key mints a new identity, which the operator must trust again.
- The canonical signed bytes are the sorted-key compact JSON of the record without `signature`, which equals RFC 8785 output for ASCII strings and integers. A test signs with the contract's 0x01 seed and matches the vendored golden byte for byte.
- The entry is a manual Tools card in Diagnostics. Nothing starts automatically, nothing is stored, and nothing is uploaded or added to field reports.

## Risks / Trade-offs

- Software Ed25519 on API below 33 keeps the seed in process memory while signing; the Keystore protects it at rest only.
- Incomplete evidence could create a false close. The archive wrapper requires all steps and evidence to be resolved.

## Migration Plan

Implement in an isolated worktree, run the named gates, then archive only through `taskctl` after review.
