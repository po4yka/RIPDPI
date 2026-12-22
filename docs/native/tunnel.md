# TUN-to-SOCKS Tunnel

## Role in RIPDPI

The TUN-to-SOCKS tunnel is used only in VPN mode. It takes the Android TUN file descriptor, reads packets from it, and forwards traffic to the local SOCKS5 proxy started by `libripdpi.so`, over a private Unix socket.

When encrypted DNS is enabled, the tunnel also intercepts DNS with a mapped-DNS listener (`198.18.0.53` over the synthetic `198.18.0.0/15` pool), resolves those queries through the shared encrypted resolver, and rewrites follow-up traffic back to the real upstream IPv4 targets before opening SOCKS sessions. The active encrypted DNS path can come from the user's current settings or from a validated remembered VPN policy that replays an exact DoH/DoT/DNSCrypt/DoQ endpoint for the current network.

Supported encrypted DNS protocols: DoH (DNS over HTTPS), DoT (DNS over TLS), DNSCrypt, DoQ (DNS over QUIC, RFC 9250), and ODoH (Oblivious DoH). DoQ can reduce connection-setup latency versus DoT by folding the transport and crypto handshake into a single QUIC round-trip (an RFC 9250 design property); RIPDPI ships no benchmark substantiating a specific percentage. DoQ is unavailable when the encrypted resolver runs over the SOCKS5 transport (SOCKS5 is TCP-only) — only the Direct/VPN transport reaches the DoQ engine.

The built shared library is `libripdpi-tunnel.so`.

### VPN packet flow

```mermaid
flowchart LR
    A["Android app\nIP packets"] --> B["TUN fd"]
    B --> C["ripdpi-tunnel-core\npacket parsing"]
    C --> D{"DNS query?"}
    D -- Yes --> E["MapDNS listener\n198.18.0.53"]
    D -- No --> F["SOCKS5 session\nto the private Unix socket\nRFC 1929 auth token"]
    E --> G["Encrypted resolver\nDoH / DoT / DNSCrypt / DoQ"]
    G --> H["Map real IP\nto synthetic 198.18.x.x"]
    H --> I["DNS response\nback to app"]
    F --> J["ripdpi-proxy-runtime\n(desync pipeline)"]
    J --> K["Upstream server"]
```

### TUN egress packet strategies

VPN mode can apply packet strategies before a packet is bridged to the local SOCKS5 session. These actions may emit an additional raw packet while the original flow continues through the ordinary tunnel path.

```mermaid
flowchart TD
    A["Android TUN packet"] --> B["ripdpi-tunnel-core\nIP parser"]
    B --> C["Strategy chain\nfrom Tun2SocksConfig"]
    C --> D{"TUN action?"}
    D -- None --> E["SOCKS5 bridge"]
    D -- fake --> F["Low-TTL TCP copy"]
    D -- udplen --> G["UDP length-field\nvariation"]
    D -- ipv6Ext --> H["IPv6 extension\nheader insertion"]
    D -- rawsend --> I["Lua-requested\nraw packet"]
    F & G & H & I --> J["send_raw_ip_packet"]
    J --> K{"Root helper socket\nregistered?"}
    K -- Yes --> L["ripdpi-root-helper\nUnix socket IPC"]
    K -- No --> M["Local platform\nraw socket attempt"]
    L & M --> N["Network interface"]
    E --> O["libripdpi.so\nlocal SOCKS5 proxy"]
```

In F-Droid and GitHub builds, `Tun2SocksConfig.packetBackendSocketPath` carries the helper endpoint to native code. The runtime supplies it after the selected policy starts a helper and the Unix socket is ready.

See [../packet-strategy-runtime.md](../packet-strategy-runtime.md) for the action matrix and root-helper lifecycle diagram.

### DNS interception flow

