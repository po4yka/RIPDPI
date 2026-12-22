# Proxy Engine

## Role in RIPDPI

The local SOCKS5 proxy is implemented by the in-repo Rust native module.

- Proxy mode: the app exposes the local SOCKS5 proxy directly.
- VPN mode: the app starts the same local SOCKS5 proxy first, then routes TUN traffic through the TUN-to-SOCKS tunnel.

The built shared library is `libripdpi.so`.

## Owned-Stack Boundary

Not every RIPDPI-managed request now goes through the local SOCKS5 proxy.

- App-originated traffic from the RIPDPI Browser and the repo-local `SecureHttpClient` uses `OwnedStackBrowserService` in `:core:service`.
- On Android 14+ / API 34+, that path can use platform `HttpEngine` opportunistically. Android 17 / API 37 adds confirmed-ECH gating for authorities with fresh `ECH_CAPABLE` DNS evidence or explicit `xml-v37` overrides. Platform attempts retry H2-only before falling back to the native owned TLS path.
- This document covers the local proxy runtime used for proxy mode, VPN mode, diagnostics probes, relay transports, and localhost policy replay. The owned-stack path is adjacent to it, not a replacement for it.

## Call Chains

### Desktop CLI (macOS/Linux)

`main()` -> `ripdpi_config::parse_cli(args)` -> `ProcessGuard::prepare()` -> `runtime::run_proxy(config)`

The CLI binary (`ripdpi`) wraps the same `ripdpi-proxy-runtime` and `ripdpi-config` used by Android, with no JNI. Signal handling (SIGINT/SIGTERM/SIGHUP) uses the existing `ProcessGuard`. Telemetry is emitted via `tracing` to stderr.

```bash
(cd native/rust && cargo run -p ripdpi-cli -- -p 1080 -x 1)      # info logging
(cd native/rust && RUST_LOG=debug cargo run -p ripdpi-cli)       # override via env
```

Relevant sources:

- `native/rust/crates/dev/ripdpi-cli/src/main.rs`
- `native/rust/crates/dev/ripdpi-cli/src/telemetry.rs`

### Address selection for local TCP connections

When a client supplies a domain name and the proxy resolves it locally, the proxy queries A and, if IPv6 is enabled, AAAA in parallel. Concurrent lookups of the same query in the same proxy session can share an upstream exchange. A change of resolver, network or socket protection context starts a separate exchange. The proxy interleaves distinct answers from the two families and checks the route and access rules for each address. If a connection stalls, it starts another eligible address after a short delay. An immediate failure starts the next attempt sooner. Only the selected connection receives client data. Configured edge and tunnel preferences keep their order.

### Automatic retries for a silent TCP destination

After two connection attempts exhaust their retries without a reply because of a timeout, the proxy can pause automatic retries for that destination for five minutes. It starts the pause only if another host on the same network replied less than one minute ago. Each new connection still gets an initial attempt, including normal IPv4/IPv6 address selection. An ordinary request or a diagnostic recheck that receives a reply clears the pause. Further timeouts during the pause do not extend it.

The destination is the name supplied by the proxy client and its port, or the IP address and port when the client supplies an address. The proxy keeps this history in bounded memory. A change in the network identity reported by Android or a proxy restart clears it. A standalone proxy without network snapshots keeps the history for its session.

### Local names on a selected Wi-Fi network

In Android proxy mode, a user can enable local DNS for the current Wi-Fi network in DNS settings. The settings show which resolver serves that network. A SOCKS client can then use a name such as `printer` or `nas.home.arpa`. Android resolves it on the selected physical network, with that network's search domains and Private DNS settings. If Android uses an external DNS provider on this Wi-Fi network, that provider can receive the lookup.

If the rule is off, the network cannot be identified, or the device switches networks during the lookup, the proxy refuses the private name. It never retries that name on the public encrypted resolver. The proxy accepts IPv4 and unscoped IPv6 answers. An IPv6 link-local address that requires an interface identifier cannot be used. Public names continue to use the configured proxy DNS path. VPN packet interception follows the VPN split-DNS policy.

### Transparent TCP ingress

`-E` / `--transparent` selects raw TCP ingress on Linux and Android. The OS supplies the original destination through `SO_ORIGINAL_DST` or `IP6T_SO_ORIGINAL_DST`. The listener does not read a SOCKS or HTTP request and sends no proxy success reply.

- Bind this mode to loopback with no inbound auth token. A non-loopback bind or a token with Transparent is rejected.
- Install redirect rules outside the proxy. Exclude the proxy's own outbound sockets from those rules to prevent recursive capture. Starting the proxy does not install firewall rules or enable root mode.
- `-X` rejects logical IPv6 destinations. IPv4-mapped addresses use their canonical IPv4 family. A separately configured relay carrier retains its own address family.
- The Linux adapter retains a returned IPv6 scope ID. It does not infer a missing interface.
- The self-connect check uses the actual listener coverage. A separate local service can use the same port on another address; actual wildcard and dual-stack self targets remain denied.
- Runtime shutdown cancels a pending TCP connect as well as active relay sockets.

Android Proxy command-line preferences can select this mode, but usable traffic still requires working OS redirect rules and kernel support. The normal Android VPN path uses an authenticated TUN-to-SOCKS session and cannot select Transparent. Other host platforms reject connections when original-destination lookup is unavailable.

### Android Proxy mode

`RipDpiProxyService.startProxy()` -> `ConnectionPolicyResolver.resolve()` -> `RipDpiProxy.startProxy()` -> `jniCreate(configJson)` -> `jniStart(handle)` -> `runtime::create_listener()` -> `runtime::run_proxy_with_embedded_control()`

### Android VPN mode

`RipDpiVpnService.startProxy()` -> `ConnectionPolicyResolver.resolve()` -> `RipDpiProxy.startProxy()` -> `jniCreate(configJson)` -> `jniStart(handle)` -> `runtime::create_listener()` -> `runtime::run_proxy_with_embedded_control()`

### App-owned request path (owned-stack)

`OwnedStackBrowserViewModel` / `SecureHttpClient` -> `OwnedStackBrowserService.execute(...)` -> platform `HttpEngine` when available (confirmed-ECH gated on Android 17 when required) -> H2-only retry -> native owned TLS fallback

### VPN localhost hardening

VPN mode now treats the local proxy endpoint as a session-local runtime detail instead of reusing the persisted manual proxy port.

- Proxy mode still binds the configured `proxyPort` and exposes it directly to the user.
- VPN mode applies runtime-only `sessionOverrides` after payload parsing: `listenUnixPath=<filesDir>/px-<32 hex>` for an owner-only Unix socket with no TCP bind, and `authToken=<fresh token>` for mandatory local auth. `listenUnixPath` requires `authToken` and excludes `listenPortOverride`. Encrypted DNS through the proxy uses the same Unix upstream: DoH and ODoH run HTTP/1.1 over TLS over a SOCKS5 CONNECT on the Unix stream, DoT and DNSCrypt run over a SOCKS5 CONNECT on the Unix stream, and the resolver authenticates with the session credentials. DoQ through a SOCKS route is refused.
- The same override layer is applied to both UI-config and command-line-config VPN sessions. No AppSettings schema change and no new CLI flag were added.
- `ProxyRuntimeSupervisor.start()` waits for readiness, polls proxy telemetry, and resolves the actual `listenerAddress` (the literal `unix`) into a concrete endpoint before tun2socks starts.
- If the proxy becomes ready but never publishes a listener address, VPN startup fails closed instead of falling back to `1080`.
- Initial VPN start and handover restart rotate both the auth token and the listener (a new socket path). DNS-only tunnel rebuilds reuse the current endpoint because the proxy is not restarted.

Resolved endpoint shape handed from proxy startup to the TUN bridge:

```text
unix_path=<filesDir>/px-<32 hex>
username=ripdpi
password=<session auth token>
```

The path never appears in logs, telemetry, or exports. The Unix listener refuses SOCKS5 without authentication, SOCKS4, HTTP proxy requests without the credentials, and transparent requests. It serves UDP only through the private association (`05 80 00 01 00 00 00 00 00 00`, the `RUF1` preface, then one byte with `SCM_RIGHTS` that carries one end of an `AF_UNIX` `SOCK_DGRAM` socketpair). It refuses standard UDP ASSOCIATE. A relay that the proxy aborts reaches the app as end of stream, not as a reset. See `docs/architecture/CONFIG_CONTRACTS.md` for the full contract.

That same token is enforced on all local proxy protocols already guarded by the native `auth_token` path:

- SOCKS5 requires RFC 1929 username/password auth
- HTTP CONNECT requires valid `Proxy-Authorization`

