---
task_id: DAT-1796190394782303
change: exact-host-pack-import
commit_sha: null
local: passed
local_evidence: Four Kotlin regression assertions failed before the change. After the fix, 114 catalog, service and app tests, 78 Python tests and 71 native parser tests passed. Android lint, staticAnalysis and just ci-gates passed.
remote_ci: not_applicable
remote_ci_evidence: Local verification covers the requested change.
device: not_applicable
device_evidence: The change uses the existing profile editor and native matcher.
artifact: not_applicable
artifact_evidence: This change updates the checked-in source catalog.
deployment: not_applicable
deployment_evidence: The user requested a source commit.
---

## Requirement evidence

| Requirement | Execution step | Evidence | Result |
|---|---|---|---|
| REQ-HOST-PACK-SCOPE | DAT-1796190454139493 | Generator, catalog, repository and matcher tests | Passed |
