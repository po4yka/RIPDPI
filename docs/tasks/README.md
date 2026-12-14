# Task backlog — RIPDPI

Each open task is one Markdown file in `issues/`. A task has no status field: when the work is finished or dropped, delete the file in the same commit and add a `Task: <ID>` trailer. Git history is the record of closed tasks.

## Format

```markdown
---
id: DGN-1786234567890123
title: Imperative task title
area: diagnostics
priority: high
parent: EPC-1786264762917110
blocked_by: [TRN-1786264762917675]
---

## Goal

What must be true when the task is done and why.

## Acceptance criteria

- [ ] An observable check, preferably a named test or gate.
```

- `id`, `title`, `area`, and `priority` are required; `parent` and `blocked_by` are optional and name other open tasks. No other keys are allowed.
- `area` sets the ID prefix: `engine` ENG, `rust-native` RST, `diagnostics` DGN, `transport` TRN, `outbound` OUT, `dns` DNS, `routing` RTE, `vpn` VPN, `proxy` PRX, `relay` RLY, `android` AND, `ui` UIX, `data` DAT, `service` SVC, `testing` TST, `ci` CIC, `epic` EPC.
- `priority` is `critical`, `high`, `medium`, or `low`.
- A task that waits on something outside the repository starts its body with `Blocked: <reason>`. A task whose code is merged but which still needs device or field evidence starts with `Pending verification: <what remains>`.
- IDs never change: other repositories refer to them as `po4yka/RIPDPI#<ID>`.
- A task that will change behavior can carry a `## Spec changes on completion` section; apply it to `docs/specs/` in the commit that finishes the task.

## Commands

```bash
just task-new ui     # print a new ID for the area
just task-ready      # tasks with no blocked_by, Blocked:, or Pending verification:, highest priority first
just task-check      # validate the backlog
```

`task-check` runs in pre-commit and in the `task-contracts` CI job. It rejects missing or unknown keys, a wrong ID prefix, duplicate IDs, and a `parent` or `blocked_by` reference to a task that no longer exists, so remove those references in the commit that closes the task.

## Specs and plans

Current behavior lives in `docs/specs/<capability>.md` as requirements with scenarios. Update the spec in the commit that changes the behavior; a commit that changes no behavior carries a `Spec-Impact: none` trailer. Plans stay out of the repository (plan mode or the gitignored `.plans/`). Decisions that a later change might undo go to `docs/adr/`.
