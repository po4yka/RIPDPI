---
task_id: DGN-1796147865887665
change: compare-tls-addresses-and-names
commit_sha: pending
local: passed
local_evidence: Native tests, Clippy, 62 Android host tests, scoped lint and CI source gates passed. See the note about project-wide Detekt below.
remote_ci: required
remote_ci_evidence: Hosted CI follows publication.
device: required
device_evidence: Host Compose renders cover long names and IPv6 at 180 percent font scale and Arabic layout. An on-device run with two controlled endpoints is outstanding.
artifact: not_applicable
artifact_evidence: No release artifact is requested.
deployment: not_applicable
deployment_evidence: No deployment is requested.
---

## Requirement evidence

| Requirement | Execution step | Evidence | Result |
|---|---|---|---|
| REQ-TLS-MATRIX-001 | DGN-1796147978429317 | Native TLS, Android request, scope, export and UI checks | passed |

Six affected Rust crates passed 1014 tests with eight previously ignored. Local IPv4 and IPv6 TLS servers verified the SNI order and certificate rejection. A socket regression checks that an error before the first ClientHello write cannot support a name pattern. Address validation covers equivalent textual forms and NAT64. Clippy passed for all six crates.

The integrated Android run passed 47 diagnostics tests and 15 app tests. They cover both endpoint permissions, cancellation and incomplete evidence, redacted export, finalized history and the input and result cards. The app and both service lint variants passed. The three host renders cover input, large text and right-to-left display.

The project-wide Detekt check reports an existing LongMethod in `HostsSection.kt`. The TLS change does not edit that file. The diagnostics Detekt and formatting checks passed.
