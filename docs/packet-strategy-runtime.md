# Packet Strategy Runtime

This document describes the packet-strategy runtime added around the Android VPN path. It covers how saved strategy configs, Lua scripts, TUN-egress packet actions, and the optional root helper cooperate during a running VPN session.

The runtime is local to the device. Strategy configs are parsed by `ripdpi-network` crates, carried through the Kotlin service layer, and applied by the native proxy or tunnel before sessions leave the app process.

## Implemented Surface

The runtime now supports these packet actions in strategy configs:

| Action | Where it runs | Root helper use | Notes |
| --- | --- | --- | --- |
| `fake` | Proxy runtime and VPN TUN egress | Optional for raw packet emission | Can emit a low-TTL TCP copy while the original flow continues through the normal path. |
| `udplen` | VPN TUN egress | Required for raw packet emission on Android | Builds a UDP packet whose length field is larger than the carried payload, then sends the crafted IPv4 packet through the raw-packet path. |
| `ipv6Ext` | VPN TUN egress | Required for raw packet emission on Android | Inserts IPv6 extension headers before the transport header, reparses the extension chain, and sends the crafted IPv6 packet through the raw-packet path. |
| Lua payload Write, MODIFY, ordered Split | Existing proxy TCP/UDP sockets | None | Runs in non-root proxy and VPN sessions after complete plan validation. |
| Lua `rawsend` | VPN TUN egress | Required for raw packet emission on Android | Lets a parsed Lua strategy request an explicit raw IPv4 or IPv6 packet send. |

The same registry IDs are accepted by YAML strategy configs and by the app's saved strategy-config workflow. Saved configs can be imported, validated, stored, exported, and applied to the next active service start.

## Imported profile compatibility

Before saving a strategy, the editor shows the execution mode and a result for
each step. The report uses the strategy parser and the Lua functions shipped
with the installed edition. It identifies rules that the runtime skips, steps
that require packet access, and steps with different socket delivery guarantees.
The build reads function names from the shipped scripts. Only an exact match for
the bundled script list uses that catalog. A legacy absolute path in imported
YAML has to be checked at activation. File-backed host lists and custom Lua
behavior remain unverified.

For an imported `nfqws2` command, the command-line editor and backup preview
show each option, its helper requirement, and any known restriction. The size
check includes the bundled options and the required IPC request fields. The
device directory, nonce, and optional socket path can increase that size. A backup
does not restore device-specific root authorization. The report runs locally.
Opening it does not execute a script, activate the helper, or start a connection.

## Runtime Flow

```mermaid
flowchart TD
    A["Strategy config\nYAML or bundled Lua"] --> B["Strategy parser\nand registry IDs"]
    B --> C["Materialized\nstrategy chain"]
    C --> D["Android settings\nand saved config"]
    D --> E["ConnectionPolicyResolver"]
    E --> LP["Non-root Lua payload registry"]
    LP --> G
    E --> I{"Authorized policy in an extended build uses the helper?"}
    I -- Yes --> J["RootHelperManager\nstart + socket readiness"]
    I -- No --> K["Ordinary packet policy"]
    J --> F{"VPN mode?"}
    K --> F
    F -- No --> G["libripdpi.so\nproxy runtime"]
    F -- Yes --> H["RipDpiVpnService"]
    H --> L["Tun2SocksConfig\npacketBackendSocketPath"]
    L --> M["libripdpi-tunnel.so"]
    M --> N["TUN egress\npacket interceptor"]
    N --> O{"Action selected"}
    O -- fake --> P["Low-TTL TCP copy"]
    O -- udplen --> Q["UDP length-field\nvariation"]
    O -- ipv6Ext --> R["IPv6 extension\nheader insertion"]
    O -- rawsend --> S["Lua-requested\nraw packet"]
    P & Q & R & S --> T["ripdpi-runtime-platform\nsend_raw_ip_packet"]
    T --> U{"Root helper socket\nregistered?"}
    U -- Yes --> V["ripdpi-root-helper\nsend_raw_ip_packet"]
    U -- No --> W["Local platform\nraw socket attempt"]
    V & W --> X["Network interface"]
    N --> Y{"Original packet verdict"}
    Y -- "pass / forward_original: true" --> Z["Continue through SOCKS5"]
    Y -- "successful replacement or pure DROP" --> AA["Consume original"]
```

## Non-root Lua payload execution

The service extracts bundled Lua files into `<filesDir>/lua` before it creates
proxy preferences. Assets belong to `core/engine`; the installer belongs to `core/service`. Both UI
and command-line preferences carry `strategyChainYaml` and `luaScriptBaseDir` in
the optional runtime context. In non-root VPN mode, `luaSocketOwned` tells TUN
to skip Lua steps; other TUN rules remain active. Root mode retains TUN Lua.

On the TUN packet path, payload-only `VERDICT_MODIFY` is materialized as a
replacement packet. TCP payload length must stay unchanged because this
adapter does not translate later sequence numbers or acknowledgments. Header
changes require a supported packet action; unsupported MODIFY results follow
`on_fail` before any packet is sent.

The socket planner accepts string-return writes, payload-only `VERDICT_MODIFY`,
ordered TCP splits, and a single UDP payload replacement. It accepts a
`rawsend_dissect` TCP replacement only when all segments preserve the original
bytes, cover contiguous sequence ranges in order, have unchanged headers and
empty send options, and replace the original with `VERDICT_DROP`. This permits
bundled `multisplit` and a complete `tcpseg` replacement. It does not promise
kernel packet boundaries.

