---
id: DAT-1794720910687853
title: Preserve subscription import semantics and selector defaults
area: data
priority: high
---

## Goal

Preserve the meaning of supported subscription inputs. Reject input that cannot be imported without data loss. Store selector defaults without starting a connection.

## Acceptance criteria

- F1-F11 have independent regression coverage and one atomic fix commit per finding.
- Invalid updates preserve the previous members, package routes, and selection.
- Bootstrap and ordinary imports use the same node admission policy and selector membership.
- Unsupported route, trust, and transport constraints cause an explicit error.
- Xray credentials follow the pinned upstream precedence.
- Selector defaults survive storage and do not replace an explicit user selection.
- Targeted JVM tests, affected lint, task checks, and just ci-gates pass. Native metadata and architecture checks pass before integration.

## Ownership

- Parser writer: SingBoxRouteRulesParser.kt (F1), ClashSubscriptionParser.kt (F2), SingBoxSubscriptionParser.kt (F3/F5), and separate owning regression tests. These files have one writer.
- Xray writer: XrayConfigImportParser.kt, its helpers and owning tests (F4/F7). Manual input budgets, background validation, and stale-result tests stay in this lane. The Xray writer alone owns any required locale key and translation export for this size error.
- Selector writer: BootstrapConsumer.kt, SelectorUrltestGroupImport.kt, SelectorTopology.kt, ProxyGroupStores.kt, subscription persistence/selection callers, and owning tests (F6/F8/F9/F10). All saved selector fields have this single writer.
- Integrator: SubscriptionPayloadLimits.kt and its decoding tests (F11), task/OpenSpec artifacts, combined gates, review, integration, and push.
- Integration quality writer: only DiagnosticsTelegramPresentation.kt and DiagnosticsTelegramCards.kt for behavior-preserving extraction required by inherited detekt blockers from incoming main; preserve existing Telegram output tests. This is not an audit of the adjacent diagnostics feature.
- Diagnostics quality writer: only core/diagnostics DiagnosticsLocalNetworkPreflight.kt, application/DiagnosticsPlanningServices.kt, TelegramSummary.kt, DiagnosticsScanRequestFactoryTest.kt, DiagnosticsLocalNetworkPreflightTest.kt, DiagnosticsModelsCompatibilityTest.kt and a test split if needed. Remove ten inherited detekt blockers with behavior-preserving extraction, named constants and formatting. Preserve all existing test assertions.
- Incoming diagnostics quality writer: only app DiagnosticsTransferUiModel.kt and core/diagnostics dpich/SnowflakeStunReachabilityProbe.kt, dpich/PluggableTransportReachabilityProbe.kt, ComparisonScanCoordinator.kt, TransferProgressModels.kt and TransferArchiveEvidenceTest.kt, plus owning continuation bridge contract tests. Remove seventeen inherited detekt blockers from incoming DIA-10/12 with minimal control-flow extraction and constants. Preserve cancellation, exception propagation, evidence parsing and tests; no adjacent full audit.
- Final policy quality writer: only core/diagnostics ActiveProbeSafetyPolicy.kt for the inherited four-term condition. Name the background quick-suite predicate and retain the inline control null guard and short-circuit order. Reuse ActiveProbeSafetyPolicyTest; no new behavior or test seam.
- Shared-file lanes: no dependency, golden, protobuf, or Rust registry change is planned. The Xray writer owns the size-error key in all ten locales and its translation export. Any other shared-file change is serialized through the integrator. Each writer uses a separate worktree. No writer edits another lane.

## Scope

Fix the eleven audit findings. Recheck hypotheses H1-H4 and fix a confirmed local defect in the owning lane. Do not add a new transport runtime, full external-config exporter, or external/device acceptance dependency.

## Remaining steps

- [ ] Review combined changes and run integration gates and remote CI

## Spec changes on completion

Apply these to `docs/specs/` in the commit that finishes the task.

### `docs/specs/subscriptions/import-integrity.md`

##### Purpose

Preserve the observable meaning of supported imported profiles before any durable update or explicit activation.

##### ADDED Requirements

###### Requirement: REQ-IMP03-F1 — Reject conditional package routes

A package rule with invert or an unsupported predicate MUST fail import without widening it to whole-app routing.

####### Scenario: Reject conditional package routes

- **WHEN** a package route contains invert or a domain condition
- **THEN** the import fails and stored package rules remain unchanged

###### Requirement: REQ-IMP03-F2 — Retain Clash Trojan trust requirements

A Clash Trojan certificate pin or other unsupported handshake constraint MUST be retained or rejected before persistence.

####### Scenario: Retain Clash Trojan trust requirements

- **WHEN** a Trojan node includes a certificate fingerprint
- **THEN** the importer rejects the unsupported constraint instead of using ordinary CA trust

###### Requirement: REQ-IMP03-F3 — Reject unsupported outbound chains

A supported sing-box node with an unrepresentable detour MUST be rejected.

