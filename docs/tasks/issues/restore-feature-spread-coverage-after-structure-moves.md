---
id: CIC-1796280420046833
title: Restore feature-spread coverage after the structure moves
kind: chore
status: backlog
area: ci
priority: high
owner: unassigned
parent: EPC-1796024149053262
blocked_by: []
spec_mode: not-required
openspec_change: null
created: 2026-12-03
updated: 2026-12-03
spec_reason: tooling-only
---

## Goal

The Kotlin feature-spread and complexity-suppression rules in `scripts/ci/check_architecture_health.py` measure every file that holds screen, activity, and service code again, after the wave 1 structure moves of epic EPC-1796024149053262, with no new baseline entry.

## Why

The rules select files by path prefix. Wave 1 moved code out of the measured prefixes, so the moved files are no longer measured:

- `app`: about 102 files moved from `activities/` and `ui/screens/` to `ui/feature/`, `platform/`, and `ui/previews/`.
- `core/service`: the rule names only `.../ripdpi/services/`, and the code now lives in `.../ripdpi/service/`. Extending the rule there reports 12 findings (measured during the `core/service` lane).

## Known inputs

- The patch `w1-app-arch-health-prefix.patch` (kept with the app lane notes) adds `platform/` and `ui/feature/` at limits (5, 3) and restores the moved `DiagnosticsUiCommonSupport.kt` complexity-suppression entry. With it, two findings remain: `SettingsUiState` and `SettingsUiStateFactory`, 8 feature families each.
- A split of `SettingsUiState` by feature family cannot reduce the root class: its 12 existing sub-state field names already cover 5 families. A fix needs a different model for the settings state, not names chosen to avoid the gate's tokens.
- The rule counts "biometric" as the telemetry family because the token "metric" matches inside it. Match whole identifier words.
- Never measured, candidates for a later pass: `ui/shell/RipDpiNavHost.kt` (8 families and one suppression), `ui/shell/PrimaryNavigation.kt` (7), `ui/previews/AdvancedSettingsScreenPreviews.kt` (6).

## Acceptance criteria

- The prefix table covers `app` `ui/feature/` and `platform/`, and `core/service` `service/`, with the old limits.
- `check_architecture_health.py --check` passes with no added baseline entry; moved entries keep their old values.
- The token match no longer counts "biometric" as telemetry, with a script test.
- The script tests pass and `just ci-gates` passes.

## Starting patch

The app lane produced this patch on 2026-12-02. It applies on main `d16f01db25` with `git apply`. With it, `check_architecture_health.py --check` reports the two `SettingsUiState` findings above; it does not yet cover `core/service` (whose limit is (5, 2) under `services/`).

```diff
diff --git a/config/static/architecture-health-baseline.json b/config/static/architecture-health-baseline.json
index 8329f6daed..e0c55ad250 100644
--- a/config/static/architecture-health-baseline.json
+++ b/config/static/architecture-health-baseline.json
@@ -1,6 +1,17 @@
 {
   "version": 1,
   "entries": [
+    {
+      "id": "complexity-suppression:app-src-main-kotlin-com-poyka-ripdpi-ui-feature-diagnostics-diagnosticsuicommonsupport.kt:suppression",
+      "rule": "complexity-suppression",
+      "priority": 3,
+      "path": "app/src/main/kotlin/com/poyka/ripdpi/ui/feature/diagnostics/DiagnosticsUiCommonSupport.kt",
+      "message": "app/src/main/kotlin/com/poyka/ripdpi/ui/feature/diagnostics/DiagnosticsUiCommonSupport.kt carries 1 complexity suppressions",
+      "metricName": "suppressionCount",
+      "baselineValue": 1,
+      "limit": 0,
+      "suggestion": "Use suppressions as a refactor marker and split the suppressed surface."
+    },
     {
       "id": "complexity-suppression:app-src-main-kotlin-com-poyka-ripdpi-ui-screens-status-state-mainstateresolvers.kt:suppression",
       "rule": "complexity-suppression",
diff --git a/scripts/ci/check_architecture_health.py b/scripts/ci/check_architecture_health.py
index c462842537..3a9f409ba1 100644
--- a/scripts/ci/check_architecture_health.py
+++ b/scripts/ci/check_architecture_health.py
@@ -101,6 +101,8 @@ FEATURE_FAMILIES = {
 
 KOTLIN_FEATURE_SPREAD_LIMITS = {
     "app/src/main/kotlin/com/poyka/ripdpi/activities/": (5, 3),
+    "app/src/main/kotlin/com/poyka/ripdpi/platform/": (5, 3),
+    "app/src/main/kotlin/com/poyka/ripdpi/ui/feature/": (5, 3),
     "app/src/main/kotlin/com/poyka/ripdpi/ui/screens/": (5, 3),
     "app/src/main/kotlin/com/poyka/ripdpi/ui/theme/": (5, 3),
     "core/service/src/main/kotlin/com/poyka/ripdpi/services/": (5, 2),
```
