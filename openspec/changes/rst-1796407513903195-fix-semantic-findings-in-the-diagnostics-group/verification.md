---
task_id: RST-1796407513903195
change: rst-1796407513903195-fix-semantic-findings-in-the-diagnostics-group
commit_sha: null
local: required
local_evidence: Local gates on branch claude/w3-diagnostics-semantic, listed below.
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
| REQ-W3DGN-ZERO | RST-1796407541526417 | `check_structure_semantic.py --check` with `native/rust/crates/diagnostics` enforced: exit 0, diagnostics 0/0/0 (base 0/8/0), other groups unchanged. Nightly semantic job not observed yet. | local pass |
| REQ-W3DGN-WIRE | RST-1796407540032336 | contracts `wire::tests` and monitor-engine `tests/contract_fixtures.rs` pass without a bless; no fixture or schema file changed. | local pass |

## Local evidence (2026-12-05, pinned toolchain 1.100.0)

- Fresh Linux index, `python3 scripts/ci/check_structure_semantic.py`: base `55083fbe08` diagnostics 0/8/0 (contracts 4, monitor-engine 2, candidates 1, transport 1); after 0/0/0. No other group's counts changed.
- `python3 scripts/ci/check_structure_semantic.py --check` with diagnostics enforced: exit 0.
- `cargo clippy --workspace --all-targets --locked -- -D warnings`: pass. `cargo clippy -p ripdpi-diagnostics-candidates --no-default-features --all-targets -- -D warnings`: pass.
- `cargo test --locked` for every crate under `native/rust/crates/diagnostics`: 1428 passed, 11 failed. All 11 fail identically on the base commit: IPv6 sockets unavailable in the container (errno 97) in http `pmtu::tests` (3), probes `mtproto_reachability` IPv6 (1), runner `ip_family` (2) and `tls_matrix` (1), transport `platform_ttl` (2) and `dispatch::correlation_tests::direct_and_route_udp_receive_the_complete_datagram` (its IPv4 half passes before the `::1` bind fails), plus transport `protect::tests::connect_until_stops_a_pending_connect_once_stopped` (ConnectionRefused in the container).
- `python3 scripts/ci/check_structure.py --check`, `python3 scripts/ci/check_structure_boundary.py --check`: pass.
- `just ci-gates`: pass.
- `bash scripts/ci/run-rust-cross-check.sh` with `ANDROID_HOME=/opt/android-sdk` and the pinned toolchain: pass for aarch64, armv7, i686, x86_64.
- `scripts/ci/check_rust_api_snapshots.py --update`: only the `ripdpi-diagnostics-contracts` snapshot changed (util helpers moved to owners, `doh_json` module, `InPathRoute::validate`, `TcpTarget::is_valid_fat_header_authority`).
