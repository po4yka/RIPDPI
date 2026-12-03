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
