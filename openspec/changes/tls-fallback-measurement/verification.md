---
task_id: DGN-1796233485960454
change: tls-fallback-measurement
commit_sha: 865f7f619aaf9f84ce457f76d9dce3d1c5a88c61
local: blocked
local_evidence: Focused tests, Android lint, screen goldens and offline CI gates passed. Two existing checks block staticAnalysis.
remote_ci: required
remote_ci_evidence: null
device: passed
device_evidence: Two Android tests passed on an arm64 API 37 emulator using the platform TLS engine and local peers.
artifact: not_applicable
artifact_evidence: Source change on main.
deployment: not_applicable
deployment_evidence: Local diagnostic tool.
---

## Requirement evidence

| Requirement | Execution step | Evidence | Result |
|---|---|---|---|
| REQ-TLS-FALLBACK-001 | DGN-1796233583786433 | Loopback trials, socket counters, Android peer alerts, trust checks and interactive report | passed |

## Loopback measurements

One JVM run used the production backup delay of 250 ms and the production
three-second timeout. Each cell counts TLS stream bytes in both directions.
The delayed fixture held the first two connections and served the third
immediately. The results describe this run on loopback.

| Endpoint behavior | Single attempt | Delayed backup enabled | Connections, single / delayed | TLS bytes, single / delayed |
|---|---|---|---|---|
| Fast handshake | 59 ms | 10 ms, primary won | 1 / 1 | 1385 / 1385 |
| Delayed primary | 916 ms | 255 ms, backup won | 1 / 2 | 1386 / 1837 |
| No TLS response | Timeout | Two timeouts | 1 / 2 | 452 / 904 |
| Immediate fatal TLS alert | Peer alert | Peer alert | 1 / 1 | 459 / 459 |

With the delayed primary, the losing socket wrote 452 bytes. The difference
between the complete rounds was 451 bytes because the successful handshakes
also differed by one byte. The fast pair had no backup connection.

## Checks

- All eight service experiment tests passed in each edition. The standard service suite also passed 23 related node and network protection checks.
- Fourteen app tests passed across the sheet, form and node address screen. They cover manual activation, cancellation, immediate restarts, edited inputs, both attempts, the unused backup and signed differences.
- Both existing node address screen screenshot tests passed with their original fixtures.
- The Android tests verified handshakes against a private test trust root and measured the actual TLS records for an immediate fatal alert through the production runner.
- A visual check on the API 37 emulator showed both rounds, the cancelled primary, its byte count and the signed differences in the comparison sheet. The check used the delayed-primary result from the loopback table.
- Android lint reported zero errors for the app and both service editions. Play debug Kotlin compilation and the offline CI gates passed.
- Repository-wide static analysis still reports existing service resource imports in the app boundary check and Detekt findings in seven unchanged service files.