```mermaid
flowchart TD
    A["DNS query from app"] --> B["MapDNS intercept\n198.18.0.53"]
    B --> E["Forward query to selected\nresolver plane"]
    E --> F{"Resolver protocol"}
    F -- DoH --> G["HTTPS query"]
    F -- DoT --> H["TLS query\nport 853"]
    F -- DNSCrypt --> I["DNSCrypt v2 query"]
    F -- DoQ --> J["QUIC query\nRFC 9250"]
    F -- ODoH --> O["Oblivious HTTPS query"]
    F -- DIRECT --> P["Leased underlay\nUDP / TCP"]
    G & H & I & J & O & P --> K["Real IP response"]
    K --> L["Reuse live mapping or issue\na new synthetic IPv4"]
    L --> M["Keep bounded LRU mappings\nand active flow leases"]
    M --> N["Return synthetic IP\nto app"]
```

The LRU stores address mappings. Concurrent standard queries with identical wire contents apart from the transaction ID can share a pending upstream exchange. Each client receives its own transaction ID. Direct queries also require the same network generation and the same ordered resolver addresses. A later query starts a fresh exchange. Synthetic A records have TTL zero. CNAME and negative
response metadata remain in the reply. AAAA records are removed when IPv6
routing is disabled and remain real IPv6 addresses when it is enabled.

An issued synthetic IP is never assigned to another mapping within the same
native session. Eviction and generation reset can retire an address, so a late
flow can fail its reverse lookup, but cannot select a different owner. The
listener address is reserved. With the default `/15`, at most 131,070 distinct
addresses can be issued in one session; exhaustion returns SERVFAIL and needs
a new native session. Live mapping memory remains limited by the cache size.

All A mappings in one reply hold temporary leases until rewrite and encoding
finish. A reply that cannot retain every mapping fails with SERVFAIL. Content
changes clear AD; this is not DNSSEC validation or transparent compatibility
with signed DNS messages.

Direct split-DNS requests require the current validated underlay lease. Missing
leases and direct transport failures return SERVFAIL without changing resolver
plane. A generation transition clears unleased mappings once. A later stale
result fails its own query without clearing mappings from newer replies.

### LRU Eviction Protection for Active Sessions

Active TCP sessions maintain stable synthetic IP mappings by pinning their cache entries against LRU eviction:

- When a TCP session opens (`tcp_accept.rs`), the mapped synthetic IP is pinned in the DNS cache.
- When the session closes (`bridge.rs` on stream completion), the entry is unpinned and becomes eligible for eviction.
- This prevents DoT connections and other long-lived sessions from losing their synthetic IP when the cache fills and evicts older entries.

Implementation:
- `ripdpi-tunnel-core/src/dns/cache/mod.rs` -- pin/unpin API
- `ripdpi-tunnel-core/src/io_loop/tcp_accept.rs` -- pin on session open
- `ripdpi-tunnel-core/src/io_loop/bridge.rs` -- unpin on session close

## App Call Chain

Start path:

`VpnTunnelRuntime.startBridge()` -> `Tun2SocksBridge.start(config, tunFd, ...)` -> `Tun2SocksTunnel.start(...)` -> `jniCreate(configJson)` -> `jniStart(handle, tunFd)` -> native worker thread -> `ripdpi_tunnel_core::run_tunnel_with_ready()`

`jniStart` does not declare the data plane ready merely because the worker was
spawned. The worker signals a bounded readiness barrier only after fd adoption,
smoltcp interface/address/default-route construction, and session allocation,
immediately before entering `io_loop_task`. Until that signal arrives the
already-established Android TUN remains open as a fail-closed routing barrier,
and the service cannot publish `Connected`. Initialization failure or the
five-second native timeout is reported synchronously; `Failed` is published
before orchestrated cleanup closes the pending TUN.

Normal stop path:

`VpnTunnelRuntime.stop()` -> `Tun2SocksBridge.stop()` -> `Tun2SocksTunnel.stop()` -> `jniStop(handle)` -> `CancellationToken::cancel()` -> bounded worker thread join

If the five-second readiness deadline expires, `jniStart` requests cancellation
and moves the worker join to a separate reaper thread instead of blocking the JNI
caller past the deadline. The session becomes destroyable while that reaper owns
the worker and its duplicated TUN fd.

Relevant sources:

