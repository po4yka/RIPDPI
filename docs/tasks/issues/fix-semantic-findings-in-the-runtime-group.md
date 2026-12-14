---
id: RST-1796407335377565
title: Fix semantic findings in the runtime group
area: rust-native
priority: medium
parent: EPC-1796024149053262
---

## Goal

The `runtime` group has zero `tangle`, `shallow-module`, and `field-leak` findings and is in `config/static/semantic-enforced-scopes.txt`. Wave 3 of epic EPC-1796024149053262; the findings come from lane W2-4 (RST-1796376283462360).

## Acceptance criteria

The requirements, design, steps, and evidence are in `openspec/changes/rst-1796407335377565-fix-semantic-findings-in-the-runtime-group/` (at revision `7d9364421d`).

## Counts on `0f6af0c071` (Linux index)

`tangle`/`shallow-module`/`field-leak`: `runtime` 2/11/18. `ripdpi-proxy-runtime` 1/5/15, `ripdpi-runtime-policy` 1/3/2, `ripdpi-proxy-runtime-desync-adapter` 0/0/1, and one shallow module each in `ripdpi-proxy-runtime-adapter`, `ripdpi-runtime-adaptive`, and `ripdpi-runtime-api`.

## Remaining steps

- [ ] Fix the ripdpi-proxy-runtime state, routing tangle, and field leaks
- [ ] Fix the shallow modules in proxy-runtime-adapter, runtime-adaptive, and runtime-api

## Spec changes on completion

Apply these to `docs/specs/` in the commit that finishes the task.

### `docs/specs/semantic-structure-runtime.md`

##### Purpose

The `runtime` group keeps deep modules: no tangles, no shallow modules, and no writes into the guarded fields of another module's struct, checked each night.

##### ADDED Requirements

###### Requirement: REQ-W3RT-ZERO — The runtime group is at zero semantic findings

The `runtime` group MUST have zero `tangle`, `shallow-module`, and `field-leak` findings and MUST be in the semantic enforced list. A fix MUST change the structure that the finding names; a widened baseline or allowlist, a `pub use` shim, a module nested into a neighbour, or a `misc` directory MUST NOT be the fix.

####### Scenario: A new field leak in the runtime group

- **WHEN** code outside `RuntimeState` writes to a guarded field of `RuntimeState`
- **THEN** `check_structure_semantic.py --check` fails and names the struct and the field.

###### Requirement: REQ-W3RT-BEHAVIOR — The restructure keeps behavior

The change MUST NOT change runtime behavior. The workspace tests of the `runtime` group and their consumers MUST pass unchanged apart from moved paths and the replaced round-outcome calls.

####### Scenario: A desync round outcome after the API change

- **WHEN** a desync round succeeds, is inconclusive, or fails
- **THEN** the runtime records the same outcome as before the change, and the existing desync adapter tests pass.
