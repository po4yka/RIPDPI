---
task_id: RST-1796407475082009
change: rst-1796407475082009-narrow-foundation-and-dns-shared-apis-for-the-semantic-gate
commit_sha: null
local: required
local_evidence: "2026-12-05 on branch claude/w3-foundation-dns-semantic from 43cfc4e869: fresh-index check_structure_semantic.py --check exits 0 with foundation and dns enforced (foundation 0/5/0 -> 0/0/0, dns 0/1/0 -> 0/0/0; other groups unchanged); workspace clippy -D warnings clean; changed-crate tests pass except IPv6 errno 97 and timer-granularity tests that fail identically on 43cfc4e869; check_structure.py and check_structure_boundary.py --check clean; just ci-gates exit 0; run-rust-cross-check.sh passes for four Android ABIs; check_comment_ratchet.py --against origin/main reports Baseline only shrank."
remote_ci: required
remote_ci_evidence: null
device: not_applicable
device_evidence: No runtime behavior changes; the change restructures code under the workspace tests.
artifact: required
artifact_evidence: "build/reports/structure/semantic.{json,md} from the fresh index list no foundation or dns finding; API snapshots for ripdpi-packets, ripdpi-tls-profiles and ripdpi-ws-transport-port regenerated with check_rust_api_snapshots.py --update and the check reports they match."
deployment: not_applicable
deployment_evidence: No deployment is owned by this change.
---

# Verification

## Requirement evidence

| Requirement | Execution step | Evidence | Result |
|---|---|---|---|
| REQ-W3SHA-ZERO | RST-1796407512170296 | check_structure_semantic.py --check with foundation and dns enforced, nightly semantic job | local pass; nightly job pending |
| REQ-W3SHA-BEHAVIOR | RST-1796407509881780 | ripdpi-ech-dns, masque, and diagnostics tests unchanged, API snapshot check | local pass (pre-existing IPv6 errno 97 failures only) |