- `core/service/src/main/kotlin/com/poyka/ripdpi/services/RipDpiVpnService.kt`
- `external/android-libraries/core/engine/src/main/kotlin/com/poyka/ripdpi/core/Tun2SocksTunnel.kt`
- `native/rust/crates/android/ripdpi-tunnel-android/src/lib.rs`

## TUN file descriptor lifecycle

The TUN fd travels through two independent ownership tiers that must never alias.

**Tier 1 — Kotlin / original ParcelFileDescriptor (unchanged across all paths)**

`VpnService.Builder.establish()` returns a `ParcelFileDescriptor` wrapped in `ParcelFileDescriptorVpnTunnelSession`. The property `tunFd` returns `descriptor.fd` — a `.fd()` peek, NOT `detachFd()`. Kotlin retains full ownership of the original fd. `VpnTunnelRuntime` closes it exactly once:

- Startup failure after `establish()`: `VpnTunnelRuntime` retains the session as
  `pendingSession` until the coordinator publishes `Failed`; orchestrated
  `stop()` then closes it. This keeps Android routing fail-closed throughout
  the error transition.
- Normal stop, cancel, handover restart: `VpnTunnelRuntime.stop()` attempts
  bridge shutdown and then closes the original session. It clears the session
  reference only after close succeeds. A close failure retains ownership for retry.

**Tier 2 — Rust / dup (one dup per session, independent fd number)**

The native side never calls `detachFd()`. `adopt_tun_fd` in `session/lifecycle/fd.rs` issues an atomic dup with `O_CLOEXEC` via `fcntl(F_DUPFD_CLOEXEC(0))`, returning `OwnedFd`. The dup has a completely independent kernel fd number from the original.

Required Kotlin API at the call site: `.fd()` peek (NOT `detachFd()`). If `detachFd()` were used instead, Kotlin would lose close responsibility for the original `ParcelFileDescriptor` and `VpnTunnelSession.close()` would become a no-op, silently leaking the fd on all error paths in `VpnTunnelRuntime.start()`.

**Ownership chain for the dup:**

```
adopt_tun_fd() → OwnedFd (RAII live)
  → WorkerLaunch.owned_fd: OwnedFd (RAII live through thread spawn)
    → run_tunnel(tun_fd: OwnedFd)
        PacketFd::new(tun_fd)
          → File::from(OwnedFd) owns the descriptor
            → AsyncFd<File> owns File after nonblocking registration
              → PacketFd drop closes File and the descriptor
```

`PacketFd` is owned by this repository. It reads and writes raw IP packets
without creating an interface or adding a PI header. The Android packet path
does not use `tun-rs::AsyncDevice`. Native setup, normal return, and panic unwind
keep the descriptor under Rust ownership without an `into_raw_fd()` handoff.

**Failure modes and close responsibility:**

| Failure point | Who closes the dup |
|---|---|
| `fstat` validation fails in `adopt_tun_fd` | `OwnedFd` drop in `adopt_tun_fd` |
| `ensure_tunnel_start_allowed` fails | explicit `drop(owned_fd)` in `session/lifecycle/start.rs::start_session` |
| thread spawn fails in `launch_tunnel_worker` | `WorkerLaunch` drop in the `launch_tunnel_worker` error arm of `session/lifecycle/start.rs::start_session` |
| `PacketFd::new` fails during flag setup or Tokio registration | The local `File`, or its `AsyncFd<File>` owner, drops before the error returns |
| Route setup (`add_default_ipv4/ipv6_route`) fails | `tun_async` (`PacketFd`) drops at `run_tunnel_with_ready` return |
| `CancellationToken::cancel()` (normal stop or cancel path) | `tun_async` drop after io_loop_task returns `WaitOutcome::Cancelled` |
| Panic inside the worker's `catch_unwind` | Async future drop during panic unwind drops `PacketFd` and its `File` |

**O_CLOEXEC requirement:** The dup is issued with `O_CLOEXEC` (via
`F_DUPFD_CLOEXEC`). Root-helper setup can spawn a child after duplication and
before `PacketFd::new` registers the fd with Tokio. Without `O_CLOEXEC`, that
child could keep the TUN fd open after the worker closes its own copy.

