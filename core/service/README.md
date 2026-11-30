# `:core:service` — Android VPN & proxy service module

The Android **foreground services** that run RIPDPI's VPN and proxy modes, plus
all of the runtime orchestration around them — lifecycle, connection-policy
resolution, DNS, relay supervision, telemetry, network handover, and the
diagnostics bridge. This module owns the long-lived process; the native Rust
runtime is reached through `:core:engine`.

This document is **descriptive** — it maps ownership boundaries so a reader can
find the right file. It changes no behavior.

Companion docs: [`docs/architecture/ARCHITECTURE.md`](../../docs/architecture/ARCHITECTURE.md),
[`RUNTIME_MODES.md`](../../docs/architecture/RUNTIME_MODES.md),
[`ROOT_HELPER_CONTRACT.md`](../../docs/architecture/ROOT_HELPER_CONTRACT.md),
[`TELEMETRY_CONTRACT.md`](../../docs/architecture/TELEMETRY_CONTRACT.md),
[`.claude/rules/android-vpn-lifecycle.md`](../../.claude/rules/android-vpn-lifecycle.md).

---

## Module shape — `services` and `service`

The Kotlin source has two package roots under `com.poyka.ripdpi`. The
dependency goes one way: `services` uses `service`, and `service` never
imports `services`.

| Package | Role |
|---------|------|
| `services` | The **Android shell**. It holds the classes whose names the manifest or WorkManager stores (`RipDpiVpnService`, `RipDpiProxyService`, the receivers, `SshHostKeyProbeService`, the refresh workers) and the code that addresses them by class: intent dispatch, timed pause, the foreground notification, and the VPN service session. It is flat and has no room to grow: put new code in `service`. |
| `service.*` | **Everything that the shell runs**, in 15 areas. An area imports only the areas below it. |

Areas of `service`, bottom to top:

| Area | Owns | Child packages |
|------|------|----------------|
| `platform` | Thin adapters and primitives with no domain logic | `device`, `io`, `network`, `supervision` |
| `routing` | Which destinations and apps go through the tunnel; flow attribution | `destination`, `app`, `attribution` |
| `catalog` | Caches of downloaded catalogs (CDN ECH, shared priors) | `lua` |
| `dns` | Direct DNS underlay, resolver mapping | `failover` |
| `protect` | The `VpnService.protect()` fd-passing path | |
| `packetbackend` | Packet backend runtime; the root helper in the `extended` flavor | |
| `session` | Contracts of a running session: local proxy endpoint and its SOCKS client, hosts, session scope | `config` |
| `relay` | Upstream relays, from models to the supervisor | `helper`, `model`, `selector`, `naive`, `cloudflare`, `health`, `subprocess`, `config`, `kind`, `resolver`, `runtime`, `supervisor` |
| `vpn` | VPN building blocks: tunnel models, routes, VPN DNS, kill switch | `tunnel`, `route`, `dns`, `killswitch` |
| `provider` | Tunnel providers that are not relays | `awg`, `warp` (`enrollment`, `endpoint`), `xray` |
| `policy` | Connection policy resolution contract, requested and applied configuration | `requested`, `applied` |
| `telemetry` | Telemetry snapshots, runtime evidence, field report data | `snapshot`, `evidence`, `fieldreport` |
| `lifecycle` | Start and stop commands, the service controller contract, boot and permission handling | `command`, `controller`, `control`, `boot`, `permission`, `alert` |
| `check` | Active checks: node address, owned stack, SSH host key, remote device acceptance | `nodecheck`, `ownedstack`, `ssh`, `acceptance` |
| `runtime` | Composition: the code that joins the areas into a running session | `session`, `policy`, `coordinator`, `status`, `receipt`, `proxy`, `vpn` (`tunnel`, `dns`, `xray`, `telemetry`), `activation`, `bootstrap`, `wiring` |

Rules for new code:

- Put a declaration in the area that owns its responsibility. If a lower
  area needs it, it is a contract or a model: move it down. If it joins
  several areas, it belongs in `runtime`.
- A package that has child packages keeps files of its own only when
  they use the children. A child never imports its parent.
- A directory holds at most 15 members. `scripts/ci/check_structure.py`
  enforces the limit and the one-way imports between sibling packages.
- These classes keep their fully qualified names, because the manifest,
  WorkManager, or a script stores them: the six components in
  `services`, `CdnEchRefreshWorker`, `SharedPriorsRefreshWorker`,
  `services.fieldreport.FieldReportWorker`, and the test
  `services.ServiceTelemetryGoldenTest`. A class that Rust names in a JNI
  descriptor (`service.routing.attribution.FlowOwnerResolution`) moves
  only together with that descriptor.

Other `:core:service` packages (`assets`, `hosts`, `security`, `storage`,
`strategy`) are narrow support packages outside this map.

## Android entry points

