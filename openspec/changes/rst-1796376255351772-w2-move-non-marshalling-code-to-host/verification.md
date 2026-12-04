---
task_id: RST-1796376255351772
change: rst-1796376255351772-w2-move-non-marshalling-code-to-host
commit_sha: null
local: required
local_evidence: null
remote_ci: required
remote_ci_evidence: null
device: required
device_evidence: null
artifact: required
artifact_evidence: null
deployment: not_applicable
deployment_evidence: No deployment is owned by this change.
---

# Verification

## Requirement evidence

| Requirement | Execution step | Evidence | Result |
|---|---|---|---|
| REQ-W2HOST-THIN | RST-1796376278998118 | Thin-JNI gate in enforce mode for the android group | pending |
| REQ-W2HOST-CONTRACT | RST-1796376277902360 | JNI contract tests, golden contracts without new fixtures, device smoke run | pending |
