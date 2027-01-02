# Configuration Contracts

How a user setting travels from the protobuf schema, through Kotlin mappers and
the native JSON codec, into the Rust runtime config — and the **contract rules**
that keep every hop current-only, fail-closed, and additive-field tolerant.

Companion docs: [`ARCHITECTURE.md`](ARCHITECTURE.md) §6 (config flow overview),
[`FEATURE_EXTENSION_GUIDE.md`](FEATURE_EXTENSION_GUIDE.md) §5 (adding a setting),
[`JNI_CONTRACT.md`](JNI_CONTRACT.md) (the boundary the JSON crosses).

This document is **descriptive** — it changes no protobuf or JSON behavior. It
cites the exact files that own each contract.

---

## The pipeline and who owns each hop

```
AppSettings protobuf  ─┐
  external/android-libraries/core/data/model/src/main/proto/app_settings.proto
                       ▼
Kotlin settings + strategy models
  external/android-libraries/core/data/model/.../StrategyChain{Protobuf,Model,Parser,Validation,Dsl}.kt
                       ▼
Native JSON codec  (Kotlin authoritative)
  external/android-libraries/core/engine/.../core/preferences/RipDpiProxyJsonCodec.kt
  external/android-libraries/core/engine/.../core/codec/*Codec.kt
  external/android-libraries/core/engine/.../core/NativeProxy{Desync,Quic,Relay,Runtime,Warp}PreferencesMapper.kt
                       ▼   native config JSON (string over JNI)
Rust deserialization → RuntimeConfig
  native/rust/network/crates/dpi/ripdpi-proxy-config  (src/convert/, src/types/, src/presets/)
  native/rust/network/crates/dpi/ripdpi-config        (src/model/, src/model/defaults.rs)
  native/rust/network/crates/tunnel/ripdpi-tunnel-config
```

| Contract | Owner file(s) |
|----------|---------------|
| Protobuf settings schema | `external/android-libraries/core/data/model/src/main/proto/app_settings.proto` |
| GeoSite schema for Rust and Android | `native/rust/network/crates/runtime/ripdpi-geo/proto/geosite.proto` |
| Protobuf ↔ Kotlin model | `external/android-libraries/core/data/model/src/main/kotlin/com/poyka/ripdpi/data/strategy/StrategyChain{Protobuf,Model,Parser,Validation,Dsl}.kt` |
| Native config JSON | `external/android-libraries/core/engine/src/main/kotlin/com/poyka/ripdpi/core/preferences/RipDpiProxyJsonCodec.kt` and `external/android-libraries/core/engine/.../core/codec/*Codec.kt` |
| Settings → native mappers | `external/android-libraries/core/engine/.../core/NativeProxy{Desync,Quic,Relay,Runtime,Warp}PreferencesMapper.kt` |
| Rust runtime config | `native/rust/network/crates/dpi/ripdpi-proxy-config`, `native/rust/network/crates/dpi/ripdpi-config` |
| Tunnel config | `native/rust/network/crates/tunnel/ripdpi-tunnel-config` |
| Resolved WARP runtime/probe JSON | `external/android-libraries/core/engine-api/.../core/RipDpiWarpRuntime.kt`, `external/android-libraries/core/engine/.../core/RipDpiWarp.kt`, and `ripdpi-warp-core/src/config.rs` |
| Strategy-pack config | `native/rust/network/crates/dpi/ripdpi-strategy-config/src/lib.rs` |
| Diagnostics wire contract | `native/rust/network/crates/diagnostics/ripdpi-diagnostics-contracts/src/wire.rs` |
| Root-helper IPC protocol | `native/rust/network/crates/platform/ripdpi-root-helper-protocol/src/commands.rs` |
| Telemetry payloads | `native/rust/network/crates/runtime/ripdpi-telemetry`, event ring `native/rust/crates/android/android-support/src/events.rs` |
| Support settings deep-link packages | `external/android-libraries/core/data/settings/src/main/kotlin/com/poyka/ripdpi/data/support/*`, [`docs/support-settings-deep-links.md`](../support-settings-deep-links.md) |

Resolved WARP runtime and probe JSON uses `socketProtection` values `inactive`
and `vpn_required`. A missing field defaults to `vpn_required`. Runtime policy
uses the native protect registry. Endpoint probes also require a request-owned
`WarpProbeSocketController`; an inactive wire value alone does not authorize an
unprotected socket while VPN ownership changes. No durable settings schema
changes with this field.

> **Direction of authority.** Kotlin is authoritative for user-facing models,
> defaults, validation, and JSON serialization. Rust **consumes** the JSON and
> must never re-derive a user setting.

---

### GeoSite and shared fixtures

Edit the GeoSite schema in `native/rust/network/crates/runtime/ripdpi-geo/proto`.
Run `cargo build -p ripdpi-geo --locked` from `native/rust/network`. Copy the
generated `out/geosite.proto.pb` from the crate build directory to
`core/data/model/src/main/proto/` in the Android libraries. The Android
build uses this descriptor to generate Java classes. Keep the same bytes in
`ripdpi-network/contract-fixtures/runtime/geosite.proto.pb`.

The network tests use local files in `contract-fixtures/runtime/`. After a
library update, run `python3 scripts/ci/check_runtime_fixtures.py` to compare
them with the application and Android library sources. Application tests use
`repo_test_support::contract_fixture_path` to find shared fixtures.

The application crate `feature-contract-harness` owns the cross-language tests.
`round_trip` reads the Android config fixtures, `field_failure_stage` checks the
field report contract, and `android_schema` compares the diagnostics schema
version with Kotlin. Run all three from the repository root.

```sh
cargo test --locked --manifest-path native/rust/Cargo.toml -p feature-contract-harness \
  --test round_trip --test field_failure_stage --test android_schema
```

## Native VLESS admission

`external/android-libraries/core/data/settings/.../NativeVlessCapabilities.kt` owns the native VLESS security,
transport, flow, XHTTP mode, and UDP combinations. Native URI/JSON import,
profile persistence, the editor, and service admission use this policy. Generic
URI, SingBox, and Clash records can retain unsupported data for preview; automatic native
refresh rejects unavailable combinations before replacing stored members.
Unknown transport and mode values remain available for explicit rejection.
The typed libXray provider has its own capabilities and validation.

Extended bundle import admits a bounded XHTTP pool only in `stream-up` mode:
`maxConnections` is 1–4 and `hMaxRequestTimes`, `hMaxReusableSecs` and
`cMaxReuseTimes` must all be zero. Unknown or invalid tuning refuses import.
The limit survives profile storage and native activation; outer session
replacement shares the same carrier pool. Cancellation of an unfinished stream
keeps active sibling streams usable and retires the carrier after they finish.
Replacement respects the physical carrier limit while owned socket tasks stop.
Tuned profiles require JSON bundle
sharing because URI export cannot retain the pool contract and refuses them.
After a selected Hysteria2 path fails payload verification, TCP reserves are
measured first, with the existing recovery thresholds, cooldown and all-failure
retention. A protocol difference does not establish an independent network path.


## 1. Protobuf field compatibility rules

