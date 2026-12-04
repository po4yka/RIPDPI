---
task_id: RST-1796407513903195
change: rst-1796407513903195-fix-semantic-findings-in-the-diagnostics-group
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
| REQ-W3DGN-ZERO | RST-1796407541526417 | check_structure_semantic.py --check with diagnostics enforced, nightly semantic job | pending |
| REQ-W3DGN-WIRE | RST-1796407540032336 | Golden contract tests pass without a bless | pending |
