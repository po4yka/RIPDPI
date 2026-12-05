## Context

Lane W2-4 of epic `EPC-1796024149053262`. It starts after `CIC-1796376194545083` (counts for each group and the nightly job), `RST-1796376194777347` (`RuntimeState`), `RST-1796376195151323` (platform port), and `RST-1796376255351772` (thin JNI crates), because those lanes move the code that has many of the findings.

## Goals / Non-Goals

- Goal: every Rust group that can reach zero without a redesign in the semantic enforced list, and every remaining finding owned by a wave-3 task.
- Non-goal: a redesign of a shared API, a JNI layout, or a hub type; those findings move to wave 3.
- Non-goal: Kotlin `tangle` and `field-leak`; they wait until the Rust gates are proven.
- Non-goal: a behavior change.

## Decisions

- One commit series for each group, in the order of the counts from a fresh index. Each series writes the before and after structure first and adds its scope last.
- A crate merge from the design list (`strategy-*` crates with one consumer, `runtime-dns-cache`, `session-limit`, `monitor-lane-adapter`) is allowed when it removes a finding, and runs one at a time through the integrator.
- Owner decision (2026-12-04): findings that need a redesign move to six wave-3 tasks, one per group set, and this lane closes with the groups that reached zero.
- Rejected: one global commit that adds all scopes, because a failure then has no single owner.

## Contracts and ownership

- A group session owns its group directory. `Cargo.toml`, `Cargo.lock`, and the semantic enforced list are serialized through the integrator.

## Risks / Trade-offs

- One index build takes about 300 s and 8 GB, so each session runs it locally at most a few times and relies on the nightly job.
- On macOS the index skips Linux-only and Android-only files, most of them in `platform`. That group is checked on Linux.

## Migration Plan

Each group lands alone with the gate of its scope, workspace tests, and `just ci-gates`. Rollback is a revert of the group series. No data migration.

## Results (2026-12-04)

Counts on `0f6af0c071` (Linux index), `tangle`/`shallow-module`/`field-leak`, before → after:

| Group | Before | After |
|---|---|---|
| `runtime` | 3/12/23 | 2/11/18 |
| `tunnel` | 3/4/9 | 0/2/2 |
| `dpi` | 1/7/7 | 1/7/0 |
| `platform` | 0/2/0 | 0/1/0 |
| `diagnostics` | 5/8/4 | 0/8/0 |
| `host` | 1/2/14 | 0/0/0 |
| `relay` | 2/1/5 | 0/0/0 |
| `protocols` | 2/0/6 | 0/0/0 |
| `dns` | 3/2/0 | 0/1/0 |
| `wireguard` | 0/0/5 | 0/0/0 |
| `foundation` | 0/5/0 | 0/5/0 |
| `android` | 0/2/0 | 0/1/0 |
| `helpers` | 0/1/1 | 0/1/0 |
| `dev` | 0/0/1 | 0/0/0 |
| Total | 20/46/75 | 3/37/20 |

Enforced: `dev`, `host`, `protocols`, `relay`, `wireguard`. The lanes recorded their decisions in ADR 0025 and ADR 0026.

Wave-3 owners of the remaining findings: `RST-1796407335377565` (`runtime`), `RST-1796407413965236` (`tunnel`, `platform`), `RST-1796407446172123` (`dpi`), `RST-1796407475082009` (`foundation`, `dns`), `RST-1796407513903195` (`diagnostics`), `RST-1796407543326815` (`host`, `android`, `helpers`).