**Consistency with the proxy/pcap fd contract:** The pcap path in `session/pcap.rs` uses `ParcelFileDescriptor.detachFd()` (Kotlin surrenders ownership) + immediate `OwnedFd::from_raw_fd` wrap (Rust takes sole ownership, no dup). The TUN path uses `.fd()` peek (Kotlin retains ownership) + atomic dup-with-CLOEXEC (Rust owns an independent fd). Both patterns share the same invariant: from the moment native code receives a raw fd integer, it is wrapped in an RAII owner before any code path (including panic and early return) can exit without closing it.

## Methods Actually Used

| Method | Defined in | Reached from | Current status | Purpose |
| --- | --- | --- | --- | --- |
| `ripdpi_tunnel_core::run_tunnel` | `native/rust/network/crates/tunnel/ripdpi-tunnel-core/src/tunnel_api.rs` | `jniStart(handle, tunFd)` worker thread | Used | Runs the tunnel runtime from the in-memory config and Android TUN fd. |
| `CancellationToken::cancel` | `tokio-util` | `jniStop(handle)` | Used | Requests tunnel shutdown from another thread. |
| `Stats::snapshot` | `native/rust/network/crates/tunnel/ripdpi-tunnel-core/src/stats.rs` | `jniGetStats(handle)` | Used | Returns packet and byte counters. |
| tunnel telemetry snapshot assembly | `native/rust/crates/android/ripdpi-tunnel-android/src/lib.rs` | `jniGetTelemetry(handle)` | Used | Returns tunnel lifecycle, counters, last error, resolver endpoint/latency/fallback fields, and a bounded drained event ring. |
| raw packet emission | `native/rust/network/crates/platform/ripdpi-runtime-platform/src/raw_packet/experimental.rs` | TUN-egress `fake`, `udplen`, `ipv6Ext`, and Lua `rawsend` actions | Used when action applies | Sends crafted IPv4/IPv6 packets through the registered root-helper socket when available. |

## JNI Surface Exposed to Kotlin

`Tun2SocksTunnel.kt` now exposes a handle-based native contract:

- `jniCreate(configJson)`
- `jniStart(handle, tunFd)`
- `jniStop(handle)`
- `jniGetStats(handle)`
- `jniGetTelemetry(handle)`
- `jniDestroy(handle)`

Compatibility details preserved by the Rust JNI shim:

- `jniStart(handle, tunFd)` returns `Unit` only after fallible packet-loop setup
  has completed and native forwarding is ready; it fails within the bounded
  five-second readiness deadline otherwise.
- The Rust bridge owns the worker thread internally.
- `jniGetStats(handle)` keeps the array order `[tx_pkt, tx_bytes, rx_pkt, rx_bytes]`, and Kotlin maps it into `TunnelStats`.
- `jniGetTelemetry(handle)` returns a JSON snapshot that Kotlin maps into `NativeRuntimeSnapshot`.

## Runtime Dependencies

The Rust tunnel runtime builds from in-repo crates and links to:

- `libc.so`
- `libdl.so`
- `libm.so`

The Rust crate graph is centered on:

- `ripdpi-tunnel-core` (includes session and DNS cache as internal modules)
- `tokio`
- `smoltcp`
- `ripdpi-socks5-core` (vendored from `fast-socks5` upstream)
- `serde`
- `tokio-util`

## Android-specific Notes

- RIPDPI now starts the tunnel with an in-memory JSON config payload and an already established Android TUN fd.
- The config points the tunnel to the session-local SOCKS5 proxy endpoint at the private Unix socket path of the active proxy session (`socks5UnixPath`). The encrypted DNS resolver uses the same upstream: DoH and ODoH over HTTP/1.1, DoT, and DNSCrypt over a SOCKS5 CONNECT on the Unix stream. DoQ through a SOCKS route is refused.
- VPN-mode tunnel sessions also use the per-session localhost auth token that the proxy runtime rotates on first start and on full handover restarts.
- In encrypted DNS mode the config also enables `mapdns` on `198.18.0.53:53` with a synthetic `198.18.0.0/15` address pool and passes the active encrypted resolver definition into native code.
- `RipDpiVpnService` resolves connection policy before startup and can overlay a remembered VPN-only DNS policy without changing the user's selected app mode.
- Actionable handovers now trigger a full proxy+tunnel restart under the service mutex instead of a DNS-only refresh path, so the SOCKS listener, mapped-DNS resolver, and tunnel are rebound together on the new network.
- `libripdpi-tunnel.so` therefore still depends on `libripdpi.so` already being active.
- `RipDpiVpnService` polls tunnel telemetry while the VPN is running and merges it with proxy telemetry from `libripdpi.so`.