Owner: `external/android-libraries/core/data/model/src/main/proto/app_settings.proto` (proto3,
`java_package = "com.poyka.ripdpi.proto"`, `java_multiple_files = true`).
Settings are stored as an encrypted protobuf record in Room. A wire-format change
is a **persisted-data** change.

- **Never reuse a field number.** Once assigned, a number is permanent.
  Determine the next unused, unreserved number from the current
  `external/android-libraries/core/data/model/src/main/proto/app_settings.proto`. Check all fields and
  reserved ranges in the message; prose snapshots are not allocation authority.
- **Never reuse a field name.** A name carries semantics into goldens and DSL.
- **On removal, reserve both.** `AppSettings` already does this — `reserved 15,
  16, 17, 29, 30, 31, 32, 69, 71, 93, 94, 130, 190;` plus the matching
  `reserved "desync_method", … "settings_migration_level",
  "relay_masque_cloudflare_mode";`. Add the removed number **and** name to
  those `reserved` lists in the same commit.
- **Safe defaults.** proto3 scalar defaults are implicit (`0` / `""` / `false`
  / empty `repeated`). A field whose `0`/empty value is not a safe "unset" must
  document its sentinel in a trailing comment — the existing schema does this
  (`NumericRange` fields use `-1 means unset`; many `int32` fields note
  `0 = disabled`). Pick a sentinel whose default value is the inert behavior.
- **Nested messages have their own numbering.** `StrategyTcpStep` (numbers up
  to 17) and `StrategyUdpStep` (up to 5) are independent — a new per-step
  parameter takes the next number *inside that message*.
- **`message`/`enum` strings vs proto fields.** Enum-like settings (`relay_kind`,
  `tls_fake_profile`, …) are stored as `string`, not proto `enum`. Adding a
  value is a string-set change, not a schema change — but the string is still
  a frozen identifier (see §5).
- A `string` field that historically held a migration counter,
  `settings_migration_level` (number 130), is **reserved/removed** — settings
  migration is handled by storage migrations, not an in-message counter.
- Retired relay xHTTP tag numbers 215 and 216 remain reserved. There is no
  raw-wire semantic migration from historical tags 214–216 to the current
  fields 258–260: tag 214 is the current `strategy_chain_yaml` field, and
  persisted bytes are decoded strictly according to the current protobuf.
  Standard protobuf unknown-field preservation remains enabled.
- `app_lock_reset_notice_pending = 425` is set in the same Room transaction that wipes `backup_pin` and turns biometrics off after the PIN keystore key is lost. The Settings list shows the reset notice while it is set. It clears when the user acknowledges the notice or saves a new PIN. It is a local device fact and is **never exported**. The app lock belongs to the device: a restore replaces the settings but keeps the current `biometric_enabled`, `backup_pin` and this flag, so a file cannot turn the lock on or off.
- `field_report_enabled = 432` is the opt-in consent for anonymous field reports (`client-field-report` v1). It defaults to off, and a backup restore clears it, so only a local choice turns it on. Turning it off deletes unsent reports.

Profile metadata, credentials, selections, groups, settings and routing rules share
`RipDpiDatabase` (`ripdpi.db`, schema 3). A profile mutation and backup restore use
one Room transaction. Each profile payload, including the settings protobuf, uses
AES-GCM with an Android Keystore key and namespace/record ID authentication.
Room manages rollback and WAL recovery; the application does not replay mutations
on normal reads or use compensating writes.

Explicit native relay activation commits the Native provider selection with the
relay profile, credentials, and settings. Saving a profile without activation
does not change the selected provider. Runtime resolution reads a relay profile
and its credentials together through the mutation coordinator's recovered-read
scope, so a concurrent mutation cannot combine two stored generations.

`LegacyProfileImporter` reads the old preferences, protobuf file and pending
journal once. It writes the complete snapshot and import marker in one transaction,
then removes the old sources. A failed import leaves those sources intact. Reset
writes the marker with the empty state so old files cannot restore deleted data.
Database observers wait for explicit recovery to finish. They do not start migration.
Recovery validates the settings record before it releases observers; a failed import
or unreadable settings record leaves them waiting for an explicit retry or reset.
The device-protected boot session hint remains separate; canonical profile choices
are in Room and require credential unlock.

The main activity shares one canonical settings stream after recovery. It updates
the action snapshot before it publishes settings to UI consumers. Initial permission
checks run before the first UI model is built. Interactive content waits for
`MainUiState.settingsLoaded`; recovery readiness alone does not prove that the UI
model is complete. The existing preparation view stays visible during this wait.

The runtime authority lock covers the synchronous transaction and receipt
publication. No coroutine suspends while that lock is held. A failure or cancellation
before commit rolls back the transaction. Cancellation after commit does not undo
saved data. Backup restore leaves the runtime catalog unavailable until the required
restart or recovery reads the committed state.

---

## 2. Native JSON compatibility rules

Owner: `RipDpiProxyJsonCodec.kt` (an `internal object`) plus the seven section
codecs. The JSON string is produced by Kotlin `kotlinx.serialization` and
consumed by Rust `serde` — the two serializers must agree on every key.

- **Discriminated union.** The payload is a sealed type tagged by `"kind"`
  (`Json { classDiscriminator = "kind" }`). Two variants:
  `@SerialName("command_line")` and `@SerialName("ui")`. The Rust mirror is
  `#[serde(tag = "kind", rename_all = "snake_case", rename_all_fields = "camelCase")]`.
  The two `kind` values are **frozen**.
- **Field naming is `camelCase`** on both sides (Kotlin default + Rust
  `#[serde(rename_all = "camelCase")]`). A JSON key is a wire contract — never
  rename it. Renaming `@SerialName`/struct fields breaks decode of both live
  config and persisted remembered policies.
- **The `ui` payload is grouped, not flat.** Sections: `listen`, `protocols`,
  `chains`, `fakePackets`, `parserEvasions`, `adaptiveFallback`, `quic`,
  `hosts`, `upstreamRelay`, `warp`, `hostAutolearn`, `wsTunnel`. The legacy
  *flat* UI shape is **explicitly rejected** — `RipDpiProxyJsonCodec` keeps a
  `legacyFlatUiKeys` set and `validatePayloadShape` throws if any appears.
- **`encodeDefaults = true`.** Kotlin writes every field every time, so Rust
  may rely on the field being present — but fields tagged
  `@EncodeDefault(EncodeDefault.Mode.NEVER)` (`nativeLogLevel`,
  `rootHelperSocketPath`, `geoipDbPath`, `geositeDbPath`) are omitted when
  null, so the Rust side **must** default them.
- **Additive and defaulted, both sides.** A new JSON key must have a default in
  the Kotlin codec model *and* a `#[serde(default)]` on the Rust struct. The
  Rust proxy/tunnel structs are **not** `#[serde(deny_unknown_fields)]`, so a
  current-schema consumer silently ignores an additive key it does not know.
- `environmentKind` is carried as the `EnvironmentKind` enum **variant name**
  string (`"Field"` / `"Emulator"` / `"Unknown"`); Rust parses it back into
  `ripdpi_config::EnvironmentKind`, defaulting unknown to `Unknown`.
