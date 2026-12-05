## Context

Wave 3 of epic `EPC-1796024149053262`. Lane W2-4 (`RST-1796376283462360`) fixed the `dpi` field leaks and left these findings, counted on `0f6af0c071` with a Linux index. The `ripdpi-config` model is used by four crates in the `runtime` and `tunnel` groups.

## Goals / Non-Goals

- Goal: the `dpi` group at zero findings and in the semantic enforced list.
- Non-goal: a change to the configuration syntax, defaults, or the desync pipeline.
- Non-goal: findings in other groups, which have their own wave-3 tasks.

## Decisions

- `FilterSet` and `parse_profile_entries`: options to evaluate: (a) parsing builds a plain value and `FilterSet` is built from it, so filters never call the parser; (b) `FilterSet` owns parsing of its own entries. Pick the option with one direction of calls.
- `model`, `model::tcp`, `model::tcp::payload`: list the functions that the four consumers call. Keep those as the model API, and move the rest behind owners in `parse` or in the consumer that uses it alone.
- `parse::cli::helpers` and `parse::fake_profiles`: the helpers move to the parser that is their only user, or become methods of the value they build.
- `ripdpi-desync-runtime` `platform` and `transport_io`: each gets one entry type that hides its helpers; callers in the crate use that type.
- The wide-directory limit (15 members) conflicts with splitting a shallow module where the directory is already at the limit. Design a re-layout; do not move a module up a level.
- Rejected: a widened baseline or allowlist, a `pub use` shim, nesting a module into a neighbour, and a `misc` directory.

## Contracts and ownership

- One session owns `native/rust/crates/dpi/`. Calls in `ripdpi-runtime-policy`, `ripdpi-tunnel-intercept`, `ripdpi-proxy-runtime-adapter`, and `ripdpi-runtime-adaptive` change only for a narrowed model API, in the same series, coordinated with the runtime task (`RST-1796407335377565`).
- `native/rust/Cargo.toml`, `Cargo.lock`, and `config/static/semantic-enforced-scopes.txt` are serialized through the integrator. The group is added to the enforced list in the last commit.

## Outcome

Fresh indexes on Linux: the `dpi` group went from 1/7/0 (tangle/shallow-module/field-leak, base `43cfc4e869`) to 0/1/0.

- `ripdpi-config` 1/5/0 → 0/1/0. Filter parsing moved to `parse/cli/filters.rs`, which builds `FilterSet` (option a; option b is blocked by the native architecture contract that keeps `parse_*` and `normalize_*` under `src/parse`). The CLI helpers moved to the parsers that use them, or to `parse/cli/args.rs` and `parse/cli/groups.rs` when several parsers share one. `TcpChainStep` is defined in `model/tcp/step.rs` beside its payload storage. `TcpPayloadField::check_for` owns the per-kind payload-field rules.
- `ripdpi-desync-runtime` 0/2/0 → 0/0/0. `transport_io` has two entry types, `SendStep` and `RawPath`. The platform port module is `contract.rs` (it was `r#trait`, which the checkers could not read), and fragment-send errors are classified in dispatch.

## Residual finding (closed)

The first session left `ripdpi-config` `crate::model` shallow: it showed 53 of its 100 functions. The native architecture contract keeps parsing outside `model`, so the fix is a redesign of the typed payload projections (ADR 0034):

- `TcpChainStep::typed_payload()` is the one read projection of a payload family. The per-family getters `seq_overlap_payload`, `host_fake_payload`, `tls_randrec_payload`, and `ip_frag_payload` are removed; callers match the `TcpStepPayload` variant.
- `TcpChainStep::from_typed_step` is the one production write entry. The CLI parser builds and updates `--seqovl` steps through it, with `TcpChainStep::common()` carrying the step's common settings.
- `TcpFlagOverrides::disabled()` and `TcpFakeOrdering::before_each_duplicate()` are crate-private; code outside the model uses `Default::default()`.

Fresh index: `crate::model` shows 48 of its 97 functions, so it is no longer shallow, and the `dpi` group is 0/0/0. Callers outside `ripdpi-config` changed at call sites only: `ripdpi-desync`, `ripdpi-desync-runtime`, `ripdpi-proxy-config`, and the tests of `ripdpi-android-proxy-adapter`. No caller outside the `dpi` group needed a production change.

Review follow-ups from the first session: ADR 0031's multidisorder statement matches the code (`ripdpi-proxy-config` `validate_tcp_chain` and `ripdpi-desync-runtime` `validate_multi_disorder_tcp_settings` both reject markers that do not inherit the first marker's settings). The `send_ip_fragmented_tcp` dispatch classification is already pinned by `ipfrag2_opaque_partial_failure_never_falls_back_or_reports_safe_zero` (strategy plan path, plain `io::Error`) and `ipfrag2_action_partial_failure_is_uncertain_with_or_without_family`: both fail when the `classify` call is removed, so no new test was added. `SendStep::failed_after` saturates in both arms, and the ipfrag paths name their md5sig setting.

## Risks / Trade-offs

- The model is shared across groups; a narrower API can conflict with runtime work in flight. Land the model change before or after the runtime series, not in parallel.
- A parser change can alter defaults without a failing test. Compare the parsed model for the existing fixtures before and after.

## Migration Plan

Each crate lands as its own series with `check_structure_semantic.py`, workspace clippy, the workspace tests with the CI filter, the golden contract tests, and `just ci-gates`. Rollback is a revert of the series. No data migration.
