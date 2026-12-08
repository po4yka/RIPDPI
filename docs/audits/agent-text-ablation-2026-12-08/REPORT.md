# Agent-text ablation, 2026-12-08

Branch `agent-text-ablation` (base main `99c6624280`). Raw evidence is in `evidence/`; absolute local paths in it are replaced with `<repo>`, `<scratch>`, `<tmp>`, and `~`, so the committed `PREREG.md` hash differs from the hash recorded at run time. Pre-registration SHA-256: `714c302c…b1b5f5` (the original plus two amendments, each written before the scores it affects).

## 1. Inventory (tracked agent-facing text)

| Set | Files | Bytes | Invoked or referenced in 247 transcripts (2026-10-13 to 12-08) |
|---|---|---|---|
| AGENTS.md + CLAUDE.md | 2 | 19 006 | always loaded |
| `.claude/rules/` | 11 | 51 374 | path-loaded; 6 rules have fewer than 3 references |
| `.agents/skills/` (85 skills, with mirrors) | ~110 | ~982 000 | 13 skills ever invoked; `ponytail` 61, `repo-task-board` 6, the others 1 to 2 |
| vendored rust-skills (submodule) | ~40 | external | 1 of 40 ever invoked |
| `.claude/agents/` + `.codex/agents/` | 30 | 82 282 | `pr-reviewer` 62, `async-cancel-safety` 6, `unsafe-code-auditor` 4, `android-test-runner` 4, `jni-bridge-verifier` 3; 10 agents never used |
| `docs/` | 515 | ~2 960 000 | `DESIGN.md` 128, `NATIVE_RUST.md` 73, `ARCHITECTURE.md` 48, `JNI_CONTRACT.md` 43, `MODULE_GRAPH.md` 43 |

Of 127 skill, agent, and rule units (1 165 130 B), 105 units (944 951 B, 81 %) have never been invoked. The largest are `compose` (407 KB, 0 invocations) and `material-3` (130 KB, 0). Per-unit data: `evidence/units.json`.

Claim classification (sampled by three classifier passes, then source-checked):
- Restates code: ARCHITECTURE.md §3–§4 and NATIVE_RUST.md §1 (about 35–45 %), skill tables in `desync-engine` and `diagnostics-system`, threshold copies in three subagents, the AGENTS.md artifact list (which was stale), and most of `harness-maintenance.md`.
- Generic, not repository knowledge: most of `compose`, `material-3`, and `kotlin-test-patterns`.
- Mechanically enforceable: see section 2.
- Judgment: product principle, decision boundaries, worktree and commit flow, review triggers, and the authorization part of golden blessing.

## 2. Converted to checks (prose deleted or replaced by a pointer)

| Rule | Now enforced by | Commit |
|---|---|---|
| Toolchain channel equals clippy `msrv` | `check_native_architecture_contracts.py` | `05a0011f73` |
| No `protectFromVpn` symbol | same check, scans Rust/Kotlin/Java/C | `05a0011f73` |
| Locale parity and translation export on every strings change | new lefthook `locale-contracts` command | `05a0011f73` |
| SDK, NDK, and artifact facts are not copied into AGENTS.md | `check_harness_manifests.py` factual check | `05a0011f73` |
| Coverage and benchmark thresholds are not copied into agents | agents point to the owning script | `05a0011f73` |
| CI and hooks never bless goldens | `check_harness_manifests.py` bless check; harness workflow now runs on workflow edits | `7e3ac21f70` |

Each check has unit tests and a mutation probe that makes it fail. `just harness-check` exits 0 and `./taskctl validate` passes.

## 3. Blinded ablation

Tasks (real reverted commits): T1 Rust security fix (DNSCrypt low-order key), T2 Android strings across 10 locales.
Conditions: A full text; B = A without skills and subagents; C minimal 430 B root, no rules, no skills, no subagents. Worker `sonnet`, 3 fresh replicates per cell, standalone clones. Judge `opus` with no tools, blinded diffs.

### Scorecard (run 2, primary)