- The config-translation JSON is covered by golden tests — treat a golden diff
  as a wire-contract change ([`.claude/rules/golden-bless-discipline.md`](../../.claude/rules/golden-bless-discipline.md)).

### Resolved relay projection before proxy startup

`SharedProxyRuntimeStack` must project the relay that actually became ready into
the proxy envelope. `UpstreamRelaySupervisor.start` returns the resolved kind,
profile ID, UDP policy, and bound SOCKS endpoint from that runtime slot. Normal
startup and race promotion use the same renderer and check every projected field
before starting the proxy. Global preferences and remembered JSON are not the
authority for a saved profile's effective UDP policy or listener endpoint.

The supervisor reads the listener after readiness inside its guarded cleanup
path. Subprocess relays first confirm their SOCKS listener through the readiness
probe, then report a valid URI authority, including brackets for IPv6. The parsed
endpoint removes those brackets before the host enters proxy JSON. Missing or
invalid listener telemetry must fail startup; it must not fall back to a requested
port. A failed stop keeps the runtime owned for cleanup retry.

Imported profile mapping and service admission share the VLESS sub-mode UDP
predicate. Reality TCP with Vision or Vision UDP443 supports UDP, and so does
flowless XHTTP under TLS or Reality (XUDP over the XHTTP stream); flowless
Reality TCP, SSH, and Mieru do not. A profile that lacks required UDP
must still fail before the proxy starts. Engine normalization must retain the resolved
UDP flag for every supported kind, including AnyTLS, Trojan, and SS2022 Shadowsocks. Legacy Shadowsocks AEAD
profiles support TCP only. UDP requires `2022-blake3-aes-128-gcm`,
`2022-blake3-aes-256-gcm`, or `2022-blake3-chacha20-poly1305`; an explicit
legacy UDP request is rejected before the runtime opens a carrier.
Raw unsupported Reality sub-modes must remain ineligible before defaults apply.
The native proxy's UDP requirement guard
remains authoritative at the JSON boundary.

### System HTTP proxy service mode — listener fields

The "System HTTP proxy service mode" feature adds two `listen`-section keys and
a set of `AppSettings` proto fields. All are additive (Kotlin default + Rust
`#[serde(default)]`) within the current schema.

- **`listen.mixed`** (`bool`, default `false`) → `RuntimeConfig.network.mixed`.
  Turns the single local listener into a *mixed* inbound that serves SOCKS5,
  SOCKS4 **and** HTTP CONNECT, dispatched by peeking the first request byte
  (`0x05`→SOCKS5, `0x04`→SOCKS4, `'C'`→HTTP CONNECT). Mode precedence in the
  adapter is `transparent > mixed > http_connect > byte_prefixed`. Mixed uses the
  configured proxy port, including the **1080** port in the initial app
  settings. If the stored port is zero or negative, `buildListenConfig`
  uses **2080** for Mixed and **1080** for plain SOCKS.
- **`listen.authToken`** (`String?`, default `null`) → listener auth token. The
  native `apply_listen_section` **rejects any non-loopback `listen.ip` without a
  non-empty `authToken`** — this guard is load-bearing and must not be removed.
- **Allow-LAN** binds the listener to `0.0.0.0`. The UI toggle auto-generates a
  128-bit hex access token and sends it as `listen.authToken`; `buildListenConfig`
  only emits `0.0.0.0` when a token is present and otherwise **degrades to
  loopback**. The token is a credential: never logged and **never written to
  settings backups** (full or share), so a restored allow-LAN session falls back
  to loopback until re-enabled.

`AppSettings` proto fields: `mixed_inbound_enabled = 403`, `proxy_allow_lan = 404`,
`proxy_lan_auth_token = 405` (never exported), `append_http_proxy = 406`.
`append_http_proxy` is persisted and shown in Advanced Settings, but it
currently has **no runtime effect**. Proxy mode never read it. VPN mode does
not call `VpnService.Builder.setHttpProxy`, even when the setting is on
(`resolveTunnelInterfacePolicy` always resolves `httpProxyPort = null`):

- In VPN mode with the native proxy provider, the local listener is an
  owner-only Unix domain socket and binds no TCP port
  (`sessionOverrides.listenUnixPath`, see below). It requires a per-session
  token (`VpnRuntimeCompositionCoordinator`). The configured proxy port is not
  bound, so advertising it sends proxied requests to any local app that binds
  that port.
- `ProxyInfo` cannot carry credentials or a Unix path, so system-proxy clients
  cannot reach the Unix listener.
- The TUN already captures the traffic of the routed apps.

Do not advertise a proxy endpoint that the session does not own, and do not
remove the private-path or session-token protection of the VPN listener to make
this setting work. `RipDpiVpnService.buildHttpProxyInfo` and the `httpProxyPort`
argument of `VpnTunnelSessionProvider.establish` stay available for a listener
that the session owns and that unauthenticated loopback clients can use.

#### VPN private Unix listener

- Path: `<filesDir>/px-<32 lowercase hex>`. The proxy binds it with mode `0600`.
  The service picks a new name for each proxy start. A VPN start removes the
  `px-*` files of earlier processes before it binds. The proxy removes its file
  at stop. The path is 71 bytes, below the 108-byte `sun_path` limit.
- `sessionOverrides.listenUnixPath` requires `authToken` and excludes
  `listenPortOverride`. With it, the proxy binds no TCP socket. Telemetry
  reports the listener address as the literal `unix`.
- The path never appears in logs, telemetry, `toString()`, or exports.
- The Unix listener keeps the session token as SOCKS5 username/password. The
  username carries the per-app scope. SOCKS5 without authentication, SOCKS4,
  HTTP proxy requests without the credentials, and transparent requests are
  refused.
- TCP flows use SOCKS5 CONNECT over a Unix stream. A relay that the proxy
  aborts reaches the app as end of stream, not as a reset, because a Unix
  stream has no reset. TLS and length-delimited protocols still detect the
  truncation.
- UDP flows use only the private association. Request `05 80 00 01 00 00 00 00
  00 00`; success reply with BND `0.0.0.0:0`; the 20-byte `RUF1` preface; then
  the client sends one byte `0x01` with `SCM_RIGHTS` that carries one end of an
  `AF_UNIX` `SOCK_DGRAM` socketpair. `RUF1` frames run on that socket
  unchanged. A full socket drops the datagram. Standard UDP ASSOCIATE is
  refused on the Unix listener.
- Tunnel config payload schema 4 carries `socks5UnixPath` or the SOCKS5 address
  and port, never both.
- In-app path clients (onboarding validation, onboarding volume check, selector
  payload probe, field report upload, in-path diagnostics scan) use the Unix
  route. The in-path route of the scan request has an optional `unixPath`
  (additive, no wire version change).
- Encrypted DNS through the proxy uses the same Unix upstream. DoH and ODoH
  run HTTP/1.1 over TLS over a SOCKS5 CONNECT on the Unix stream. DoT and
  DNSCrypt run over a SOCKS5 CONNECT on the Unix stream. DoQ through a SOCKS
  route is refused, in the Unix form too. The resolver authenticates with the
  session credentials. In VPN mode with the native proxy provider, the proxy
  always starts on the Unix socket, and no configuration binds a loopback TCP
  listener for the tunnel-to-proxy hop.
