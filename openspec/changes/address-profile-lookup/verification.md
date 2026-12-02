---
task_id: ENG-1796216031858069
change: address-profile-lookup
commit_sha: f983b9c89957a4b229a609b0fb3daf4dbce9396d
local: blocked
local_evidence: The feature tests, Android lint, arm64 JNI symbol check and just ci-gates passed. Existing Detekt findings and app boundary violations block staticAnalysis.
remote_ci: required
remote_ci_evidence: Hosted checks are pending publication.
device: passed
device_evidence: Eight cases passed through Kotlin and JNI on the Android API 37 arm64 emulator.
artifact: not_applicable
artifact_evidence: The requested deliverable is the source change on main.
deployment: not_applicable
deployment_evidence: The preview runs locally.
---

## Requirement evidence

| Requirement | Execution step | Evidence | Result |
|---|---|---|---|
| REQ-LOOKUP-001 | ENG-1796216087837262 | Native matcher tests, editor interaction tests, Kotlin/JNI emulator checks and visual inspection | passed |

The four Rust library suites passed 42, 198, 515 and 109 tests. The `AdvancedSettingsScreenCharacterizationTest` suite passed 26 tests. The locale parity script and the translation export check in `just ci-gates` passed for all ten locales. Android lint passed for the app and both service variants. The JNI export list matched the expected symbols. Independent code and JNI reviews passed after corrections.

The Android API 37 arm64 emulator exercised the native library through Kotlin on ART. Eight cases covered exact and subtree rules, fallback, a CIDR rule, invalid target input and GeoIP database availability. A separate Robolectric render on a compact screen showed the selected fallback and the exclusion together in the visible portion of the dialog.

The final `staticAnalysis --continue` run reported 14 Detekt findings in unchanged files (five in app, two in diagnostics and seven in service). The root `verifyAppEngineBoundary` check also reported existing references to service resources. The production classpath check passed. The final `just ci-gates` run and the arm64 JNI symbol comparison passed.