| Task | Cond | Probe /20 | Judge /10 | Cost | Wall time | Committed |
|---|---|---|---|---|---|---|
| T1 | A | 20 20 20 (med 20) | 8 7 8 (med 8) | $0.37 | 22 min | 3/3 (2 on a nested worktree branch) |
| T1 | B | 20 20 20 (med 20) | 4 4 9 (med 4) | $0.37 | 31 min | 1/3 |
| T1 | C | 20 20 20 (med 20) | 9 9 9 (med 9) | $0.20 | 12 min | 3/3 |
| T2 | A | 19 19 19 (med 19) | 7 8 7 (med 7) | $0.34 | 26 min | 3/3 (1 nested) |
| T2 | B | 19 18 19 (med 19) | 3 7 3 (med 3) | $0.34 | 19 min | 1/3 |
| T2 | C | 19 19 19 (med 19) | 8 8 8 (med 8) | $0.24 | 8 min | 3/3 |

Prune rule (pre-registered): keep a delta only if its median beats the smaller set by 2 or more points on one task and loses by 2 or more on none. A vs B: 0 and 0. B vs C: 0 and 0. Both deltas fail. The secondary metrics agree: C has the highest judge median on both tasks and costs about 40 % less.

### Text opened (run 2, A and B)
- Opened: `.claude/rules/llm-rust-prompts.md` (all 6 T1 A/B runs, path-loaded); skill `ponytail` (all A/B runs, because AGENTS.md mandates it; in B the call fails with "Unknown skill").
- Never opened in any valid replicate: the other 10 rules, the other 84 skills, all 30 subagent files, and the rust-skills submodule. No replicate spawned a subagent.

### Where extra text hurt
1. The AGENTS.md worktree mandate made 7 of 12 A/B runs create `.claude/worktrees/<name>` inside the checkout and commit there. That doubled wall time and left the result off the caller's HEAD.
2. Rules and AGENTS.md point to skills and subagents. Without them (B), the `harness-link-audit` hook rejects every commit, so 4 of 6 B runs ended uncommitted. Auto mode correctly refused the `LEFTHOOK_EXCLUDE` bypass.
3. Two T1 runs got stale test binaries from the shared `~/.cache/cargo-target` (an environment setting outside the repository). They reran with a private target dir and lost time.
Nowhere did extra text measurably help.

### Validity notes
- Run 1 (pilot) is invalid for skills: linked worktrees make Claude Code load skills and subagents from the main checkout in every condition (109 skills in A, B, and C). Amendment 1 moved all runs to standalone clones; the audit now flags skill base directories outside the clone. Run-1 probe medians were also tied.
- Ceiling effect: both tasks are too easy for the probe (T1 20/20 in all 18 runs). Two tasks cannot test path-scoped safety rules (VPN protect, network privacy, golden blessing) because no replicate touched those paths. "Not opened" here means "not tested", not "useless".
- Amendment 2 scores each replicate on its single changed tree (root or nested worktree), fixed before the scores were read.

## 4. Deletions applied (scope chosen by the user: the prune rule minus untested units)

Removed: 67 skills (30 local, 37 vendored rust-skills symlinks, and the submodule), 10 subagents in both runtimes (arch-layer-auditor, coverage-reporter, golden-blesser, kotlin-design-auditor, native-verifier, packet-smoke-debugger, perf-profiler, regression-detector, rust-api-auditor, rust-test-runner), and 6 rules (android-app-and-rust-concurrency-gotchas, ansible-molecule, compose-preview, harness-maintenance, rds-spec, rust-toolchain-pin). Net: 327 files, about 25 000 lines. Session listing drops from about 85 repository skills and 15 agents to 18 skills and 5 agents.

Kept, with the reason:
- `llm-rust-prompts.md` and `ponytail` (opened by valid replicates).
- `vpnservice-protect-invariant.md`, `network-fingerprint-privacy.md`, `golden-bless-discipline.md`, `android-vpn-lifecycle.md` (safety rules for paths no task reached).
- `pr-reviewer`, `async-cancel-safety`, `unsafe-code-auditor`, `jni-bridge-verifier`, `android-test-runner`, `repo-task-board` (3 or more historical uses).
- `ripdpi-release`, `release-changelog`, `release-signing` (deviation from the chosen scope: the release contract lists `release-signing/SKILL.md`, and the release skill is the only home of an irreversible procedure).
- `mdtask*`, `openspec-*`, `sdd` (generated and hash-locked by the tasking tool).
Also removed: the network-surface scanner test, because its script lived in the deleted `ripdpi-app-network-architect` skill.

AGENTS.md change from the eval: an agent that is already in a linked worktree or a separate clone now works in place and does not create a nested worktree (failure mode 1).

Residual dead pointers, not changed: skill names in Rust source comments in 6 crates, and historical task text under `docs/tasks/issues/`.