| Class | Extends | Role |
|-------|---------|------|
| `services.RipDpiVpnService` | `LifecycleVpnService` → `android.net.VpnService` | The VPN-mode foreground service. Hosts the VPN session lifecycle, the foreground notification, underlying-network binding, and `onRevoke`. |
| `services.RipDpiProxyService` | `LifecycleService` → `android.app.Service` | The proxy-mode foreground service. Hosts the proxy runtime coordinator. |
| `service.vpn.tunnel.LifecycleVpnService` | `android.net.VpnService` | Lifecycle-aware `VpnService` base — bridges the AndroidX lifecycle dispatcher into the VPN service callbacks. |

Both services follow the foreground-service contract in
[`android-vpn-lifecycle.md`](../../.claude/rules/android-vpn-lifecycle.md):
`startForeground` within 5 s, visible notification, state persisted on every
transition. **Their lifecycle callbacks (`onCreate` / `onStartCommand` /
`onDestroy` / `onRevoke`) are behavior-frozen** — document, do not alter.

---

## Sub-area ownership map

### 1. Service lifecycle

The start/stop spine: the foreground services exist, transition states, and
shut down cleanly. Owners: `service.lifecycle.*` (`command`, `controller`,
`control`, `boot`, `permission`, `alert`), `service.runtime.status`, and the
intent dispatch in `services`.

- **`ServiceLifecycleStateMachine`** enforces `STOPPED → STARTING → RUNNING →
  STOPPING` transitions.
- **`RuntimeLifecycleRunner`** drives runtime startup/shutdown with cleanup.
- **`DefaultServiceController`** (`core/service/src/main/kotlin/com/poyka/ripdpi/services/DefaultServiceController.kt`;
  its contract `ServiceController` is in `service.lifecycle.controller`)
  issues the start/stop intents, with an optional
  `ServiceAutomationController` intercept.

### 2. Runtime / proxy / VPN orchestration

Composing the live runtime stack for each mode. Owners: `service.runtime.*`
(`coordinator`, `vpn`, `proxy`, `session`, `wiring`), built on `service.vpn.*`,
`service.protect`, and `service.session`.

- **`BaseServiceRuntimeCoordinator`** (`core/service/src/main/kotlin/com/poyka/ripdpi/service/runtime/coordinator/BaseServiceRuntimeCoordinator.kt`)
  — the abstract per-mode orchestrator (runtime state, policy resolution,
  handover, permissions).
- **`VpnServiceRuntimeCoordinator`** / **`ProxyServiceRuntimeCoordinator`**
  (`core/service/src/main/kotlin/com/poyka/ripdpi/service/runtime/vpn/VpnServiceRuntimeCoordinator.kt`
  and
  `core/service/src/main/kotlin/com/poyka/ripdpi/service/runtime/proxy/ProxyServiceRuntimeCoordinator.kt`)
  — the concrete per-mode coordinators.
- **`VpnRuntimeCompositionCoordinator`** / **`ProxyRuntimeSupervisor`** —
  compose and supervise the tunnel / DNS / relay / protect stack.
- **`ServiceRuntimeRegistry`** tracks the live `ServiceRuntimeSession`.
- `service.protect` implements the
  `VpnService.protect()` fd-passing path — see
  [`vpnservice-protect-invariant.md`](../../.claude/rules/vpnservice-protect-invariant.md).

### 3. DNS & leak handling

The encrypted-DNS pipeline, leak detection, and ECH/bootstrap config refresh.
Owners: `service.dns` (incl. `.failover`), `service.vpn.dns`,
`service.runtime.vpn.dns`, and `service.catalog` (CDN ECH and shared-priors
caches; their WorkManager workers stay in `services`).

- **`VpnDnsPolicyCoordinator`** coordinates DNS refresh planning + encrypted-DNS
  failover for a VPN session.
- There is no DNS or IPv6 leak detector in this module; leak detection does not
  drive `VpnEncryptedDnsFailoverController`.

### 4. Root helper

The opt-in privileged path for rooted devices. Owner: `service.packetbackend`
(`RootHelperManager`, `RootDetector` in the `extended` source set). Full contract:
[`ROOT_HELPER_CONTRACT.md`](../../docs/architecture/ROOT_HELPER_CONTRACT.md).
**Behavior-frozen** — the non-root baseline must hold.

### 5. Relay

Upstream relay selection, supervision, and the concrete relay families. Owners:
`service.relay.*`: `kind` (the `*RelayKindResolver` family and
`RelayKindResolverRegistry`), `config` and `resolver` (`UpstreamRelay*`),
`subprocess` and `helper` (subprocess transports), `naive`, `cloudflare`,
`runtime` (relay runtimes), `supervisor`, `health`. WARP, AmneziaWG, and Xray
are tunnel providers in `service.provider.*`.

