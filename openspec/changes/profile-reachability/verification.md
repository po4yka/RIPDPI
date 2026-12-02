---
task_id: PRX-1796223116161086
change: profile-reachability
commit_sha: 249cb468046322bce347e2b7127595537a4a3023
local: blocked
local_evidence: The feature checks passed. The repository staticAnalysis gate still reports existing findings. See the checks below.
remote_ci: required
remote_ci_evidence: null
device: passed
device_evidence: The arm64 API 37 emulator ran explainsCommandLineReachabilityWithoutStartingEitherEngine with the Android JNI library.
artifact: not_applicable
artifact_evidence: The deliverable is a source change on main.
deployment: not_applicable
deployment_evidence: The editors run on the device.
---

## Requirement evidence

| Requirement | Execution step | Evidence | Result |
|---|---|---|---|
| REQ-REACH-001 | PRX-1796223278270099 | Ordered profiles, retry groups, corrected drafts, backup preview and JNI checks | passed |

## Checks

- The native configuration suite passed 201 tests. The arm64 build exports the JNI symbols in the checked-in baseline.
- The service analyzer passed four test methods. They cover ordering, numbered profiles, templates, unknown options and import size limits.
- The backup suite passed 17 tests. It checks when an imported command is active and keeps the command out of the preview's diagnostic text.
- The editor suite passed 38 tests. Its draft test verifies the warning, saves the command and moves the catch-all to the end. The rendered warning fits below the field.
- The emulator ran the compiled Android test method with the real JNI library. It checked both selectors and a corrected native command. It did not start a proxy.
- The offline source gates passed, including the native budgets, API snapshots, locale parity and translation export.
- `staticAnalysis` reports service resource imports under `verifyAppEngineBoundary` and Detekt findings in seven existing service files. The feature does not change those files. The engine Detekt gate passed.
