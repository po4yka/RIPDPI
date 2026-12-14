---
id: EPC-1786264762917457
title: Epic - Extended outbound protocol support
area: epic
priority: high
---

> **2026-06-01 — scope reduced per [ADR 0004](../../adr/0004-protocol-support-policy.md).** VMess, Trojan-Go, and Hysteria v1 are **dropped from this epic and removed from the codebase** — they were never-completed stubs that carried no traffic, and RIPDPI maintains support only for current/actual protocols. The remaining open backlog is **SSH** and **Mieru** only (not-yet-implemented compatibility work, explicitly *not* legacy). Their child tasks are deleted.

## Goal

Cover the remaining outbound protocol types that realistic third-party subscriptions still ship. Current source already has first-class Shadowsocks, Trojan, and AnyTLS support in the native relay stack and import paths; the open backlog is now **SSH and Mieru** (and any future decision to add generic HTTP(S)/SOCKS5 outbound profiles). VMess, Trojan-Go, and Hysteria v1 were evaluated and removed — see [ADR 0004](../../adr/0004-protocol-support-policy.md).

## Why now

Subscription import is only useful if imported protocols can execute. SSH and Mieru are lower-volume compatibility work. Trojan itself has landed and should not be re-added through this epic.

## Key decisions

- **Native Rust crates, mirroring existing pattern** (`ripdpi-vless`, `ripdpi-hysteria2`, `ripdpi-tuic`, `ripdpi-shadowtls`). No external C/Go binaries in the outbound path for these.
- **Protocol inclusion bar: must be present in realistic outbound-profile subscriptions.** The remaining matrix is SSH, Mieru, and possibly generic HTTP(S)/SOCKS5 outbound profiles if subscription samples justify them. **Tor is deliberately excluded** from this outbound-compatibility epic because it is a separate anonymity backend decision.
- **SSH is included** because it remains a common relay for hobbyist network-path compatibility setups, despite low share-count; the existing `ripdpi-warp-core` noise primitives are unrelated — SSH needs its own crypto.
- **VMess, Trojan-Go, and Hysteria v1 are removed, not stubbed** — see [ADR 0004](../../adr/0004-protocol-support-policy.md). A protocol that becomes legacy and unused is deleted rather than left to rot; the inclusion bar is "current and maintained upstream."

## Scope

### 2026-08-28 execution ownership and acceptance

- Root writer: `codex/extended-outbound-protocols-20260828` in `/private/tmp/ripdpi-extended-outbound-20260828`; Android editors, service integration, planning, and integration. Root exclusively owns Kotlin/JNI contracts, protobuf, locale sets, capability registries, and dependency manifests/lockfiles unless a specific native seam is delegated before editing.
- Native writer: `codex/extended-outbound-native-20260828` in `/private/tmp/ripdpi-extended-outbound-native-20260828`; SSH/Mieru/AnyTLS Rust implementations, protocol tests, and pinned upstream loopback oracles. No concurrent writes to the root worktree; no production dependency additions without approval.
- Architecture/review agent is read-only. All heavy builds share `build-gate`; previous worktrees and immutable evidence remain intact.
- SSH editor writer: `codex/extended-outbound-ssh-editor-20260828` in `/private/tmp/ripdpi-extended-outbound-ssh-editor-20260828`; SSH editor/route/tests, its locale keys, and the new `NativeRelayVpnActivator` with tests. Root retains the private host-key probe service and Kotlin JNI binding. Native writer owns the new SSH probe JNI export, the existing `ripdpi-ssh` dependency edge and Mieru's existing Tokio feature selection; no new external production dependency is authorized.
- The current completion scope includes all three open children: SSH host-key accept/reject before credentials, Mieru TCP and UDP carriers with mux, and AnyTLS interoperability plus main Mode Editor persistence. Historical deferrals below are not evidence of completion. SSH remains TCP-only; Mieru UDP carrier does not imply UDP-payload support.
- Each protocol needs an independent pinned upstream handshake/payload oracle and bounded stop under load. Editor persistence, service readiness, Android execution, hosted CI, and deployment evidence are recorded separately. Removed protocols and unapproved generic outbound kinds remain excluded.

- **Already landed:** Shadowsocks, Trojan, and AnyTLS have native relay support and import paths in current source.
- **In scope:** Rust crates/profile support for SSH and Mieru, and any approved generic HTTP(S)/SOCKS5 outbound profiles; UI editor screens; URI codec extension where a real scheme exists; integration into the existing relay supervisor model; strategy-pack compatibility hints per protocol.
- **Removed (was in scope):** VMess, Trojan-Go, Hysteria v1 — deleted from code and docs per [ADR 0004](../../adr/0004-protocol-support-policy.md).
- **Out of scope:** Tor (see exclusion rationale above), Brook, SOCKS4/4a, other SagerNet-branded protocols; inbound server roles for any of these; Shadowsocks plugins (simple-obfs, v2ray-plugin) — a follow-up epic if real subscription samples demand them.

