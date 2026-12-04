---
task_id: RST-1796376283462360
change: rst-1796376283462360-w2-fix-semantic-findings-per-group
commit_sha: 0f6af0c0714a17e670c394956efbb5fed01d5f6d
local: passed
local_evidence: "Integrated trees at 0f6af0c071: workspace clippy with -D warnings, just ci-gates, check_structure_semantic.py --check with dev, host, protocols, relay, and wireguard enforced, the Android cross-check for 4 ABIs, and per-crate cargo tests; the only test failures need IPv6 or raw sockets and also fail on the base commit. Fresh Linux index of 0f6af0c071 in report mode: total 3/37/20, zero findings in the five enforced groups. scripts/tests/test_check_structure_semantic.py: 37 passed, 48 subtests. Not run: the IPv6-only tests in this container, the Gradle JNI tests, and device runs."
remote_ci: required
remote_ci_evidence: "Check runs for 0f6af0c071 at 2026-12-04 18:1x UTC: 20 success, 13 skipped, 20 in progress (among them rust-lint, rust-workspace-tests, rust-cross-check, rust-native-packaging, gradle-static-analysis, build-android-tests). Semantic structure gate is schedule-only, was skipped on push, and has not run on this commit."
device: not_applicable
device_evidence: No runtime behavior changes; the lane restructures code under the workspace tests.
artifact: required
artifact_evidence: "Local Android cross-check for 4 ABIs passed on the integrated tree. The CI rust-native-packaging jobs for 0f6af0c071 are still in progress."
deployment: not_applicable
deployment_evidence: No deployment is owned by this change.
---

# Verification

## Requirement evidence

| Requirement | Execution step | Evidence | Result |
|---|---|---|---|
| REQ-W2SEM-GROUPS | RST-1796376304765211 | check_structure_semantic.py --check passes with dev, host, protocols, relay, and wireguard enforced; every remaining finding is listed in one of the six wave-3 tasks; nightly semantic job has not run | pending |
| REQ-W2SEM-NO-HIDING | RST-1796376302994231 | test_check_structure_semantic.py covers a moved impl, a getter and setter pair, and a re-exported path (37 passed); lane review | passed |
