# Native Libraries

The [network workspace](../../native/rust/network/Cargo.toml) supplies the Rust
runtime. The [application workspace](../../native/rust/Cargo.toml) connects it
to the platform and builds the Android artifacts.

> **Canonical crate map:** [`docs/architecture/NATIVE_RUST.md`](../architecture/NATIVE_RUST.md)
> is the current workspace taxonomy and dependency-direction reference;
> [`docs/architecture/DIAGNOSTICS_ARCHITECTURE.md`](../architecture/DIAGNOSTICS_ARCHITECTURE.md)
> covers the diagnostics / monitor crates.
>
> **Declared-vs-implemented audit:** [`protocol-ground-truth-matrix.md`](protocol-ground-truth-matrix.md)
> is a dated, read-only audit snapshot mapping each protocol path (SOCKS5 TCP/UDP,
> QUIC, DNS, TLS desync, REALITY, WS fake-SNI) to its actual implementation status
> with `file:line` evidence. Re-verify before relying on any row -- code is the source of truth.

## Overview

| Native module | Built artifact | Used in app | Main Kotlin bridge | Methods actually reached from app |
| --- | --- | --- | --- | --- |
| `native/rust/crates/dev/ripdpi-cli` | `ripdpi` binary | Desktop development (macOS/Linux) | N/A -- standalone CLI | `ripdpi_config::parse_cli`, `runtime::run_proxy`, `ProcessGuard::prepare`, `install_runtime_telemetry` |
| `native/rust/crates/android/ripdpi-android` | `libripdpi.so` | Proxy mode, VPN mode, diagnostics | `external/android-libraries/core/engine/src/main/kotlin/com/poyka/ripdpi/core/RipDpiProxy.kt`, `external/android-libraries/core/engine/src/main/kotlin/com/poyka/ripdpi/core/NetworkDiagnostics.kt` | `ripdpi_config::parse_cli`, `ripdpi_config::parse_hosts_spec`, `runtime::create_listener`, `runtime::run_proxy_with_embedded_control`, `EmbeddedProxyControl::request_shutdown`, `platform::detect_default_ttl`, `MonitorSession::*`, proxy telemetry polling, `jniRegisterVpnProtect` / `jniUnregisterVpnProtect` for VPN socket protection JNI callback |
| `native/rust/crates/android/ripdpi-tunnel-android` | `libripdpi-tunnel.so` | VPN mode only | `external/android-libraries/core/engine/src/main/kotlin/com/poyka/ripdpi/core/Tun2SocksTunnel.kt` | `ripdpi_tunnel_core::run_tunnel`, `CancellationToken::cancel`, `Stats::snapshot`, tunnel telemetry polling |
| `native/rust/crates/android/ripdpi-warp-android` | `libripdpi-warp.so` | WARP profile runtime | `external/android-libraries/core/engine/src/main/kotlin/com/poyka/ripdpi/core/RipDpiWarp.kt` | Cloudflare WARP WireGuard runtime lifecycle, endpoint probe/provisioning, quality telemetry, readiness callback, VPN socket protection |
| `native/rust/crates/android/ripdpi-amneziawg-android` | `libripdpi-amneziawg.so` | AmneziaWG profile runtime | `external/android-libraries/core/engine/src/main/kotlin/com/poyka/ripdpi/core/RipDpiAmneziaWg.kt` | Generic AmneziaWG lifecycle over the shared `ripdpi-warp-core` data plane, UDP or WS carrier selection, telemetry polling, readiness callback, VPN socket protection |
| `native/rust/network/crates/diagnostics/ripdpi-monitor-engine` | linked into `libripdpi.so` | Diagnostics scans | `external/android-libraries/core/engine/src/main/kotlin/com/poyka/ripdpi/core/NetworkDiagnostics.kt` | DNS integrity probes across UDP and encrypted resolvers, DNS tampering detection (8 anomaly signals + record-level comparison + compression pointer validation), response parser framework (HTTP/TLS/SSH with `FieldObserver` emission), TLS/HTTP reachability probes, TCP fat-header probes, allowlist-SNI retries, strategy-probe progress/report state |
| `native/rust/network/crates/dns/ripdpi-dns-resolver` | linked into existing native libraries | Diagnostics scans, VPN-mode encrypted DNS | none directly | `EncryptedDnsResolver::*` through `ripdpi-monitor-engine` and `ripdpi-tunnel-core` for DoH/DoT/DNSCrypt/DoQ exchange, metadata collection, and IP answer extraction |
| `native/rust/network/crates/foundation/ripdpi-packets` | linked into proxy runtime, monitor engine, and desync crates | Protocol detection, packet mutation, classification | none directly | `ProtocolClassifier` trait + `ClassifierRegistry` for unified protocol detection, `ProtocolField` + `FieldObserver` for callback-based field extraction, TLS/HTTP/QUIC marker info for desync offset resolution |
| `native/rust/network/crates/foundation/ripdpi-failure-classifier` | linked into proxy runtime and monitor/diagnostics crates | Failure analysis, block signal detection | none directly | `classify_from_fields()` uses `FieldCache` for response analysis without re-parsing, failure-page CSV fingerprints, TLS alert classification |
| `native/rust/crates/helpers/ripdpi-root-helper` | `ripdpi-root-helper` binary | Rooted devices only (opt-in) | `core/service/.../RootHelperManager.kt` | Standalone privileged process spawned via `su`; Unix socket IPC with SCM_RIGHTS: `probe_capabilities`, `send_fake_rst`, `send_seqovl_tcp`, `send_multi_disorder_tcp`, `send_ip_fragmented_tcp`, `send_ip_fragmented_udp`, `send_raw_ip_packet` |
| `native/rust/crates/android/android-support` | linked into ripdpi-android, ripdpi-tunnel-android, ripdpi-tunnel-core, ripdpi-packets | Generic data structures, logging, JNI support | none directly | `EnumMap<K,V>` for O(1) registry dispatch, `HandleRegistry<T>` for JNI handle management |