## Ship definition

- [~] Remaining protocol crates/profile support exist and are unit-tested against upstream reference test vectors. (`ripdpi-ssh` real with 438-line `client.rs` and tests; `ripdpi-mieru` TCP carrier now implemented — XChaCha20-Poly1305 time-rotated keys + open-session handshake + segment framing + in-tunnel SOCKS5, wired into the relay via `MieruSessionFactory`, self-consistency-tested via an in-crate loopback. Both still lack **upstream/live-server** reference vectors; `ripdpi-mieru` UDP carrier + multiplexing are deferred.)
- [x] Each protocol has a profile-edit screen with schema-backed validation. (`SshProfileScreen.kt`, `MieruProfileScreen.kt`, `AnyTlsProfileScreen.kt` under `app/src/main/kotlin/com/poyka/ripdpi/ui/screens/`.)
- [x] Each protocol can be parsed from its standard URI scheme into a valid RIPDPI profile and round-tripped back to URI. (`anytls://` + `mieru://` pre-existing; `ssh://` added 2026-06-11 — first-class `ProxyProfile.Ssh` + `parseSsh`/`encodeSsh` round-trip incl. multi-line private keys, commit `b87e0a85`, +parse/round-trip tests.)
- [x] Strategy-pack metadata includes per-protocol compatibility hints (e.g. Trojan inside xHTTP, SSH direct vs SSH-over-TLS). (`StrategyPackProtocolHint` + bundled `catalog.json` `ssh`/`mieru`/`anytls` entries, load-bearing via `StrategyPackSnapshot.protocolHints` / `hintForProtocol`, commit `d9cb78a8`, +tests.)
- [~] Relay supervisor can start and stop each protocol cleanly; shutdown joins bounded handler work (same invariant as existing protocols). (SSH wired into relay-core: `transport_descriptor.rs:147 kind_id:"ssh"`, `backend.rs RelayBackend::Ssh`; Mieru TCP carrier wired via `MieruSessionFactory` with a `RelayBackend::Mieru` variant — UDP carrier + multiplexing deferred.)
- [x] Secrets (passwords, UUIDs, private keys) are redacted in logs, diagnostics, and crash reports, not only at export time. (SSH + Mieru redact in `Debug` (pre-existing); AnyTLS closed 2026-06-11 — Rust `Debug` for `AnyTlsClientConfig` masks password + root cert (commit `f3e77f2`) and `ProxyProfile.AnyTls.toString` masks the password (commit `b87e0a85`); the new `ProxyProfile.Ssh.toString` masks password/key/passphrase.)

## Child tasks

- [[Add SSH outbound client crate and profile editor]]
- [[Finish AnyTLS profile editor and compatibility gaps]]
- [[Add Mieru outbound client crate and profile editor]]

(Removed per [ADR 0004](../../adr/0004-protocol-support-policy.md): VMess, Trojan-Go, Hysteria v1 child tasks and crates.)

## Dependencies

- Unblocks: subscription-driven deployment in Epic - reference implementation subscription and profile import. Nodes naming a removed protocol (VMess/Trojan-Go/Hysteria v1) in an imported subscription are skipped, not connected.

## Risks / open questions

- SSH channel multiplexing adds complexity; consider single-channel v1 before committing to full multiplexing.
- Strategy-pack cross-product growth; keep per-protocol recommended arms tight.

## Links

- [[ripdpi-android]]
- Epic - Subscription and profile import
- [ADR 0004: Protocol Support Policy](../../adr/0004-protocol-support-policy.md)
- Child issues: 3

## Work log

