---
task_id: ENG-1796216031858069
change: address-profile-lookup
commit_sha: b22b5322139ffbf7cb843b96746a5945e4210cef
local: passed
local_evidence: All 864 tests across four Rust libraries and 26 Android editor characterization tests passed. Android app and service lint, locale checks and the JNI symbol check passed.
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

The four Rust library suites passed 42, 198, 515 and 109 tests. The `AdvancedSettingsScreenCharacterizationTest` suite passed 26 tests. The regional strings test and the translation export check for all ten locales passed. Android lint passed for the app and both service variants. The JNI export list matched the expected symbols. Independent code and JNI reviews passed after corrections.

The Android API 37 arm64 emulator exercised the native library through Kotlin on ART. Eight cases covered exact and subtree rules, fallback, a CIDR rule, invalid target input and GeoIP database availability. A separate Robolectric render on a compact screen showed the selected fallback and the exclusion together in the visible portion of the dialog.
