---
task_id: DNS-1796201205147475
change: local-network-dns
commit_sha: null
local: passed
local_evidence: Six service tests and fourteen DNS screen tests passed. Native tests cover TCP and UDP routing, cancellation, and refusal to fall back to public DNS.
remote_ci: not_applicable
remote_ci_evidence: Local gates verify the change.
device: not_applicable
device_evidence: Real Wi-Fi hardware and LAN resolver acceptance are separate from host tests.
artifact: not_applicable
artifact_evidence: Source change.
deployment: not_applicable
deployment_evidence: The requested publication is a git push.
---

## Requirement evidence

| Requirement | Execution step | Evidence | Result |
|---|---|---|---|
| REQ-LOCAL-DNS | DNS-1796201428142596 | LocalNetworkDnsRulesTest, LocalDnsWifiIdentityTest, DnsSettingsScreenTest and runtime::state::local_names tests | Passed |
