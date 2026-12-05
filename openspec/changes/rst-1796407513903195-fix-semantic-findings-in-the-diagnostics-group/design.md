## Context

Wave 3 of epic `EPC-1796024149053262`. Lane W2-4 (`RST-1796376283462360`) fixed the `diagnostics` tangles and field leaks and left eight shallow modules, counted on `0f6af0c071` with a Linux index. `ripdpi-diagnostics-contracts` defines types that the wire schema serializes.

## Goals / Non-Goals

- Goal: the `diagnostics` group at zero findings and in the semantic enforced list.
- Non-goal: a wire schema change, a golden bless, or a probe behavior change.
- Non-goal: Kotlin diagnostics modules.

## Decisions

- `ripdpi-diagnostics-contracts`: separate the serialized types (the contract) from the helpers that build or inspect them. Options to evaluate: (a) helpers become methods of the type they read; (b) helpers move to the crate that is their only caller. Serde names and field order stay as they are.
- `ripdpi-monitor-engine` `engine::runtime::state`: `ExecutionRuntime` keeps its state private and offers the operations the engine uses. `execution::runtime::contracts`: keep the traits that `ripdpi-monitor-proxy-runtime` implements as the API, and move the rest to their owner.
- `ripdpi-diagnostics-candidates` `config_builders`: one builder type per candidate family, or one builder with private steps; pick the shape that the callers need.
- `ripdpi-diagnostics-transport` `transport::udp`: split dispatch, route experiment, and SOCKS5 UDP code into owners, each with a small API to the sibling modules.
- The wide-directory limit (15 members) conflicts with splitting a shallow module where the directory is already at the limit. Design a re-layout; do not move a module up a level.
- Rejected: a widened baseline or allowlist, a `pub use` shim, nesting a module into a neighbour, and a `misc` directory.

## Contracts and ownership

- One session owns `native/rust/crates/diagnostics/`. The diagnostics wire schema and golden fixtures are read-only for this task.
- `native/rust/Cargo.toml`, `Cargo.lock`, and `config/static/semantic-enforced-scopes.txt` are serialized through the integrator. The group is added to the enforced list in the last commit.

## Risks / Trade-offs

- Moving a serialized type can change a serde path or a default. The golden contract tests catch this; a golden failure stops the series, it is not blessed.
- `ripdpi-diagnostics-transport` uses raw and IPv6 sockets; some of its tests fail in containers without them. Compare such failures with the base commit.

## Migration Plan

Each crate lands as its own series with `check_structure_semantic.py`, workspace clippy, the workspace tests with the CI filter, the golden contract tests, and `just ci-gates`. Rollback is a revert of the series. No data migration.

## Applied decisions

Counts are `tangle`/`shallow-module`/`field-leak` from fresh Linux indexes with the pinned toolchain. Base `55083fbe08`: `diagnostics` 0/8/0. After this change: 0/0/0, and no other group changed.

- `ripdpi-diagnostics-contracts` (4 → 0). The per-crate `util` re-export modules in candidates, classification, dns, fat-header, http, telegram, tls, transport, and the two runner adapter `util` modules were removed; callers import `ripdpi_diagnostics_contracts::util` directly. Helpers moved to the crate that is their only caller: the outcome policy to `ripdpi-monitor-engine` (`engine::report::outcome_policy`), the DNS answer-overlap classifier to `ripdpi-diagnostics-runner` as `DnsAnswerOverlap::classify`, `format_result_set` into the runner DNS details, `fat_threshold_reached` to `ripdpi-diagnostics-fat-header`, and `is_suspected_dns_tampering_outcome` to the classification DNS diagnosis. `is_valid_fat_header_authority` became `TcpTarget::is_valid_fat_header_authority`, the in-path route checks became `InPathRoute::validate`, and the serde default functions became crate-private. The DoH JSON codec left `util` for its own `doh_json` module, because `ripdpi-monitor-engine` reaches no crate below contracts that has `serde_json`, and adding that dependency would change `Cargo.lock`. Unused `find_headers_end`, `parse_content_length`, `late_stage_cutoff`, and `format_socket_result` were deleted. Serde names, defaults, field order, and the wire schema are unchanged.
- `ripdpi-monitor-engine` (2 → 0). `ExecutionRuntime` no longer carries the stage ledger: `StageLedger` owns the stage snapshots, the active stage, and the stage deadline, and `ExecutionRuntime::stages` is that part. The scan deadline is a constructor argument. `record_stage_budget_skips` moved next to `record_steps` in `engine::runtime::stage`, and the strategy candidate progress helpers moved to `runners::strategy::support::progress`, where the other strategy progress helpers live. `CandidateRuntimeTerminalReceipt` takes the evidence-overflow flag in its constructors, so a receipt does not change after construction.
- `ripdpi-diagnostics-candidates` (1 → 0). One builder type per candidate family: `TcpCandidate`, `ParserCandidate`, and `QuicCandidate`, each with one `config(base)`. The per-candidate builders are private.
- `ripdpi-diagnostics-transport` (1 → 0). `UdpExchange` owns the deadline and cancel flag of one UDP exchange and its send, receive, and match steps; the SOCKS5 control helpers take it instead of a `(deadline, cancel)` pair. `cancellation_reason` and `poll_wait` moved to `transport::abort`, and the failure ranking became `TransportError::keep_stronger_udp_failure`. The QUIC version matrix runs as `QuicVersionMatrixRequest::run`, and its status helpers are `QuicVersionStatus::of` and `QuicVersionStatus::differs`. The `transport` directory stays at 15 members.
- Comments that moved without a rename source are recorded in `docs/adr/0029-diagnostics-structure-code-decisions.md`.
