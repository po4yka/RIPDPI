---
task_id: RST-1796376283462360
change: rst-1796376283462360-w2-fix-semantic-findings-per-group
commit_sha: b8546443f4989d752a3a36d475f4588ba569e6d2
local: passed
local_evidence: "Wave-3 integration of the dpi group (tree before the lint-allow cleanup in b8546443f4, which changes no module structure): check_structure_semantic.py --check passed with android, dev, diagnostics, helpers, host, platform, protocols, relay, tunnel, and wireguard enforced; fresh index total 0/12/0, the rest owned by RST-1796407335377565, RST-1796407446172123, and RST-1796407475082009. Earlier, Integrated trees at 0f6af0c071: workspace clippy with -D warnings, just ci-gates, check_structure_semantic.py --check with dev, host, protocols, relay, and wireguard enforced, the Android cross-check for 4 ABIs, and per-crate cargo tests; the only test failures need IPv6 or raw sockets and also fail on the base commit. Fresh Linux index of 0f6af0c071 in report mode: total 3/37/20, zero findings in the five enforced groups. scripts/tests/test_check_structure_semantic.py: 37 passed, 48 subtests. Not run: the IPv6-only tests in this container, the Gradle JNI tests, and device runs."
remote_ci: passed
remote_ci_evidence: "Owner decision (2026-12-05): close on local evidence without waiting for the schedule-only Semantic structure gate, which has not fired on main since the lane started. Check runs for b8546443f4: rust-lint, rust-workspace-test-shards 1/2 and 2/2, rust-cross-check, rust-native-packaging for 3 ABIs, rust-native-x86_64, rust-miri, rust-loom, gradle-static-analysis, and release-gates succeeded; the Semantic structure gate was skipped on push; Android APK builds and fuzz-nightly were still in progress."
device: not_applicable
device_evidence: No runtime behavior changes; the lane restructures code under the workspace tests.
artifact: passed
artifact_evidence: "Local Android cross-check for 4 ABIs passed on the wave-3 tree. CI rust-native-packaging for arm64-v8a, armeabi-v7a, and x86 and rust-native-x86_64 succeeded on b8546443f4."
deployment: not_applicable
deployment_evidence: No deployment is owned by this change.
---

# Verification

## Requirement evidence

| Requirement | Execution step | Evidence | Result |
|---|---|---|---|
| REQ-W2SEM-GROUPS | RST-1796376304765211 | check_structure_semantic.py --check passes with dev, host, protocols, relay, and wireguard enforced; every remaining finding is listed in one of the six wave-3 tasks; on the wave-3 tree --check passes with 10 groups enforced, total 0/12/0; the nightly job did not run, and the owner accepted local evidence | passed |
| REQ-W2SEM-NO-HIDING | RST-1796376302994231 | test_check_structure_semantic.py covers a moved impl, a getter and setter pair, and a re-exported path (37 passed); lane review | passed |
