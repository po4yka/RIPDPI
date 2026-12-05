# ADR 0034: dpi model payload projections

> Status: Accepted. Decision date: 2026-12-05.

## Context

ADR 0031 left one semantic finding in the `dpi` group: `ripdpi-config` `crate::model` was a shallow module that showed 53 of its 100 functions to code outside it. `TcpChainStep` offered two ways to read each payload family: the typed projection `typed_payload()` and one getter per family (`seq_overlap_payload`, `host_fake_payload`, `tls_randrec_payload`, `ip_frag_payload`). The CLI parser wrote sequence-overlap payloads through a setter, while the `ripdpi-proxy-config` step builder constructs every step through `TcpChainStep::from_typed_step`. The native architecture contract keeps `parse_*` and `normalize_*` functions under `src/parse`, so parsing stays outside `model`. Paths are under `native/rust/crates/dpi/`.

## Decisions

### ripdpi-config/src/model/tcp/step/typed.rs#typed_payload

`TcpChainStep::typed_payload()` is the one read projection of a step's payload family. The per-family getters are removed. Callers match the `TcpStepPayload` variant they need and handle the other variants with the default that the getter's `None` gave before: no host-fake template and no random host, no IP fragmentation and default IPv6 extensions, `DesyncError` where a planner requires the payload. Cross-family values (fake ordering, fake and original TCP flag overrides) keep their own accessors, because they span several variants.

### ripdpi-config/src/model/tcp/step/typed.rs#from_typed_step

`TcpChainStep::from_typed_step` is the one constructor that writes a whole payload family. The `ripdpi-proxy-config` step builder and the CLI parser use it: the parser builds the `--seqovl` step and applies `--seqovl-overlap` and `--seqovl-fake-mode` through it, with `TcpChainStep::common()` carrying the offset, activation filter, and inter-segment delay over unchanged. `common()` replaces the private `common_payload()` helper. `with_fake_payload` stays the cross-family overwrite of fake ordering and flag overrides that the socket-only conversion applies; the other payload `with_*` builders serve tests that assemble steps.

### ripdpi-config/src/model/tcp/step/flags.rs#disabled

`TcpFlagOverrides::disabled()` and `TcpFakeOrdering::before_each_duplicate()` are crate-private. They name the `Default` value of their types and exist for `const fn` code in the model. Code outside the model uses `Default::default()`.

## Consequences

The parsed configuration, defaults, CLI syntax, and validation errors are unchanged. Callers outside `ripdpi-config` change at call sites only: `ripdpi-desync`, `ripdpi-desync-runtime`, `ripdpi-proxy-config`, and the tests of `ripdpi-android-proxy-adapter`.
