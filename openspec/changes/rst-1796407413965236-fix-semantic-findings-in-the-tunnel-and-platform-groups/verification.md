---
task_id: RST-1796407413965236
change: rst-1796407413965236-fix-semantic-findings-in-the-tunnel-and-platform-groups
commit_sha: null
local: required
local_evidence: null
remote_ci: required
remote_ci_evidence: null
device: not_applicable
device_evidence: No runtime behavior changes; the change restructures code under the workspace tests.
artifact: required
artifact_evidence: null
deployment: not_applicable
deployment_evidence: No deployment is owned by this change.
---

# Verification

## Requirement evidence

| Requirement | Execution step | Evidence | Result |
|---|---|---|---|
| REQ-W3TP-ZERO | RST-1796407442441887 | check_structure_semantic.py --check with tunnel and platform enforced, nightly semantic job | pending |
| REQ-W3TP-BEHAVIOR | RST-1796407441840214 | Workspace tests with the CI filter, udp_assoc tests with unchanged assertions | pending |