HTTP Lua functions receive HTTP request metadata only for the complete first
HTTP/1.0 or HTTP/1.1 request head. Later body bytes and HTTP/2 data retain their
opaque protocol metadata. Other Lua functions can still process later writes.
The proxy assembles the first HTTP head within its inspection limits; optional
inspection passes incomplete bytes unchanged on timeout, size limit, or EOF.
Required hostname policy keeps its explicit failure behavior.

On the root TUN path, HTTP classification requires an observed client SYN and
a complete head in the first data packet. A split or untracked first head
passes unchanged. A retransmission can use the same first sequence only before
nonempty data progresses to another sequence. Progress permanently closes this
window, so a sequence wrap cannot turn body data into a new HTTP request.
Tracking is bounded; capacity failure keeps unknown flows opaque.

The complete plan is checked before the first write. Unsupported actions follow
`on_fail`; a partial TCP write is terminal and reports committed bytes. UDP
replacement counts as real application payload. Flow owners keep Lua state from
the first write through relay teardown, retain the logical target behind an
upstream SOCKS server, and close state on TCP or UDP flow removal. No new
outbound socket or per-packet JNI call is used.

Each Lua engine retains at most 1024 admitted flow states. Once the limit is
reached, new flows pass unchanged until the engine is replaced. Closing an
admitted flow releases its state but does not reopen admission after overload.
This prevents a previously bypassed flow from starting first-payload logic
midway through a connection.

## Root Helper Lifecycle

In F-Droid and GitHub builds, the service starts the helper when the device has
saved root authorization and the selected strategy uses it. The service waits
for a ready Unix socket and checks the capabilities that packet-owned strategies
require. Google Play uses the ordinary packet backend.

```mermaid
sequenceDiagram
    participant Service as RipDpiVpnService
    participant Manager as RootHelperManager
    participant Su as su shell
    participant Helper as ripdpi-root-helper
    participant Tunnel as libripdpi-tunnel.so
    participant Platform as ripdpi-runtime-platform

    Service->>Manager: apply an authorized policy that uses the helper
    Manager->>Su: start helper process
    Su->>Helper: exec helper with socket path
    Manager->>Helper: poll Unix socket readiness
    Helper-->>Manager: socket accepts connection
    Manager-->>Service: ready packetBackendSocketPath
    Service->>Tunnel: start(config with socket path)
    Tunnel->>Platform: register root helper socket
    Platform->>Helper: send_raw_ip_packet(request)
    Helper-->>Platform: result
```

On disable or helper failure, the service tries to replace the active policy
with an ordinary policy and keeps the VPN barrier during replacement.
The manager retains ownership while privileged cleanup is pending. See
the [root helper contract](architecture/ROOT_HELPER_CONTRACT.md) for startup,
cleanup, and the trusted assets used for `nfqws2`.

## TUN Egress Actions

TUN-egress actions run before the original packet is bridged to the local SOCKS5
session. Lua `rawsend` consumes the original packet by default. Set
`forward_original: true` to treat the injected packet as a sidecar; an explicit
`VERDICT_DROP` without actions consumes the original. A replacement plan consumes
the original only after every injection succeeds. Injection failure forwards the
original packet. A Lua `desync.udplen` packet is always a sidecar: its UDP length
exceeds its bytes, so it cannot replace the original, which only `VERDICT_DROP`
consumes.

`udplen` uses a non-negative delta. Zero sends no packet and does not stop
later Lua actions or an explicit DROP. Negative YAML/TOML values fail
configuration admission. Negative Lua values fail the action before
emission. A positive sidecar requires UDP Length to match the carried UDP
segment before the change; it then advertises more bytes than the packet
contains.

For IPv6 UDP, the converter follows safe Hop-by-Hop and Destination Options
headers to the UDP header. It preserves the extension bytes and packet
size, and computes the UDP checksum at that offset. Routing, Fragment, AH,
ESP and IPv6 jumbograms remain outside this path.

```mermaid
flowchart LR
    A["Packet from Android TUN"] --> B["Parse IP + transport headers"]
    B --> C["Resolve strategy chain\nfrom current config"]
    C --> D{"Action applies?"}
    D -- No --> E["Forward original\nthrough SOCKS5 bridge"]
    D -- Yes --> F["Build crafted\npacket copy"]
    F --> G{"IPv4 or IPv6?"}
    G -- IPv4 --> H["Normalize IPv4\nheader/checksum"]
    G -- IPv6 --> I["Walk extension chain\nand locate transport header"]
    H & I --> J["Raw packet sender"]
    J --> E
```

For IPv6 extension-header actions, the tunnel reparses the resulting extension chain after insertion. This keeps destination-port extraction aligned with the packet that is actually emitted.

## Verification

The non-root socket path passed native TCP/UDP tests on an ARM64 Android API 35
emulator under shell UID 2000. Tests cover split writes, per-flow state and
release, unsupported-plan plain fallback, UDP replacement, and partial TCP write
accounting. This checks native socket execution; it does not verify an APK-level
`VpnService.protect` callback.


The implemented path was verified on a rooted Android API 34 emulator with rebuilt native artifacts and a pushed `ripdpi-root-helper` binary. Captured egress showed:

- low-TTL TCP fake copy with marker payload
- UDP packet with a larger UDP length field than carried payload
- IPv6 packet with destination-options extension header
- Lua-style raw packet emission with marker payload

Relevant local checks for future changes:

```bash
./gradlew :core:engine:testDebugUnitTest :core:service:testDebugUnitTest -Pripdpi.skipNativeBuild=true
cargo test --manifest-path native/rust/network/Cargo.toml --locked -p ripdpi-tunnel-core
cargo test --manifest-path native/rust/Cargo.toml --locked -p ripdpi-root-helper
```

Use the full native build and emulator proof path when changing raw packet construction, root-helper IPC, or TUN packet parsing.
