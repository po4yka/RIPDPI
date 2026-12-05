---
task_id: RST-1796407446172123
change: rst-1796407446172123-fix-semantic-findings-in-dpi-configuration-and-desync-runtime
commit_sha: null
local: required
local_evidence: "Linux, branch claude/w3-dpi-semantic-2: fresh index on b8546443f4 dpi 0/1/0 (ripdpi-config crate::model shallow, 53 of 100 shown); after the payload-projection redesign dpi 0/0/0 and check_structure_semantic.py --check passes with native/rust/crates/dpi enforced (crate::model shows 48 of 97); workspace clippy -D warnings clean; ripdpi-config, ripdpi-desync, ripdpi-proxy-config, ripdpi-android-proxy-adapter tests pass; ripdpi-desync-runtime passes except 4 IPv6 errno-97 tests that also fail on base; check_structure, check_structure_boundary, just ci-gates, and the 4-ABI Android cross-check pass; API snapshot changed only for ripdpi-config: the four payload getters removed, TcpFlagOverrides::disabled and TcpFakeOrdering::before_each_duplicate made crate-private, TcpChainStep::common added; no fixture bytes changed"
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
| REQ-W3DPI-ZERO | RST-1796407472840640 | Fresh index on the branch: dpi 0/0/0; `check_structure_semantic.py --check` passes with `native/rust/crates/dpi` enforced; ADR 0034 records the payload-projection redesign | pass |
| REQ-W3DPI-BEHAVIOR | RST-1796407472840640 | ripdpi-config 199+2 tests pass unchanged in count; no golden or contract fixture changed; API snapshot refreshed for the moved filter entry and payload-field rules | pass |