- Unchanged: the proxy mode listener, the Xray provider loopback inbound,
  and the relay, WARP, AmneziaWG, NaiveProxy, pluggable-transport,
  cloudflare-origin, and diagnostics candidate listeners.

---

### Loopback relay and Xray listener credentials

Every installed app can connect to loopback. Thus the native relay listener and
the Xray SOCKS inbound require RFC 1929 username/password credentials.

DNS and diagnostics SOCKS clients offer only the configured authentication
method. Configured credentials do not permit a downgrade to NO-AUTH. Each
credential field must contain 1 to 255 UTF-8 bytes.

- Kotlin makes a new `LocalSocksCredentials` pair (CSPRNG) for each native relay
  runtime and each Xray provider session. Xray restart and handover keep the
  pair while the provider stays active. Do not log, persist, export, or put the
  pair in telemetry.
- Relay wire: `localSocksUsername` / `localSocksPassword` on
  `ResolvedRipDpiRelayConfig` (Rust `FlatResolvedRelayRuntimeConfig`) and on
  the proxy `upstreamRelay` section (Rust `ProxyUiRelayConfig`). The fields are
  additive and optional: Kotlin omits them when they are `null`, so fixed-input
  fixtures stay byte-identical. Set both or neither; Rust rejects a half-set or
  empty pair. `ProxyUiRelayConfig` reads them but never serializes them, so
  reports and recommendations cannot contain them.
- WARP and AmneziaWG wire: `localSocksAuth` (`username`, `password`) on
  `ResolvedRipDpiWarpConfig` and `ResolvedRipDpiAmneziaWgConfig` (Rust
  `LocalSocksAuth`), and on the proxy `warp` section (Rust
  `ProxyUiWarpSocksAuth`). Kotlin omits it when it is `null`. Rust rejects an
  empty field, and the proxy section never serializes it. The supervisor makes
  one pair for each session. An AmneziaWG carrier recovery keeps the pair
  because the native proxy stays active.
- Both NaiveProxy subprocess clients, the Rust helper and the pinned Chromium
  client, require the generated local listener pair. The authenticated readiness
  probe and the in-app SOCKS clients use the same pair. Local readiness does not
  prove upstream TLS, proxy authentication, or CONNECT success.
- Apps Script uses the same session credential pair and rejects NO-AUTH when it is configured.
- Other subprocess helpers define local authentication in their runtime
  contracts; subprocess execution alone does not determine that contract.
- Xray: `XrayConfigRenderer.render` puts `auth: password` and one account in the
  `socks-in` inbound. The readiness probe and tun2socks use the same pair.
- Managed Xray UDP uses private command `0x80` after password authentication.
  Each control connection owns a protected loopback UDP socket and a fresh
  RUF1 nonce. The client declares its bound source endpoint before receiving
  the nonce. Requests must match that endpoint and nonce and use increasing
  identifiers. Control close releases the UDP socket and its dispatchers. Runtime stop
  also revokes and joins all private associations before cleanup returns.
  The managed inbound rejects ordinary UDP ASSOCIATE and shared raw UDP;
  password authentication on a shared loopback IP alone does not authorize
  datagrams. TUN and diagnostic clients use the same existing RUF1 contract.
- In-app clients that know only a listener address (relay probes, failover,
  acceptance, strategy probes) get the pair from the process-local
  `LocalSocksCredentialRegistry`. The listener owner registers it after
  readiness and removes it at stop or when the runtime exits.
- Accepted residual: these loopback listeners stay, and each requires the
  session credentials. The live Xray inbound keeps the profile's fixed port
  (default 10808). The normal relay start keeps the configured relay port
  (default 11980). WARP, AmneziaWG (default 10808), NaiveProxy,
  pluggable-transport, cloudflare-origin, and other helper processes bind
  loopback. Diagnostics candidate listeners bind loopback. Proxy mode keeps
  its listener, which is the product in that mode. In VPN mode with the native
  proxy provider, the proxy has no loopback listener. Another app can find the
  remaining SOCKS listeners by a port scan, but it cannot use one without the
  session pair. An ephemeral Xray port is not a contained change:
  the profile port is the route port by design (`XrayProviderRouteBuilder`,
  `XrayProviderConfig.localInboundPort`), the orchestrator treats a port change
  as a full replace, and libXray needs the port before it binds, so the app
  must reserve it with a check-then-bind race.

---

### Active AWG resolver authority

`warp.awgDnsServers` is an additive runtime-only list of numeric resolver IPs.
Kotlin omits the empty default with `@EncodeDefault(NEVER)`; Rust defaults an
absent key to an empty list. This field is not an `AppSettings` preference.
The service copies it from the same captured standalone AWG request that starts
the tunnel and clears remembered authority before each runtime composition.
A nonempty list requires the enabled AWG all-traffic marker and a valid numeric
loopback SOCKS endpoint; malformed or inconsistent authority fails closed.

The native proxy first evaluates the original ordered destination policy. An
effective Block remains Block. Otherwise, TCP and UDP to exact captured resolver
IPs on ports 53 and 853 use the AWG upstream. Other IPs and ports retain their
original result. The persisted destination rules and canonical digest do not
change. Physical acceptance must retain the default LAN Direct rules.

### AmneziaWG 3.x profile fields

The standalone AWG runtime JSON (`ResolvedRipDpiAmneziaWgConfig` -> Rust
`AmneziaWgProfileConfig`) carries the AWG 3.x keys as an optional nested
`amnezia.v3` object (Kotlin `AmneziaWgV3Parameters`, Rust `AwgV3Config`:
`headerProtectionKey`, `contentPaddingAddition`, `rekeyAfterTime`,
`rekeyTimeout`, `rejectAfterTime`, `keepaliveTimeout`, `maxHandshakeAttempts`,
`randomTrailers`, `disableCookies`) and a top-level `persistentKeepaliveMax`
for `PersistentKeepalive = lo-hi`. Both are additive: Kotlin omits defaults,
Rust defaults an absent key, and `AwgV3Config` denies unknown keys. The wire
profile stays `awg-3.1-ranges-v1`. Room keeps `obfuscation.v3` in the request
blob without the header protection key; `AwgSecrets.headerProtectionKey` holds
it in the keystore. `RipDpiAmneziaWgConfigSerializationTest` and the
`amneziawg_runtime` JSON test pin both sides. Wire rules:
[AmneziaWG 3.x wire semantics](../native/amneziawg-3x-wire-semantics.md).

## 3. Rust config deserialization / defaulting rules

Owner: `ripdpi-proxy-config` (entry points `parse_proxy_config_json`,
`runtime_config_from_ui`, `runtime_config_from_command_line`,
`runtime_config_from_payload`), `ripdpi-config` (`src/model/`,
`src/model/defaults.rs`), `ripdpi-tunnel-config`.

