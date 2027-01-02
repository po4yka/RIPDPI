---
id: TRN-1798871527687379
title: Qualify Hysteria graceful peer-close and UDP carrier recovery
area: transport
priority: high
---

## Goal

Recover new Hysteria UDP associations after an authenticated relay closes its carrier, without requiring a preceding TCP request or an explicit app restart. Distinguish peer restart and local carrier errors from destination or network-filtering evidence.

## Evidence

- [Hysteria app/v2.14.2](https://github.com/HyNetworks/hysteria/releases/tag/app/v2.14.2), published 2027-01-02, includes [server shutdown notification #1760](https://github.com/HyNetworks/hysteria/pull/1760) (merged 2027-01-01). The reference server now sends QUIC CONNECTION_CLOSE before destroying the transport; the upstream author's Windows test observes the next TCP read ending rather than hitting a two-second deadline. That is a reference implementation regression result, not Android or a production restart measurement.
- RIPDPI main [d9d565c3](https://github.com/po4yka/RIPDPI/commit/d9d565c35d4054a5ff309743e0d7c52e879a4827) pins network [5e959d98](https://github.com/po4yka/ripdpi-network/commit/5e959d985d76cc9775a4ab9d47f48379f468d31a). In the pinned [Hysteria client](https://github.com/po4yka/ripdpi-network/blob/5e959d985d76cc9775a4ab9d47f48379f468d31a/crates/protocols/ripdpi-hysteria2/src/connect.rs) `udp_session()` checks UDP support and the stored datagram-size limit, but does not check known connection closure; it can construct an association before a first send or receive detects failure. Its [relay adapter](https://github.com/po4yka/ripdpi-network/blob/5e959d985d76cc9775a4ab9d47f48379f468d31a/crates/relay/ripdpi-relay-core/src/protocols/hysteria2.rs) leaves the `RelaySession::is_closed` default false. The [pool](https://github.com/po4yka/ripdpi-network/blob/5e959d985d76cc9775a4ab9d47f48379f468d31a/crates/relay/ripdpi-relay-mux/src/state.rs) already evicts carriers that report closed; its one-retry path applies to an unsuccessful open, not an association that opens successfully and fails on a later send. The [TUIC adapter](https://github.com/po4yka/ripdpi-network/blob/5e959d985d76cc9775a4ab9d47f48379f468d31a/crates/relay/ripdpi-relay-core/src/protocols/tuic.rs) provides a precedent.
- Existing Hysteria [UDP tests](https://github.com/po4yka/ripdpi-network/blob/5e959d985d76cc9775a4ab9d47f48379f468d31a/crates/protocols/ripdpi-hysteria2/src/udp.rs) verify that an established association reports end after peer closure. The Android transport acceptance spec covers peer loss, TCP reserve, and an explicit Hysteria restart; neither proves a new UDP-only lease on the same native pool recovers automatically. This is a source-derived missing guard to reproduce, not a demonstrated device incident.

## Acceptance criteria

- [ ] Reproduce at the exact pinned owning network source with an owned loopback peer: authenticate, open and exchange distinct TCP/UDP payloads, observe an actual authenticated close, restart the peer, then request a new UDP association without intervening TCP. Test an idle cached carrier and one with old leases still held. Report whether the existing path admits a known-closed carrier and whether fresh authenticated traffic returns. The existing association may end; do not replay accepted traffic.
- [ ] If reproduced, adapt the smallest owning Hysteria client/relay hook to report a known closed carrier before cache reuse and reject an open that races with closure. Use the existing bounded pool semantics; demonstrate that old lease release cannot evict a replacement and one stale-open retry is the upper bound. Preserve target refusal and UDP-disabled peer handling, authenticated trust, deadlines, cancellation, socket protection, and no direct fallback.
- [ ] Test baseline pinned Hysteria `app/v2.13.0` and separately checksum-verified stable `app/v2.14.2` in the opt-in independent peer lane. Distinguish a delivered graceful close from silent loss, unavailable peer and lost close signal; a silent or unreachable peer must not be called recovered. Keep the baseline pin unchanged until separately qualified. Record exact revisions, timings and distinct payload receipts, not just successful connection construction. A peer refusal or local carrier failure must not masquerade as a destination/TSPU error. No new field telemetry or live service access.
- [ ] Run the owning network crate/pool regression gates and the independent local peer gate; consume a reviewed network release through the ordinary submodule and lock update only after source acceptance. Authorize any real Android device scope separately; no server pin update or production deployment follows from this task.

## Spec changes on completion

Apply these to `docs/specs/` in the commit that finishes the task, if the behavior change is proved.

### `docs/specs/hysteria-peer-close-recovery.md`

##### Purpose

Qualify Hysteria carrier closure and new-association recovery without replay or loss misattribution.

##### ADDED Requirements

###### Requirement: REQ-HY-CLOSE — Do not reuse a known closed carrier

A Hysteria cached carrier known closed MUST NOT admit a new UDP or TCP lease as successful. Recovery MUST retain the shared pool's bounded retry and lifecycle accounting, and MUST NOT silently re-send accepted payloads or bypass the configured relay.

####### Scenario: Authenticated close and replacement

- **WHEN** an owned peer closes an established carrier and then becomes available, followed by a new UDP-only lease while old leases may still exist
- **THEN** the lease cannot reuse the known dead carrier, only a fresh authenticated carrier may deliver the next independent payload, and late old-lease cleanup cannot retire the replacement.

###### Requirement: REQ-HY-CLOSE-EVIDENCE — Distinguish closure from filtering

An observed peer close or failed local carrier MUST NOT be classified as proof of filtering or a remote target refusal. A recovery result MUST include an independent post-restart receipt; unknown or silent loss remains unproven.

####### Scenario: Graceful close versus silent loss

- **WHEN** an owned test presents a confirmed close, then separately silent loss and an unavailable peer
- **THEN** evidence identifies the exact peer/client versions and failure outcome, proves successful authenticated traffic only after it actually arrives, and preserves existing failure semantics.
