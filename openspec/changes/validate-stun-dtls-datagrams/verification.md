---
task_id: RST-1796141890833128
change: validate-stun-dtls-datagrams
commit_sha: pending
local: passed
local_evidence: All 251 affected Rust tests passed. File formatting, the five-crate Clippy gate, locked Cargo metadata, task validation, strict OpenSpec validation, and just ci-gates passed.
remote_ci: required
remote_ci_evidence: Hosted CI runs after publication.
device: not_applicable
device_evidence: The classifier operates on byte slices with no platform calls. Host tests cover both IP families and the production socket and TUN consumers.
artifact: not_applicable
artifact_evidence: No distribution artifact changes are requested.
deployment: not_applicable
deployment_evidence: No deployment is requested.
---

## Requirement evidence

| Requirement | Execution step | Evidence | Result |
|---|---|---|---|
| REQ-UDP-001 | RST-1796141952627643 | Detector regression tests, socket Lua subtype tests and TUN protocol matching tests | passed |

Five regression tests failed with the initial implementation. The completed classifier suite includes the pinned upstream STUN request and DTLS client and server flights. Both IPv4 and IPv6 TUN paths reject the unconfirmed signatures. The socket Lua test checks an encrypted record whose first ciphertext byte resembles a ServerHello.

The affected-crate Clippy invocation used the repository's `--no-deps --all-targets -- -D warnings` gate. An additional run that linted transitive dependencies stopped at an existing disallowed `for_each` call in `ripdpi-proxy-config/src/convert.rs`. Independent review found no remaining issues.