- **Every optional field is defaulted.** The config crates carry ~235
  `#[serde(default)]` attributes. A new optional field **must** be
  `#[serde(default)]` or `Option<T>`; the required current `schemaVersion`
  envelope is the deliberate exception and must fail deserialization when
  absent.
- **Custom defaults are named functions.** `#[serde(default = "fn")]` — e.g.
  `default_relay_server_port`, `default_tcp_chain_steps`,
  `default_seqovl_fake_mode`, `default_ipv6_extension_profile`,
  `default_fake_payload_profile`, `default_true`. The default must reproduce
  the inert current behavior when a current-version producer omits that field.
- **Unknown fields are tolerated** for proxy / tunnel / diagnostics config — no
  `#[serde(deny_unknown_fields)]`. The single exception is
  `ripdpi-strategy-config` (`src/lib.rs`, `#![forbid(unsafe_code)]`), which
  uses `deny_unknown_fields` for strict strategy-pack YAML/TOML parsing — a
  typo there is an error, by design.
- **Do not rename wire fields.** Current-only schema enforcement does not make
  silent key renames safe; a breaking rename requires a coordinated version
  bump and producer/consumer update.
- **The normalized shape is `RuntimeConfig`**, wrapped by `RuntimeConfigEnvelope
  { config, runtime_context, log_context, native_log_level }`
  (`ripdpi-proxy-config/src/types/payload.rs`).
- **Strategy string → enum parsing must reject unknown identifiers.** The `parse_*` helpers
  (`parse_desync_mode`, `parse_tcp_chain_step_kind`, `parse_tls_fake_profile`,
  `parse_quic_fake_profile`, `parse_quic_initial_mode`, `parse_http_fake_profile`,
  `parse_udp_chain_step_kind`, `parse_udp_fake_profile`) decode the stable
  identifier strings from §5; an unrecognized executable strategy identifier
  must reject the config rather than silently change strategy semantics.

---

## 4. Exact config replay rules

Per-network winners are persisted and replayed verbatim — see
[`docs/native/README.md`](../native/README.md) § Connection Policy and Network
Memory.

- **What is persisted:** `remembered_network_policies` stores the exact
  normalized current-schema `proxyConfigJson` (plus an optional VPN DNS
  override and the TCP/QUIC/DNS strategy-family labels) for a validated network
  winner. On reconnect that JSON is replayed.
- **The strategy body is the identity; the context is not.** Before persistence
  the volatile context is stripped — `RipDpiProxyJsonCodec.stripRuntimeContext`
  removes `runtimeContext`, `logContext`, and the LAN listener token. On replay,
  `RipDpiProxyJsonCodec.rewriteJson` patches the stored JSON tree and re-applies
  the *current* `hostAutolearnStorePath`, `networkScopeKey`, `runtimeContext`,
  `logContext`, `rootMode`, geo-DB paths, and session overrides. The current
  listener settings replace the stored listener, including its token, before
  re-encoding. Session overrides (local listen-port override, auth token) are
  merged fresh via `SessionOverrideCodec.merge` — they are never part of the
  persisted identity. The policy signature hashes the current LAN listener
  token, so a token change creates a different signature without storing it.
- **Replay invariant:** a stored current-schema `proxyConfigJson` must preserve
  the same strategy semantics on the current build. This is why §2's
  no-rename rule is absolute — a renamed key silently drops persisted strategy
  state for every remembered network.
- **Retired replay fails closed:** missing or non-current proxy schemas and
  otherwise invalid remembered payloads are not migrated. The match records a
  policy failure, participates in suppression accounting, and falls back to
  the baseline configuration instead of aborting startup.
- `networkScopeKey` segments host autolearn (`host-autolearn-v2.json`); it is a
  replay *input*, re-applied by `rewriteJson`, not a stored identity field.
- Full-matrix audit results are manual-apply; only validated recommendations
  drive remembered-policy persistence.

---

## 5. Stable identifiers

Every cross-boundary identifier string is a frozen wire contract. **Add new
values; never rename or repurpose an existing one.**

| Identifier class | Values / source of truth | Consumers |
|------------------|--------------------------|-----------|
| **Relay kind** | `relay_kind` (proto field 171): `off`, `vless`, `vless_reality`, `hysteria2`, `chain_relay`, `masque`, `anytls`, `cloudflare_tunnel`, `tuic_v5`, `shadowtls_v3`, `trojan`, `shadowsocks`, `naiveproxy`, `tor`, `mieru`, `ssh`, `google_apps_script`, `snowflake`, `webtunnel`, `obfs4` | Kotlin `RelayKindDescriptors` + `*RelayKindResolver` registry; Rust `ripdpi-relay-core` descriptors for native-wired backends. `mieru` and `ssh` have native TCP session factories in `builders/{mieru,ssh}.rs`; both keep UDP disabled in the transport descriptors |
| **TCP chain step kind** | `StrategyTcpStep.kind` string — `split`, `syndata`, `seqovl`, `disorder`, `multidisorder`, `fake`, `fakedsplit`, `fakeddisorder`, `hostfake`, `oob`, `disoob`, `tlsrec`, `tlsrandrec`, `ipfrag2`, `fakerst` | Kotlin `TcpChainStepKind.wireName` (`StrategyChainProtobuf.kt`); Rust `parse_tcp_chain_step_kind` |
| **UDP chain step kind** | `StrategyUdpStep.kind` string | `UdpChainStepKind.wireName`; Rust `parse_udp_chain_step_kind` |
| **Fake/fingerprint profiles** | `tls_fake_profile`, `http_fake_profile`, `udp_fake_profile`, `quic_fake_profile`, `tls_fingerprint_profile` strings (value lists in `app_settings.proto` comments) | Rust `parse_*`; `ripdpi-tls-profiles` catalog |
| **Root-helper commands** | `CMD_*` constants in `ripdpi-root-helper-protocol/src/commands.rs`: `probe_capabilities`, `send_fake_tcp`, `send_fake_rst`, `send_flagged_tcp_payload`, `send_seqovl_tcp`, `send_multi_disorder_tcp`, `send_ordered_tcp_segments`, `send_ip_fragmented_tcp`, `send_ip_fragmented_udp`, `send_syn_hide_tcp`, `send_icmp_wrapped_udp`, `recv_icmp_wrapped_udp`, `send_raw_ip_packet`, `shutdown` | Helper binary `ripdpi-root-helper`; client `ripdpi-runtime-platform` |
| **Telemetry event domains** | `proxy`, `relay`, `warp`, `amneziawg`, `tunnel`, `diagnostics`, `monitor` (`android-support/src/events.rs`; `amneziawg` routes to the process-local WARP-family ring) | `NativeEventRecord` ring; Kotlin telemetry coordinators |
| **Telemetry event `kind`** | per-event `kind` strings, e.g. `runtime_ready` (read by Kotlin `NativeRuntimeSnapshot.nativeEvents`) | `ripdpi-telemetry`; Kotlin |

**HostFake random mode:** `StrategyTcpStep.random_fake_host` is a default-false boolean. Kotlin keeps it through native JSON (`randomFakeHost`), protobuf storage, settings backups and the `random=true` HostFake DSL option. False is omitted from JSON, so existing false-mode payloads keep their shape. Other TCP step kinds normalize the flag to false.