Relevant sources:

- `core/service/src/main/kotlin/com/poyka/ripdpi/services/RipDpiProxyService.kt`
- `core/service/src/main/kotlin/com/poyka/ripdpi/services/RipDpiVpnService.kt`
- `external/android-libraries/core/engine/src/main/kotlin/com/poyka/ripdpi/core/RipDpiProxy.kt`
- `external/android-libraries/core/engine/src/main/kotlin/com/poyka/ripdpi/core/NetworkDiagnostics.kt`
- `native/rust/crates/android/ripdpi-android/src/lib.rs`
- `native/rust/network/crates/runtime/ripdpi-proxy-runtime/src/runtime.rs`
- `native/rust/network/crates/diagnostics/ripdpi-monitor-engine/src/lib.rs`

## QUIC ClientHello recognition

The UDP proxy and TUN observers collect Initial CRYPTO ranges from successive
datagrams on the same flow. Once all bytes of a QUIC v1 or v2 ClientHello
arrive, the observer reports the visible server name if present. Original
datagrams continue on their normal path during observation. A retransmission
with identical bytes can fill a gap. Conflicting bytes discard an incomplete
observation. Packet editing still uses positions in the current datagram.

## Methods Actually Used

| Method | Defined in | Reached from | When it is used | Purpose |
| --- | --- | --- | --- | --- |
| `ripdpi_config::parse_cli` | `native/rust/network/crates/dpi/ripdpi-config/src/lib.rs` | `jniCreate(configJson)` | Command-line mode only | Parses user-supplied CLI arguments into a `RuntimeConfig`. |
| `ripdpi_config::parse_hosts_spec` | `native/rust/network/crates/dpi/ripdpi-config/src/lib.rs` | `jniCreate(configJson)` | UI mode host list setup | Parses the app host list string into normalized host rules. |
| `ripdpi_proxy_runtime::create_listener` | `native/rust/network/crates/runtime/ripdpi-proxy-runtime/src/runtime.rs` | `jniStart(handle)` | Start only | Opens the local listening socket for the proxy runtime. |
| `ripdpi_proxy_runtime::run_proxy_with_embedded_control` | `native/rust/network/crates/runtime/ripdpi-proxy-runtime/src/runtime.rs` | `jniStart(handle)` | Always after session start | Runs the Rust proxy loop on the listener owned by the native session, with session-local shutdown state, telemetry sink, and runtime context. |
| `EmbeddedProxyControl::request_shutdown` | `native/rust/network/crates/runtime/ripdpi-proxy-runtime/src/lib.rs` | `jniStop(handle)` | Stop path | Signals the active embedded proxy session to exit without relying on standalone daemon/process control. |
| `platform::detect_default_ttl` | `native/rust/network/crates/runtime/ripdpi-proxy-runtime-adapter/src/platform.rs` via `ripdpi-runtime-platform::capability` | `runtime::run_proxy_with_embedded_control` | When custom TTL is not supplied | Detects the system default TTL before the proxy loop starts. |
| `MonitorSession::start_scan` | `native/rust/network/crates/diagnostics/ripdpi-monitor-engine/src/lib.rs` | `NetworkDiagnostics.jniStartScan()` | Diagnostics screen | Starts an active diagnostics session with structured phase progress, live strategy-candidate progress, and reports. |
| `MonitorSession::poll_progress_json` / `take_report_json` / `poll_passive_events_json` | `native/rust/network/crates/diagnostics/ripdpi-monitor-engine/src/lib.rs` | `NetworkDiagnostics` JNI methods | Diagnostics screen | Returns scan progress, scan report, and scan-time native events. |

## UI Mode Compatibility

The Android bridge now uses a handle-based session contract instead of exposing raw listener fds to Kotlin.

- `jniCreate(configJson)` validates and stores a native proxy session, then returns an opaque handle.
- `jniStart(handle)` is still blocking.
- `jniStop(handle)` still uses `shutdown(listener_fd, SHUT_RDWR)` to wake the listener and then requests runtime shutdown.
- `jniDestroy(handle)` frees the native session after the blocking start call unwinds.

The wrapper also keeps the previous host-group arrangement used by the Android UI bridge:

- `HostsMode.Whitelist` inserts a host-filter-only group before the main action group.
- `HostsMode.Blacklist` puts the host filter on the main action group.

The naming comes from the Android settings model; the bridge preserves that host-group order as a compatibility contract.

## Current RIPDPI-native Strategy Surface

The proxy engine exposes a broad typed strategy surface.

### Config translation

Android UI mode, diagnostics recommendation drafts, and automatic-probing candidate overlays all pass through the shared `ripdpi-proxy-config` crate before the runtime starts. That keeps the Kotlin UI model, diagnostics monitor, and native runtime aligned around one config shape instead of three loosely matching serializers.

The same JSON path is also used to replay validated remembered network policies. `RipDpiProxyJsonPreferences` can apply an exact normalized `proxyConfigJson` with a fresh `networkScopeKey` and runtime context, instead of rebuilding the policy from today's UI settings.

### Circular TCP rotation

The native strategy bridge now supports optional per-connection TCP chain rotation through `chains.tcpRotation`.

- Rotation is JSON/config driven only in this slice. There is no new AppSettings field or Compose surface.
- Only TCP chains rotate. The base group's fake-packet settings, QUIC config, parser variants, activation filters, and route/group selection remain inherited.
- Rotation boundaries are per outbound round on the same socket. RIPDPI does not rewrite an in-flight payload mid-send.
- The relay activates rotation only after the connection has already completed its first successful outbound and first-response exchange. Initial connect and first-response failures still use the existing cross-connection route/group retry path.
- Failure signals come from the existing first-response classifier (redirect/TLS alert/reset-class style failures), connection close/reset during the first-response window for that round, and `TCP_INFO` retransmission deltas.
- When a threshold trips, the current round finishes unchanged and the next outbound round swaps `actions.tcp_chain` to the next candidate in the ordered rotation list, wrapping modulo the candidate count.

`chains.tcpRotation` shape:

```json
{
  "chains": {
    "tcpSteps": [
      { "kind": "tlsrec", "marker": "extlen" },
      { "kind": "split", "marker": "host+2" }
    ],
    "tcpRotation": {
      "fails": 3,
      "retrans": 3,
      "seq": 65536,
      "rst": 1,
      "timeSecs": 60,
      "candidates": [
        { "tcpSteps": [ /* replacement tcp chain */ ] }
      ]
    }
  }
}
```

Each candidate supplies only a replacement `tcpSteps` chain. Everything else is inherited from the base group for that connection.

### Conditional TCP step execution

TCP chain steps now support runtime branching through the existing `activationFilter` path rather than a separate condition AST.

- The predicates are available only on TCP step activation filters. Group activation windows and UDP steps reject them during Kotlin validation and native config conversion.
- Predicate evaluation happens per outbound TCP write during planning. If a step does not match, that step is skipped and later steps still run normally.
- TCP-state predicates are ANDed with the existing `when_round`, `when_size_*`, and `when_stream_*` filters.
- Unknown TCP state fails closed for that predicate. RIPDPI skips the step instead of guessing.
- `tcp_has_ech` is derived from the current outbound TLS payload's markers, not from persistent socket state.
- `tcp_has_timestamp`, `tcp_window_below` and `tcp_mss_below` read plain `TCP_INFO`. The probe never enters `TCP_REPAIR`, because the relay reads the same socket on another thread. The receive window comes from `tcpi_rcv_wnd`, which needs Linux 6.2 or later; on an older kernel the window is unknown and `tcp_window_below` fails closed. `tcp_mss_below` falls back to the segment hints when `TCP_INFO` reports no MSS.

Supported TCP predicates (config field names; JSON uses the camelCase forms `tcpHasTimestamp` / `tcpHasEch` / `tcpWindowBelow` / `tcpMssBelow`):

- `tcp_has_timestamp=true|false` -- whether the negotiated TCP connection has timestamps
- `tcp_has_ech=true|false` -- whether the current outbound TLS payload contains an ECH extension
- `tcp_window_below=<u16>` -- current advertised receive window is below the threshold
- `tcp_mss_below=<u16>` -- negotiated MSS is below the threshold

Example chain DSL:

```text
fake(tcp_has_timestamp=true)
fake(tcp_has_timestamp=false,when_round=1)
tlsrec(extlen,tcp_has_ech=true)
split(host+1,tcp_window_below=4096,tcp_mss_below=1300)
```

Equivalent JSON fragment:

