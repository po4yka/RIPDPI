---
task_id: PRX-1796207109047618
change: silent-target-retries
commit_sha: null
local: required
local_evidence: Pending native retry and scope tests.
remote_ci: not_applicable
remote_ci_evidence: The native runtime policy can be verified locally.
device: not_applicable
device_evidence: Native test traffic and a controlled clock exercise the retry policy independently of Android.
artifact: not_applicable
artifact_evidence: Source change.
deployment: not_applicable
deployment_evidence: The requested publication is a git push.
---

## Requirement evidence

| Requirement | Execution step | Evidence | Result |
|---|---|---|---|
| REQ-SILENT-TARGET | PRX-1796207153730136 | Native timeout, retry, scope and recovery tests | Pending |
