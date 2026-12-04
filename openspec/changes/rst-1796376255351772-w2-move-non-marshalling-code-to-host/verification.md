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
| REQ-W2HOST-THIN | RST-1796376278998118 | Thin-JNI gate in enforce mode for the android group: `check_structure_boundary.py --check` 0 findings with `native/rust/crates/android` enforced; workspace clippy, aarch64 and armv7 Android cross-check, and `just ci-gates` pass on the tree combined with W2-2b | pass |
| REQ-W2HOST-CONTRACT | RST-1796376277902360 | Rust golden contract tests of the moved crates pass; golden fixtures moved with identical bytes; the 75 `Java_*` and `JNI_OnLoad` exports and the thrown exception classes match `origin/main`. Pending: Gradle JNI contract tests and a device smoke run | partial |
