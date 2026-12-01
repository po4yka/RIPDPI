---
task_id: DGN-1796145643744456
change: blockcheck-all-target-profiles
commit_sha: pending
local: passed
local_evidence: 24 behavior and UI tests, three screenshot comparisons, Android lint, ktlint, source gates and independent code review passed.
remote_ci: required
remote_ci_evidence: Hosted CI runs after publication.
device: not_applicable
device_evidence: This report reads existing observations and uses host Compose and JVM tests.
artifact: not_applicable
artifact_evidence: No release artifact is requested.
deployment: not_applicable
deployment_evidence: No deployment is requested.
---

## Requirement evidence

| Requirement | Execution step | Evidence | Result |
|---|---|---|---|
| REQ-BLOCKCHECK-COVERAGE-001 | DGN-1796145690127092 | Blockcheck input, target intersection, cancellation, JSON and Compose tests | passed |

The 24 Blockcheck and readability tests passed. They cover duplicate observations, mixed outcomes, DNS tampering, unknown or missing targets, target edits and cancellation before and after a result. The Russian Compose test renders the report at 320 dp and twice the default font size and checks that the text fits. The three Blockcheck Roborazzi comparisons passed.

The ten locale resource sets and translation export passed the source checks. The native data plane and probe methods do not change. A device network scan is outside the evidence for this presentation change.
