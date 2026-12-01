# ripdpi-strategy-config

**Responsibility:** the strategy-chain config model — parses developer- and
CLI-authored YAML or TOML strategy files into a `LoadedStrategyConfig` (a list
of `LoadedStrategy`, each a matcher plus ordered `StrategyStep`s), resolves
`@file` host-list references, and hot-reloads on file change
(`StrategyConfigReloader`).

## Stable identifiers / contracts

- `StepType` — the strategy step-kind enum. **String-backed** (known/unknown):
  `StepType::from_wire` resolves every recognized `type:` spelling — the
  canonical id, the camelCase form, and the legacy aliases — to a named
  variant, and any other string to `StepType::Unknown` (which fails later at
  registry resolution, not at serde decoding). The accepted spellings are a
  config-schema contract. `registry_id()` maps each variant to the stable
  string ID that `ripdpi-strategy-registry` resolves — that mapping must stay
  in lock-step with the registry's IDs and the `StrategyStepDescriptor`s, which
  the `descriptor_drift` tests pin.
- `OnFail`, `ProtocolName`, and the `StrategyStep` field set are likewise
  schema. Renaming a variant, changing an accepted alias, or adding/removing a
  `StrategyStep` field changes the config schema.

Use `match: {proto: [dns]}` in YAML, or `proto = ["dns"]` under
`[strategies.match]` in TOML, to select plaintext DNS. The classifier expects
source or destination port 53 or 5353 and a plausible DNS header. Both UDP
paths evaluate each datagram. Socket TCP checks the initial stream prefix;
TUN TCP checks the current packet. TCP requires the DNS length prefix. Lua
receives `dns_query` or `dns_response` in `l7payload`.

## Not the Android settings path

This crate is **not** the Android protobuf settings surface. Kotlin's
`StrategyChain{Model,Parser,Protobuf,Validation,Dsl}.kt` map the proxy-mode
`StrategyTcpStep.kind` string surface (see
[`FEATURE_EXTENSION_GUIDE.md`](../../../../../docs/architecture/FEATURE_EXTENSION_GUIDE.md)
§1, "Files / crates likely touched"). This crate's YAML/TOML config is the
**file-driven** strategy surface (CLI / TUN-egress) consumed through
`ripdpi-strategy-registry`. The two are separate config inputs that converge on
the same `DesyncStrategy` contract.

## Dependency direction

**Upstream:** none (leaf crate). **Downstream:** `ripdpi-strategy-registry`
(`StrategyRegistry::from_loaded_config`), `ripdpi-android` (directly).

---
See [`NATIVE_RUST.md`](../../../../../docs/architecture/NATIVE_RUST.md) and
[`FEATURE_EXTENSION_GUIDE.md`](../../../../../docs/architecture/FEATURE_EXTENSION_GUIDE.md) §1.
