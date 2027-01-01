---
id: TRN-1798785132386953
title: Qualify libXray v26.12.31 and migrate owned runtime patches
area: transport
priority: high
---

## Goal

Decide whether the next stable paired libXray/Xray release can replace the
current v26.11.9 provider without weakening Android socket protection,
managed runtime ownership, or the authenticated local UDP contract.

## Evidence

The [libXray v26.12.31 release](https://github.com/XTLS/libXray/releases/tag/v26.12.31)
pairs Xray core
`v1.260327.1-0.20261231044821-b1ed35bdafa1` with Go 1.27.5. The
official Android zip SHA-256
`df683072476742bb16b1849dac2134f37ac4ace97fa4d53d18c60577f086bc0d`
was verified against the release API. All four unmodified upstream AAR ELF
libraries contain that Xray module, Pion DTLS 3.1.16, STUN 3.1.7 and
gRPC 1.86.0. The upstream archive is not RIPDPI's patched artifact. Current
v26.11.9 source selects DTLS 3.1.15; neither manifest alone proves the
shipping build. The standalone Xray v26.12.31 Linux binaries still embed
DTLS 3.1.5; do not conflate these build paths.

The new core includes the [HTTP/2 queue and retired-connection fix](https://github.com/XTLS/Xray-core/pull/7821)
and [custom WebSocket implementation](https://github.com/XTLS/Xray-core/pull/7835).
It also replaces classic Sudoku with an incompatible tsudoku mask
([#7531](https://github.com/XTLS/Xray-core/pull/7531)). This is a
qualification opportunity, not field evidence of improved TSPU evasion.

The producer-equivalent dry-run `git apply --unidiff-zero --check`
passes on both clean current tag sources but fails on candidate sources
for both current platform patch files: `libxray-managed-runtime.patch`
at xray/xray.go and `xray-core-protect-errors.patch` at multiple core,
SOCKS and dialer hunks, including removed UDP dispatcher and pipe paths.
Do not drop failed hunks or use the official unpatched AAR.

## Acceptance criteria

- [ ] Verify exact upstream commits, module sums, compiler and dependency
  advisories, and produce a reviewable migration for all owned patches,
  including the pinned STUN Android dialer and gRPC trailer-prefix check.
  Retire a patch only with equivalent upstream source and regression evidence.
- [ ] Rebuild all four ABIs through the stable owner-controlled producer; the
  manifest, actual ELF build metadata, Java API, 16 KiB alignment, byte
  budget, checksums and license notices satisfy verify-libxray-artifacts.
- [ ] Owned host Go tests and real Android managed VPN acceptance preserve
  fail-closed protect, DNS resets, start/stop/replacement and cleanup
  ownership, RUF1 nonce, endpoint and authority bounds and ordinary SOCKS.
- [ ] Compare exact current and candidate builds with owned REALITY/XHTTP
  peers: authenticate, transfer both directions and recover retained
  clients after a peer restart; report cancellations separately from
  network faults. Negative TLS/identity controls remain failures.
- [ ] Test classic Sudoku and tsudoku capability mismatches against exact
  peer versions; no silent alias, automatic enablement or incompatible
  export. Keep a reviewed stable rollback artifact. No field or live
  deployment claim follows from these local tests.

## Spec changes on completion

Update xray-native-api-migration, run-xray-as-managed-vpn-relay-runtime,
and the provider regression matrix only for behavior actually proved by
the implementation. Qualifying a source tag does not alter native Rust
relay transport semantics.
