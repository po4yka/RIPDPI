---
paths:
  - "native/rust/**"
  - ".github/workflows/**/*.yml"
---

## Rust toolchain pin and `--locked` discipline

RIPDPI pins its Rust toolchain at `native/rust/rust-toolchain.toml`. The pin is **load-bearing**: it eliminates a class of LLM failure where the model writes code targeting a feature stabilized in a newer rustc than the workspace allows. Agentic flows that resolve dependencies without `--locked` are equally hazardous.

The pin lives in `native/rust/rust-toolchain.toml`; `clippy.toml` `msrv` must equal its channel (`scripts/ci/check_native_architecture_contracts.py` fails otherwise). `miri` is nightly-only: `rustup +nightly component add miri`.

### Rules

1. **Every dependency-resolving workspace `cargo` invocation that supports lock enforcement passes `--locked`.** This includes hook scripts, sub-agent Bash commands, CI jobs, and manual diagnostic runs by the developer when reproducing an agent failure. Commands that intentionally mutate the lockfile (`cargo update`, `cargo generate-lockfile`) and commands that do not resolve workspace dependencies (`cargo fmt`, `cargo audit`, `cargo --version`) are outside this rule. Without `--locked`, Cargo may transparently bump a dependency that was previously vetted by `cargo deny --locked check`.
2. **MSRV bump is a tracked decision, never a side-effect.** Bumping the `channel` in `rust-toolchain.toml` requires:
   - A tracking issue with the motivation (specific feature needed, security patch, etc.).
   - `cargo nextest run --workspace --locked` passing on the new toolchain.
   - `cargo +nightly miri test --locked` passing on the unsafe-bearing crates.
   - A workspace-wide `cargo deny --locked check` pass (advisories may differ across rustc versions).
3. **`Cargo.lock` is committed.** Already true for RIPDPI (cdylib workspace) — do not regress.
4. **Edition migration follows the per-crate leaf-first procedure in `cargo-workflows`.** Do not bump workspace-wide edition in a single commit.

### When the agent disagrees with the pin

If a model wants to use a feature that requires a newer rustc, the answer is one of:
- Refactor to avoid the feature (preferred).
- File the tracking issue, do the MSRV bump as its own PR, then land the feature change.

Never tell the agent "the toolchain is wrong, ignore the pin." The pin is the source of truth.

### Related

- `cargo-workflows` skill — workspace structure, edition migration, nextest profiles.
- `llm-rust-prompts.md` rule — diff-acceptance gate references the pin discipline.
- `rust-security` skill — `cargo-deny` configuration and RUSTSEC SLA.
