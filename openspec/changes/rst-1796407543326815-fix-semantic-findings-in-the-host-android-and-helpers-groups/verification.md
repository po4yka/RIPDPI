---
task_id: RST-1796407543326815
change: rst-1796407543326815-fix-semantic-findings-in-the-host-android-and-helpers-groups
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
| REQ-W3HAH-ZERO | RST-1796407578535251 | check_structure_semantic.py --check with host, android, and helpers enforced, nightly semantic job | pending |
| REQ-W3HAH-CONTRACTS | RST-1796407578026779 | Gradle JNI contract tests, golden contracts, unsafe-code-auditor review of the root-helper series | pending |