####### Scenario: Reject unsupported outbound chains

- **WHEN** a Shadowsocks node names another outbound as detour
- **THEN** no direct replacement profile is saved

###### Requirement: REQ-IMP03-F4 — Reject unrepresentable Xray Shadowsocks security

A native Shadowsocks translation MUST reject a TLS stream wrapper that the profile cannot retain.

####### Scenario: Reject unrepresentable Xray Shadowsocks security

- **WHEN** an Xray Shadowsocks outbound requires stream TLS
- **THEN** the node has a typed unsupported reason and cannot be activated as plain Shadowsocks

###### Requirement: REQ-IMP03-F5 — Reject malformed outbound entries

Every malformed outbound entry MUST cause an atomic subscription parse error.

####### Scenario: Reject malformed outbound entries

- **WHEN** a bundle contains a valid node and a non-object or missing-type entry
- **THEN** the previous working member set remains intact

###### Requirement: REQ-IMP03-F6 — Apply complete bootstrap admission

Bootstrap MUST reject partial, skipped, raw, or invalid native node results with a non-secret reason.

####### Scenario: Apply complete bootstrap admission

- **WHEN** a bootstrap payload contains a valid node and an invalid sibling
- **THEN** it does not save a partial selectable member set or report successful import

###### Requirement: REQ-IMP03-F7 — Use pinned Xray credential precedence

Supported flat Xray credentials MUST take precedence over legacy servers as in the pinned upstream source.

####### Scenario: Use pinned Xray credential precedence

- **WHEN** flat and legacy credentials name different servers
- **THEN** the translated endpoint uses the flat credentials, or the mixed form is explicitly rejected

###### Requirement: REQ-IMP03-F8 — Preserve bootstrap selector membership

Bootstrap MUST save the resolved selector members in declared order and map all member references to those saved identifiers.

####### Scenario: Preserve bootstrap selector membership

- **WHEN** a selector names only one of two concrete nodes
- **THEN** only the selected candidate belongs to the saved selector group

###### Requirement: REQ-IMP03-F9 — Validate URL-test policy

URL-test imports MUST apply documented defaults or explicitly reject omitted parameters and MUST reject invalid URL, duration, or tolerance values.

####### Scenario: Validate URL-test policy

- **WHEN** a URL-test omits optional values or supplies out-of-range timing
- **THEN** its policy is valid and bounded or the whole import is rejected

###### Requirement: REQ-IMP03-F10 — Save an initial selector preference

The imported selector default MUST survive persistence as an initial preference and MUST NOT start a connection or overwrite an explicit user selection.

####### Scenario: Save an initial selector preference

- **WHEN** a new selector names b as its default and later receives explicit selection a
- **THEN** the initial preference is b and the explicit selection remains a after refresh and reload

###### Requirement: REQ-IMP03-F11 — Reject lossy subscription decoding

Subscription payload decoding MUST fail if bytes cannot be decoded without replacement.

####### Scenario: Reject lossy subscription decoding

- **WHEN** a password contains malformed UTF-8 bytes
- **THEN** the payload is rejected and the previous credential is unchanged

###### Requirement: REQ-IMP03-H3 — Replace a declared selector probe policy

A refreshed sing-box selector MUST replace the subscription-owned probe policy, including a change to manual selection. A plain or Base64 node list that has no selector policy MUST preserve the existing policy.

####### Scenario: Automatic selector becomes manual

- **WHEN** a saved URL-test selector receives a valid sing-box manual-only selector
- **THEN** the saved automatic policy is removed without changing an explicit user choice

####### Scenario: A plain node list has no declared probe policy

- **WHEN** a saved selector receives a valid plain or Base64 node list
- **THEN** its existing probe policy is retained

###### Requirement: REQ-IMP03-H2 — Bound manual Xray validation

Manual Xray validation MUST apply the existing subscription byte and node budgets before it can produce an importable result. Parsing MUST run outside the Android Main dispatcher. A result for an earlier input or provider mode MUST NOT enable confirmation for the current input.

####### Scenario: Oversized manual input

- **WHEN** a pasted Xray payload exceeds the existing byte or node budget
- **THEN** validation fails with a non-secret size error and no stored profile changes

####### Scenario: Input changes during validation

- **WHEN** input or provider selection changes before validation completes
- **THEN** the earlier result is ignored and the current input can be validated again

####### Scenario: Durable restore completes during validation

- **WHEN** an earlier durable restore completes while newer input is being validated
- **THEN** the restore result cannot clear the current validation status or its current error state
- **AND** a late restore result cannot clear persistence-owned state or re-enable edits during confirmation

####### Scenario: Native confirmation cannot bypass the input budget

- **WHEN** native confirmation is attempted with nonempty whitespace input before explicit validation, after a size rejection, or after a provider change
- **THEN** oversized input cannot reach persistence through the blank-input shortcut
- **AND** byte counting remains outside Main, literal empty native mode selection remains available, and a persistence failure can be retried
