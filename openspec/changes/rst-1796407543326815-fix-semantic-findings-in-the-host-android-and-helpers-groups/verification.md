---
task_id: RST-1796407543326815
change: rst-1796407543326815-fix-semantic-findings-in-the-host-android-and-helpers-groups
commit_sha: null
local: required
local_evidence: "2026-12-05 on branch claude/w3-host-android-helpers-semantic: check_structure_semantic.py --check exit 0 with host, android, helpers enforced (fresh index); workspace clippy -D warnings exit 0; crate tests pass except two root-helper IPv6 tests that also fail on base 55083fbe08; Android cross-check 4 ABIs exit 0; nm -D Java_ symbol parity 19/19."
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
| REQ-W3HAH-ZERO | RST-1796407578535251 | Fresh index on base 55083fbe08: host 0/0/0, android 0/1/0 (`crate::session` 12 of 16), helpers 0/1/0 (`crate::handlers` 13 of 25). Fresh index after the series: host, android, helpers 0/0/0; `check_structure_semantic.py --check` exit 0 with all three enforced. Nightly semantic job not observed. | local pass; nightly pending |
| REQ-W3HAH-CONTRACTS | RST-1796407578026779 | `nm -D --defined-only` of the host `libripdpi_tunnel_android.so`: 19 `Java_*`/`JNI_OnLoad` symbols identical at base and after. `cargo test -p ripdpi-tunnel-android` 22/22 incl. in-JVM `jni_tests` and the exception-message contract fixture (fixture bytes unchanged). `jni-bridge-verifier`: no ABI change. `unsafe-code-auditor`: no critical/high/medium; descriptor closed once on every path. `check_native_architecture_contracts.py` 0 violations. `cargo test -p ripdpi-root-helper` 78 passed, 2 failed (`connected_ipv4_and_ipv6_tcp_and_udp_are_accepted_for_their_commands`, `packets_of_the_apps_own_flows_pass_the_check`: no IPv6 in the container; base 79 passed with the same 2 failing). Gradle JNI contract tests not run. | local pass; Gradle pending |
