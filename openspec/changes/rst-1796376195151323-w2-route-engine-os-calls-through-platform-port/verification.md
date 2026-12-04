---
task_id: RST-1796376195151323
change: rst-1796376195151323-w2-route-engine-os-calls-through-platform-port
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
| REQ-W2PORT-OS-CALLS | RST-1796376238538206 | Platform-port gate in enforce mode for the four groups | pending |
| REQ-W2PORT-SAME-BEHAVIOR | RST-1796376236311784 | Port tests on Linux and Android, crate tests of each migrated crate, device smoke run | pending |
