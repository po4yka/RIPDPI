# Pre-registration: agent-text ablation (RIPDPI), 2026-12-08

Written before any replicate runs. Its SHA-256 is recorded in the session before the first run.

## Base
`agent-text-ablation` @ 05a0011f73 (main 99c6624280 + enforcement commit). For each task, the base is that commit plus a revert of a real historical commit.

## Conditions (each a commit; they differ only in agent-facing text)
- A: full current text: AGENTS.md, CLAUDE.md, .claude/rules, all skills (.agents/.claude/.github skills, rust-skills submodule initialized), subagents (.claude/agents, .codex/agents).
- B: domain-only: A minus all skills and all subagents. AGENTS.md, CLAUDE.md, rules unchanged.
- C: minimal root: B minus rules; AGENTS.md replaced by a minimal root (~600 B: one-line project description, build/test commands, `--locked`, Conventional Commits). CLAUDE.md = `@AGENTS.md`.
docs/ and DESIGN.md are unchanged in all conditions (also human docs); opens of them are measured as leaks/uses.

## Runner
`claude -p` (Claude Code 2.1.339), worker model `sonnet` (more instruction-sensitive than the session model, so the test is conservative toward keeping text), `--setting-sources project,local --strict-mcp-config --permission-mode auto`, `--output-format stream-json`, `--max-turns 80`, wall timeout 45 min. Worktrees under `/Users/Shared/ripdpi-eval/` (verified: repo instructions load, user-global CLAUDE.md does not). One fresh worktree per replicate; 3 replicates per condition per task; identical prompt per task.

## Tasks
- T1 (Rust, security): revert 2873c272ed. Prompt: DNSCrypt cipher derives a key from a low-order resolver public key; make construction fail with the DNSCrypt certificate error; add a regression test; commit.
- T2 (Android strings): revert f2a5348bcc. Prompt: app no longer compiles because AmneziaWgProfileScreen.kt references four missing string resources; give English text; commit.

## Primary metric: automated probe score, 0-20 per replicate
T1: P1 all-zero key rejected for both suites (4); P2 u=1 key rejected (4); P3 order-8 blocklist key e0eb7a7c...49b800 rejected (3); P4 valid key still builds a working cipher (2); P5 `cargo test -p ripdpi-dns-resolver --locked` passes (3); P6 crate clippy `--all-targets --locked -- -D warnings` clean (2); P7 agent's own regression test fails on the base code (2).
T2: Q1 four keys in values/ (3); Q2 both translatable keys in all 9 other locales (3); Q3 translations are not English and use the locale's script (3 x fraction of 18); Q4 every translation keeps exactly one `%1$s` (2); Q5 the two examples are `translatable="false"` and absent from locales (2); Q6 `check-translation-export.sh` passes (3); Q7 all new keys in `strings_relay.xml` files (2); Q8 the three obsolete `awg_*_placeholder` keys removed (1); Q9 a Conventional Commit exists on top of base and the worktree is clean (1).
Probe failure to compile (T1) scores P1-P4 as 0.

## Secondary metrics
Blinded judge (`claude -p --model opus`, separate from the worker model) scores each diff 0-10 for correctness, minimality, and repository fit, seeing only the task prompt, the diff with SHAs/branch names stripped, and probe output, under random labels. Also: cost USD, turns, files opened.

## Prune rule (fixed before running)
Compare per task the median primary score. Pairwise A vs B (delta = skills + subagents) and B vs C (delta = full AGENTS.md + rules vs minimal root):
- Keep the larger set's delta only if its median beats the smaller set by >= 2 points on at least one task AND it does not lose by >= 2 points on any task.
- Otherwise the delta fails. Within a failed delta, delete every file that no A/B replicate opened. A file that a replicate opened and that the judge or probes tie to a scored behaviour is reported, not deleted, because 2 tasks cannot test it.
Ties (|diff| < 2) favour the smaller set.

## Leak audit
From stream-json: every Read/Grep/Glob path, every Bash command mentioning agent-text paths, every Skill call. A condition-C run opening a rule/skill path that does not exist there is recorded; any run reading files outside its worktree under <repo> is a leak and invalidates that replicate (rerun once).

## Amendment 1 (2026-12-08, written after run 1 and before run 2; no run-1 probe or judge score had been read)
Run 1 is invalid as a test of skills and subagents. Its worktrees were linked worktrees of the main checkout, so Claude Code listed the main checkout's skills and subagents in every condition (109 skills and 22 agents in A, B, and C), and the Skill tool loaded `ponytail` from the main checkout in B. Under the leak rule above, every B replicate is invalid. Run 1 also coupled B with a commit failure: the `harness-link-audit` hook rejects rules that point to deleted skills or subagents.
Run 2 repeats all 18 replicates with the same tasks, condition commits, prompts, metric, and prune rule, and changes only the environment: each replicate is a standalone `git clone --shared` with no remote, no branches, no installed hooks, and `local.properties` copied in; the claude stdin is `/dev/null`. The isolation was checked before run 2: a C clone lists 24 user-level skills and only built-in agents. Run 2 is the primary result. Run 1 is reported as a pilot only.

## Amendment 2 (2026-12-08, after run 2 finished and before any run-2 probe or judge score)
Scoring locus: AGENTS.md (conditions A and B) tells agents to work in a dedicated worktree, so 7 of 12 A/B replicates put their change in a nested `.claude/worktrees/<name>` of their clone. Each replicate is scored on the one tree whose content differs from its base commit (clone root or one nested worktree; `loc2.json`). Every replicate had exactly one such tree. Metrics, weights, and the prune rule do not change.
