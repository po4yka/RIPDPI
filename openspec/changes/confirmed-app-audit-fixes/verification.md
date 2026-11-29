---
task_id: AND-1795939460486188
change: confirmed-app-audit-fixes
commit_sha:
local: required
local_evidence: Nine R8 mapping checker tests, an initial 74-test root helper suite, nine native TUN lifecycle tests, 339 JNI and diagnostics Rust tests, and managed Linux file-access smoke passed. Local Gradle runs reached dependency and checkout failures. Combined source checks and remaining owning regressions are required.
remote_ci: required
remote_ci_evidence: Required pull request and main checks are pending.
device: required
device_evidence: Android callback, socket, and lifecycle checks are pending.
artifact: required
artifact_evidence: The patched managed backend built for Android arm64. The release mapping and release JNI artifacts are pending.
deployment: not_applicable
deployment_evidence: This change does not deploy a service.
---

# Verification

| Requirement | Execution step | Evidence | Result |
|---|---|---|---|
| REQ-AUDIT-JNI | AND-1795939536674105 | Release mapping, native initialization, and strategy validation tests | pending |
| REQ-AUDIT-IMPORT | AND-1795939538552412 | Support patch and shared-provider policy tests | pending |
| REQ-AUDIT-PRIVACY | AND-1795939540199202 | Diagnostic share and reset regression tests | pending |
| REQ-AUDIT-LIFECYCLE | AND-1795939545353515 | Failed cleanup, readiness, and cancellation regression tests | pending |
| REQ-AUDIT-SOCKETS | AND-1795939549509473 | Peer admission and protected send regression tests | pending |
