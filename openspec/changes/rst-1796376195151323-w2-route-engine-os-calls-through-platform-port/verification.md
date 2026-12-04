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
| REQ-W2PORT-OS-CALLS | RST-1796376238538206 | `check_structure_boundary.py --check` passes with `diagnostics`, `dpi`, `runtime`, and `tunnel` enforced (0 `platform-port` findings); adding `libc` to `ripdpi-desync-runtime` fails it | passed locally |
| REQ-W2PORT-SAME-BEHAVIOR | RST-1796376236311784 | Crate tests on Linux: the only failures also fail on `e0660fda04` in this container (no IPv6, raw-socket limits); `run-rust-cross-check.sh` for `aarch64-linux-android` and `armv7-linux-androideabi` passes. Device smoke run and Android port tests not run | partial |