## Passive Tunnel Runtime Telemetry

While the VPN service is running, `Tun2SocksTunnel.telemetry()` calls `jniGetTelemetry(handle)` and receives:

- tunnel state and health
- cumulative session count
- cumulative native error count
- upstream SOCKS5 address
- packet and byte counters mirrored from `Stats::snapshot`
- DNS query counters, cache hits/misses, and DNS failure count
- active resolver id/protocol/endpoint plus last-query latency and rolling average
- resolver fallback active flag and fallback reason when diagnostics or service policy installs a temporary override
- derived network handover class from the Android service layer after callback-driven re-evaluation
- last native error
- a bounded drained event ring

The drained event ring records:
- tunnel start
- explicit stop requests
- clean tunnel stop
- worker errors and worker panic fallback

## SOCKS5 relay endpoint scope

The TUN client accepts IPv4 and IPv6 UDP relay addresses. A domain-form relay
address can contain an IP literal or `localhost` (with an optional root dot,
case-insensitive). `localhost` and unspecified addresses use the control peer
address. Port zero is invalid. Other relay names fail closed: this caller has
no relay-name resolver policy and does not fall back to system DNS. The Kotlin
owned-listener UDP probe uses the same scope. Diagnostics can resolve other
relay names through its existing bounded resolver.

## Current Test Coverage

The tunnel stack is currently covered by:

- Rust unit, property-based, state-machine, fault-injection, and telemetry-golden tests in `ripdpi-tunnel-android`
- Android instrumentation integration tests for tunnel lifecycle, JNI error paths, and VPN-service restart flows
- local-network Android E2E that exercises VPN mode against the shared fixture stack
- Linux-only privileged real-TUN E2E in `ripdpi-tunnel-core --test linux_tun_e2e` (requires `RIPDPI_RUN_TUN_E2E=1` and `CAP_NET_ADMIN`); the separate `tests/linux_tun_soak.rs` entrypoint runs `soak_real_tun_start_stop_handover` for 50 smoke or 500 full start/stop/handover iterations (additionally requires `RIPDPI_RUN_SOAK=1`)

See [../testing.md](../testing.md) for commands, CI lanes, and soak profiles.

## UDP failure feedback

The TUN owner can return an ICMP error for a deterministic local SOCKS5 UDP
association setup failure. The response uses the configured local tunnel address:
IPv4 Destination Unreachable / Host Unreachable (3/1), or IPv6 Destination
Unreachable / Address Unreachable (1/3). A local proxy failure does not establish
that the remote UDP port is closed. Standard SOCKS5 UDP has no remote ICMP error
feedback frame; remote Port Unreachable, echo relay and PMTU relay remain outside
this path.

Only the first successfully queued, admitted datagram with a valid original
quote supplies error context for an association. The quote preserves its original
kernel-visible address and header bytes, including MapDNS addresses. The context
is bounded to one error packet per association. The single TUN owner checks the
association and flow generation, current UID admission, cancellation and a token
bucket (burst 10, refill 10 errors/second) before output.

Timeouts, congestion, policy drops and uncorrelated send/receive failures do not
create these errors. Reassembled datagrams continue forwarding, but do not supply
error context: their rebuilt headers are not an original wire quote. Invalid
checksums or lengths, multicast/broadcast addresses, fragments and IPv6 routing
headers also suppress error generation. IPv4 quotes fit within a 576-byte error;
IPv6 quotes use up to 1232 bytes within the minimum 1280-byte IPv6 MTU. No root,
extra backend, payload logging or packet persistence is required.
