# ADR 0035: living specs and a plain backlog replace OpenSpec and taskctl

> Status: Accepted. Decision date: 2026-12-14.

## Context

Work went through two layers: a `taskctl` portfolio with seven statuses and a two-commit closure, and OpenSpec changes (`proposal → delta specs → design → tasks → verification`) that merged into `openspec/specs/` only through an archive step. The process cost more than it returned. At the switch, 230 of 284 open tasks sat in `review` and 221 finished changes had never been archived, so the normative specs had drifted behind the code. The work is mostly sequential and done by strong models that plan and check themselves; they gain from context the code cannot show and from checks they can run, not from phases and status transitions.

## Decision

- Current behavior lives in `docs/specs/<capability>.md`, keeping the Requirement and Scenario format. A behavior change updates its spec in the same commit. `scripts/ci/check_spec_impact.py` warns on a behavior-code change without a spec change or a `Spec-Impact: none` trailer, and flags commits that change code, tests, and spec together so the spec diff is reviewed first.
- Tasks are files in `docs/tasks/issues/` without a status. Finishing or dropping a task deletes its file in the same commit; git history is the closed-task record. `scripts/ci/check_backlog.py` validates the format and references. IDs are unchanged.
- Plans are temporary (plan mode or the gitignored `.plans/`). A long autonomous run keeps `.work/<task>/progress.md` on its branch and deletes it before integration.
- Non-obvious trade-offs go to `docs/adr/`.

Migration: the 221 finished changes were archived once more, merging their deltas; the specs moved to `docs/specs/`; `openspec/`, `docs/tasks/work/`, `taskctl`, `tools/tasking/`, and the OpenSpec, mdtask, sdd, and repo-task-board skills were removed. Tasks in `done`, and `review` tasks whose steps were complete and whose remaining evidence was hosted CI only, were deleted. `review` tasks still waiting on device or field evidence stay open with a `Pending verification:` line. The delta specs of the 28 unfinished changes moved into their tasks as `## Spec changes on completion`. The pre-removal state is at revision `7d9364421d`.

## Consequences

- Intent is no longer reviewed as a separate ADDED/MODIFIED/REMOVED delta before code, and several unmerged proposals can no longer sit next to the normative spec. Two branches that edit one spec now meet as an ordinary git conflict at rebase.
- `taskctl export` is gone. Sibling repositories (`p2-green`, `ripdpi-vpn-deploy`) that name `po4yka/RIPDPI#<ID>` keep readable IDs, but any validator there that resolves RIPDPI tasks through the export must change.
- The spec-impact check only warns. If specs drift again, make it fail for the affected paths before adding process.

Revisit this decision when several agents routinely run overlapping behavior changes in parallel; then per-change deltas that do not touch the main spec until merge pay for themselves again.