**Important compatibility behaviors:**

- An **unknown TCP/UDP step kind is rejected** by both Kotlin and Rust. Strategy steps are security-sensitive executable identifiers, so accepting the surrounding config while silently dropping an unknown step could change runtime strategy semantics. Environment-classification strings remain tolerant and fall back to `Unknown`; do not generalize that behavior to strategy identifiers.
- Some Rust wire names carry `#[serde(alias = …)]` so a historic spelling still
  decodes — preserve aliases when touching those structs.
- Telemetry payloads are golden-locked; an event-name or field change is a
  contract change. The runtime-telemetry ownership, stable identifiers, and
  forward-compatibility rules are documented in
  [`TELEMETRY_CONTRACT.md`](TELEMETRY_CONTRACT.md).

---

## 6. Support settings deep-link packages

Support settings deep links are a user-support contract layered on top of `AppSettings`. They do not add a separate persistence store; they decode a versioned package from `ripdpi://support-config` or `https://po4yka.github.io/RIPDPI/support-config`, stage the package against the current `AppSettings`, show the user a preview, and replace the stored settings only when every operation validates.

The address space is the generated top-level `AppSettings.Builder` surface. A support package writes paths as `settings.<field_name>`; the registry normalizes generated setter casing, snake_case, and kebab-case to `settings.<snake_case>`. New protobuf settings become support-link addressable automatically when the generated builder exposes a setter, and `SupportSettingsApplyUseCaseTest` asserts that every generated top-level setter has a support path.

Compatibility rules:

- Package `schema` must equal the current support package schema (`1`).
- Only `op: "set"` is accepted.
- Scalar values use JSON primitives; repeated string settings use JSON string arrays; protobuf-message settings such as chain steps use unpadded URL-safe Base64 of serialized protobuf bytes.
- Preview/apply is all-or-nothing. Unsupported paths, unsupported operations, invalid values, malformed packages, and unsupported schemas reject the whole package without writing settings.
- Sensitive paths must remain preview-visible. The registry flags explicit sensitive paths and any normalized path containing `token`, `credential`, `password`, `private_key`, or `keylog`.

Detailed package shape, link forms, limits, ownership, and focused tests live in [`docs/support-settings-deep-links.md`](../support-settings-deep-links.md).

---

## 7. Rules for additive settings

A new setting is **safe** only if all of the following hold:

1. **Protobuf:** new `AppSettings` field, next free number, defaulted, inert at
   its proto3 default value (§1).
2. **Kotlin:** added to the matching settings/section model and section codec
   with a Kotlin default; for a UI section, the section already has a default
   in `NativeProxyConfig.Ui` (`= NativeXxxConfig()`).
3. **Rust:** added to the consuming struct with `#[serde(default)]` (or a named
   `#[serde(default = "fn")]`) so a current-schema payload without the optional
   field receives the inert default (§3).
4. **Additive tolerance holds within the current schema:** an absent optional
   field loads with the inert default and an unknown field is ignored because
   the proxy/tunnel structs are not `deny_unknown_fields`.

**Never:** make a new field required; change an existing field's type, number,
name, or meaning; or change a default such that existing users' behavior
shifts silently. A new chain step *kind* is additive without a proto field (it
is a `kind` string), but unknown executable kinds remain rejected (§5).

---

## 8. Migration checklist — a setting that affects Rust runtime behavior

1. **Proto.** Add the field to `AppSettings` in `app_settings.proto`; next free
   number; document the unset sentinel in a trailing comment. If replacing a
   field, add the old number **and** name to the `reserved` lists.
2. **Kotlin settings model.** Add it to the `:core:data:model` /
   `:core:data:settings` model and the protobuf mapping; provide a default.
3. **Section codec.** Thread it through the matching
   `external/android-libraries/core/engine/.../core/codec/*SectionCodec.kt` and, if needed, the
   `NativeProxy*PreferencesMapper.kt`; it must serialize into the correct
   nested section of the `ui` payload in `RipDpiProxyJsonCodec`.
4. **Rust struct.** Add the field to the `ripdpi-proxy-config` /
   `ripdpi-config` / `ripdpi-tunnel-config` struct with `#[serde(default)]`;
   the default must preserve current inert behavior.
5. **Consume it.** Wire the field into `RuntimeConfig` construction
   (`ripdpi-proxy-config/src/convert/`) and the runtime that reads it.
6. **Replay.** Confirm `RipDpiProxyJsonCodec.rewriteJson` preserves the new
   field and unknown subtrees for current-schema remembered policies.
7. **Identifiers.** If the setting introduces a new enum-like string, register
   it per §5 and add the Rust `parse_*` arm; unknown executable identifiers
   remain fail-closed.
8. **Goldens.** Update the config-translation goldens under human supervision;
   if it touches diagnostics or telemetry payloads, follow those contracts'
   governance (see §9 and `DiagnosticsContractGovernanceTest`).
9. **Locales.** Any new UI string lands in the default `values/` file and all
   nine translations (`ru`, `es`, `de`, `fr`, `fa`, `ar`, `zh-rCN`, `hi`, `pt-rBR`) in
   the same commit.
10. **Support link.** Confirm the generated support-settings registry test covers the new top-level path; add explicit preview/apply tests for sensitive, repeated, or protobuf-message settings.
11. **Tests.** Protobuf round-trip test; codec/mapper test; Rust deserialization
    test proving a current-schema config with the optional field absent uses
    the inert default.

---

## 9. Native config schema versions

**Current state.** Versioning is explicit for native-facing JSON contracts:

- The **diagnostics engine** live request/report/progress wire uses schema `9`
  on both Kotlin and Rust. `schemaVersion` is required; missing, older, and
  future versions are rejected at the live boundary. The version is defined by
  Kotlin `DiagnosticsEngineSchemaVersion` in
  `core/diagnostics/src/main/kotlin/com/poyka/ripdpi/diagnostics/contract/engine/EngineContract.kt`
  and Rust `DIAGNOSTICS_ENGINE_SCHEMA_VERSION` in
  `native/rust/network/crates/diagnostics/ripdpi-diagnostics-contracts/src/wire.rs`.
  Reading stored reports is a separate compatibility path:
  `DiagnosticsContractCodecs.kt` accepts stored report schema `8` and current
  schema `9`; that does not permit schema `8` at the live JNI boundary.
  The bundled diagnostics catalog has an independent schema and is not part
  of this engine envelope.
- The **strategy-pack** config carries `LoadedStrategyConfig.version: u32`
  (`ripdpi-strategy-config`).
