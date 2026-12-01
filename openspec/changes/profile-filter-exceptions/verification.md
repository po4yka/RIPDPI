---
task_id: ENG-1796142469773520
change: profile-filter-exceptions
commit_sha: pending
local: passed
local_evidence: All 1349 affected Rust tests passed. Clippy, cargo fmt, locked metadata, Android unit tests and lint, just ci-gates, task contracts and strict OpenSpec validation passed.
remote_ci: required
remote_ci_evidence: Hosted CI runs after publication.
device: not_applicable
device_evidence: Destination selection is exercised by the host-side socket and TUN tests. The editor uses an existing text field.
artifact: not_applicable
artifact_evidence: No distribution artifact is requested.
deployment: not_applicable
deployment_evidence: No deployment is requested.
---

## Requirement evidence

| Requirement | Execution step | Evidence | Result |
|---|---|---|---|
| REQ-FILTER-001 | ENG-1796143217168679 | Native selection, config conversion, TUN, socket and editor tests | passed |

The nine affected Rust crates passed 1,349 tests. The mapped DNS regression sends TCP and UDP packets to mapped, unresolved and ordinary destinations. The socket tests check the observed name against a conflicting hint on the first and subsequent writes.

An offline comparison with the bundled zapret2 C implementation passed 14 domain and 10 network cases at revision `038c97e5819df10f8e8c22a2f1fffe57f2f7379b`. Two Compose editor tests and all 10 host pack catalog tests passed. Android lint passed for the GitHub debug app and both debug service variants. The Android checks used the host-side test configuration with native packaging disabled.
