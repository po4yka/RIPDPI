---
task_id: RST-1796407335377565
change: rst-1796407335377565-fix-semantic-findings-in-the-runtime-group
commit_sha: null
local: required
local_evidence: "Partial (2026-12-05, branches claude/w3-runtime-semantic and claude/w3-runtime-semantic-2): fresh semantic indexes, workspace clippy, crate tests, structure gates, API snapshots, cross-check, and just ci-gates; see Local evidence below. The runtime group is at 0/3/0, not yet at zero."
remote_ci: required
remote_ci_evidence: null
device: not_applicable
device_evidence: No runtime behavior changes; the change restructures code under the workspace tests.
artifact: required
artifact_evidence: null
deployment: not_applicable
deployment_evidence: No deployment is owned by this change.
---

# Verification

## Requirement evidence

| Requirement | Execution step | Evidence | Result |
|---|---|---|---|
| REQ-W3RT-ZERO | RST-1796407395169860 | check_structure_semantic.py --check with runtime enforced, nightly semantic job | partial: 31 findings down to 3 shallow modules; not enforced yet |
| REQ-W3RT-BEHAVIOR | RST-1796407394566338 | Crate tests of every changed crate, desync adapter tests | pass apart from the failures that also fail on the base |

## Local evidence

Pinned toolchain 1.100.0. The base is `55083fbe08`.

Semantic gate (`check_structure_semantic.py`, a fresh index each time), runtime group as tangle/shallow-module/field-leak:

| Crate | Base | After |
|---|---|---|
| ripdpi-proxy-runtime | 1/5/15 | 0/3/0 |
| ripdpi-runtime-policy | 1/3/2 | 0/0/0 |
| ripdpi-proxy-runtime-desync-adapter | 0/0/1 | 0/0/0 |
| ripdpi-runtime-adaptive | 0/1/0 | 0/0/0 |
| ripdpi-proxy-runtime-adapter | 0/1/0 | 0/1/0 |
| ripdpi-runtime-api | 0/1/0 | 0/1/0 |

The findings that remain, and the reasons, are listed in `design.md` under Remaining findings.

- `cargo clippy --workspace --all-targets --locked -- -D warnings`: pass.
- `cargo test --locked` for `ripdpi-proxy-runtime`, `ripdpi-runtime-policy`, `ripdpi-runtime-services`, `ripdpi-runtime-adaptive`, and `ripdpi-proxy-runtime-desync-adapter`: every failure also fails on the base. The causes are IPv6 sockets (errno 97) in proxy-runtime and the desync adapter, and `cache_persist_failure_preserves_existing_file`, which fails because the sandbox runs as root.
- `bash scripts/ci/run-rust-cross-check.sh` with `RUSTUP_TOOLCHAIN=1.100.0`: pass for all 4 Android ABIs. Without that variable the script resolves the host default toolchain, which has no Android targets.
- `check_structure.py --check` and `check_structure_boundary.py --check`: pass.
- `just ci-gates`: every step passes up to `check_rust_api_snapshots.py`. That step needs a nightly toolchain for rustdoc JSON, which this container lacks. None of the snapshotted crates changed.

### Second session (branch `claude/w3-runtime-semantic-2`)

The base is `43cfc4e869` (0/5/0); the after index is `dbf4c770a6`. Both are fresh indexes with the pinned toolchain.

| Crate | Base | After |
|---|---|---|
| ripdpi-proxy-runtime | 0/3/0 (`state` 212 of 316, `state::model` 35 of 53, `relay::session` 26 of 47) | 0/2/0 (`state` 190 of 292, `state::model` 35 of 53) |
| ripdpi-proxy-runtime-adapter | 0/1/0 | 0/1/0 |
| ripdpi-runtime-api | 0/1/0 (17 of 26, 8 things) | 0/0/0 |

The `host` and `dev` groups, which own the changed sinks `ripdpi-proxy-telemetry` and `ripdpi-cli`, stay at zero.

- `cargo clippy --workspace --all-targets --locked -- -D warnings`: pass.
- `cargo test --locked` for `ripdpi-runtime-api` (also `--features loom --test loom_telemetry_sink`), `ripdpi-proxy-telemetry` (the telemetry text goldens are unchanged), `ripdpi-cli`, `ripdpi-runtime-services`, `ripdpi-android-proxy-adapter`: pass. `ripdpi-proxy-runtime`: the 22 failing tests are the same set that fails on the base (mostly IPv6 sockets, errno 97). `ripdpi-proxy-runtime-desync-adapter` (4 tests) and `ripdpi-proxy-runtime-adapter` (`udp_source_ownership`): IPv6 errno 97, also on the base.
- `check_rust_api_snapshots.py`: the `ripdpi-runtime-api` snapshot was regenerated with `--update` for the new `RuntimeTelemetrySink` shape; the check passes.
- `check_structure.py --check` and `check_structure_boundary.py --check`: pass.
- `ANDROID_HOME=/opt/android-sdk RUSTUP_TOOLCHAIN=1.100.0 bash scripts/ci/run-rust-cross-check.sh`: pass for all 4 Android ABIs.
- `just ci-gates`: pass, including `check_rust_api_snapshots.py` and the comment ratchet (`--against origin/main`: the baseline only shrank).