- The **relay native runtime config** carries required `schemaVersion: 10` on
  `ResolvedRipDpiRelayConfig`; Kotlin `RelayNativeConfigSchemaVersion` and Rust
  `SUPPORTED_NATIVE_CONFIG_SCHEMA_VERSION` match. Versions 6–9 are retired and
  missing or future versions are rejected. JNI session dispatch checks the
  envelope before it selects the Standard or Apps Script decoder. The standalone
  Apps Script parser keeps its own aliases; it is not the JNI schema gate.
  Version 10 requires explicit
  `tlsFingerprintProfile` values on the top-level relay config, every resolved
  chain hop, and every resolved ShadowTLS inner config; omission is a decode
  error rather than an implicit Chrome selection. The current chain-relay model is
  generalized from the fixed `chainEntry` /
  `chainExit` pair to an ordered, bounded hop list — `RelayChainSection.hops` is
  a `List<ResolvedChainRelayHopRef>` with `RelayChainMinHops = 2` ..
  `RelayChainMaxHops = 4`; a count outside that range raises the typed
  `RelayChainHopCountException` Kotlin-side and the typed `InvalidInput`
  `io::Error` from `ChainRelayConfig::validate_hop_count` at native build time
  (no silent truncation on either side). The flat wire DTO carries the ordered
  list **additively** as `chainHops` — Kotlin
  `ResolvedRipDpiRelayConfig.chainHops: List<ResolvedChainRelayHopConfig>`
  (annotated `@EncodeDefault(NEVER)`) mirroring Rust
  `FlatResolvedRelayRuntimeConfig::chain_hops: Vec<ResolvedChainRelayHopConfig>`
  (`#[serde(default)]`). When `chainHops` is populated it is the N-hop source of
  truth, so **3-/4-hop chains are expressible and consumed end-to-end across the
  wire**: `chainSection()` folds the list directly and
  `ChainRelayConfig::ordered_hops` returns it verbatim to the native builder. The
  `chainEntry*` / `chainExit*` scalar pair stays on the current wire as the
  **derived hop[0] / hop[last] mirror** (the
  `toResolvedConfig()` unfold projects it from the first/last hop; the Rust
  serialize path mirrors it the same way).
  A current two-hop payload may omit `chainHops`, but must carry resolved
  `chainEntry` and `chainExit` configs; the scalar fields are mirrors and are
  never synthesized into executable hops. The wire
  round-trip is covered by
  `RelayNativeConfigTest` (Kotlin `chainHops` 3-hop trip) and
  `ripdpi-relay-core::tests` (`chain_relay_three_hop_list_round_trips_through_flat_wire`,
  `chain_relay_wire_rejects_out_of_range_hop_count`).
  Chain-hop mux fields in the Kotlin DTO are default-only reserved fields.
  Current profile mappers leave them empty or zero; the native chain decoder
  rejects non-default mux fields. Single-hop Reality mux support does not imply
  chain-hop mux support.

  Run `build-gate --lane ripdpi -- just test-relay-config-contract` on this Mac
  to pass current Kotlin serializer output to the actual JNI session decoder.
  Other hosts can run `just test-relay-config-contract` through their build gate.
  The check covers omitted defaults, resolved nested identities, and current,
  missing, retired, and future schema versions for both decoder paths. The
  Gradle test owns the generated wire file as an output in this opt-in run, so
  cached results retain the matching producer bytes. No checked-in golden is
  generated or changed.
- Hysteria2 uses one validated `Hysteria2PortHopping` value across subscription
  import, stored profiles, backup restore, selector projection, and activation.
  Its ports are a canonical comma-separated set of single ports and hyphen
  ranges. Cadence is exact whole milliseconds: minimum 5000, maximum
  9223372036854, with an optional larger randomized maximum. The nominal
  `serverPort` never expands a configured hopping destination set. The flat
  relay and each chain hop carry `hysteriaPortHopPorts`,
  `hysteriaPortHopIntervalMillis`, and `hysteriaPortHopIntervalMaxMillis`.
  Chain entries also retain `hysteriaInsecure` and `hysteriaPinSha256`.
  Without hopping all three fields are absent. A schema bump is not required
  for these optional fields; Kotlin and Rust must be released together.
  Stored legacy `portHopPorts` / `portHopInterval` values migrate before typed
  group decode and must persist before exposure. Pending legacy refresh journals and
  explicit backups use the same conversion. Migration does not recreate
  receipt authority; a changed content fingerprint requires refresh or reimport
  of the delivery, followed by a new path check. This also applies to old
  Hysteria profiles whose dormant hopping fields were null.
  Sing-box uses `server_ports` and duration strings; Clash uses `ports` and
  second-based `hop-interval`. Official Hysteria URI multiport authorities use
  commas and hyphens. URI `hopInterval` or paired `minHopInterval` /
  `maxHopInterval` are explicit application extensions for cadence.
- Relay native runtime config also carries the additive `socketProtection` enum (`inactive` / `vpn_required`). It is runtime-owned rather than persisted profile state: the proxy service always writes `inactive`, the VPN service always writes `vpn_required`, and Rust defaults a missing field to `inactive`. Schema 10 retains this inert default; only TLS fingerprint identity became mandatory. Dialers must use the value as policy; callback presence is only lifecycle state and must never decide whether protection is required.
- The **proxy native config** carries `schemaVersion` on every
  `NativeProxyConfig` variant. Kotlin `NativeProxyConfigSchemaVersion` and Rust
  `SUPPORTED_NATIVE_CONFIG_SCHEMA_VERSION` are both `2`; missing, version 1,
  and future payloads are rejected by `ripdpi-proxy-config`.
- The Android **tunnel JNI flat-JSON config** carries required
  `schemaVersion: 4` on `Tun2SocksConfig`. Kotlin validates the version before
  calling `Tun2SocksBindings.create`; the live `ripdpi-tunnel-android`
  `TunnelConfigPayload` validates it again before registering a native handle.
  Missing, retired versions `2` and `3`, and future versions fail closed. The
  payload carries `socks5UnixPath` or the SOCKS5 address and port, never both.
  The optional,
  additive `splitDnsPolicy` section is used by the native DNS interceptor;
  its ordered rules, digests, numeric resolver candidates, and bounded
  coverage-reason token are checked before native handle allocation. When the
  section is present, MapDNS and a complete encrypted resolver endpoint are
  mandatory, and `bootstrapPins` must exactly match the ordered top-level
  `encryptedDnsBootstrapIps`. Digests are immutable policy identity carried for
  diagnostics. `directResolverCandidates` execute only when Android supplies
  a validated, non-VPN, non-captive default-network lease whose numeric DNS set
  and binder-issued callback generation exactly match the policy. That
  generation is runtime-only: it is excluded from persistence, scope hashes,
  and the canonical routing digest. A DIRECT decision with a missing, rejected,
  or stale lease fails with SERVFAIL. A direct transport failure also fails
  that query; it does not switch to the encrypted or system resolver. TUNNELED
  decisions continue to use the configured encrypted resolver. This is
  intentionally distinct from the standalone `ripdpi-tunnel-config` YAML file
  format, which remains schema `2`; changing the JNI envelope does not change
  the YAML schema.

For proxy and tunnel payloads, `schemaVersion` is normally bumped **only** on a
genuinely breaking shape change — a field whose meaning changed, or a removed
section — never for an additive field. Tunnel JNI flat-JSON schema `4` is the
current fail-closed live Android adapter envelope; it does not supersede the
standalone YAML schema `2`. Additive changes stay covered by §7.

---

## Cross-references

