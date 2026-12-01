# ADR 0021: core/service code decisions

> Status: Accepted. Decision date: 2026-12-01.

## Context

The structure work for epic `EPC-1796024149053262` split mixed files in `core/service` along layer boundaries. A comment that moved alone into a new or existing file has no rename source for the comment ratchet, so it cannot stay in the code. These decisions moved out of those comments. The code keeps the behavior. This file keeps the reason. Paths are under `core/service/src/main/kotlin/com/poyka/ripdpi/`.

## Decisions

### services/ForegroundNotificationController.kt#observeConnectionFailures

Failures outlive the telemetry loop: the loop is already cancelled when a failed service stays alive. The observer reads telemetry because `ServiceStateStore.events` delivers each failure only once, to the UI.

### services/ServiceControllerDispatch.kt#createStickyRecoveryCommand

A sticky restart needs a current Running record. An Always-on start without one falls back to a policy start from the stored profile.

### services/SshHostKeyProbeService.kt#SshProbeServiceBinding

The binding is created before bind is dispatched to the main thread, so cancellation cannot lose the owner that must unbind. A failed bind can leave no registration, and the cleanup touches no other connection.

### service/dns/DirectDnsUnderlayLease.kt#withoutLinkLocalResolvers

A link-local resolver needs an interface scope that a numeric policy literal cannot carry. The split-DNS policy therefore skips link-local resolvers, and the lease compares only the remaining resolvers.

### service/lifecycle/command/RuntimeStopOutcome.kt#RuntimeStopGuard

The guard is evaluated under the lifecycle mutex, before any teardown side effect.

### service/lifecycle/controller/HardKillSwitchServiceStop.kt#allowsServiceStop

On a platform where the public `VpnService` lockdown flags are unavailable, the notification is not the only way to recover. The notification stop action therefore fails closed unless the hard kill switch is not enabled.

### service/platform/network/ConnectivityCheckProbeUrl.kt#ConnectivityCheckProbeUrl

The probe uses the captive-portal check URL of the Android platform, so a probe contacts no host that the device does not already contact.

### service/platform/network/NetworkHandoverMonitor.kt#classifyNetworkHandover

Binder readiness can acquire or drop a direct-DNS lease token while the physical network does not change, so a change between a lease and no lease is not a handover. A change between two valid leases still requires a runtime refresh.

### service/platform/supervision/RuntimeCleanupPendingException.kt#RuntimeCleanupPendingException

Native cleanup still owns a resource. A later stop can retry the cleanup.

### service/policy/ConnectionPolicyResolver.kt#resolveForPreflight

The preflight resolution is for the permission policy only. It must not start a native runtime.

### service/provider/xray/XraySelectedProfile.kt#XraySelectedProfile

The snapshot holds secrets and is read atomically after journal recovery. Never log its profile.

### service/provider/xray/XrayTunnelStartParams.kt#XrayTunnelStartParams

`ManagedTunnel.start` carries only the resolved `TunnelUpstream`. The other start parameters (active DNS, log context, override reason, and the session credentials of the Xray SOCKS inbound) come from the live VPN session through this provider at start time. The tunnel therefore never keeps stale session state across restarts. The provider controller sets the inbound credentials for each session.

### service/provider/xray/XrayTunnelStartParams.kt#XrayTunnelStartParamsHolder

The holder separates the Hilt construction order from per-start data. `XrayProviderSessionController` sets the live parameters just before it drives the orchestrator, and `XrayManagedTunnel` reads them in its synchronous `ManagedTunnel.start`. Lifecycle calls are serialized, so no cross-thread visibility race exists; `@Volatile` is a second guard.

### service/provider/xray/XrayTunnelStartParams.kt#XrayRenderedConfigHolder

The holder keeps the rendered Xray config, which holds secrets, only for one orchestrator start. It separates the suspending route build from the synchronous `renderedConfigProvider` of the orchestrator. The controller sets it just before `orchestrator.start`, the orchestrator reads it during the start, and the controller clears it immediately after, so the secret never lives on a long-lived object. Never log, report in telemetry, or persist it.

### service/relay/config/UpstreamRelayRuntimeConfigResolver.kt#torProfilePath

- A safe legacy profile ID is ASCII, so its character count equals the byte count of the file name (`MaxLegacyTorProfileLength` is 255).
- A legacy underscore can also stand for a replaced character, so the state of such a name has no proven owner.
- The hash input encodes raw UTF-16 code units, because UTF-8 replaces different unpaired surrogates with the same bytes.

### service/relay/health/RelayCapabilityProbe.kt#RelayCapabilityProbe

The probe verifies the capabilities that a VPN session needs through the local SOCKS listener of the candidate. The TCP and UDP probes run concurrently, so a UDP requirement does not extend the deadline of the initial race. A result without an HTTP response (a connection error or a timeout) is transient, because a lossy path can cause it once.

### service/relay/health/RelayCapabilityProbe.kt#OkHttpRelayTcpProbe

OkHttp reports its call timeout as a bare `InterruptedIOException("timeout")`, so that exception type is the timeout signal. Cancellation must cancel the call so that the socket closes while the IO child still reads the body.

### service/relay/health/RelayCapabilityProbe.kt#consumeVerifiedPayload

Only the exact bytes with the expected digest qualify. A redirect, compression, a partial range, or a truncated body never qualifies. Success also needs EOF, a complete declared body, and a bounded decoded payload.

### service/relay/health/RelayCapabilityProbe.kt#negotiateLocalSocksAuthentication

The probe presents the session credentials that the owner of the listener registered, and NO-AUTH when the owner registered none. `localSocksProxy` routes OkHttp through the listener with the same credentials.

### service/relay/helper/SubprocessRelayOutputEvent.kt#UpstreamOk

The helper reports `UpstreamOk` for the first upstream open that succeeds after a start or after a reported failure.

### service/relay/naive/NaiveUpstreamVersionProbe.kt#isValidProxyHost

A host is a DNS name (letters, digits, `-`, `.`) or an IP literal. Any other character could inject text into the helper config.

### service/relay/naive/NaiveUpstreamVersionProbe.kt#isPinnedUpstreamVersion

A version line such as `naive 154.0.8037.491` is a different release, not the pinned one, so a digit or a dot after the pinned prefix fails the match.

### service/runtime/policy/DeferredPacketBackend.kt#DeferredPacketBackend

Packet preparation waits until the policy and the session of the reload are accepted.

### service/runtime/vpn/dns/VpnBuilderDnsServers.kt#vpnBuilderDnsServers

A DNS server given to `VpnService.Builder.addDnsServer` implicitly allows its address family on the VPN network. A family that the tunnel does not route then falls through to the underlying network. An IPv6 server without IPv6 tunnel routing therefore fails the start instead of leaking.

### service/session/ServiceCoordinatorHost.kt#requestStopAfterQueuedCommands

This is a failure stop. The service stops only if no session and no pause remain after every queued command has run.

### service/vpn/tunnel/VpnTunnelRuntimeEnvironment.kt#luaScriptBaseDir

The value is the absolute `<filesDir>/lua` directory. The native TUN egress strategy loader confines the `script_paths` of a `lua` step to it. A `null` value falls back to the working directory of the process.

## Revisit trigger

Revisit an entry when its code changes. Delete the entry when the code it describes is removed.
