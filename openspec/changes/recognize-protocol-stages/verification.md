---
task_id: ENG-1796147172764309
change: recognize-protocol-stages
commit_sha: pending
local: passed
local_evidence: All 268 affected tests, Clippy, formatting, locked metadata, native contracts, source gates and independent review passed.
remote_ci: required
remote_ci_evidence: Hosted CI follows publication.
device: not_applicable
device_evidence: Protocol observations use native host tests with the socket and TUN backends.
artifact: not_applicable
artifact_evidence: No release artifact is requested.
deployment: not_applicable
deployment_evidence: No deployment is requested.
---

## Requirement evidence

| Requirement | Execution step | Evidence | Result |
|---|---|---|---|
| REQ-PROTO-STAGE-001 | ENG-1796147321081449 | Protocol fixtures, socket stream observations and TUN packets through Lua | passed |

Before implementation the socket regression returned `unknown` for a complete BitTorrent handshake split at byte 64. The five affected crates passed 268 tests, with no failures or ignored tests. Negative vectors cover truncation, unrelated XML, invalid discovery fields and malformed uTP extensions. Socket tests cover the features advertisement, the client STARTTLS request and the server proceed element across write boundaries. The TUN test observes the actual Lua payload labels on packets. The tests use local input; no server connection or user data is required.