```json
{
  "chains": {
    "tcpSteps": [
      {
        "kind": "fake",
        "activationFilter": {
          "tcpHasTimestamp": true
        }
      },
      {
        "kind": "tlsrec",
        "marker": "extlen",
        "activationFilter": {
          "tcpHasEch": true
        }
      }
    ]
  }
}
```

### TCP flag manipulation

TCP chain steps now support explicit TCP flag overrides on both fake packets and original payload packets.

- Shared fields across proto, Kotlin, JSON, and Rust config: - `tcp_flags_set` - `tcp_flags_unset` - `tcp_flags_orig_set` - `tcp_flags_orig_unset`
- Supported flag names: `fin`, `syn`, `rst`, `psh`, `ack`, `urg`, `ece`, `cwr`, `ae`, `r1`, `r2`, `r3`
- Import accepts decimal or hex numeric masks as well as named masks, but the stored representation is always normalized to lower-case pipe-separated names in canonical bit order.

Validation rules:

- Fake masks are allowed only on steps that emit synthetic TCP packets: `fake`, `fakedsplit`, `fakeddisorder`, `hostfake`, `seqovl`, and `fakerst`
- Original masks are allowed only on steps that emit original payload bytes: `split`, `syndata`, `disorder`, `multidisorder`, `fake`, `fakedsplit`, `fakeddisorder`, `hostfake`, and `ipfrag2`
- `fakerst` is fake-only, and its fake `unset` mask must not contain `rst` (the step would then emit a packet without RST)
- `fakerst` requires root mode: Kotlin chain validation rejects it, and `runtime_config_from_ui` drops it (including inside `tcpRotation` candidates) when `root_mode` is false, so a saved config still starts
- `oob` and `disoob` reject all four mask fields in v1
- Set and unset masks for the same target must not overlap

Runtime semantics:

- Fake packet flag overrides are applied by the shared raw TCP segment builder used by fake sends, fake RST, seq-overlap helpers, multi-disorder, and TCP IP fragmentation.
- For `seqovl`, fake flag overrides modify the single TCP header shared by the fake prefix and genuine bytes. They do not create a separate fake-only segment.
- Original-payload flag overrides do not use normal stream writes. The runtime sends the payload through the raw TCP / TCP_REPAIR path and then queues the same bytes as already sent in the repair-mode send queue, exactly like other raw original-payload techniques.
- If the required raw capability is unavailable, RIPDPI fails closed instead of silently sending the original payload with the kernel's default flags.

Example DSL:

```text
[tcp]
fake host+1 tcp_flags=fin|syn tcp_flags_unset=ack
split host+1 tcp_flags_orig=psh|urg tcp_flags_orig_unset=ece
```

Equivalent JSON fragment:

```json
{
  "chains": {
    "tcpSteps": [
      {
        "kind": "fake",
        "marker": "host+1",
        "tcpFlagsSet": "fin|syn",
        "tcpFlagsUnset": "ack"
      },
      {
        "kind": "split",
        "marker": "host+1",
        "tcpFlagsOrigSet": "psh|urg",
        "tcpFlagsOrigUnset": "ece"
      }
    ]
  }
}
```

### Fake send failures and replay

Opaque fake and ordered sends report uncertain payload commitment separately
from the exact byte count. The runtime does not replay a request after this
outcome, even when a pre-emission failure is possible. Raw-to-stream downgrade
is allowed only before raw emission starts. HostFake checks raw capability
before its plain split fallback. FakeDisorder probes TTL one and restores the
real TTL before it enters the opaque sender; later send errors cannot trigger
a second send of the prefix.
The first genuine FakeDisorder segment can use an explicit TTL of one. This
override does not change the normal socket TTL used for restoration.

### Fake ordering variants

Fake-family TCP steps also support zapret-style ordering control for how fake and genuine spans are emitted on a single outbound write.

- Shared fields across proto, Kotlin, JSON, and Rust config: - `fake_order` - `fake_seq_mode`
- DSL tokens: - `altorder=<0|1|2|3>` - `seqmode=<duplicate|sequential>`
- Supported step kinds: - `fake` - `fakedsplit` - `fakeddisorder` - `hostfake`

Ordering semantics:

- `altorder=0`: fake before each genuine span
- `altorder=1`: all fake spans first, then all genuine spans
- `altorder=2`: genuine span first, then its corresponding fake span
- `altorder=3`: all genuine spans first, then all fake spans

Step-specific behavior:

- `fake` is treated as a one-region case: - `0` and `1` both collapse to fake(s) before the original payload - `2` and `3` both collapse to the original payload before fake(s)
- `fakedsplit` and `fakeddisorder` use the full two-region ordering model
- `hostfake` keeps prefix bytes before the host and suffix bytes after the host in their normal positions.
- `hostfake` with `altorder=0` and `seqmode=duplicate` keeps its default layout: the whole fake host, the real host, then the whole fake host again. A resolved `midhost=` splits only the real host. Both whole-host fakes use sequence offset zero. This is an exception to the general `altorder=0` rule.
- With a resolved `midhost=`, the other `hostfake` order and sequence combinations use the full two-region model. For example, `altorder=0 seqmode=sequential` sends the first fake part, first real part, second fake part, then second real part. Changing the sequence mode can therefore change packet boundaries and order as well as sequence offsets.
- Without `midhost=`, `hostfake` accepts only `altorder=0`. Both sequence modes send the whole fake host, real host, then whole fake host. `duplicate` gives both fakes offset zero; `sequential` gives the second fake an offset equal to the fake host length. The real host keeps offset zero.

Sequence behavior:

- `duplicate` preserves current behavior: every fake packet reuses the original stream sequence for its target region
- `sequential` advances later fake packet sequence numbers in emission order by the byte lengths of earlier fake packets
- genuine/original packets keep the normal real stream sequence

Runtime policy:

- For `fake`, `fakedsplit`, and `fakeddisorder`, non-default `altorder` or `seqmode=sequential` selects the ordered raw TCP sender. It requires TCP repair and raw-socket access through the local process or a registered root helper.
- Ordered batches that exceed the negotiated MSS or route MTU are rejected before the first packet is sent. An unavailable size limit also causes rejection. The MSS check includes extra fake TCP options; negotiated timestamps are counted once. The ordered sender does not split those packets.
- Default order with duplicate sequencing and no raw-only options can use the Linux/Android stream fake transport. Configured secondary payloads and timestamp modifiers select raw transport. If the sender cannot apply them, it returns an error instead of silently dropping the selected feature.
- Exact raw requirements, including TCP flag overrides, return errors if the required sender cannot run. An error's fallback label does not itself send a replacement payload. Check the actual runtime receipt and the selected executor rather than assuming a plain split occurred.
- Host capability probes establish individual prerequisites. Packet capture and a peer payload check are required to establish actual fake bytes, packet order, and complete delivery; they are also required before claiming a DPI effect.
- `hostfake` rejects non-default `altorder` without `midhost=` in both Kotlin and native validation.
- `hostfake` accepts `random=true` or `random=false` in the DSL. This maps to the default-false `randomFakeHost` JSON field and survives saved settings and recommendations. False is omitted from JSON. Other step kinds reject this DSL option. Normal sends already use a fresh seed; the explicit flag makes the hostname generator choose its own fresh seed.

Example DSL:

```text
[tcp]
tlsrec extlen
fakedsplit host+1 altorder=1
```

```text
[tcp]
hostfake endhost+8 midhost=midsld host=googlevideo.com altorder=2 seqmode=sequential
```

Equivalent JSON fragment:

```json
{
  "chains": {
    "tcpSteps": [
      {
        "kind": "tlsrec",
        "marker": "extlen"
      },
      {
        "kind": "fakedsplit",
        "marker": "host+1",
        "fakeOrder": "1",
        "fakeSeqMode": "duplicate"
      }
    ]
  }
}
```

### IPv4 ID control

RIPDPI also exposes a group-wide IPv4 Identification mode on the fake-packet surface. This is intentionally not a per-step DSL field because the policy belongs to the shared raw IPv4 packet builders.

- Supported values: empty/default, `seq`, `seqgroup`, `rnd`, `zero`
- Kotlin / JSON field: `ipIdMode`
- Proto field: `ip_id_mode`
- UI surface: Advanced Settings fake-packet selector

Allocator semantics:

- The main runtime owns a per-flow IPv4 ID allocator.
- One unfragmented IPv4 datagram consumes one ID.
- One IPv4 fragment pair consumes one shared ID.
- Multi-packet fake batches consume contiguous IDs in transmit order.
- IPv6 ignores this setting because there is no IPv6 IP ID field.

Mode behavior:

