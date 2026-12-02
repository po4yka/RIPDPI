---
task_id: DGN-1796211158704779
change: preserve-android-probe-evidence
commit_sha: null
local: required
local_evidence: The combined tree passed 81 diagnostics tests, 9 app tests and the offline CI source gates.
remote_ci: required
remote_ci_evidence: Pending integration.
device: not_applicable
device_evidence: The changes interpret observations and export results in JVM code.
artifact: required
artifact_evidence: The regression tests check the suite result, DNS details and exported CSV row.
deployment: not_applicable
deployment_evidence: Repository change only.
---

# Verification

## Requirement evidence

| Requirement | Execution step | Evidence | Result |
|---|---|---|---|
| REQ-SUITE-TIMEOUT | DGN-1796211317604777 | A single 18 KiB stall was detected before the fix. Suite and domain reachability JVM tests pass after the fix. | Pass |
| REQ-BOOTSTRAP-ANSWERS | DGN-1796211319595638 | All 45 targeted core tests passed. They check mixed addresses, partial ASN results and suite aggregation. | Pass |
| REQ-SUBNET-CSV | DGN-1796211322295725 | The subnet tests check the actual sample size, ASN and separate counts, including three TLS failures and zero HTTPS responses. The app test checks the exported CSV header and row. | Pass |
