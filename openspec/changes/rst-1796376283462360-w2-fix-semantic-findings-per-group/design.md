## Context

Lane W2-4 of epic `EPC-1796024149053262`. It starts after `CIC-1796376194545083` (counts for each group and the nightly job), `RST-1796376194777347` (`RuntimeState`), `RST-1796376195151323` (platform port), and `RST-1796376255351772` (thin JNI crates), because those lanes move the code that has many of the findings.

## Goals / Non-Goals

- Goal: every Rust group in the semantic enforced list.
- Non-goal: Kotlin `tangle` and `field-leak`; they wait until the Rust gates are proven.
- Non-goal: a behavior change.

## Decisions

- One commit series for each group, in the order of the counts from a fresh index. Each series writes the before and after structure first and adds its scope last.
- A crate merge from the design list (`strategy-*` crates with one consumer, `runtime-dns-cache`, `session-limit`, `monitor-lane-adapter`) is allowed when it removes a finding, and runs one at a time through the integrator.
- Rejected: one global commit that adds all scopes, because a failure then has no single owner.

## Contracts and ownership

- A group session owns its group directory. `Cargo.toml`, `Cargo.lock`, and the semantic enforced list are serialized through the integrator.

## Risks / Trade-offs

- One index build takes about 300 s and 8 GB, so each session runs it locally at most a few times and relies on the nightly job.
- On macOS the index skips Linux-only and Android-only files, most of them in `platform`. That group is checked on Linux.

## Migration Plan

Each group lands alone with the gate of its scope, workspace tests, and `just ci-gates`. Rollback is a revert of the group series. No data migration.