- `seq`: monotonic per-flow IDs for raw-built IPv4 datagrams
- `seqgroup`: same monotonic sequence, but mixed fake+original TCP paths promote the original payload onto the raw/TCP_REPAIR replacement-socket path so fake and original packets participate in the exact same ID stream
- `rnd`: randomized non-zero IDs
- `zero`: unsupported for raw IPv4 TCP on the `IP_HDRINCL` backend; fails before transmission. IPv6 ignores this IPv4-only setting.

Fail-closed behavior:

- `seqgroup` correctness is prioritized over partial compatibility.
- If a mixed fake+original TCP technique would need raw promotion to keep exact sequencing and the required raw/TCP_REPAIR path is unavailable, RIPDPI fails that send closed instead of silently emitting a kernel-stream original with a mismatched ID.
- Root-helper IPC takes explicit IPv4 identification values from the main runtime so rooted and non-rooted paths consume the same reserved sequence.

Example JSON:

```json
{
  "fakePackets": {
    "ipIdMode": "seqgroup"
  }
}
```

### Markers and chains

The runtime now supports:

- semantic marker offsets such as `host`, `endhost`, `midsld`, `method`, `extlen`, and `sniext`
- adaptive markers such as `auto(balanced)` and `auto(host)` that resolve per payload from live `TCP_INFO`
- ordered TCP and UDP chain steps with per-step activation filters, runtime TCP-state predicates on TCP steps, and group activation windows
- fake-family ordering control through `altorder` and `seqmode`, including raw sequential fake sequencing when requested
- general TCP flag crafting for both fake packets and original payload packets through per-step set/unset masks
- group-wide IPv4 ID control for raw IPv4 TCP and fragmentation paths, including exact `seqgroup` promotion for mixed fake/original flows
- grouped `multidisorder` TCP runs where each contiguous terminal step contributes one marker and the runtime sends the resulting regions in reverse order

For `multidisorder`, the first declared marker sets the original TCP flags and inter-segment delay for the whole run. Default fields on later markers inherit these values. A non-default field on a later marker must agree with the first marker, or configuration validation rejects the chain. Sorting, duplicate positions, activation and empty regions do not select a different settings owner.

The root helper accepts large multidisorder requests only after it advertises command-specific bulk support. Payload and segment limits apply before privileged dispatch. A legacy helper retains the control-frame limit. If a grouped send fails after delivery can have started, the runtime marks delivery as uncertain and does not automatically replay the original request.

#### TCP chain step kinds (complete reference)

| Kind | Description | Key parameters | Platform |
| --- | --- | --- | --- |
| `split` | TCP segmentation at marker offset | offset | All |
| `syndata` | Split whose first chunk rides the SYN through TCP Fast Open when a server cookie is cached; replay-safe payloads only; first send step | offset | Linux/Android (plain split elsewhere) |
| `seqovl` | Sequence overlap -- fake prefix sent with seq shifted back via TCP_REPAIR, server discards overlap, DPI caches fake | offset, `overlap_size` (1-32, default 12), `fake_mode` (`profile` or `rand`) | Linux/Android |
| `disorder` | Send segment with TTL trick (DPI sees, server ignores expired packet) | offset | All |
| `multidisorder` | Split at 2+ markers, send resulting 3+ segments in reverse order via raw sockets | 2+ marker offsets, `inter_segment_delay_ms` (0-500, default 0; helper total delay at most 1000 ms) | Linux/Android |
| `fake` | Fake packet (TTL/checksum-invalidated) before real payload | TTL, `md5sig` | All |
| `fakedsplit` | Fake-backed split at marker | TTL, `md5sig`, offset | Linux/Android; default stream transport, ordered/exact variants require raw access |
| `fakeddisorder` | Fake-backed disorder approximation | TTL, `md5sig`, offset | Linux/Android; default stream transport, ordered/exact variants require raw access |
| `hostfake` | Fake packet with spoofed hostname | `midhost_offset`, `fake_host_template` | Linux/Android (raw fake-packet path) |
| `oob` | Out-of-band urgent data byte injection | `oob_data` byte | Linux/Android |
| `disoob` | Disorder + OOB combination | `oob_data` byte | Linux/Android |
| `tlsrec` | TLS record splitting at extension boundary | offset (e.g. `extlen`, `sniext`, `echext`) | All |
| `tlsrandrec` | Random TLS record fragmentation | `fragment_count`, `min_fragment_size`, `max_fragment_size` | All |
| `ipfrag2` | IP-level packet fragmentation (DF cleared, MF set, 8-byte aligned offset) | offset | Linux/Android |
| `fakerst` | Rooted fake TCP RST emission before the original payload write | `fake_tcp_flags` | Rooted (requires root mode) |

A `tlsrec` step permits at most 1024 offset iterations, including zero and duplicate
positions. A larger repeat count causes a planner error. The runtime then uses
the existing plain-payload fallback instead of sending a partial record change.

`oob` and `disoob` require native TCP send-stage waiting on Linux or Android. Planner and
packet-oracle unit tests on other hosts do not establish runtime support. On an
unsupported host, the send-stage error can occur after the prefix and urgent byte
were sent.

Native `multidisorder` and `ipfrag2` require raw IPv4 sockets and TCP_REPAIR. When IPv6 is enabled, they also require raw IPv6 sockets. The runtime checks these capabilities at startup and rejects the configuration if a required capability is absent. Native `multidisorder` does not automatically fall back to `split` after a raw send error. A missing root helper can select the local raw path, which still requires process privileges.

A `multidisorder` planning error uses ordinary TCP delivery and reports `PlanFailedPlainFallback`. For example, resolved active markers can fail to form three non-empty regions. A chain skipped by activation reports `ActivationSkipped`. These outcomes do not mean that multidisorder ran. The separate `seqovl` executor can fall back to `split` when its raw operation is unavailable.

#### TCP desync pipeline

```mermaid
flowchart TD
    A["Outbound TCP payload"] --> B{"Activation filter matches?"}
    B -- No --> PASS["Pass through unchanged"]
    B -- Yes --> C{"Step kind"}
    C -- split --> D["TCP segmentation at marker"]
    C -- seqovl --> E["TCP_REPAIR + shifted seq\n+ fake prefix via raw socket"]
    C -- disorder --> F["Send with TTL trick\nDPI sees, server ignores"]
    C -- multidisorder --> G["Split at N markers\nreverse-order via raw sockets\n+ optional inter-segment delay"]
    C -- "fake / fakedsplit\nfakeddisorder" --> H["Build fake payload\nset TTL + md5sig\nsend fake, then real"]
    C -- "ipfrag2" --> I["IP-level fragmentation\nDF=0, MF=1, 8B aligned\nvia raw socket"]
    C -- "tlsrec / tlsrandrec" --> J["TLS record splitting\nat extension boundary"]
    C -- "oob / disoob" --> K["Urgent byte injection\n+ optional disorder"]
    C -- hostfake --> L["Fake with spoofed SNI\nvia midhost_offset template"]
    D & E & F & G & H & I & J & K & L --> M["Upstream server"]
```

#### Offset markers (complete reference)

| Marker | Description |
| --- | --- |
| `host` | Start of HTTP Host or TLS SNI hostname |
| `endhost` | End of hostname |
| `midsld` | Middle of second-level domain (e.g. `yout\|ube` in youtube.com) |
| `endsld` | End of second-level domain |
| `method` | Start of HTTP method |
| `extlen` | TLS extensions length field |
| `sniext` | Start of TLS SNI extension |
| `echext` | Start of TLS ECH extension (type 0xFE0D) -- graceful no-op when ECH absent |
| `payloadend` | End of payload |
| `payloadmid` | Midpoint of payload |
| `payloadrand` | Random offset within payload |
| `hostrand` | Random offset within hostname |
| `auto(balanced)` | Adaptive offset from TCP_INFO (balanced heuristic) |
| `auto(host)` | Adaptive offset from TCP_INFO (host-aware heuristic) |
| `auto(sniext)` | Adaptive SNI extension offset |
| `auto(midsld)` | Adaptive mid-SLD offset |
| `auto(endhost)` | Adaptive end-of-host offset |
| N (integer) | Absolute byte offset |

All markers support delta arithmetic: `sniext+1`, `echext+4`, `host-2`.

#### UDP chain step kinds for QUIC handshake variation

- `DummyPrepend` (aliases: `dummy_prepend`) -- random UDP datagram before QUIC Initial to reset middlebox flow state
- `QuicSniSplit` (aliases: `quic_sni_split`) -- re-encrypt Initial with ClientHello split across CRYPTO frames
- `QuicFakeVersion` (aliases: `quic_fake_version`) -- replace QUIC version field to alter parser assumptions on the path
- `IpFrag2Udp` (wire name: `ipfrag2_udp`) -- IP-level fragmentation of QUIC Initial packet (8-byte aligned)

