---
task_id: UIX-1796228857614538
change: host-pack-coverage
commit_sha: 2dfdcc2f7b66151fd37e5dcb0809b9e8f7bd8618
local: blocked
local_evidence: Catalog and UI tests, the arm64 debug build, Android lint and offline CI gates passed. Repository staticAnalysis has existing findings.
remote_ci: required
remote_ci_evidence: null
device: passed
device_evidence: Both HostPackDialogKaspressoTest journeys passed on an arm64 API 37 emulator with the normal GitHub debug APK.
artifact: not_applicable
artifact_evidence: The deliverable is source on main.
deployment: not_applicable
deployment_evidence: Comparison runs locally.
---

## Requirement evidence

| Requirement | Execution step | Evidence | Result |
|---|---|---|---|
| REQ-PACK-001 | UIX-1796228947751063 | Catalog and editor tests, screenshot inspection and emulator journeys | passed |

## Checks

- All 15 host catalog tests passed. They cover merge and replace, exact and subtree rules, exclusions, manual filters, duplicates and list order.
- All 34 tests in the settings screen and pack UI logic suites passed. The editor test selected each target and apply mode and checked that dismissal preserved the exact rule.
- The rendered Replace dialog displayed the new subdomain scope for `example.test`. Both emulator journeys passed. They checked cancel, paging through the bundled YouTube pack and saving the selected list.
- The arm64 application and test APKs built. Android lint reported zero errors in the app and in both service editions. The offline CI gates passed, including locale parity and export checks.
- Two existing checks block `staticAnalysis`: `verifyAppEngineBoundary` flags existing service resource imports and `:core:service:detekt` reports findings in seven unchanged files.
