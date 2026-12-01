---
task_id: ENG-1796144071009340
change: reassemble-quic-clienthello
commit_sha: pending
local: passed
local_evidence: The nine affected Rust packages passed 1982 tests. The suites ignored 13 existing interoperability, load and soak tests. Formatting, Clippy, locked metadata, native architecture contracts, source gates and independent review passed.
remote_ci: required
remote_ci_evidence: Hosted CI runs after publication.
device: not_applicable
device_evidence: The changed packet and UDP paths have host tests. The change uses no new Android platform API.
artifact: not_applicable
artifact_evidence: No distribution artifact is requested.
deployment: not_applicable
deployment_evidence: No deployment is requested.
---

## Requirement evidence

| Requirement | Execution step | Evidence | Result |
|---|---|---|---|
| REQ-QUIC-OBS-001 | ENG-1796144333137312 | Authenticated v1/v2 packet vectors, SOCKS5 loopback routing and replay, TUN egress and association metadata | passed |

The TUN regression first failed on the completing datagram with the original parser. The final tests cover three 1200-byte datagrams, changed connection IDs, packet number rollover, retries, missing and conflicting bytes, and shared memory limits. The SOCKS5 test checks the original byte sequence and source port, version and cache settings, and replay to another upstream endpoint.

One intermediate run failed the existing TCP reset route-advancement test. The same test passed on its own and in the final full run. An additional Miri run of the shared-budget test stopped in the macOS ARM implementation of `ring` at the unsupported `sysctlbyname` call. The native concurrent test passed.