- **`RelayKindResolverRegistry`** dispatches a `relay_kind` to its resolver —
  see [`CONFIG_CONTRACTS.md`](../../docs/architecture/CONFIG_CONTRACTS.md) §5
  for the frozen `relay_kind` strings.
- **`UpstreamRelaySupervisor`** supervises the active relay chain.
- WARP (Cloudflare WARP enrollment + tunnel) is a substantial family of its
  own: `service.provider.warp` with `enrollment` and `endpoint`.

### 6. Policy memory

Per-network connection policy — resolution, signature, remembered-policy
matching, and direct-path learning. Owners: `service.policy` (resolution
contract, DNS selection, remembered-policy matching; `requested` and `applied`
configuration), `service.runtime.policy` (`DefaultConnectionPolicyResolver`,
`DirectPathPolicyLearner`, `NetworkFingerprintProvider`), and `service.routing.*`.

- **`DefaultConnectionPolicyResolver`** (`core/service/src/main/kotlin/com/poyka/ripdpi/service/runtime/policy/DefaultConnectionPolicyResolver.kt`)
  is the policy-decision authority — it merges app settings, DNS, VPN, and the
  network-specific remembered policy.
- Persistence and the SHA-256 fingerprint key live in `:core:diagnostics-data`;
  see [`network-fingerprint-privacy.md`](../../.claude/rules/network-fingerprint-privacy.md).

### 7. Telemetry

Projecting native runtime telemetry into the service layer. Owners:
`service.telemetry.*` (`snapshot`, `evidence`, `fieldreport`),
`service.runtime.vpn.telemetry`, `service.runtime.proxy`, and
`service.runtime.status`.
Contract: [`TELEMETRY_CONTRACT.md`](../../docs/architecture/TELEMETRY_CONTRACT.md).

### 8. Network handover

Detecting and reacting to underlying-network changes (Wi-Fi ↔ cellular).
Owners: `service.platform.network` (`NetworkHandoverMonitor`,
`PhysicalNetworkObserver`, `NetworkCondition`), `service.runtime.policy`
(`NetworkHandoverProcessor`), `service.runtime.coordinator`
(`ServiceRuntimeHandover{Coordinator,Restarter}`), and `service.policy`
(`PolicyHandoverEventStore`).

- **`NetworkHandoverMonitor`** emits a `NetworkHandoverEvent` on a qualifying
  switch; **`NetworkHandoverProcessor`** reacts with a retry-backed restart.
- `PhysicalNetworkObserver` owns the physical-network callback. Fingerprints,
  handover events, and tunnel MTU use its selected, copied physical snapshot.
  VPN-overlay updates do not select a path. Incomplete, blocked, lost, or
  ambiguous legacy paths are unavailable. The runtime-only physical signature
  does not change remembered-network keys or grant a direct-DNS lease.
- Probe epochs retain conservative callback invalidation. Handover compares
  selected physical semantics, including DNS, private DNS, routes, and MTU.
  Tunnel overhead is subtracted from the physical MTU once. The ten-second
  restart cooldown suppresses only an already applied scope and physical
  signature; distinct physical changes remain actionable.

### 9. Diagnostics coordination

The service-side bridge to the diagnostics scan engine. Owner:
`service.runtime.coordinator.DefaultDiagnosticsRuntimeCoordinator` — it sequences raw-path scans against
service state and the auto-resume setting. See
[`DIAGNOSTICS_ARCHITECTURE.md`](../../docs/architecture/DIAGNOSTICS_ARCHITECTURE.md).

### 10. Owned-stack / browser support

The app-owned TLS/HTTP stack used for the `OWNED_STACK_ONLY` path. Owners:
`service.check.ownedstack` and `service.platform.io.OwnedTlsClientFactory`.

---

## Central coordinators

The orchestration spine — the classes most other files depend on. Each now
carries a class-level KDoc stating its role and place in this map:

`RipDpiVpnService`, `RipDpiProxyService`, `BaseServiceRuntimeCoordinator`,
`VpnServiceRuntimeCoordinator`, `ProxyServiceRuntimeCoordinator`,
`VpnRuntimeCompositionCoordinator`, `ProxyRuntimeSupervisor`,
`ServiceLifecycleStateMachine`, `DefaultConnectionPolicyResolver`,
`DefaultDiagnosticsRuntimeCoordinator`, `NetworkHandoverMonitor`.

## Extension notes

- A new relay kind: add a `*RelayKindResolver`, register it in
  `RelayKindResolverRegistry`, and follow
  [`FEATURE_EXTENSION_GUIDE.md`](../../docs/architecture/FEATURE_EXTENSION_GUIDE.md) §2.
- New code goes into the `service.*` area that owns its responsibility; see
  the rules under "Module shape".
- Anything touching the two `Service` classes' lifecycle callbacks, the
  foreground notification, or the root helper is behavior-frozen — see the
  constraints above.