## Shared Strategy Bridge

The Android UI mode, diagnostics recommendation flow, and native monitor candidate overlays now share one config-translation path through `native/rust/network/crates/dpi/ripdpi-proxy-config`.

That crate is not built as a standalone `.so`, but it is a first-class part of the native surface because it keeps:

- UI-configured strategy JSON
- diagnostics recommendation drafts
- automatic-probing candidate overlays
- automatic-audit target cohort selections and report provenance
- CLI-compatible runtime config

aligned around the same `RuntimeConfig` shape.

The same bridge also carries the runtime context used by the service layer:

- `networkScopeKey` for per-network host-autolearn segmentation
- exact `proxyConfigJson` replay for validated remembered policies
- VPN-only DNS override replay when a remembered VPN policy is applied

## Relay Transport Expansion

The relay layer is keyed by the Kotlin `RelayKindDescriptors` table and the Rust `ripdpi-relay-core` transport registry. The native registry currently wires in-process backends for Hysteria2, TUIC v5, VLESS Reality TCP/xHTTP, Cloudflare Tunnel consume mode, chain relay, MASQUE, ShadowTLS v3, Trojan, AnyTLS, Shadowsocks, Tor, Mieru, and SSH; NaiveProxy is intentionally a subprocess fallback. WebTunnel, Snowflake and obfs4 are Tor bridge helpers, not standalone relay-core backends; Arti owns their supported runtime path. Google Apps Script is an in-repository Rust Apps Script relay runtime selected by service orchestration, not a relay-core descriptor row. WARP and AmneziaWG are separate VPN/tunnel profile surfaces rather than `relay_kind` values.

