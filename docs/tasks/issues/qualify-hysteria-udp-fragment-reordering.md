---
id: TRN-1798698822952014
title: Qualify Hysteria UDP fragment reordering and packet-ID reuse
area: transport
priority: high
---

## Goal

Separate fragment loss caused by UDP reassembly or packet-ID reuse from filtering evidence, and ensure the native Hysteria path delivers intact large datagrams under controlled reordering. Treat packet-ID allocation changes as an interoperability-qualified improvement, not a new transport or DPI bypass.

## Evidence and scope

- [Upstream Hysteria PR #1773](https://github.com/apernet/hysteria/pull/1773), open on 2026-12-31, reports substantial large-datagram loss over a local jitter relay even with no intentional network loss. The proposed reference implementation maintains multiple partial messages and changes fragmented-message IDs from random to sequential. Its author also reports a residual mixed-payload risk with older random-ID senders. These are author-reported local results for an unmerged patch, not Russian mobile-network or TSPU evidence.
- The exact [v2.14.1 release source](https://github.com/HyNetworks/hysteria/blob/app/v2.14.1/core/internal/frag/frag.go) used by [vpn-deploy's runtime manifest](https://github.com/po4yka/ripdpi-vpn-deploy/blob/9987dae0f07aed06da0d85ab2c7893d99c53ee48/scripts/hysteria-runtimes.json) and the [v2.13.0 source](https://github.com/HyNetworks/hysteria/blob/app/v2.13.0/core/internal/frag/frag.go) pinned by RIPDPI's test peer both retain one partial packet and discard it when another ID arrives. This is a verified reference receiver limitation, not evidence that the deployed service currently loses packets. The proposed upstream wrap test emits ID zero for a fragmented packet, unlike the native sender's current nonzero convention; do not copy its allocator without checking both versions.
- RIPDPI main at [420d20a2](https://github.com/po4yka/RIPDPI/commit/420d20a2dda2c59f5dc681a6b46678db02c2560b) pins network 0.5.17, commit [5e959d98](https://github.com/po4yka/ripdpi-network/commit/5e959d985d76cc9775a4ab9d47f48379f468d31a). Its [native UDP implementation](https://github.com/po4yka/ripdpi-network/blob/5e959d985d76cc9775a4ab9d47f48379f468d31a/crates/protocols/ripdpi-hysteria2/src/udp.rs) already keys partials by session, packet ID and reply address, with 128 slots, a 30-second timeout and a 65,535-byte assembled payload cap. It does not share the upstream single-partial limitation. The sender draws a random nonzero ID for fragmented messages; unfragmented messages use zero. Existing receiver tests cover separate peers, expired ID reuse, changed fragment count, eviction and oversize rejection. The same-peer, same-ID, same-count, unexpired generation ambiguity remains: if only complementary fragments from two payloads arrive, the on-wire header cannot distinguish them. Do not claim the risk is eliminated for arbitrary legacy peers.
- The [owned Hysteria hopping peer](https://github.com/po4yka/RIPDPI/blob/420d20a2dda2c59f5dc681a6b46678db02c2560b/test-lab/acceptance/peers/hysteria_hopping.py) already exercises large fragmented payloads and checks every distinct payload hash. Its redirect forwards immediately without deliberately interleaving fragments. The generic routed-fault lab proves controlled reordering separately; it does not establish Hysteria payload integrity on that path.

## Acceptance criteria

- [ ] In the owning network repository, extend the existing UDP tests with interleaved distinct message IDs within one peer/session, concurrent sessions and peers, reverse fragment order, missing fragments, duplicate/conflicting fragments, detectable reused IDs and wraparound. Reproduce same-peer/same-ID/same-count stale-generation mixing in a deterministic fixture; explicitly record the undetectable complementary-fragment case as a wire limitation. The oracle compares complete independent payload identities, rejects detectable corrupt combinations, and does not confuse loss with delivery.
- [ ] Evaluate sequential nonzero allocation from a randomized starting point for outbound fragmented messages in the network source owner. Compare with the current random allocation over identical bounded reordering/loss workloads. Verify unfragmented ID zero, one ID per logical fragmented message, independence across session lifetimes, concurrent sends, wraparound past 65,535 without zero, and rate-dependent reuse risk relative to reassembly lifetime. Preserve the existing wire format, authentication and socket protection; adopt only if tests show improved behavior without new interoperability or resource regressions.
- [ ] Add an opt-in owned local conformance lane using the pinned independent Hysteria peer and an isolated relay or existing routed fault adapter. Verify the injected disorder actually reaches the tested path; test the current pinned v2.13.0 peer, separately checksum-verified v2.14.1 (server manifest pin), no impairment, deterministic reordering without intentional loss, then bounded loss plus reordering. Report reference-peer loss as a measured baseline, not a native receiver failure; a peer that loses packets cannot be accepted as a zero-loss baseline. Exercise below-MTU and fragmented payloads (including the existing large hopping payload), both directions, multiple simultaneous sessions, and Salamander coverage. Use known sequence identities and per-payload hashes to report sent, delivered, missing, duplicate, and corrupt outcomes separately; do not count malformed mixtures as delivered. Require cleanup and baseline recovery. Record exact peer/client versions, path settings and actual result; local evidence is not Android device or field acceptance.
- [ ] Preserve or tighten bounded receiver slots, byte caps, expiry, session separation and cleanup under incomplete traffic; record limitations if legacy random-ID peers can still deliver indistinguishable mixtures. Do not enlarge buffering or extend retention merely to improve loss counters.
- [ ] Keep implementation in `po4yka/ripdpi-network`, consume only its reviewed release through the normal submodule and lock update, and run relevant source, integration and independent peer gates before claiming completion. Evaluate an eventual stable upstream server release separately. No prerelease, server pin update, new field telemetry, credentials, external testing or deployment is authorized by this research task.

## Spec changes on completion

Apply these to `docs/specs/` in the commit that finishes the task.

### `docs/specs/hysteria-udp-fragment-integrity.md`

##### Purpose

Qualify Hysteria UDP reassembly and allocation behavior with bounded local evidence, preserving integrity and explicitly distinguishing local faults from filtering.

##### ADDED Requirements

###### Requirement: REQ-HYU-REORDER — Preserve distinct complete datagrams

The native path MUST reassemble independently identifiable complete messages despite interleaving, preserve session and reply-address separation, and enforce bounded partial state. Detectable inconsistent fragments MUST NOT be accepted as a successful intact payload. Residual ambiguity of legacy packet-ID reuse MUST remain explicit.

####### Scenario: Interleaved and incomplete messages

- **WHEN** owned fixtures interleave fragments from distinct logical messages, reorder fragments, omit fragments or present detectable conflicts
- **THEN** intact messages retain independent payload identities, incomplete or rejected outcomes are not counted as delivery, and buffering remains within the documented limits.

###### Requirement: REQ-HYU-EVIDENCE — Verify pinned peer behavior under controlled faults

Any reviewed allocation or reassembly change MUST demonstrate the exact wire-compatible behavior using the existing owned test-lab peer, with observed fault placement, independent payload identities, resource cleanup and limitations for mixed-version peers.

####### Scenario: Compare baseline and candidate

- **WHEN** the baseline and candidate run against the same pinned peer and bounded controlled path
- **THEN** results distinguish loss, duplicates, corruption and successful delivery, identify exact revisions, and do not imply a TSPU result, field performance gain or production acceptance.