- 2026-06-05: SSH crate fully implemented (ripdpi-ssh, SshProfileScreen.kt, relay adapter in ripdpi-relay-tls-transports/src/ssh.rs, secrets redacted in Debug); Mieru crate is stubbed (connect() returns MieruError::Unimplemented, no real handshake); SSH has no ssh:// case in ProxyUriCodec.parse() or ProxyProfileUriEncoder.encode(); strategy-pack catalog.json contains no SSH or Mieru compatibility hints; AnyTLS crate and profile screen are complete.
- 2026-06-05: Epic re-audited; status STAYS `doing`. Child rollup: all 3 child tasks (SSH, Mieru, AnyTLS) are `doing`, none done/dropped. Source-verified ship-definition: ripdpi-ssh client.rs is 438 real lines + tests and wired into relay-core (transport_descriptor.rs:147 kind_id:"ssh", backend.rs RelayBackend::Ssh); ripdpi-mieru/src/client.rs connect() returns MieruError::Unimplemented (stub, no relay backend). Profile screens exist for all three (ui/screens/ssh|mieru|anytls). No ssh:// URI codec case exists in app/src/main (only a doc comment in ImportHandlerActivity.kt). strategy-packs/catalog.json has no ssh/mieru hints (grep -c = 0). Marked criteria [x] screens, [~] crates/supervisor/secrets, [ ] URI + strategy-hints.
- 2026-06-10: Corrected stale Mieru ship-definition text. The Mieru TCP carrier is no longer a stub — it is implemented (XChaCha20-Poly1305 time-rotated keys, open-session handshake, segment framing, in-tunnel SOCKS5) and wired into the relay via `MieruSessionFactory` / `RelayBackend::Mieru` (see the Mieru child task's third 2026-06-05 log entry). Still open across the epic: `ssh://`/`mieru://` URI round-trip parity for SSH, per-protocol strategy-pack hints, upstream/live-server interop vectors, and Mieru UDP carrier + multiplexing.
- 2026-06-11: Epic advance pass — **3 ship-definition criteria closed**, merged to `main` (3 commits, full gate battery green). (1) URI round-trip parity: first-class `ProxyProfile.Ssh` + RIPDPI-invented `ssh://` codec (`b87e0a85`), completing round-trip for all three protocols. (2) Per-protocol strategy-pack hints: `StrategyPackProtocolHint` modeled + bundled `catalog.json` ssh/mieru/anytls entries, load-bearing via `hintForProtocol` (`d9cb78a8`). (3) Secrets redacted in all surfaces: AnyTLS Rust `Debug` + Kotlin `toString` redaction (`f3e77f2`, `b87e0a85`). Also: AnyTLS fallback-SNI now explicitly rejected at import. **Status STAYS `doing`** (decision: merge verified subset, keep epic open). Documented deferrals: AnyTLS Mode-Editor inline fields (separate end-to-end editable-relay-kind feature), SSH connect-time host-key TOFU dialog (no pattern / editor doesn't connect), SSH editor-side persistence (all editors are uniformly preview-only by design), Mieru network-time source (no canonical workspace provider; matches shadowsocks wall-clock), Mieru UDP carrier + multiplexing (sanctioned gate), and live cross-interop vs `anytls-go`/`mita` (offline-infeasible). See each child's 2026-06-11 work-log entry.

- 2026-08-28: Verified implementation slice: `4d6f848bc` fixes SSH/AnyTLS/Mieru TCP interoperability and owned session teardown; `4fddd82ec` exposes and persists AnyTLS in the main Mode Editor; `d11c4c82c` activates imported Mieru profiles and redacts their credentials; `1fba87185` adds credential-free protected SSH host-key observation. Local evidence: 401 native tests, all nine separately executed pinned upstream cases, 354 Kotlin tests and `staticAnalysis`; none substitutes for Android or hosted CI. Integration candidate is isolated at `codex/extended-outbound-verified-20260828`. The SSH Connect editor remains outside this slice pending review of intentional screenshot changes and explicit fixture blessing. Mieru UDP remains unsupported and open; the SSH EncryptedFile storage criterion is reopened. Epic and children remain `doing`; historical deferral text is not a completion claim.

## Acceptance gaps on 2026-11-24

The SSH child is closed. Mieru TCP has upstream interoperability evidence.
The Mieru supervisor still rejects the UDP carrier with `MieruError::UdpUnsupported`.
Child `OUT-1793433244049580` owns the missing UDP carrier and its upstream
oracle. The upstream wire and session semantics, lossy delivery test, and
bounded supervisor stop under load remain necessary to close the epic.

## Remaining steps

- [ ] Complete upstream or live-server reference coverage for every remaining protocol implementation
- [ ] Verify bounded start and stop behavior for every protocol supervisor, including incomplete Mieru modes

## Spec changes on completion

Apply these to `docs/specs/` in the commit that finishes the task.

### `docs/specs/epic-extended-outbound-protocol-support.md`

##### Purpose

Define the observable completion contract for Epic - Extended outbound protocol support. > 2026-06-01 — scope reduced per ADR 0004. VMess, Trojan-Go, and Hysteria v1 are dropped from this epic and removed from the codebase — they were never-completed stubs that carried no traffic, and RIPDPI maintains support only for current/actual protocols. The remaining open backlog is SSH and Mieru only (not-yet-implemented compatibility work, explicitly not legacy). Their child tasks are deleted

##### ADDED Requirements

###### Requirement: REQ-EPC-1786264762917457-001 — Each protocol has a profile-edit screen with schema-backed validation. (SshProf…

The RIPDPI implementation MUST satisfy this portfolio criterion: Each protocol has a profile-edit screen with schema-backed validation. (SshProfileScreen.kt, MieruProfileScreen.kt, AnyTlsProfileScreen.kt under app/src/main/kotlin/com/poyka/ripdpi/ui/screens/.).

####### Scenario: Verify criterion 1

- **WHEN** the linked change is exercised under the conditions defined by the portfolio task
- **THEN** the observed result MUST demonstrate that Each protocol has a profile-edit screen with schema-backed validation. (SshProfileScreen.kt, MieruProfileScreen.kt, AnyTlsProfileScreen.kt under app/src/main/kotlin/com/poyka/ripdpi/ui/screens/.)

###### Requirement: REQ-EPC-1786264762917457-002 — Each protocol can be parsed from its standard URI scheme into a valid RIPDPI pr…

The RIPDPI implementation MUST satisfy this portfolio criterion: Each protocol can be parsed from its standard URI scheme into a valid RIPDPI profile and round-tripped back to URI. (anytls:// + mieru:// pre-existing; ssh:// added 2026-06-11 — first-class ProxyProfile.Ssh + parseSsh/encodeSsh round-trip incl. multi-line pri….

####### Scenario: Verify criterion 2

- **WHEN** the linked change is exercised under the conditions defined by the portfolio task
- **THEN** the observed result MUST demonstrate that Each protocol can be parsed from its standard URI scheme into a valid RIPDPI profile and round-tripped back to URI. (anytls:// + mieru:// pre-existing; ssh:// added 2026-06-11 — first-class ProxyProfile.Ssh + parseSsh/encodeSsh round-trip incl. multi-line pri…

###### Requirement: REQ-EPC-1786264762917457-003 — Strategy-pack metadata includes per-protocol compatibility hints (e.g. Trojan i…

The RIPDPI implementation MUST satisfy this portfolio criterion: Strategy-pack metadata includes per-protocol compatibility hints (e.g. Trojan inside xHTTP, SSH direct vs SSH-over-TLS). (StrategyPackProtocolHint + bundled catalog.json ssh/mieru/anytls entries, load-bearing via StrategyPackSnapshot.protocolHints / hintForPr….

####### Scenario: Verify criterion 3

- **WHEN** the linked change is exercised under the conditions defined by the portfolio task
- **THEN** the observed result MUST demonstrate that Strategy-pack metadata includes per-protocol compatibility hints (e.g. Trojan inside xHTTP, SSH direct vs SSH-over-TLS). (StrategyPackProtocolHint + bundled catalog.json ssh/mieru/anytls entries, load-bearing via StrategyPackSnapshot.protocolHints / hintForPr…

###### Requirement: REQ-EPC-1786264762917457-004 — Secrets (passwords, UUIDs, private keys) are redacted in logs, diagnostics, and…

The RIPDPI implementation MUST satisfy this portfolio criterion: Secrets (passwords, UUIDs, private keys) are redacted in logs, diagnostics, and crash reports, not only at export time. (SSH + Mieru redact in Debug (pre-existing); AnyTLS closed 2026-06-11 — Rust Debug for AnyTlsClientConfig masks password + root cert (commi….

####### Scenario: Verify criterion 4

- **WHEN** the linked change is exercised under the conditions defined by the portfolio task
- **THEN** the observed result MUST demonstrate that Secrets (passwords, UUIDs, private keys) are redacted in logs, diagnostics, and crash reports, not only at export time. (SSH + Mieru redact in Debug (pre-existing); AnyTLS closed 2026-06-11 — Rust Debug for AnyTlsClientConfig masks password + root cert (commi…

###### Requirement: REQ-EPC-1786264762917457-005 — Remaining protocols pass upstream interoperability oracles

Every remaining protocol implementation MUST pass an upstream reference vector or a live-server interoperability test before the epic can complete.

####### Scenario: Verify protocol interoperability

- **WHEN** each remaining protocol is exercised against its selected upstream oracle
- **THEN** the observable handshake and payload exchange MUST pass

###### Requirement: REQ-EPC-1786264762917457-006 — Protocol supervisors shut down cleanly

Every protocol supervisor MUST start and stop cleanly and join bounded handler work, including modes that remain incomplete elsewhere in the epic.

####### Scenario: Verify bounded supervisor lifecycle

- **WHEN** each protocol runtime is started and then asked to stop under load
- **THEN** its handlers MUST terminate within the documented bound without leaked work