| Topic | Source |
|-------|--------|
| Config flow overview | [`ARCHITECTURE.md`](ARCHITECTURE.md) §6 |
| Adding a setting / strategy end-to-end | [`FEATURE_EXTENSION_GUIDE.md`](FEATURE_EXTENSION_GUIDE.md) §1, §5 |
| The JNI boundary the JSON crosses | [`JNI_CONTRACT.md`](JNI_CONTRACT.md) |
| Connection policy & network memory | [`docs/native/README.md`](../native/README.md) |
| Golden bless discipline | [`.claude/rules/golden-bless-discipline.md`](../../.claude/rules/golden-bless-discipline.md) |
| Diagnostics wire contract | [`DIAGNOSTICS_ARCHITECTURE.md`](DIAGNOSTICS_ARCHITECTURE.md) |
| Runtime telemetry events & snapshots | [`TELEMETRY_CONTRACT.md`](TELEMETRY_CONTRACT.md) |

## Imported selector payload failover

The optional `ripdpi.payload_failover` extension accepts nested schema version 2
only, imported atomically through `SelectorUrltestGroupImport` into
`SelectorFailover.payloadPolicy`. Version 1 and malformed or unknown fields are
rejected before any member mutation. The enclosing bundle schema is unchanged.
The canonical producer schema and example are mirrored under
`core/data/src/test/resources/contract/`.

Previously accepted local schema-1 health policies upgrade inside
`ProxyGroupSchema.read`, before the strict current model decodes the catalogue.
Both stored group schema versions use this boundary. The sealed store checks the
complete catalogue and commits changed bytes before returning them, including
when the outer group schema is already current. The upgrade preserves credentials,
unrelated raw fields and current ownership generations. Failed writes publish no
catalogue. This local upgrade does not admit schema 1 at the external import boundary.

Each of the two distinct HTTPS origins supplies a 32 KiB–1 MiB body with an exact
length and SHA-256. Existing candidate runtime owners verify the body through
SOCKS without redirects, compression or direct fallback. Reality TCP uses the
existing Xray owner; a busy or incompletely retired owner supplies unknown
evidence. AWG remains outside automatic relay-member selection.

Without optional `quality`, successful active payload health retains the member;
consecutive failures and reserve recoveries use the existing thresholds,
cooldown and capped outage backoff. With quality enabled, a pass measures the
active member and one rotating reserve even when the active member is healthy.
Network changes, handover completion, and current runtime or payload failures
can request an early health pass. Signals coalesce for five seconds. Recovery
attempts have at least 30 seconds between them and respect current outage backoff.
Both kinds of payload pass share the durable byte budget. The default window
for a policy without quality is 60 seconds with space for two maximum-size
passes. When a window can fit two passes, the scheduler holds enough bytes for
one recovery pass. A budget deferral contributes no health sample.

Regular quality passes also measure HTTP latency.
A baseline HEAD and a concurrent loaded HEAD use the same authenticated object.
GET goodput counts verified body bytes over its monotonic first-body-byte-to-EOF interval, excluding
startup and TLS setup. The loaded transaction must start and finish inside that
interval; otherwise useful goodput remains partial and cannot authorize promotion.
HTTP transaction latency is not RTT or an MTU measurement.

Quality promotion requires the same admitted origin index under the same frozen
policy, complete observations and `recovery_threshold` consecutive wins. A reserve
must either improve goodput by `minimum_gain_percent` while staying within
`maximum_loaded_latency_increase_ms`, or reduce positive loaded latency by the
percentage without regressing goodput. Existing selection CAS and cooldown remain
the only activation authority. Partial evidence resets quality streaks, while
independent verified GET outcomes retain ordinary health recovery.

`ProfileQualityBudgetLedger` durably reserves `2 * sum(expected_bytes + 1)` before
any quality network work. This covers the two candidates and both possible origins,
including overrun-detection bytes. The configured pass/window caps bound application
body allowances; they do not claim to account for TLS or IP wire bytes. Failed,
cancelled and stale work is never refunded. Checked private preference commits,
boot identity and elapsed time retain charges across restart, reimport, groups and
network changes. Previous stricter policies constrain admission until their windows
expire. Reboot conservatively rebases ages; corrupt state, unknown boot identity
or persistence failure refuses work. Entries remain for the maximum 24-hour policy
window and the journal is bounded at 4,096 entries.

`ProfileQualityStore` exposes typed metrics, partial/unavailable reasons, global
budget consumption and guarded decisions to the existing profile presentation.
Policy, manual-selection and physical-network changes revoke displayed authority;
URLs, digests, credentials and raw network identifiers are absent from this store.
The pass deadline covers HTTP work and native readiness/cleanup. If all candidates
fail or budget is unavailable, the current encrypted selection remains. Control
failures alone do not identify censorship.

Real native/emulator and
filtered-network acceptance are separate from local fixture evidence. PMTU remains
a manual scoped QUIC diagnostic; quality selection never changes tunnel MTU.

## Packaged preset

A build can package one preset at `app/src/main/assets/preset.json`. The file is a plaintext `BackupV1` document without credentials (`containsCredentials = false`, no `privateData`, no profiles, no group members), in a schema version between `OldestSupportedBackupVersion` and `BackupSchemaVersion`. It has no format of its own: the backup contract above is its contract. Servers arrive through a token slot: at least one group carries a pending `SubscriptionKind.BOOTSTRAP` subscription (a `/bootstrap/<token>` link, no `consumedAt`), and `PendingBootstrapProvisioner` consumes it after the preset applies, so credentials land only in the Keystore-sealed group catalogue.

- **Producer.** `:app:preparePreset` (`PreparePresetTask` in `build-logic`) reads a FULL export (the only variant that keeps a subscription link), encrypted or as plaintext JSON. It removes `privateData`, writes `containsCredentials: false`, and writes nothing when the passphrase is wrong, the schema version is outside the checkout's range, the document has profiles or group members, a subscription is not a pending `BOOTSTRAP` slot, or no group has such a slot. `checkShippedAssetSecrets` scans the result as a second check. Its envelope parsing mirrors `BackupEncryption`; `PreparePresetTaskTest` and `BackupEncryptionTest` decrypt one shared fixture.
- **Consumer.** `PresetApplier` calls `BackupRestoreUseCase.restore` with all three categories from `AppStartupInitializer`, before startup readiness. It applies only when onboarding is not complete and the applied marker is absent. After a successful restore it sets `onboardingComplete` to false, so the recipient sees onboarding. `PresetStatus` reports the marker to onboarding, which then shows `PresetOnboardingPages` and does not write DNS, persona, or provider settings.
- **Marker.** One boolean in the `preset_state` shared-preferences file. It lives outside `AppSettings` because the restore replaces `AppSettings`. `UserArtifactResetStore` clears it, so a full reset makes the install fresh for the preset again. The deny-all backup and data-extraction rules cover the file.
- **Failure.** An unreadable, unsupported, or aborted preset writes nothing and leaves the marker unset. The startup report shows `preset_apply` as failed with a reason that names a type or class only; startup is not gated.
- **Confidentiality.** The asset path is gitignored. Preset contents do not reach logs, the startup report, or diagnostics exports.

