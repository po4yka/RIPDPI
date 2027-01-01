---
id: VPN-1798785132424940
title: Qualify and bound opt-in nfqws2 resource consumption
area: vpn
priority: medium
---

## Goal

Prevent avoidable resource exhaustion in the optional root packet backend
without changing non-root behavior, file trust or owned firewall cleanup.

## Evidence

Upstream [zapret2 #406](https://github.com/bol-van/zapret2/issues/406) was
closed without a proposed fix. Independently checked our pinned vendored
source at 038c97e5819df10f8e8c22a2f1fffe57f2f7379b:
`native/zapret2/upstream/nfq2/conntrack.c` allocates a connection and two
Lua registry references, purges by timeout/cutoff but has no explicit
entry cap; `pools.c` has dynamic IP and host-failure pools;
`gzip.c:z_readfile` grows an output buffer without a decoded-size limit.
The per-flow delayed-packet queue is already bounded. The Android root
helper validates the selected plain or compressed file and restricts
paths to the private app directory; it drops the backend to app UID.
The upstream router installer, list update scripts and blockcheck2
shell paths in #405/#407/#408 are not this APK runtime. This establishes
potential resource growth, not a remotely exploitable incident or a
failure measured on a device.

## Acceptance criteria

- [ ] Measure the checksum-pinned host backend in disposable isolated
  fixtures, with configured small limits or bounded synthetic loads:
  quantify connection/IP/host-failure entries, Lua refs, queue bytes and
  decompressed input size. Do not send traffic to real networks.
- [ ] Prove whether the actual managed entry points can exhaust a
  documented memory budget under ordinary high-churn workloads or
  oversized private inputs. Add a regression for any confirmed missing
  bound; preserve expiry, active-flow isolation and cleanup.
- [ ] If needed, implement a reviewed minimal owning patch or supervisor
  bound, with defined admission/expiry/eviction behavior and a bounded
  decoded-size rejection before excessive allocation. Keep vendor source
  and patch provenance locked; never modify upstream bytes silently.
- [ ] Saturation or backend exit releases owned resources or retains
  visible cleanup debt; retain the existing NFQUEUE bypass policy and
  explicit backend-failure reporting, with no silent alternate sender
  or weakening of protection.
- [ ] Normal trusted scripts, small compressed inputs, source-lock and
  host smoke gates pass. Extended root mode stays opt-in and the Play
  and non-root paths remain unchanged; authorized device testing is
  separate from this host qualification.

## Spec changes on completion

If an observable bound or failure behavior changes, update
nfqws2-session-ownership and the relevant root-runtime spec with tested
requirements and scenarios.
