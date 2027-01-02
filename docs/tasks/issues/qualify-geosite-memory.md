---
id: RST-1798871527725903
title: Measure and qualify bounded GeoSite lookup memory
area: rust-native
priority: medium
---

## Goal

Measure whether the native GeoSite loader and lookup hot path can use substantially less peak and retained memory for large rule sets, without altering routing decisions, source trust or snapshot safety. Start with evidence from our actual Rust loader; do not port a prototype or claim a performance gain before measurement.

## Evidence

A new [read-only GeoSite prototype](https://github.com/LibertazX/xray-geosite-readonly/tree/74cfd9467e65eb2905fe22a74afce0c9293bd1af) (MIT, 2027-01-02, Xray v26.12.31 Go overlay) was shared in [upstream #7647](https://github.com/XTLS/Xray-core/issues/7647). The author's Linux amd64 NVMe benchmarks report peak/live Go heap of 148.97/43.25 MiB to 1.89/1.83 MiB for 1.8M ordered rules, 151.48/42.77 to 5.66/5.66 MiB for 1.78M unordered rules, and 8.08M parity checks without a reported difference. The technique uses a read-only file, a sparse index for ordered data and bounded approximate prefilters followed by exact verification for unordered data. Cold p99 is 109/247 microseconds in those two cases; larger unordered categories saturate the fixed matrix, and tiny categories cost more than in-memory indexes. The prototype is not merged upstream, has unresolved I/O error and generation/FD ownership questions, and does not measure Android or iOS real process memory.

The exact [ripdpi-geo source](https://github.com/po4yka/ripdpi-network/blob/5e959d985d76cc9775a4ab9d47f48379f468d31a/crates/runtime/ripdpi-geo/src/lib.rs) consumed by RIPDPI main [d9d565c3](https://github.com/po4yka/RIPDPI/commit/d9d565c35d4054a5ff309743e0d7c52e879a4827) already supports both protobuf and sing-box geosite formats. It copies input into an [anonymous read-only snapshot](https://github.com/po4yka/ripdpi-network/blob/5e959d985d76cc9775a4ab9d47f48379f468d31a/crates/runtime/ripdpi-geo/src/mapped_file.rs), parses all category rules into owned vectors and scans non-regex rules linearly. `ArcSwap` publishes a generation only after successful parse and preserves old readers; `geosite_match` distinguishes unavailable/missing category from nonmatch, and `geosite_category` returns ordered rules. This is a genuine candidate for measurement under Android memory pressure, but the Xray Go heap result is not directly transferable. The snapshot deliberately tolerates overwrite/truncate of the source, so the prototype's atomic-rename-only assumption cannot be silently adopted.

## Acceptance criteria

- [ ] Profile exact current Rust source first with offline, checksum-recorded synthetic and legally usable representative local databases, covering small and multi-million-rule categories, both supported file formats, exact/full, suffix/apex, leading-dot subdomain, plain/keyword, regex and mixed categories. Measure peak/retained process memory, load and reload overlap, cold and warm lookup latency (p50/p95/p99), concurrent reads, misses and `geosite_category` materialization; record inputs, version, architecture and limitations. Do not fetch remote user targets or use real DNS traffic.
- [ ] If baseline measurements justify change, compare the simplest safe compact/indexed representation first (including small-category baseline). Evaluate a bounded read-only sparse/indexed option only if it gives a material memory win without unacceptable cold-read or CPU regression; any prefilter candidate must be independently verified against exact source rules. No unbounded heap fallback on I/O or budget exhaustion. Set quantitative budgets and a go/no-go criterion from the measured baseline; if no useful gain, close as negative evidence rather than integrate complexity.
- [ ] Prove parity against the existing matcher and independent fixtures for both formats, case handling, trailing dot, suffix boundaries, duplicate categories/rules, invalid and unsupported records, regex compilation, rule ordering/materialization and missing/out-of-budget error behavior. Retain tri-state availability: an I/O or validation failure must not silently become a rule miss. The current parser's actual attribute semantics are the baseline; do not add Xray-only features or assume the formats are interchangeable.
- [ ] Preserve immutable-generation semantics under rename, in-place overwrite, truncation, concurrent reload, cancellation, invalid replacement and old readers. Keep `#![forbid(unsafe_code)]`; no direct mmap of a mutable source, new on-disk index, data format migration or weakening of validation merely to reduce memory. Any read-only file-backed variant needs a demonstrated stable snapshot ownership and bounded FD/cache/scratch budgets, including old generations. Preserve prior valid data on failed reload.
- [ ] Verify the owning `ripdpi-geo` source and dependent split-DNS/runtime-policy gates; if candidate passes, run an authorized local Android memory/latency comparison (process PSS/RSS, not only allocator heap) on comparable artifacts before claiming device benefit. Adoption uses a reviewed network release and normal submodule/lock update; libXray/provider qualification remains separate. Do not copy upstream code without license/provenance review and do not add a service, remote telemetry, deployment or external test requirement.

## Spec changes on completion

If the measurements justify a behavior change, apply these to `docs/specs/` in the finishing commit.

### `docs/specs/geosite-lookup-resource-bounds.md`

##### Purpose

Preserve exact offline rule decisions and immutable database snapshots while qualifying bounded resource use.

##### ADDED Requirements

###### Requirement: REQ-GEO-BOUNDS — Preserve exact rules and explicit availability

Any optimized GeoSite representation MUST preserve the two supported native formats, existing matching and enumeration semantics, explicit unavailable/invalid state, and documented memory/latency budgets. Approximate indexing MAY reject candidates only when exact parity is demonstrated; a candidate hit MUST be verified against the selected generation.

####### Scenario: Mixed rules and unavailable data

- **WHEN** identical verified rules are queried across the baseline and candidate for exact, suffix, plain, regex, nonmatches and malformed/unavailable inputs
- **THEN** both report equivalent decisions and availability, without an approximate match or silent error-to-miss conversion.

###### Requirement: REQ-GEO-SNAPSHOT — Retain a stable validated generation

An active generation MUST remain internally consistent while source files are replaced or edited, a reload fails or concurrent readers retain the old generation. Memory, file descriptors and temporary working state MUST stay within measured budgets.

####### Scenario: Replacement and interrupted reload

- **WHEN** readers query a valid generation while another load encounters an incomplete source, rename, or failed validation
- **THEN** readers retain the coherent prior generation, failures remain observable, and no unsafe aliasing or unbounded fallback follows.
