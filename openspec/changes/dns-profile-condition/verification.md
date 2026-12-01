---
task_id: ENG-1796146745181240
change: dns-profile-condition
commit_sha: pending
local: passed
local_evidence: All 217 affected tests, Clippy, formatting, locked metadata, native architecture contracts, source gates and independent review passed.
remote_ci: required
remote_ci_evidence: Hosted validation follows publication.
device: not_applicable
device_evidence: Host packet and socket tests cover the changed native logic.
artifact: not_applicable
artifact_evidence: No release artifact is requested.
deployment: not_applicable
deployment_evidence: No deployment is requested.
---

## Requirement evidence

| Requirement | Execution step | Evidence | Result |
|---|---|---|---|
| REQ-DNS-MATCH-001 | ENG-1796146787689900 | TOML schema test, socket plans and TUN packets with YAML profiles | passed |

Before the change the TUN regression failed when loading a profile with `proto: [dns]`. The four affected crate suites passed 217 tests with no failures or ignored tests. They cover DNS queries and responses on both transports, a split socket stream header, TUN control packets, mDNS datagrams, malformed headers and unrelated ports. The existing TCP selector and QUIC tests also passed.
