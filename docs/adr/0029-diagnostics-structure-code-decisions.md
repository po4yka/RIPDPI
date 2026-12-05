# ADR 0029: diagnostics structure code decisions

> Status: Accepted. Decision date: 2026-12-05.

## Context

Wave 3 of epic `EPC-1796024149053262` (task `RST-1796407513903195`) fixed the semantic-gate shallow modules in the `diagnostics` group. Helpers left `ripdpi-diagnostics-contracts::util` for the crates that call them, and a test moved from an integration test into the module that now owns the outcome taxonomy. A comment that moved alone into a new or existing file has no rename source for the comment ratchet, so it cannot move with its code. This file keeps the reasons. Paths are under `native/rust/crates/diagnostics/`.

## Decisions

### ripdpi-diagnostics-runner/src/dns_answer_overlap.rs#DnsAnswerOverlap

`DnsAnswerOverlap::classify` compares the UDP and encrypted DNS answer sets. It tells legitimate anycast divergence (separate public addresses from the same CDN) apart from unexpected sinkhole or private addresses, including mixed answer sets that overlap.

- `Match`: the sets share an address, a /24 IPv4 prefix, or a /48 IPv6 prefix.
- `CompatibleDivergence`: the sets are disjoint, and both sides are plausibly public.
- `SinkholeSubstitution`: an address that only one side returned is a sinkhole or private address. This check runs first, so a public overlap does not hide an extra sinkhole answer.

### ripdpi-diagnostics-runner/src/dns_answer_overlap.rs#looks_like_sinkhole

An address is a sinkhole when it belongs to a bogon, sinkhole, or private range that cannot legitimately answer for a public domain. Text that does not parse as an address also counts as a sinkhole.

### ripdpi-diagnostics-contracts/src/types/target.rs#TcpTarget::is_valid_fat_header_authority

The check accepts an ASCII DNS name or an IP literal, with an optional nonzero TCP port, as the `Host` of a fat-header request. Request validation rejects a `hostHeader` that fails it, and the fat-header probe falls back to the target IP for such a value.

### ripdpi-monitor-engine/src/engine/report/outcome_policy.rs#retired_udp_timeout_transient_token_stays_inconclusive

The current engine no longer emits the `udp_timeout_transient` outcome. The taxonomy keeps it for persisted reports from older engines, and the test pins its conservative `Inconclusive` meaning.
