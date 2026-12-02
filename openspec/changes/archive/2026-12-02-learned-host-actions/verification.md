---
task_id: PRX-1796209133322311
change: learned-host-actions
commit_sha: 9a62af3faf0571e8a71f667d5fb7fc8ae4fe4b57
local: passed
local_evidence: 675 Rust library tests, strict Clippy for seven crates, ten Android unit tests, app and both service variant lint tasks, just ci-gates and the arm64 JNI symbol check passed. The separate staticAnalysis task stopped at eight unchanged service resource imports in verifyAppEngineBoundary.
remote_ci: not_applicable
remote_ci_evidence: Local gates cover the requested change.
device: passed
device_evidence: LearnedHostBridgeInstrumentedTest passed on API 37 arm64. It checked live and offline removal, durability after shutdown, scope isolation and stale selection.
artifact: not_applicable
artifact_evidence: Source change.
deployment: not_applicable
deployment_evidence: The requested publication is a git push.
---

## Requirement evidence

| Requirement | Execution step | Evidence | Result |
|---|---|---|---|
| REQ-LEARNED-HOST | PRX-1796209189746137 | Real TLS 1.3 origin, network continuity and stale-result tests, settings tests and Android JNI restart test | Passed |