- `native/rust/network/crates/relay/ripdpi-relay-core` is the shared relay backend and pooling layer used by Android service orchestration.
- `native/rust/network/crates/relay/ripdpi-relay-mux` provides reusable relay-session pooling and stream-lease logic for reusable transports.
- `native/rust/network/crates/protocols/ripdpi-xhttp` implements the xHTTP transport used by VLESS xHTTP and Cloudflare Tunnel relay profiles.
- `native/rust/crates/helpers/ripdpi-cloudflare-origin` is the local xHTTP origin helper used by Cloudflare Tunnel publish mode.
- `native/rust/network/crates/protocols/ripdpi-tuic` implements TUIC v5 TCP and UDP relay behavior.
- `native/rust/network/crates/protocols/ripdpi-shadowtls` implements ShadowTLS v3 stream camouflage.
- `native/rust/network/crates/protocols/ripdpi-trojan`, `native/rust/network/crates/protocols/ripdpi-anytls`, and `native/rust/network/crates/protocols/ripdpi-shadowsocks` implement native relay-core backends for their matching `relay_kind` values.
- `native/rust/network/crates/protocols/ripdpi-tor` implements the opt-in Arti-backed Tor relay backend with bridge and pluggable-transport bootstrap support.
- `native/rust/network/crates/protocols/ripdpi-masque` implements HTTP/2 classic CONNECT for MASQUE TCP and HTTP/3 CONNECT-UDP for MASQUE UDP; HTTP/3 TCP fails closed until the client implements classic CONNECT over HTTP/3.
- `native/rust/crates/helpers/ripdpi-naiveproxy` is a standalone helper binary used through the Android subprocess manager rather than JNI embedding.
- `native/rust/network/crates/protocols/ripdpi-apps-script-core` provides the Rust Apps Script relay runtime used by the `google_apps_script` profile path.
- `native/rust/network/crates/wireguard/ripdpi-warp-core` and `native/rust/crates/android/ripdpi-warp-android` provide the native WARP runtime used by the Kotlin service and settings stack.
- `native/rust/crates/android/ripdpi-amneziawg-android` drives standalone or VPN-composed AmneziaWG profiles through the same `ripdpi-warp-core` WireGuard + AWG codec data plane; the Kotlin service translates `AwgActivationRequest` into the native config and starts `AmneziaWgRuntimeSupervisor`. The AWG 3.x envelope (header protection, trailers, content padding, timer ranges) follows [AmneziaWG 3.x wire semantics](amneziawg-3x-wire-semantics.md).
- `native/rust/network/crates/wireguard/ripdpi-wireguard-ws` is the JNI-free carrier crate used by `ripdpi-warp-core` when an AmneziaWG profile selects the WS carrier; it owns datagram framing and the protect-before-connect carrier socket seam, while the runtime owns WireGuard/AWG crypto and telemetry counters.
- In Tor mode, Arti starts PT helpers using binary descriptors from `PluggableTransportManager`. WebTunnel uses the repository Rust helper; Snowflake and obfs4 use pinned Lyrebird. Standalone PT relay activation is rejected. See the [PT stream boundary](../relay-profile-examples.md#stream-termination-boundary) and [Snowflake no-go decision](../architecture/snowflake-native-rust-decision.md).

### Relay protocols

| Kind / protocol | Integration tier | Scope | Traffic |
| --- | --- | --- | --- |
| `vless_reality` / VLESS Reality TCP | Native relay-core backend (`ripdpi-vless`) | Client relay | TCP + UDP (XUDP) |
| `vless_reality` / xHTTP transport | Native relay-core backend (`ripdpi-xhttp`) | Client relay | TCP |
| `cloudflare_tunnel` | Native xHTTP relay path plus optional Cloudflare publish runtime | Client relay / local-origin publish | TCP |
| `hysteria2` | Native relay-core backend (`ripdpi-hysteria2`) | Client relay | TCP + UDP |
| `tuic_v5` | Native relay-core backend (`ripdpi-tuic`) | Client relay | TCP + UDP |
| `masque` | Native relay-core backend (`ripdpi-masque`): HTTP/2 classic CONNECT for TCP, HTTP/3 CONNECT-UDP for UDP | Client relay | TCP + UDP |
| `shadowtls_v3` | Native relay-core backend (`ripdpi-shadowtls`) with a profile-backed inner relay | Client relay | TCP |
| `trojan` | Native relay-core backend (`ripdpi-trojan`) | Client relay | TCP + UDP |
| `anytls` | Native relay-core backend (`ripdpi-anytls`) | Client relay | TCP + UDP |
| `shadowsocks` | Native relay-core backend (`ripdpi-shadowsocks`) | Client relay | TCP + UDP |
| `tor` | Native Arti-backed relay-core backend (`ripdpi-tor`) with bridge/PT bootstrap | Opt-in client anonymity relay | TCP |
| `naiveproxy` | External helper process (`ripdpi-naiveproxy`) supervised by Android service code | Client relay | TCP |
| `google_apps_script` | In-repository Rust Apps Script relay runtime (`ripdpi-apps-script-core`) selected by `libripdpi-relay.so` | Client relay path | TCP |
| Snowflake (bridge in `tor`) | External Go pluggable-transport binary (`ripdpi-snowflake`) | Tor link; standalone kind rejected | Tor link bytes |
| WebTunnel (bridge in `tor`) | Repository Rust helper (`ripdpi-webtunnel`) | Tor link; standalone kind rejected | Tor link bytes |
| obfs4 (bridge in `tor`) | External pluggable-transport binary (`ripdpi-obfs4`) | Tor link; standalone kind rejected | Tor link bytes |
| `chain_relay` | Native relay-core composition over referenced relay profiles | Ordered 2-4 hop client relay | TCP |
| `mieru` | Native relay-core backend (`ripdpi-mieru`); UDP relay gated off pending the custom UDP/TCP wire engine | Client relay | TCP |
| `ssh` | Native relay-core backend (`ripdpi-ssh`) | Client relay | TCP |
| `vless` / xHTTP transport | Native relay-core backend (`ripdpi-xhttp`), xHTTP/TLS | Client relay | TCP |
Plain `vless` has a native xHTTP/TLS backend; other plain VLESS transports are not supported by that backend. VLESS Reality UDP uses XUDP only when UDP is enabled, the transport is `reality_tcp`, and the flow is `xtls-rprx-vision` or `xtls-rprx-vision-udp443`. xHTTP remains TCP-only.

Snowflake intentionally remains an external Go binary; see the [Snowflake native Rust no-go decision](../architecture/snowflake-native-rust-decision.md). VLESS Reality does not use real ECH; see [ADR 0001](../adr/0001-reality-ech.md) for the GREASE-only policy.

WARP and AmneziaWG are separate VPN/tunnel profile surfaces, not `relay_kind` values in the relay-core registry.

Recent integration hardening in this layer:

- Relay runtime config now preserves Cloudflare Tunnel mode, Cloudflare credential references, tunnel import material, and Finalmask settings from Kotlin through to the Rust relay boundary.
- Cloudflare Tunnel publish mode now runs through a bundled `cloudflared` sidecar plus the local `ripdpi-cloudflare-origin` helper instead of stopping at control-plane modeling.
- `ripdpi-xhttp` now applies Finalmask directly on the outbound xHTTP transport for VLESS xHTTP and Cloudflare Tunnel profiles; `ripdpi-relay-core` rejects unsupported relay and mode combinations early rather than dropping them silently.
- `ripdpi-xhttp` now supports the `noise` Finalmask mode in addition to `header_custom`, `fragment`, and `sudoku` for xHTTP-backed relays.
- `ripdpi-masque` preserves CONNECT-UDP endpoint paths, reports explicit TCP protocol selection and failures in telemetry, rejects unsupported HTTP/3 TCP before dialing, and classifies Cloudflare direct auth failures by their actual cause.
- `ripdpi-masque` includes provider-adapter support for bearer/preshared-key auth, deployer-supplied Privacy Pass provider retrieval, and TLS client-certificate auth; the legacy Cloudflare geohash field is retained for config compatibility but the generic adapter does not emit proprietary `sec-ch-geohash` headers.
- `ripdpi-naiveproxy` emits structured readiness and failure events (`RIPDPI-READY`, `RIPDPI-ERROR`) so the Android service can classify DNS/TLS/HTTP CONNECT/auth failures and expose watchdog state.
- The Android subprocess supervisor now probes helper versions, redacts configured secrets from surfaced error text, and performs reason-aware bounded restart attempts for NaiveProxy helper failures.
- Tor relay profiles disable UDP at resolver time and require bridge lines for censored-network bootstrap.
- Strategy-pack schema v3 and versioned TLS catalogs now act as the remote control plane for transport rollouts and TLS default changes, with bundled fallback catalogs kept in-app and refresh cadence enforced through `check_tls_catalog_refresh.py` plus the scheduled TLS catalog workflow.

## Runtime Topology

```mermaid
flowchart LR
  A["Proxy mode service"] --> B["RipDpiProxy.kt"]
  C["VPN mode service"] --> B
  C --> E["Tun2SocksTunnel.kt"]
  H["Diagnostics screen"] --> I["NetworkDiagnostics.kt"]
  J["RIPDPI Browser / SecureHttpClient"] --> K["OwnedStackBrowserService"]
  L["Remembered policy + strategy packs"] --> B
  L --> I
  B --> D["libripdpi.so"]
  E --> F["libripdpi-tunnel.so"]
  F --> G["Android TUN fd"]
  F --> D
  I --> D
  K --> M["Android 17 HttpEngine"]
  K --> N["native owned TLS fallback"]
  O["ripdpi CLI (desktop)"] --> P["ripdpi-proxy-runtime"]
  P --> Q["ripdpi-config"]
  R["Root helper (uid 0)"] -.->|Unix socket IPC| D
  R -.->|raw packet IPC| F
```

## Owned-Stack Boundary

App-originated traffic that RIPDPI controls itself no longer always traverses the local SOCKS5 proxy.

- `OwnedStackBrowserService` is the shared Kotlin service path used by the RIPDPI Browser and the repo-local `SecureHttpClient`.
- On Android 14+ / API 34+, it can use platform `HttpEngine` opportunistically. Android 17 / API 37 adds confirmed-ECH gating when the request requires confirmed ECH evidence.
- The platform path retries with QUIC disabled before falling back to RIPDPI's native owned TLS path.
- The local proxy runtime described in the rest of this document still handles proxy mode, VPN mode, diagnostics probes, relay orchestration, and localhost policy replay.

## Diagnostics and Telemetry

Diagnostics in the Android app are split across three native paths:

- `ripdpi-monitor-engine` performs active scans and produces structured scan reports and scan-time passive events
- `ripdpi-proxy-runtime` emits passive proxy runtime telemetry for the long-running local SOCKS5 proxy
- `ripdpi-tunnel-android` exposes tunnel runtime telemetry for the long-running TUN-to-SOCKS bridge

The service layer polls those native snapshots once per second while the service is running and stores only metadata:
- listener and tunnel lifecycle changes
- active and total session counters
- route selection and route advances between desync groups
- retry pacing counts, last retry reason/backoff, and candidate diversification counts
- host-autolearn enabled state plus learned/penalized host counters
- packet and byte counters
- resolver id, protocol, endpoint, query latency, and failure counters
- resolver fallback state and reason
- network handover classification
- last native error plus a bounded event ring

No packet payloads or packet captures are persisted.

For strategy-probe runs, the native diagnostics path also exposes richer structured state:

- `ScanProgress.strategyProbeProgress` carries the active TCP/QUIC lane, candidate index/total, candidate id, and candidate label while a candidate is running
- `StrategyProbeReport.auditAssessment` carries confidence, matrix coverage, winner coverage, rationale, and warnings for `full_matrix_v1`
- `StrategyProbeReport.targetSelection` records which rotating audit cohort was selected, plus the concrete domain and QUIC hosts that were probed

```mermaid
flowchart LR
    A["Scan request"] --> B{"Scan type"}
    B -- quick_v1 --> C["Fast recommendation\nsmall candidate set"]
    B -- full_matrix_v1 --> D["Full audit\nrotating target cohort"]
    C & D --> E["Candidate planning\nTCP + QUIC lanes"]
    E --> F["Probe execution\nper-candidate with\nretry + diversification"]
    F --> G["Result classification\nper-candidate outcome"]
    G --> H["Winner selection\nconfidence + coverage scoring"]
    H --> I["Report generation\nassessment + warnings"]
```

## Connection Policy and Network Memory

Service startup and live restarts now resolve connection policy through one Kotlin path in `ConnectionPolicyResolver`.

- `NetworkFingerprintProvider` captures a privacy-preserving network fingerprint from transport, validation state, private DNS mode, DNS servers, and either Wi-Fi or cellular identity tuples.
- Only the SHA-256 `fingerprintHash` plus a non-sensitive summary are persisted; raw SSID/BSSID/operator strings are not stored in diagnostics history.
- `remembered_network_policies` stores exact normalized `proxyConfigJson`, optional VPN DNS override, and separate TCP/QUIC/DNS strategy families for validated per-network winners.
- Host autolearn is segmented by `networkScopeKey` in `host-autolearn-v2.json`, so one network does not poison another network's preferred groups.
- Actionable handovers from `NetworkHandoverMonitor` trigger full proxy or proxy+tunnel restarts under the service mutex, then publish a success event used by diagnostics to schedule a hidden `quick_v1` probe for first-seen networks. The probe runs only while the runtime is halted.

```mermaid
flowchart TD
    A["Network change detected\nor service startup"] --> B["NetworkFingerprintProvider\ncapture fingerprint"]
    B --> C["SHA-256 hash"]
    C --> D{"Remembered policy\nfor this hash?"}
    D -- Yes --> E["Apply exact\nproxyConfigJson\n+ VPN DNS override"]
    D -- No --> F["Use current\nUI settings"]
    E & F --> G["Start proxy\n+ tunnel if VPN"]
    G --> H{"Handover detected?"}
    H -- Yes --> I["Re-resolve policy\nfull restart under mutex"]
    I --> B
    H -- No --> J["Steady state\npassive monitoring"]
```

## Current Proxy Strategy Surface

The in-repo Rust stack currently exposes:

- 15 TCP chain step kinds: `split`, `syndata`, `seqovl`, `disorder`, `multidisorder`, `fake`, `fakedsplit`, `fakeddisorder`, `hostfake`, `oob`, `disoob`, `tlsrec`, `tlsrandrec`, `ipfrag2`, `fakerst`
- TUN-egress packet actions: low-TTL TCP fake copy, UDP length-field variation (`udplen`), IPv6 extension-header insertion (`ipv6Ext`), and Lua `rawsend`
- root-helper-backed raw IPv4/IPv6 packet emission through `send_raw_ip_packet` when root mode is enabled
- semantic marker offsets: `host`, `endhost`, `midsld`, `endsld`, `method`, `extlen`, `sniext`, `echext` (ECH extension, 0xFE0D), `payloadend`, `payloadmid`, `payloadrand`, `hostrand`
- adaptive `auto(...)` split markers backed by `TCP_INFO` hints (`snd_mss`, `advmss`, `pmtu`)
- ordered TCP and UDP strategy chains with per-step activation filters
- `seqovl` -- TCP sequence overlap with fake prefix via TCP_REPAIR and raw socket injection (configurable `overlap_size` 1-32 and `fake_mode`)
- `multidisorder` with configurable `inter_segment_delay_ms` (0-100ms) to prevent router burst-reordering
- `ipfrag2` -- IP-level packet fragmentation (DF cleared, MF set, 8-byte aligned) for both TCP and UDP/QUIC, with IPv4 and IPv6 Fragment Extension Header support
- `echext` marker for ECH fragmentation -- graceful no-op when ECH extension absent
- `md5sig` -- TCP MD5 Signature option (Kind=19) injection in both socket-level fake sends and per-packet raw packet construction
- MTProto WebSocket tunnel (`ripdpi-ws-tunnel`) for Telegram traffic through official `kws{dc}.web.telegram.org` gateways with Always/Fallback modes, obfuscated2 validation, and DC normalization
- richer fake TLS mutation controls and built-in fake payload profile libraries for HTTP, TLS, UDP, and QUIC Initial traffic
- host-oriented fake steps such as `hostfake` plus partial `fakedsplit` / `fakeddisorder` approximations on Linux/Android
- automatic block signal detection (8 signal types: HTTP failure-page, HttpRedirect, TlsAlert, SilentDrop, TcpReset, ConnectionFreeze, QuicBreakage, TcpRetransmissions) with 2-confirmation state machine and per-network persistence
- host autolearn segmented per network scope, remembered policy replay, and automatic diagnostics probing/audit with rotating cohorts, confidence scoring, and manual recommendations
- separate TCP, QUIC, and DNS strategy-family labels used by diagnostics, telemetry, and remembered-policy ranking
- adaptive tuning beyond fake TTL, including split placement, TLS record sizing, UDP burst behavior, and QUIC fake-profile selection
- Geneva-style strategy evolution with epsilon-greedy + UCB1 combo exploration across adaptive dimensions
- TCP window clamping (`TCP_WINDOW_CLAMP`) to force small server segments that middleboxes cannot coalesce reliably
- QUIC-level handshake variation: SNI splitting across CRYPTO frames, source port manipulation, dummy UDP prepend, version negotiation trick, and post-handshake connection migration
- DNS-over-QUIC (DoQ, RFC 9250) support alongside DoH, DoT, and DNSCrypt
- 10-second TCP connect timeout to prevent thread exhaustion on unreachable upstream hosts
- retry-stealth pacing with family cooldowns, exponential backoff (300-3000ms), 35% jitter, and cooldown-aware candidate diversification
- entropy padding (popcount/Shannon/combined modes) to counter GFW and middlebox entropy-based detection
- auto TTL with adaptive delta, min/max bounds, derived from server SYN-ACK TTL
- connection freeze detection, on by default (`freeze_window_ms`, `freeze_min_bytes`, `freeze_max_stalls`): ends a relay whose stream stops inside a TLS record or after a full-size record, or whose upload the peer stops acknowledging
- TCP option manipulation: `drop_sack`, `strip_timestamps`, `oob_data` (urgent byte), `tlsminor` (TLS version override), `mod_http` (HTTP header bitflags)
- QUIC fake profiles (`compat_default`, `realistic_initial`), fake host, fake version, low port binding, post-handshake migration
- per-step activation filters on round, payload size, and stream byte ranges
- proxy protocol support: SOCKS5, SOCKS4/4a, HTTP CONNECT, Shadowsocks
- external SOCKS upstream chaining (`ext_socks`)
- delayed upstream connection (`delay_conn`), TCP Fast Open (`tfo`), bounded retries (`max_route_retries`)
- failure-page fingerprint database with provider pattern matching and identification
- VPN tunnel DNS interception with real-to-synthetic IP mapping, LRU cache, and encrypted DNS forwarding
- adaptive profiles: UDP burst (balanced/conservative/aggressive), TLS random record (balanced/tight/wide)
- cache prefix scoping and optional file-backed policy cache persistence

`multidisorder` is DSL/manual-chain only in v1. Express it as a contiguous terminal run such as `tlsrec extlen`, `multidisorder sniext`, `multidisorder host`. It relies on raw IPv4/IPv6 sockets plus TCP repair, similar to `ipfrag2`.

See [proxy-engine.md](proxy-engine.md) for the proxy-specific details and [../packet-strategy-runtime.md](../packet-strategy-runtime.md) for the TUN-egress and root-helper raw packet flow.

## Build Integration

- `core/engine-native/build.gradle.kts` applies `ripdpi.android.rust-native`, which registers `:core:engine-native:buildRustNativeLibs`.
- `build-logic/convention/src/main/kotlin/ripdpi.android.rust-native.gradle.kts` cross-compiles the `native/rust` workspace with Cargo plus the Android NDK linker toolchain.
- `native/rust/.cargo/config.toml` holds the 16 KiB page-size linker flags per Android target.
- The Android build targets these ABIs: `armeabi-v7a`, `arm64-v8a`, `x86`, `x86_64`.
- Local non-release builds default to `ripdpi.localNativeAbisDefault=host`, which derives the ABI from the build host.
- `ripdpi.localNativeAbis=x86_64` is the fast path for emulator-oriented local builds.
- `ripdpi.localNativeAbis` can still override the ABI set explicitly for local debug builds.

## Test Coverage

Native integration is covered at several layers:

- Rust crate tests for config parsing, lifecycle, state machines, fault injection, retry-stealth behavior, and telemetry/logging goldens
- JVM tests for Kotlin wrappers, diagnostics orchestration, service state aggregation, handover-aware policy resolution, and structured golden contracts
- Android instrumentation tests for JNI/service integration and local-network E2E against the real packaged `.so` files
- Linux-only privileged real-TUN tests use separate `linux_tun_e2e` and `linux_tun_soak` entrypoints; smoke runs 50 start/stop/handover iterations and scheduled full runs 500
- nightly/manual soak suites for proxy runtime and diagnostics runtime longevity

Testing commands and CI mapping are documented in [../testing.md](../testing.md).

For runtime refactors, treat the checked-in benchmark and native-size baselines as part of the review surface:

- `scripts/ci/rust-bench-baseline.json` for Criterion output from `native/rust/crates/dev/ripdpi-bench`
- `scripts/ci/native-size-baseline.json` for packaged `.so` size growth
- `scripts/ci/native-bloat-baseline.json` for top text-section and symbol growth

The local commands for those checks are also documented in [../testing.md](../testing.md).

Related architecture notes:

- [Unsafe audit guide](unsafe-audit.md)
- [TCP relay concurrency](tcp-concurrency.md)
- [Native size monitoring](size-monitoring.md)
- [Service session scope](../service-session-scope.md)

## Golden Contracts

Structured telemetry, diagnostics-event payloads, and strategy-probe progress/report payloads are treated as compatibility contracts.

- Rust goldens live under each crate `tests/golden/` directory.
- JVM goldens live under each module `src/test/resources/golden/` directory.
- The default test mode is read-only and fails on unexpected payload changes.
- Set `RIPDPI_BLESS_GOLDENS=1` to rewrite fixtures intentionally, only after explicit user authorization (see [golden discipline](../../.claude/rules/golden-bless-discipline.md)).
- Use `scripts/tests/bless-telemetry-goldens.sh` to refresh the Rust and JVM telemetry/logging goldens together and then sync the Android instrumentation assets.
- Volatile fields are scrubbed before comparison: timestamps, generated ids, dynamic archive file names, and ephemeral loopback ports. Semantic fields such as `state`, `health`, counters, retry pacing/diversification metadata, handover classification, event order, levels, and messages remain strict.

## Direct Native Modules

- `native/rust/crates/dev/ripdpi-cli` (desktop CLI binary -- macOS/Linux)
- `native/rust/crates/android/ripdpi-android`
- `native/rust/crates/android/ripdpi-tunnel-android`
- `native/rust/network/crates/diagnostics/ripdpi-monitor-engine` (plus the `ripdpi-monitor-*` and `ripdpi-diagnostics-*` families)
- `native/rust/network/crates/dns/ripdpi-dns-resolver`
- `native/rust/network/crates/dpi/ripdpi-proxy-config`
- `native/rust/network/crates/dpi/ripdpi-config` -- shared core runtime/CLI config model and parsing
- `native/rust/network/crates/runtime/ripdpi-proxy-runtime`
- `native/rust/network/crates/runtime/ripdpi-telemetry` -- telemetry data structures and contracts
- `native/rust/network/crates/tunnel/ripdpi-tunnel-config` -- tunnel configuration
- `native/rust/network/crates/relay/ripdpi-relay-core` -- shared relay backend orchestration and capability surface
- `native/rust/network/crates/relay/ripdpi-relay-mux` -- reusable relay pooling and multiplex lease management
- `native/rust/network/crates/protocols/ripdpi-xhttp` -- xHTTP transport client for relay mode and Cloudflare Tunnel profiles
- `native/rust/crates/helpers/ripdpi-cloudflare-origin` -- local xHTTP origin helper for Cloudflare Tunnel publish mode
- `native/rust/network/crates/protocols/ripdpi-tuic` -- TUIC v5 relay client
- `native/rust/network/crates/protocols/ripdpi-shadowtls` -- ShadowTLS v3 camouflage client
- `native/rust/crates/helpers/ripdpi-naiveproxy` -- NaiveProxy helper binary used via subprocess management
- `native/rust/network/crates/wireguard/ripdpi-warp-core` -- native WARP runtime plus generic AmneziaWG runtime and codec
- `native/rust/network/crates/wireguard/ripdpi-wireguard-ws` -- WireGuard-over-WebSocket carrier framing and protected-carrier socket seam
- `native/rust/crates/android/ripdpi-warp-android` -- JNI bridge for WARP runtime lifecycle
- `native/rust/network/crates/protocols/ripdpi-ws-tunnel` -- MTProto WebSocket tunnel for Telegram traffic through official web gateways
- `native/rust/network/crates/foundation/ripdpi-ipfrag` -- IP-level packet fragmentation for path optimization (TCP and UDP/QUIC)
- `native/rust/network/crates/dpi/ripdpi-desync` -- packet strategy planning
- `native/rust/network/crates/foundation/ripdpi-failure-classifier` -- connection failure classification and block signal detection
- `native/rust/network/crates/foundation/ripdpi-session` -- session state machine and policy store
- `native/rust/crates/dev/ripdpi-bench` -- benchmarking tools
- `native/rust/network/crates/foundation/ripdpi-packets` -- packet parsing utilities (TLS, HTTP, QUIC markers)
- `native/rust/network/crates/tunnel/ripdpi-tun-driver` -- raw TUN socket handling
- `native/rust/crates/helpers/ripdpi-root-helper` -- standalone privileged helper binary for rooted devices (raw sockets, TCP_REPAIR, IP fragmentation via Unix socket IPC)
- `native/rust/crates/android/ripdpi-relay-android` -- Android bridge layer for relay-native integration tests and support code
- `native/rust/crates/android/android-support`

### Crate dependency graph

```mermaid
flowchart TD
    subgraph "Shipping binaries"
        AND["ripdpi-android\nlibripdpi.so"]
        TAND["ripdpi-tunnel-android\nlibripdpi-tunnel.so"]
        CLI["ripdpi-cli\ndesktop binary"]
        RH["ripdpi-root-helper\nprivileged binary"]
    end

    subgraph "Core runtime"
        RT["ripdpi-proxy-runtime"]
        DSN["ripdpi-desync"]
        CFG["ripdpi-proxy-config"]
        CCFG["ripdpi-config"]
        TELEM["ripdpi-telemetry"]
        DNS["ripdpi-dns-resolver"]
        WST["ripdpi-ws-tunnel"]
        FRAG["ripdpi-ipfrag"]
        SESS["ripdpi-session"]
        FC["ripdpi-failure-classifier"]
        PKT["ripdpi-packets"]
    end

    subgraph "Tunnel"
        TC["ripdpi-tunnel-core"]
        TD["ripdpi-tun-driver"]
    end

    subgraph "Diagnostics"
        MON["ripdpi-monitor-engine"]
    end

    AND --> RT & MON & CFG
    TAND --> TC
    CLI --> RT & CFG & CCFG & TELEM
    RH --> RT & FRAG

    RT --> DSN & DNS & WST & FRAG & SESS & FC & CFG & PKT
    TC --> DNS & TD
    MON --> RT & DNS & CFG
    DSN --> PKT & FRAG
    CCFG --> PKT
```

## Native Test Support Crates

- `native/rust/network/crates/dev/golden-test-support`
- `native/rust/network/crates/dev/local-network-fixture`
- `native/rust/network/crates/dev/native-soak-support`
- `native/rust/crates/dev/repo-test-support`

## Runtime ELF Dependencies

- `libripdpi.so` links against `libc.so`, `libdl.so`, and `liblog.so`.
- `libripdpi-tunnel.so` links against `libc.so`, `libdl.so`, `liblog.so`, and `libm.so`.
- `ripdpi-root-helper` is a standalone ELF binary (not a shared library), links against `libc.so`. Packaged in APK assets at `bin/<abi>/ripdpi-root-helper`, extracted to `filesDir` at runtime, and executed via `su` on rooted devices.

## Documents

- [Proxy engine](proxy-engine.md)
- [TUN-to-SOCKS tunnel](tunnel.md)
- [Debug a runtime issue](debug-runtime-issue.md)
- [testing coverage](../testing.md)