Additional QUIC chain step kinds accepted by the parser (`native/rust/network/crates/dpi/ripdpi-proxy-config/src/convert/chain/udp.rs::parse_udp_chain_step_kind`): `fake_burst`, `quic_crypto_split`, `quic_padding_ladder`, `quic_cid_churn`, `quic_packet_number_gap`, `quic_version_negotiation_decoy`, `quic_multi_initial_realistic`.

The native parser matches literal wire strings: it accepts a collapsed all-lowercase spelling and a snake_case spelling for most kinds (e.g. `quicsnisplit` or `quic_sni_split`). It does **not** lowercase its input, so raw PascalCase (`QuicSniSplit`) is rejected with an unknown-kind error -- the Kotlin layer lowercases wire names before they reach Rust. Exceptions accepted in their exact snake form only: `fake_burst` and `ipfrag2_udp`.

`quic_sni_split` accepts counts from 0 through 64. The sum of its counts in one
group must not exceed 64, including repeated CLI flags. Zero disables that
step. The planner also limits direct Rust models to 64 split packet copies.

The method requires a complete ClientHello within one UDP datagram. It can
combine CRYPTO data from several Initial packets in that datagram. It does
not assemble data across datagrams or decrypt ECH Inner; the split uses the
visible SNI in ClientHelloOuter. Both new CRYPTO frames remain in one packet.

A rebuilt split packet is skipped if it exceeds the original datagram size
or 65,507 bytes. If an ordinary optional write has a local send error before the original,
the UDP adapter restores the default TTL and attempts the original once.
Required TTL restoration and original-send errors remain errors. Recovery
records a fallback instead of a completed technique. Relay paths still skip
optional packet mutation. Other flow errors remain fatal.

#### TUN-egress packet action kinds

The VPN tunnel can apply packet actions before forwarding the original session to the local SOCKS5 bridge:

- `fake` -- optional low-TTL TCP copy emitted from the TUN path
- `udplen` -- UDP length-field variation with raw IPv4 **and IPv6** packet emission; emitted only under VpnMode (TUN egress). In proxy/loopback mode (no raw-socket capability) the step is a silent no-op
- `ipv6Ext` -- IPv6 extension-header insertion with raw IPv6 packet emission
- Lua `rawsend` -- explicit raw packet emission requested by a parsed Lua strategy

```mermaid
flowchart LR
    A["TUN packet"] --> B["Strategy chain"]
    B --> C{"Action"}
    C -- fake --> D["Low-TTL TCP copy"]
    C -- udplen --> E["UDP length-field variation"]
    C -- ipv6Ext --> F["IPv6 extension headers"]
    C -- rawsend --> G["Lua raw packet"]
    D & E & F & G --> H["send_raw_ip_packet"]
    H --> I["root-helper socket\nwhen enabled"]
    A --> J["Original session\nSOCKS5 bridge"]
```

See [../packet-strategy-runtime.md](../packet-strategy-runtime.md) for the Android service, root-helper, and tunnel lifecycle details.

### Packet-owned TCP techniques

#### Sequence overlap (seqovl)

Sends a fake prefix with TCP sequence number shifted backward by `overlap_size` bytes via TCP_REPAIR. The server's TCP stack accepts only bytes at `seq >= original`, discarding the fake prefix. Some middleboxes process "first received" data differently from the server.

Controlled by `overlap_size` (1-32, default 12) and `seqovl_fake_mode` (`profile` reuses the fake payload builder, `rand` fills with random bytes). Requires TCP_REPAIR capability (probed at startup via `seqovl_supported()`). Falls back to `split` when unavailable.

#### IP fragmentation (ipfrag2)

Fragments IP packets so inspected payload (SNI in TLS, hostname in HTTP) falls into the second fragment. Middleboxes often have limited reassembly timeout (~1-3s).

- TCP variant: fragments ClientHello at 8-byte aligned offset, clears DF bit, sets MF flag on first fragment
- UDP variant (`IpFrag2Udp`): fragments QUIC Initial similarly
- Supports both IPv4 (fragment offset in IP header) and IPv6 (Fragment Extension Header)
- Round 1 only restriction prevents cascading fragmentation

#### Multi-disorder inter-segment delay

`inter_segment_delay_ms` (0-500, default 0; helper total delay at most 1000 ms) inserts a `thread::sleep` between reversed-order segment sends. Without delay, routers may coalesce the burst and reorder packets back to original order.

#### ECH fragmentation

The `echext` marker targets the Encrypted Client Hello extension (type `0xFE0D`) in TLS ClientHello. Some middlebox policies are sensitive to ECH+Cloudflare combinations, so splitting at the ECH boundary changes what is visible without full TCP reassembly.

When ECH is absent, `echext`-based steps are silently skipped (graceful no-op). Combine with `tlsrec` for TLS record-level splitting at the ECH boundary.

#### TCP MD5 signature option (md5sig)

When `md5sig` is enabled, fake packets include a TCP MD5 Signature option (Kind=19, RFC 2385) with 16 random bytes. Some middlebox implementations drop packets with unrecognized TCP options from connection tracking.

- Socket-level path (`Write` action): kernel applies MD5 via `setsockopt(TCP_MD5SIG)` during fake send window
- Raw packet paths (`seqovl`, `multidisorder`): Kind=19 option injected directly into TCP header via `set_options_raw()` in `build_tcp_segment_packet()`
- The `ipfrag2` fragment builder does not add the MD5 option.
- 18-byte option (kind + length + 16-byte deterministic signature from sequence number)

#### Fake packet dual path

```mermaid
flowchart LR
    FP["Fake payload builder\n(profile / rand / rndsni)"] --> SP{"Send path?"}
    SP -- "Linux/Android stream path\ndefault fake-family options" --> S1["Set socket TTL\n1 for first disorder region"]
    S1 --> S2{"md5sig?"}
    S2 -- Yes --> S3["SetMd5Sig(5)\nkernel applies Kind=19"]
    S2 -- No --> S4["vmsplice fake pages\nsplice into TCP"]
    S3 --> S4
    S4 --> S5["Replace pages with real bytes\nClear MD5; restore TTL"]

    SP -- "Ordered/exact fake transport\nor separate raw methods" --> R1["build_tcp_segment_packet()"]
    R1 --> R2{"inject_md5?"}
    R2 -- Yes --> R3["Append Kind=19\n18B option via\nset_options_raw()"]
    R2 -- No --> R4["send_raw_packets()\nvia IPPROTO_RAW"]
    R3 --> R4
```

#### tls_spoof pre-handshake SNI desync (not implemented)

The former in-repo `ripdpi-tls-spoof` relay-side crate was removed because no runtime consumed it. A non-rooted device cannot grant `CAP_NET_RAW`/`CAP_NET_ADMIN`, so on-device spoofing is not possible. The server-side route is the sing-box native `tls_spoof` / `tls_spoof_method` action (see ADR 0006).

### TCP option manipulation

#### Drop SACK (`drop_sack`)

When enabled, attaches a classic BPF socket filter that drops received TCP segments that carry a SACK option. The filter sees inbound segments only and drops the whole segment, not just the option; outbound segments keep their SACK options. It checks one fixed option offset (the Linux layout with timestamps), so other option layouts pass. Toggled per-step via `AttachDropSack` / `DetachDropSack` actions.

#### Timestamp stripping (`strip_timestamps`)

Attaches a classic BPF socket filter that drops received TCP segments whose first option is Timestamps. It does not remove the option from outbound packets (a socket filter sees inbound segments only, and the SYN has already carried the option). Common stacks put NOP padding before Timestamps, so the filter rarely matches.

#### OOB data (`oob_data`)

Configures the urgent byte value used by `oob` and `disoob` chain steps. The urgent pointer mechanism sends one byte out-of-band, which can change middlebox reassembly state. Default: `'a'` (0x61).

#### TLS minor version override (`tlsminor`)

