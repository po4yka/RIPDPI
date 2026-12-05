# ADR 0031: dpi group semantic redesign code decisions

> Status: Accepted. Decision date: 2026-12-05.

## Context

Wave 3 of epic `EPC-1796024149053262` (task `RST-1796407446172123`) fixed semantic-gate findings in the `dpi` crate group. The redesign moved `TcpChainStep` into `ripdpi-config/src/model/tcp/step.rs`, the CLI offset helper `repeats_or_skips` into `ripdpi-config/src/parse/cli/args.rs`, and the out-of-band send into `ripdpi-desync-runtime/src/transport_io/send_step.rs`. The comment ratchet gives none of these moves a rename source, so their comments were deleted. This file keeps their decisions and the reasons for the new owners. The code behaves as before. Paths are under `native/rust/crates/dpi/`.

## Decisions

### ripdpi-config/src/model/tcp/step.rs#inherits_multidisorder_settings

A `multidisorder` marker agrees with the first marker of the chain when its own original TCP flag masks and inter-segment delay are either unset (zero) or equal to the first marker's values. Unset fields inherit the first marker's flags and delay. `ripdpi-proxy-config` and `ripdpi-desync-runtime` reject a chain whose markers disagree, and the runtime sends the whole multidisorder plan with the first marker's settings.

### ripdpi-config/src/parse/cli/args.rs#repeats_or_skips

An offset asks for more than one split point when its repeat count is above 1 or its skip is not zero. `--split`, `--oob`, and `--disoob` reject such offsets.

### ripdpi-config/src/parse/cli/filters.rs

Host and IP filter parsing lives in `parse`, which builds a `FilterSet` value. `FilterSet` keeps the data and its matching rules (`model/filters.rs`, `host_rules.rs`) and never calls the parser. `parse_profile_entries` replaces `FilterSet::from_profile_entries` as the public entry. The native architecture contract keeps `parse_*` and `normalize_*` functions under `src/parse`.

### ripdpi-config/src/model/tcp/step/invariant.rs#TcpPayloadField

`TcpPayloadField::check_for` is the one owner of which payload fields each `TcpChainStepKind` accepts. `TcpChainStep::validate_payload_family`, the CLI flag-mask validation, and the `ripdpi-proxy-config` step builder all call it, so the error field labels (`"fake ordering"`, `"fake TCP flags"`, and the rest) come from one place. The check belongs to the field, not to the kind, because the error type already refers to the kind.

### ripdpi-desync-runtime/src/transport_io

`SendStep` holds how a failed send is reported (as a transport error, or as a strategy-execution error with action, family, and fallback) and the bytes already committed. Its methods replace the paired `*_action_named` and `*_transport_*` functions. `RawPath` holds the raw-socket settings of one connection (default TTL, protect path, MD5 signature, IP-ID mode) and owns the raw sends. The accounting is unchanged: a fake or ordered send can leave payload commit uncertain, an IP-fragmented send reports the classified phase, and `SendStep::send_oob` counts only the prefix as committed, because the inserted urgent byte is not application data.

### ripdpi-desync-runtime/src/platform

The platform port trait module is `contract.rs`. The raw identifier `r#trait` was a documented follow-up and could not be read by the structure checkers. The dispatch functions classify fragment-send errors for both `send_fake_rst` and `send_ip_fragmented_tcp`, so callers no longer classify.

## Residual finding

`ripdpi-config` `crate::model` remains a shallow module: it shows 53 of its 100 functions. The model is the shared value-type layer of ten crates. About eight of the shown functions are constructors and mutators that only `parse` calls (`UdpChainStep::new`, `TcpSeqOverlapPayload::profile`, `OffsetExpr::adaptive`, and others). The native architecture contract requires that parsing stay under `src/parse`, outside `model`. Closing the gap would need either moving parsing into `model`, which the contract forbids, or replacing the typed payload projections that ten crates and their tests use. Both change more than this task's scope. [ADR 0034](0034-dpi-model-payload-projections.md) closes it with the payload-projection redesign.
