---
task_id: EPC-1796024149053262
change: epc-1796024149053262-epic-deep-modules-crate-groups-extraction-readiness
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
| REQ-STRUCT-GROUPS | EPC-1796024279396700 | `python3 scripts/ci/check_native_architecture_contracts.py` on the moved tree, plus a negative fixture edge | Pending |
| REQ-STRUCT-NET-ENGINE | EPC-1796024278728849 | `cargo metadata --locked` shows no edge from the network groups to the engine groups | Pending |
| REQ-STRUCT-WIDE-DIR | EPC-1796024287790504 | Structure gate in enforce mode for each Rust group and each Kotlin module (EPC-1796024288656666) | Pending |
| REQ-STRUCT-CYCLES | EPC-1796024277889109 | Gate tests with the re-export variant; enforce mode in EPC-1796024287790504 and EPC-1796024288656666 | Pending |
| REQ-STRUCT-DEPTH | EPC-1796024289432870 | Semantic gate tests with the moved-impl and getter variants; enforce mode for each Rust group | Pending |
| REQ-STRUCT-NO-EXCEPTIONS | EPC-1796024291454505 | Gate self-test; the scope switch is absent from the final tree | Pending |
| REQ-STRUCT-JNI-THIN | EPC-1796024290093787 | Independent review of each `android` crate; JNI contract tests | Pending |
| REQ-STRUCT-PLATFORM-PORT | EPC-1796024290788254 | Gate that finds no `libc::` or `nix::` path in the engine groups | Pending |
| REQ-STRUCT-BEHAVIOR | EPC-1796024291454505 | `just ci-gates`, `:core:engine:testDebugUnitTest`, golden contract tests, and a device smoke run on the final tree | Pending |

## Research step

EPC-1796024280058941 (the `aarch64-apple-ios` probe) maps to no requirement. Its report lists the build blockers and feeds the platform-port step.