Overrides the minor version byte in the first ClientHello record header.
This does not select the negotiated TLS version. TLS 1.3 uses the legacy record
version `0x0303`; an initial ClientHello may also use `0x0301` for compatibility
([RFC 8446 §5.1](https://www.rfc-editor.org/rfc/rfc8446.html#section-5.1)).
Setting the minor byte to `0x04` does not negotiate TLS 1.3. Other values can
cause a peer to reject the record. With a TLS record prelude, the override also
applies to the generated record headers.

#### HTTP modifications (`mod_http`)

Bitflag field enabling HTTP header-level tampering for plaintext HTTP traffic.
The proxy applies these changes only to the complete first HTTP/1.0 or HTTP/1.1
request head. It buffers a partial first head within the inspection time and
size limits. The body and all later stream bytes pass without HTTP changes.
Other desync steps retain their activation rules. HTTP/2 data is never
reclassified as a later HTTP/1 request.

### Auto TTL (`auto_ttl`)

Adaptive fake TTL derived from the server's response TTL. Configuration:

| Field | Type | Description |
| --- | --- | --- |
| `delta` | `i8` | TTL adjustment from detected server hop distance (negative = reduce) |
| `min_ttl` | `u8` | Floor value (default 3) |
| `max_ttl` | `u8` | Ceiling value (default 12) |

The runtime infers hop distance from the SYN-ACK TTL (common initial TTLs: 64, 128, 255), then applies `detected_hops + delta` clamped to `[min_ttl, max_ttl]`. This lets fake packets expire before reaching the server.

### Entropy padding

Applies popcount or Shannon padding to the final emitted fake payload. The
runtime does not add entropy bytes to the genuine TCP stream. If padding makes
a fake longer than its genuine fragment, the sender needs raw packet capability.
The non-root splice path cannot transmit the extra bytes without changing the
real stream. When raw transmission is unavailable, the runtime uses an explicit
Split fallback and sends the genuine bytes unchanged.

Combined mode checks both targets on the final fake bytes. If no supported
prefix meets both targets within the byte budget, it returns no padding.

| Mode | Detection model | Technique |
| --- | --- | --- |
| `popcount` | Bitwise popcount | Pads fake bytes with printable ASCII toward the popcount target |
| `shannon` | middlebox Shannon entropy analysis | Adjusts byte distribution to target Shannon entropy |
| `combined` | Both models simultaneously | Checks both targets on the same fake bytes |
| `disabled` | None | No entropy manipulation (default) |

Configuration:

| Field | Type | Default | Description |
| --- | --- | --- | --- |
| `entropy_mode` | `EntropyMode` | `disabled` | Padding mode |
| `entropy_padding_target_permil` | `u32` | - | Target popcount in permil (e.g. 3400 = 3.4 set bits/byte) |
| `entropy_padding_max` | `u32` | 256 | Maximum extra bytes per fake emission |
| `shannon_entropy_target_permil` | `u32` | - | Target Shannon entropy in permil (e.g. 7920 = 7.92 bits/byte) |

### Fake payload and fake transport surface

The fake-transport path now includes:

- built-in fake payload profile libraries for HTTP, TLS, and UDP; QUIC Initial packets are generated dynamically from the TLS profiles (no static QUIC Initial profile library)
- richer fake TLS mutations (`orig`, `rand`, `rndsni`, `dupsid`, `padencap`, size tuning)
- fixed or adaptive fake TTL for TCP fake sends (see Auto TTL above)
- optional IPv4 ID control (`seq`, `seqgroup`, `rnd`, `zero`) for raw IPv4 fake and fragmentation paths
- `md5sig`, fake offset markers, and QUIC fake Initial profile selection
- `fake_host_template` for custom SNI in hostfake steps
- `midhost_offset` for precise host-field split positioning in hostfake
- TCP window clamping (`TCP_WINDOW_CLAMP`) to force small server response segments
- QUIC source port binding for port-based filtering compatibility tests

`hostfake`, `fakedsplit`, and `fakeddisorder` reuse that same fake-payload and fake-transport pipeline instead of shipping separate blob knobs. `multidisorder` is different: it uses packet-owned TCP repair plus raw IPv4/IPv6 injection to emit the real payload segments in reverse order, then queues the original bytes as already sent while TCP_REPAIR is active. The kernel retains these bytes for retransmission. The sender restores repair state before it returns; it does not immediately write the payload again with the kernel's default flags.

### QUIC handshake variation surface

Beyond UDP chain steps, the QUIC subsystem exposes:

| Field | Type | Default | Description |
| --- | --- | --- | --- |
| `quic_fake_profile` | `QuicFakeProfile` | disabled | Fake Initial profile: `compat_default` or `realistic_initial` |
| `quic_fake_host` | `String` | - | Custom SNI for fake QUIC Initial packets |
| `quic_fake_version` | `u32` | `0x1a2a3a4a` | QUIC version field in fake packets |
| `quic_bind_low_port` | `bool` | false | Best-effort source port in 1024–4096; use an OS-assigned port if attempts fail |
| `quic_migrate_after_handshake` | `bool` | false | Rebind the UDP source port once after a retained QUIC response context and a short-header heuristic; does not validate the path |
| `quic_initial_mode` | enum | `route_and_cache` | `route` / `route_and_cache` / `disabled` -- how QUIC Initial packets are processed |
| `support_v1` | `bool` | true | Enable QUIC v1 |
| `support_v2` | `bool` | true | Enable QUIC v2 |

### Activation filters

Each TCP/UDP chain step can carry an `activation_filter` that restricts when the step fires:

| Dimension | Type | Description |
| --- | --- | --- |
| `round` | `NumericRange` | Outbound pass number (e.g. `1-1` = first pass only) |
| `payload_size` | `NumericRange` | Payload byte length range |
| `stream_bytes` | `NumericRange` | Cumulative stream byte range (e.g. `0-1500` = first MSS window) |

When a filter does not match, the step is silently skipped. This enables different strategies for initial vs. subsequent packets, small vs. large payloads, and early vs. late stream positions.

### Proxy protocol support

| Protocol | Field | Description |
| --- | --- | --- |
| SOCKS5 | default | Local SOCKS5 proxy (RFC 1928) with optional auth |
| SOCKS4/4a | built-in | SOCKS4 protocol family support |
| HTTP CONNECT | `http_connect` | HTTPS CONNECT method proxy |
| Plaintext address input | `shadowsocks` / `--shadowsocks-plain` | Open Shadowsocks address header followed by a TCP stream |

### Plaintext address input

Use `--shadowsocks-plain` to select the local plaintext input in the CLI or in the
`args` of an Android command-line configuration. The wire format is
`ATYP | address | port (two bytes, big-endian) | payload`. The address types are
`01` for IPv4, `03` for a length-prefixed domain, and `04` for IPv6. The input adds
no encryption or protocol acknowledgement. Encrypted Shadowsocks outbound uses
the separate relay configuration.

Only loopback binds are allowed. An auth token is incompatible with this input
and causes startup to fail. VPN sessions require a token, so this input is not a
VPN/TUN input. `SS_LOCAL_PORT` and `SS_PLUGIN_OPTIONS` are not read by the CLI or
Android configuration entry points.

With `--mixed`, this input remains exclusive. Without `--mixed`, `--http-connect`
takes precedence; `--transparent` always takes precedence.

### External SOCKS upstream (`ext_socks`)

Chains traffic through an external SOCKS proxy before applying desync. Configuration:

- `ext_socks.addr` -- upstream SOCKS server address
- `ext_socks.auth` -- optional username/password

This enables proxy chaining: client -> RIPDPI (desync) -> upstream SOCKS -> internet.

Groups that share an upstream socket address must use the same authentication
policy and credentials. Startup rejects conflicting pairs, including a mixture
of credentials and NO-AUTH, before binding the listener.

The upstream TCP connect timeout covers socket connection, method negotiation,
authentication, and the CONNECT reply with one deadline. Individual response
bytes do not restart the budget.

### Connection behavior

| Field | Type | Default | Description |
| --- | --- | --- | --- |
| `delay_conn` | `bool` | false | Select the route from the first client payload. SOCKS5 connects through the IP/default route before success, then reuses or replaces that socket before it sends application bytes. |
| `tfo` | `bool` | false | Enable TCP Fast Open for faster handshakes |
| `max_route_retries` | `usize` | 8 | Maximum retry attempts across desync groups before giving up |

### Runtime adaptation

The shared runtime layer now also adds the items below. The native runtime does not do relay failover. The Kotlin layer does it through selector and urltest groups; see also [`InitialRelayRaceRunner`](../../core/service/src/main/kotlin/com/poyka/ripdpi/service/relay/supervisor/InitialRelayRaceRunner.kt).

- Geneva-style strategy evolution (`StrategyEvolver`) with epsilon-greedy + UCB1 selection across combo dimensions, configurable via `strategy_evolution` (bool) and `evolution_epsilon_permil` (default 100 = 10% exploration rate)
- host autolearn and per-host preferred group promotion scoped by `networkScopeKey`, with configurable `penalty_ttl_secs` (default 21600 -- 6h), `max_hosts` (default 512), and optional `store_path` for persistence
- `cache_prefix` (u8) for isolated policy caches when multiple profiles share storage, with `cache_ttl` and optional `cache_file`
- validated remembered-network policy replay with hashed network fingerprints and optional VPN DNS override
- automatic diagnostics probing plus `full_matrix_v1` audit runs with rotating curated target cohorts, hidden handover-triggered `quick_v1` probes, and manual recommendation output
- separate TCP, QUIC, and DNS strategy-family labels for scoring and diagnostics
- activation windows keyed by outbound round, payload size, and stream-byte ranges (see Activation Filters above)
- retry-stealth pacing with family cooldowns (same-signature 15s, exponential backoff 300-3000ms, 35% jitter) and seeded candidate diversification in both live runtime retries and diagnostics probes
- adaptive UDP burst profiles: `balanced` (default), `conservative`, `aggressive`
- adaptive TLS random record profiles: `balanced` (default), `tight`, `wide`

```mermaid
flowchart TD
    A["Connection attempt"] --> B{"Success?"}
    B -- Yes --> C["Promote group in\nhost autolearn"]
    B -- No --> D["Classify failure\n(8 block signal types)"]
    D --> E{"Same-signature\ncooldown active?"}
    E -- Yes --> F["Skip retry"]
    E -- No --> G{"Family cooldown\nactive?"}
    G -- Yes --> F
    G -- No --> H["Exponential backoff\n300 / 700 / 1500 / 3000ms\n+ 35% jitter"]
    H --> I["Candidate diversification\n(seeded reorder)"]
    I --> J{"Strategy evolution\nepsilon-greedy?"}
    J -- "Explore" --> K["Try alternative\ncombo dimension"]
    J -- "Exploit" --> L["Use best known\ngroup for host"]
    K & L --> A
```

#### Manage one learned host

In host autolearn settings, open the learned host list and select a name and
network. The details show the preferred groups and the recorded successes,
failures and penalties. The same name can have different records on two networks.

**Recheck** tests the selected name on TCP port 443 through the active proxy
configuration. A complete TLS ServerHello replaces the selected record with one success for
the tested group. A timeout keeps the previous evidence. A network change
during the check discards the result, even if the original network returns.
This check covers the start of TLS. Certificate validation and application
availability require a complete connection. **Forget** removes one record and
works with the proxy running or stopped. The proxy can learn the name again
from later traffic. The full reset remains available in settings.

### Network-aware policy resolution

Before the native runtime starts, the Android service layer now resolves policy against the current network:

- `NetworkFingerprintProvider` captures a hashable network identity from transport, validation/captive state, private DNS mode, DNS servers, and Wi-Fi or cellular identity tuples.
- `ConnectionPolicyResolver` can auto-apply a validated remembered policy for the current `fingerprintHash`, including exact `proxyConfigJson` and VPN-only DNS override replay.
- `ActiveConnectionPolicyStore` tracks the active policy, its `policySignature`, `fingerprintHash`, and whether it was applied from remembered policy memory.
- `NetworkHandoverMonitor` re-runs the same resolver on actionable handovers and forces a full runtime restart even when the signature stays the same, so sockets and resolver state are rebound to the new path.

The packet-level pieces live in the native runtime and diagnostics monitor, while Kotlin owns policy resolution, remembered-policy replay, and handover-triggered restart orchestration.

## MTProto WebSocket Tunnel

The proxy runtime can tunnel Telegram MTProto traffic through Telegram's official WebSocket gateways (`kws{dc}.web.telegram.org/apiws`), making it indistinguishable from Telegram Web client traffic.

### Modes

| Mode | Behavior |
| --- | --- |
| `off` | No WS tunneling (default) |
| `always` | Detect known Telegram DC IPs, validate MTProto init, tunnel via WSS |
| `fallback` | Run normal desync first; escalate to WS tunnel on failure |

### Detection pipeline

1. **DC IP prefilter** -- only known Telegram IP ranges trigger detection
2. **Read 64-byte init** -- MTProto obfuscated2 transport header
3. **Blocked prefix rejection** -- rejects TLS, HTTP, and reserved signatures
4. **Obfuscated2 decryption** -- AES-256-CTR with key/IV from init bytes
5. **Protocol tag validation** -- must match Telegram allowed MTProto tags
6. **DC normalization** -- production (1-5), test (10001-10005), media/CDN (-1 to -5, recognized but not tunnelable)


SOCKS4 and HTTP CONNECT complete the target DC TLS and WebSocket HTTP 101
handshake before proxy success and then read the init. After setup, matching
seed DCs reuse that carrier; normal seed fallback and DC selection still apply.
HTTP CONNECT rejects bootstrap failure with HTTP 502, or HTTP 504 for a timeout,
without a direct connection just to classify a waiting client. SOCKS4 retains its
carrier-failure path: a provisional normal connection can classify the seed,
but validated MTProto is never sent raw after a failed carrier. Other ingress
protocols keep the order above. The diagram shows seed and route selection.

With delayed TCP routing, the runtime can select a different group from the
payload after CONNECT success. It keeps the established TCP connection when
the effective connect policy, egress and preferred target list are unchanged,
and applies the selected group to the payload and relay. A discovered SNI alone
does not require another connection. A changed upstream, socket setup, target
list or payload-in-SYN requirement still requires a new connection. Payload
block and owned-stack rules run before any application bytes reach upstream.

```mermaid
flowchart TD
    A["Incoming connection"] --> B{"Known Telegram DC IP?"}
    B -- No --> PASS["Normal desync path"]
    B -- Yes --> C["Read 64-byte init"]
    C --> D{"Validate MTProto\nobfuscated2 + protocol tag\n+ DC normalization"}
    D -- "Not MTProto" --> SEED["Preserve seed bytes\nnormal relay path"]
    D -- "Unmappable DC\n(media/CDN)" --> SEED
    D -- "Valid MTProto\nDC 1-5 or test" --> E{"WsTunnelMode?"}
    E -- always --> WSS["Use prepared WSS or open WSS to\nkws{dc}.web.telegram.org/apiws\nrelay MTProto over WebSocket"]
    E -- fallback --> F["Run desync first"]
    F -- "Desync succeeds" --> G["Normal relay"]
    F -- "Desync fails" --> WSS
```

### Gateway mapping

- Production: `wss://kws{dc}.web.telegram.org/apiws`
- Test: `wss://kws{dc}.web.telegram.org/apiws_test`

### Seed preservation

When validation fails (not MTProto, unmappable DC, short init), the already-consumed 64 bytes are preserved and reused as the desync `seed_request` for the normal relay path.

### DNS bootstrap

Resolves Telegram WebSocket hostnames through the active encrypted DNS context when available; falls back to standard resolution otherwise. Shares the same DC host mapping as the transport crate.

### Fake-SNI cover domain (`allow_insecure_sni` opt-in)

The WS tunnel can present a cover domain in the TLS ClientHello SNI instead of
`kws{dc}.web.telegram.org`, disguising the connection as traffic to a
whitelisted service (e.g. `yandex.ru`). The presented certificate cannot match
the cover name, so **fake-SNI verifies the certificate against
`kws{dc}.web.telegram.org`** instead of the SNI. The chain must verify against
the trust store and name the gateway, so neither a self-signed certificate nor a
publicly trusted certificate for another domain from an on-path attacker is
accepted. The mode therefore depends on the gateway serving its own certificate
for an unknown SNI.

This is gated behind an explicit operator opt-in so a cover SNI is never sent
silently:

- `RuntimeAdaptiveSettings.ws_tunnel_fake_sni` holds the cover domain; a value
  is only honoured when `RuntimeAdaptiveSettings.ws_tunnel_allow_insecure_sni`
  is `true`. Otherwise `ripdpi-ws-tunnel` refuses the connection with a
  `PermissionDenied` error before opening the socket.
- Both fields flow Kotlin → native: proto `ws_tunnel_fake_sni` (134) /
  `ws_tunnel_allow_insecure_sni` (305) → `ProxyUiWsTunnelConfig`
  (`fakeSni` / `allowInsecureSni`) → `RuntimeAdaptiveSettings`. The opt-in is
  exposed as an advanced-settings UI toggle with a TLS-bypass warning.
- The settings-restore path sanitises an unacknowledged cover (a SAF backup
  carrying `fakeSni` without `allowInsecureSni` is cleared on restore), reusing
  `WsProfileImportValidator`.

#### Telemetry: `wsTunnelFakeSniActive`

`NativeRuntimeSnapshot.wsTunnelFakeSniActive` is a cumulative counter of
successful WS-tunnel handshakes established with the fake-SNI cover active
(certificate checked against the gateway name, not the SNI). It increments only
on the fake-SNI path
(`RuntimeTelemetrySink::on_ws_tunnel_fake_sni_active`, fired from the
ws-fallback success arm when the effective config has both a cover and the
opt-in), so a non-zero value in the diagnostics export is a deploy-time signal
that cover-SNI connections are actually occurring. It is distinct from the
ws-tunnel escalation event, which fires for all ws-tunnel handshakes.

Relevant sources:

- `native/rust/network/crates/foundation/ripdpi-ws-transport-port/src/dc.rs`
- `native/rust/network/crates/protocols/ripdpi-ws-tunnel/src/mtproto.rs`
- `native/rust/network/crates/protocols/ripdpi-ws-tunnel/src/connect.rs`
- `native/rust/network/crates/protocols/ripdpi-ws-tunnel/src/relay.rs`
- `native/rust/network/crates/runtime/ripdpi-proxy-runtime/src/runtime/handshake/ws_tunnel.rs`

## Failure Classification and Block Detection

The `ripdpi-failure-classifier` crate classifies connection failures into actionable categories.

### Failure classes

Each classified failure carries a recommended action:

| Action | Description |
| --- | --- |
| `None` | No action needed |
| `RetryWithMatchingGroup` | Try alternative desync group |
| `ResolverOverrideRecommended` | Suggest DNS resolver change |
| `DiagnosticsOnly` | Informational, log only |
| `SurfaceOnly` | Display to user |

### Block signal detection

Eight distinct signal types identify how blocking manifests:

| Signal | Detection method |
| --- | --- |
| HTTP failure-page | Response body matches built-in failure-page fingerprint database (provider and CDN patterns) |
| `HttpRedirect` | 3xx redirect to known block/error page |
| `TlsAlert` | TLS handshake failure or access_denied alert |
| `SilentDrop` | Connection drops with no response |
| `TcpReset` | RST received during handshake |
| `ConnectionFreeze` | Mid-stream stall detected via `freeze_window_ms` (default 5000ms), `freeze_min_bytes` (512), `freeze_max_stalls` |
| `QuicBreakage` | QUIC protocol-level failure |
| `TcpRetransmissions` | >= 3 TCP retransmissions within 60s window (via `TCP_INFO` socket option) |

Block signals feed into the host autolearn 2-confirmation state machine:

```mermaid
stateDiagram-v2
    [*] --> Unblocked
    Unblocked --> Signal1Detected: Block signal observed
    Signal1Detected --> Confirmed: 2nd signal within\nconfirmation window
    Signal1Detected --> Unblocked: Window expired\nno 2nd signal
    Confirmed --> Penalized: Apply penalty TTL\nadd to autolearn
    Penalized --> Unblocked: Penalty TTL expired\nor success observed
```

### Failure-page fingerprint database

Built-in CSV database of known failure-page patterns with:
- Multi-location matching (body, headers)
- Pattern types: exact, prefix, contains
- Provider identification (ISP name, government agency)
- Rate-limit exclusion (HTTP 429 is NOT a failure page)

## VPN Tunnel DNS Interception

In VPN mode, `ripdpi-tunnel-core` intercepts DNS queries at the TUN interface:

- Maps external IPs to synthetic local-network IPs (198.18.0.0/15 range)
- LRU DNS response cache with real-to-synthetic and reverse mappings
- Encrypted DNS forwarding through the active resolver (DoH/DoT/DNSCrypt/DoQ)
- Per-network-scope cache isolation
- Transparent to applications -- no DNS configuration changes needed

## Implemented Diagnostic Mechanisms

The diagnostics path linked into `libripdpi.so` currently implements:

- `RAW_PATH` and `IN_PATH` scan transports
- Strategy-probe suites for fast `quick_v1` recommendations and `full_matrix_v1` automatic audit runs
- Candidate-aware progress for strategy-probe runs, including active TCP/QUIC lane plus candidate index/total and label
- UDP DNS integrity checks against encrypted resolvers (DoH/DoT/DNSCrypt/DoQ)
- HTTPS reachability checks with TLS 1.3 and TLS 1.2 split probing
- HTTP failure-page classification
- TCP 16-20 KB cutoff detection with repeated fat-header `HEAD` requests
- Allowlist-SNI retry search
- Built-in encrypted resolver sweep and ranking for connectivity scans with diversified DoH/DoT/DNSCrypt path candidates and bootstrap validation
- Rotating curated target cohorts for `automatic-audit`, with selected cohort provenance persisted into the request/report path
- Full-matrix audit assessment with confidence, matrix coverage, winner coverage, and stable warnings

Results are returned as typed outcomes and probe details rather than log-line parsing.

## Passive Proxy Runtime Telemetry

While the proxy service is running, `RipDpiProxy.pollTelemetry()` calls `jniPollTelemetry(handle)` and receives a structured snapshot with:

- listener state and bind address
- current active client count
- cumulative session count
- cumulative native error count
- route change count
- retry pacing count, last retry reason, and last retry backoff
- candidate diversification count
- last selected desync group
- last target and host observed by the route selector
- host-autolearn enabled state plus learned/penalized host counts
- last failure class and fallback action
- a bounded drained event ring

The drained event ring records:
- listener start and stop
- accepted client activity
- client errors
- initial route selection
- route advances caused by reconnect triggers such as connect failure or first-response triggers
- retry pacing decisions and candidate-order diversification events

## Reality TLS BoringSSL FFI Symbol Contract

The VLESS + REALITY path in `ripdpi-vless` drives the BoringSSL ClientHello
hook through three FFI symbols that the `boring` crate does not re-export, so
`native/rust/network/crates/protocols/ripdpi-vless/src/reality/hook.rs` declares them by hand:

- `SSL_handshake_get_x25519_private_key` — **H1 vendor patch only** (not in
  upstream BoringSSL).
- `SSL_CTX_set_client_hello_cb` — **H1 vendor patch only** (not in upstream
  BoringSSL).
- `SSL_get_SSL_CTX` — stock BoringSSL, stable accessor.

The contract that protects against a silent vendored-BoringSSL drift is a
build-time existence check, satisfied without a dedicated `build.rs`: the Rust
linker must resolve every `extern "C"` reference at link time, so a missing or
renamed symbol fails the workspace build (`cargo check --locked`) rather than
mislinking and producing runtime UB. To keep that guarantee load-bearing,
`boring` / `tokio-boring` are pinned to exact versions in the workspace
`native/rust/Cargo.toml` (`boring = "=5.1.0"`, `tokio-boring = "=5.1.0"`), and
`boring-sys` is a vendored path dependency (`network/vendor/boring-sys`) pinned by
construction. A `boring-sys` bump must either carry the H1 patch forward or the
link will fail loudly.

See `docs/design/reality-boringssl-patch.md` for the patch detail and rationale.

## Current Test Coverage

The proxy stack is currently covered by:

- Rust unit, property-based, state-machine, fault-injection, and telemetry-golden tests in `ripdpi-android`
- Rust config and planner coverage for markers, fake payload profiles, fake TLS mutations, activation windows, adaptive split placement, adaptive fake TTL, adaptive tuning beyond TTL, host autolearn scoping, retry stealth, and fake-step approximations
- repo-owned local-network E2E for the proxy runtime in `ripdpi-proxy-runtime`
- Kotlin wrapper and service-layer tests in `core:engine` and `core:service`, including network-memory resolution and handover-triggered restart behavior
- Android instrumentation integration and network E2E through the real `libripdpi.so`
- host-side soak runs for restart loops, sustained traffic, and fault recovery

See [../testing.md](../testing.md) for commands and CI lanes.

## Stop Behavior

Stopping the proxy now does two things in the JNI bridge:

- Calls `EmbeddedProxyControl::request_shutdown()`
- Calls `shutdown(listener_fd, SHUT_RDWR)`

The listener is then closed when `runtime::run_proxy_with_embedded_control()` unwinds and drops the native `TcpListener`.

## Tor domain requests

When the app selects Tor, SOCKS4a, SOCKS5 DOMAIN, HTTP CONNECT and plaintext
address names go to the app-owned Tor SOCKS listener without a direct DNS
lookup. Plaintext address input uses this path in Mixed and BytePrefixed modes.
Unsupported SOCKS5 domain commands return code 7 before DNS. Domain block rules
remain active. A domain request fails closed if its route is Direct or an
applicable rule needs an IP address that Tor has not resolved. Use an explicit
IP request when IP-based routing is required. Tor failures do not select a
direct route. Stream admission, stop cancellation and a 300-second shared idle
limit remain active on this path.
