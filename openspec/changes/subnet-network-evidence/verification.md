---
task_id: DGN-1796216862766947
change: subnet-network-evidence
commit_sha: null
local: required
local_evidence: All 320 native engine library tests and all 76 targeted Android JVM tests passed. Android Lint and the offline CI gates passed.
remote_ci: required
remote_ci_evidence: Pending publication.
device: not_applicable
device_evidence: Local transport fixtures, native aggregation tests and Android unit tests cover the classifications and launch action.
artifact: required
artifact_evidence: The tested export preserves the first eight column positions, leaves whitelisted empty and appends the HTTP 2xx count.
deployment: not_applicable
deployment_evidence: Repository change only.
---

# Verification

## Requirement evidence

| Requirement | Execution step | Evidence | Result |
|---|---|---|---|
| REQ-SUBNET-NETWORK-EVIDENCE | DGN-1796216999796589 | A subnet with three TLS failures used to report whitelisted=true. One ASN with multiple control labels used to yield matrix_selective. The regression tests now pass, including canceled and incomplete measurements, alias handling and the explicit scan path selection. | Pass |
