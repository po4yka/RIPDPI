package com.poyka.ripdpi.service.runtime.vpn.tunnel

import android.os.Build
import com.poyka.ripdpi.core.Tun2SocksBridge
import com.poyka.ripdpi.core.Tun2SocksBridgeFactory
import com.poyka.ripdpi.core.Tun2SocksConfig
import com.poyka.ripdpi.core.TunForwardingEvidence
import com.poyka.ripdpi.core.codec.RipDpiLogContext
import com.poyka.ripdpi.data.AppSettingsRepository
import com.poyka.ripdpi.data.ProxyGroupRepository
import com.poyka.ripdpi.data.dns.ActiveDnsSettings
import com.poyka.ripdpi.data.network.VpnRouteLifecycleState
import com.poyka.ripdpi.data.status.NativeError
import com.poyka.ripdpi.data.status.RuntimeTelemetryOutcome
import com.poyka.ripdpi.pcap.PcapCaptureRuntimeController
import com.poyka.ripdpi.proto.AppSettings
import com.poyka.ripdpi.service.platform.supervision.RuntimeCleanupPendingException
import com.poyka.ripdpi.service.policy.applied.RuntimeTunnelReadyEvidence
import com.poyka.ripdpi.service.routing.app.VpnAppRoutingPlan
import com.poyka.ripdpi.service.routing.attribution.FlowAttributionBridge
import com.poyka.ripdpi.service.routing.attribution.NativeUidPolicy
import com.poyka.ripdpi.service.runtime.session.VpnCoordinatorHost
import com.poyka.ripdpi.service.runtime.session.VpnRuntimeSession
import com.poyka.ripdpi.service.session.DirectDnsUnderlayAction
import com.poyka.ripdpi.service.session.LocalProxyEndpoint
import com.poyka.ripdpi.service.session.VpnLocalProxyUsername
import com.poyka.ripdpi.service.telemetry.evidence.RuntimeForwardingEvidence
import com.poyka.ripdpi.service.telemetry.evidence.RuntimeTelemetryEvidencePoll
import com.poyka.ripdpi.service.vpn.dns.ValidatedSplitStrictDnsPolicy
import com.poyka.ripdpi.service.vpn.dns.dnsSignature
import com.poyka.ripdpi.service.vpn.route.VpnRouteLifecycleReceiptStore
import com.poyka.ripdpi.service.vpn.tunnel.VpnProfileInterface
import com.poyka.ripdpi.service.vpn.tunnel.VpnTunnelAppliedNetworkReceiptStore
import com.poyka.ripdpi.service.vpn.tunnel.VpnTunnelConfigurationInput
import com.poyka.ripdpi.service.vpn.tunnel.VpnTunnelNetworkParameters
import com.poyka.ripdpi.service.vpn.tunnel.VpnTunnelRuntimeCallbacks
import com.poyka.ripdpi.service.vpn.tunnel.VpnTunnelRuntimeEnvironment
import com.poyka.ripdpi.service.vpn.tunnel.VpnTunnelSession
import com.poyka.ripdpi.service.vpn.tunnel.buildConsumedVpnTunConfig
import com.poyka.ripdpi.service.vpn.tunnel.vpnTunnelDnsPlan
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import java.io.File
import java.util.concurrent.atomic.AtomicReference

private const val NativeTunnelStartTimeoutMillis = 6_000L

internal class VpnRouteForwardingEvidenceSink(
    val generation: Long,
    private val receiptStore: VpnRouteLifecycleReceiptStore,
) {
    fun record(
        outcome: String,
        terminal: Boolean,
        revision: Long,
    ) {
        receiptStore.recordForwardingOutcome(generation, outcome, terminal, revision)
    }
}

internal class VpnTunnelRuntime(
    private val vpnHost: VpnCoordinatorHost,
    private val appSettingsRepository: AppSettingsRepository,
    private val proxyGroupRepository: ProxyGroupRepository,
    private val tun2SocksBridgeFactory: Tun2SocksBridgeFactory,
    private val vpnTunnelSessionProvider: VpnTunnelSessionProvider,
    private val environment: VpnTunnelRuntimeEnvironment = VpnTunnelRuntimeEnvironment(),
    /**
     * Bridge the native tun2socks worker calls to report flow 5-tuples for per-app
     * attribution. `null` disables attribution (the tunnel still runs); passed
     * straight through to [Tun2SocksBridge.start].
     */
    private val flowAttributionBridge: FlowAttributionBridge? = null,
    private val nativeUidPolicyProvider: ((VpnAppRoutingPlan) -> NativeUidPolicy)? = null,
    private val callbacks: VpnTunnelRuntimeCallbacks = VpnTunnelRuntimeCallbacks(),
    private val appliedNetworkReceiptStore: VpnTunnelAppliedNetworkReceiptStore = VpnTunnelAppliedNetworkReceiptStore(),
    private val routeLifecycleReceiptStore: VpnRouteLifecycleReceiptStore = VpnRouteLifecycleReceiptStore(),
    private val pcapCaptureRuntimeController: PcapCaptureRuntimeController? = null,
    private val ownPackageName: String? = null,
    private val sdkInt: Int = Build.VERSION.SDK_INT,
) {
    @Volatile
    private var tun2SocksBridge: Tun2SocksBridge? = null

    @Volatile
    private var retiringBridge: Tun2SocksBridge? = null

    @Volatile
    private var tunSession: VpnTunnelSession? = null

    @Volatile
    private var pendingSession: VpnTunnelSession? = null

    @Volatile
    private var retiringSession: VpnTunnelSession? = null
    private var activeRouteLifecycleGeneration: Long? = null
    private var pendingRouteLifecycleGeneration: Long? = null
    private val forwardingLease = AtomicReference<TunnelForwardingLease?>()
    private var currentProfileInterface: VpnProfileInterface? = null

    @Volatile
    var currentDnsSignature: String? = null
        private set

    @Volatile
    var currentInterfacePolicySignature: String? = null
        private set

    var tunnelRecoveryRetryCount: Long = 0
        private set

    val isRunning: Boolean
        get() = tunSession != null || retiringSession != null

    val proxySocketDirectory: File?
        get() = environment.proxySocketDirectory

    private var readyEvidence: RuntimeTunnelReadyEvidence? = null
    private var consumedConfigurationInput: VpnTunnelConfigurationInput? = null
    var consumedForceTunnelDns: Boolean = false
        private set
    val consumedProfileInterface: VpnProfileInterface? get() = currentProfileInterface

    fun requireReadyEvidence(): RuntimeTunnelReadyEvidence {
        check(isForwarding) { "TUN bridge is not ready" }
        return checkNotNull(readyEvidence)
    }

    val consumedConfiguration: VpnTunnelConfigurationInput
        get() {
            check(isForwarding) { "DNS refresh requires confirmed native forwarding" }
            return checkNotNull(consumedConfigurationInput)
        }

    val hasTrafficBarrier: Boolean
        get() = tunSession != null && tun2SocksBridge == null && retiringBridge == null

    val isForwarding: Boolean
        get() = tun2SocksBridge != null

    fun publishInPathLease(
        session: VpnRuntimeSession,
        endpoint: LocalProxyEndpoint,
    ) {
        // Only the native proxy listener serves the in-path lease. A provider inbound (Xray) also requires
        // credentials, but they are its own session pair, not an in-path route.
        val nativeProxyListener = endpoint.username == VpnLocalProxyUsername && !endpoint.password.isNullOrBlank()
        if (nativeProxyListener) {
            session.publishInPathLease(endpoint, checkNotNull(activeRouteLifecycleGeneration))
        } else {
            session.revokeInPathLease()
        }
        session.publishTunnelSocksRoute(endpoint)
    }

    val desiredInterfacePolicySignatures: Flow<String>
        get() =
            vpnHost
                .observeInstalledPackages()
                .map { installedPackages ->
                    val consumed = checkNotNull(consumedConfigurationInput)
                    vpnHost
                        .resolveTunnelInterfacePolicy(
                            consumed.settings,
                            consumed.packageRoutingRules,
                            installedPackages,
                        ).signature
                }.distinctUntilChanged()

    suspend fun captureConfigurationInput(): VpnTunnelConfigurationInput =
        VpnTunnelConfigurationInput(
            appSettingsRepository.snapshot(),
            proxyGroupRepository.list().flatMap {
                it.packageRoutingRules
            },
        )

    suspend fun requiresInterfacePolicyRebuild(): Boolean {
        val appliedSignature = currentInterfacePolicySignature
        if (appliedSignature == null || !isRunning) return false
        val desiredPolicy =
            vpnHost.resolveTunnelInterfacePolicy(
                settings = checkNotNull(consumedConfigurationInput).settings,
                packageRoutingRules = checkNotNull(consumedConfigurationInput).packageRoutingRules,
                installedPackages = vpnHost.currentInstalledPackages(),
            )
        return desiredPolicy.signature != appliedSignature
    }

    @Suppress("TooGenericExceptionCaught")
    suspend fun start(
        activeDns: ActiveDnsSettings,
        overrideReason: String?,
        logContext: RipDpiLogContext?,
        localProxyEndpoint: LocalProxyEndpoint,
        forceTunnelDns: Boolean = false,
        splitStrictDnsPolicy: ValidatedSplitStrictDnsPolicy? = null,
        profileInterface: VpnProfileInterface? = null,
        configurationInput: VpnTunnelConfigurationInput,
        sharedProxyPath: Boolean = false,
    ) {
        check(tunSession == null) { "VPN field not null" }
        appliedNetworkReceiptStore.invalidate()

        val pendingTunnel =
            prepareTunnel(
                activeDns = activeDns,
                overrideReason = overrideReason,
                logContext = logContext,
                localProxyEndpoint = localProxyEndpoint,
                forceTunnelDns = forceTunnelDns,
                splitStrictDnsPolicy = splitStrictDnsPolicy,
                profileInterface = profileInterface,
                configurationInput = configurationInput,
                sharedProxyPath = sharedProxyPath,
            )
        // Builder.establish() can return before Android's route updates converge.
        // Retain ownership until native readiness or orchestrated Failed cleanup;
        // once routes are installed, this session blocks traffic if forwarding fails.
        // Closing it here would remove that barrier before Failed is published.
        pendingSession = pendingTunnel.session
        pendingRouteLifecycleGeneration = pendingTunnel.lifecycleGeneration
        startBridge(pendingTunnel, recovery = false)
    }

    /**
     * Replaces an active Android VPN interface while retaining cleanup ownership.
     *
     * Android keeps the old interface when establishment fails. Successful establishment
     * deactivates it while route updates can still be pending, so retaining a descriptor
     * does not guarantee a zero-gap handover. This runtime retains the replacement even
     * if native startup fails; after route convergence it remains a traffic barrier.
     */
    @Suppress("TooGenericExceptionCaught")
    suspend fun rebuild(
        activeDns: ActiveDnsSettings,
        overrideReason: String?,
        logContext: RipDpiLogContext?,
        localProxyEndpoint: LocalProxyEndpoint,
        forceTunnelDns: Boolean = false,
        splitStrictDnsPolicy: ValidatedSplitStrictDnsPolicy? = null,
        profileInterface: VpnProfileInterface? = null,
        configurationInput: VpnTunnelConfigurationInput,
        sharedProxyPath: Boolean = false,
        recovery: Boolean = false,
    ) {
        val previouslyRetiringSession = retiringSession
        if (previouslyRetiringSession != null) {
            previouslyRetiringSession.close()
            if (retiringSession === previouslyRetiringSession) retiringSession = null
        }
        val previousSession = checkNotNull(tunSession) { "VPN tunnel is not running" }
        check(tun2SocksBridge == null || retiringBridge == null || tun2SocksBridge === retiringBridge) {
            "VPN tunnel has multiple bridges pending retirement"
        }
        val previousBridge = tun2SocksBridge ?: retiringBridge
        val pendingTunnel =
            prepareTunnel(
                activeDns = activeDns,
                overrideReason = overrideReason,
                logContext = logContext,
                localProxyEndpoint = localProxyEndpoint,
                forceTunnelDns = forceTunnelDns,
                splitStrictDnsPolicy = splitStrictDnsPolicy,
                profileInterface = profileInterface,
                configurationInput = configurationInput,
                sharedProxyPath = sharedProxyPath,
            )

        // Own the replacement before retiring the old bridge, including failure paths.
        // Android routing may still be converging; descriptor ownership is not route evidence.
        tunSession = pendingTunnel.session
        activeRouteLifecycleGeneration = pendingTunnel.lifecycleGeneration
        forwardingLease.set(null)
        appliedNetworkReceiptStore.invalidate()
        tun2SocksBridge = null
        retiringBridge = null
        retiringSession = previousSession
        try {
            try {
                try {
                    retireAndStopBridge(previousBridge, pcapCaptureRuntimeController)
                } catch (error: Exception) {
                    retiringBridge = previousBridge
                    throw error
                }
            } finally {
                previousSession.close()
                if (retiringSession === previousSession) retiringSession = null
            }
        } catch (error: Exception) {
            routeLifecycleReceiptStore.markEnded(
                pendingTunnel.lifecycleGeneration,
                VpnRouteLifecycleState.FailClosed,
            )
            vpnHost.finishDirectDnsUnderlay(pendingTunnel.directDnsPrepareToken, DirectDnsUnderlayAction.FailClosed)
            throw error
        }
        startBridge(pendingTunnel, recovery = recovery)
    }

    @Suppress("TooGenericExceptionCaught")
    private suspend fun prepareTunnel(
        activeDns: ActiveDnsSettings,
        overrideReason: String?,
        logContext: RipDpiLogContext?,
        localProxyEndpoint: LocalProxyEndpoint,
        forceTunnelDns: Boolean,
        splitStrictDnsPolicy: ValidatedSplitStrictDnsPolicy?,
        profileInterface: VpnProfileInterface?,
        configurationInput: VpnTunnelConfigurationInput,
        sharedProxyPath: Boolean,
    ): PendingTunnel {
        val settings = configurationInput.settings.withProfileInterface(profileInterface)
        val dnsPlan = vpnTunnelDnsPlan(activeDns, forceTunnelDns, splitStrictDnsPolicy)
        val directDnsPrepareToken =
            vpnHost.prepareDirectDnsUnderlay(
                splitStrictDnsPolicy?.directResolverCandidates.orEmpty(),
                splitStrictDnsPolicy?.underlayLeaseGeneration,
            )
        try {
            val tunnelNetworkParameters = vpnHost.profileTunnelNetworkParameters(profileInterface)
            val interfacePolicy =
                vpnHost.resolveTunnelInterfacePolicy(
                    settings = settings,
                    packageRoutingRules = configurationInput.packageRoutingRules,
                    installedPackages = vpnHost.currentInstalledPackages(),
                )
            val appRoutingPlan = interfacePolicy.appRoutingPlan
            val uidPolicy =
                nativeUidPolicyProvider?.invoke(appRoutingPlan)
                    ?: flowAttributionBridge?.nativeUidPolicy(appRoutingPlan)
                    ?: NativeUidPolicy.Disarmed
            val config =
                buildConsumedVpnTunConfig(
                    settings,
                    environment,
                    dnsPlan,
                    overrideReason,
                    localProxyEndpoint,
                    tunnelNetworkParameters.tunnelMtu,
                    logContext,
                    uidPolicy,
                    configurationInput.awaitFlowOwner,
                )
            val (tunnelSession, lifecycleGeneration) =
                establishRouteObservedTunnel(
                    dns = dnsPlan.builderDnsAddress,
                    ipv6 = settings.ipv6Enable,
                    appRoutingPlan = appRoutingPlan,
                    httpProxyPort = interfacePolicy.httpProxyPort,
                    settings = settings,
                    networkParameters = tunnelNetworkParameters,
                    profileInterface = profileInterface,
                )
            return PendingTunnel(
                session =
                    GenerationBoundVpnTunnelSession(
                        delegate = tunnelSession,
                        lifecycleGeneration = lifecycleGeneration,
                        receiptStore = routeLifecycleReceiptStore,
                    ),
                lifecycleGeneration = lifecycleGeneration,
                config = config,
                directDnsPrepareToken = directDnsPrepareToken,
                dnsSignature =
                    dnsSignature(
                        activeDns,
                        overrideReason,
                        splitStrictDnsPolicy?.canonicalDigest.orEmpty(),
                        splitStrictDnsPolicy?.underlayLeaseGeneration,
                    ),
                interfacePolicySignature = interfacePolicy.signature,
                profileInterface = profileInterface,
                networkParameters = tunnelNetworkParameters,
                configurationInput = VpnTunnelConfigurationInput(settings, configurationInput.packageRoutingRules),
                forceTunnelDns = forceTunnelDns,
                resolverDns = dnsPlan.resolverDns,
                splitStrictDnsPolicy = splitStrictDnsPolicy,
                sharedProxyPath = sharedProxyPath,
            )
        } catch (error: Exception) {
            vpnHost.finishDirectDnsUnderlay(directDnsPrepareToken, DirectDnsUnderlayAction.Abort)
            throw error
        }
    }

    @Suppress("TooGenericExceptionCaught")
    private suspend fun establishRouteObservedTunnel(
        dns: String,
        ipv6: Boolean,
        appRoutingPlan: VpnAppRoutingPlan,
        httpProxyPort: Int?,
        settings: AppSettings,
        networkParameters: VpnTunnelNetworkParameters,
        profileInterface: VpnProfileInterface?,
    ): Pair<VpnTunnelSession, Long> {
        val generation =
            routeLifecycleReceiptStore.beginIntended(
                ipv6Enabled = ipv6,
                dns = dns,
                appRoutingPlan = appRoutingPlan,
                ownPackage = ownPackageName,
                networkParameters = networkParameters,
                apiLevel = sdkInt,
                profileInterface = profileInterface,
            )
        val session =
            try {
                vpnTunnelSessionProvider.establish(
                    host = vpnHost,
                    dns = dns,
                    ipv6 = ipv6,
                    appRoutingPlan = appRoutingPlan,
                    httpProxyPort = httpProxyPort,
                    interfaceSettings = settings,
                    networkParameters = networkParameters,
                    profileInterface = profileInterface,
                )
            } catch (error: Exception) {
                routeLifecycleReceiptStore.abortIntended(generation)
                throw error
            }
        routeLifecycleReceiptStore.markEstablished(generation, environment.tunIdentityReader(session.tunFd))
        return session to generation
    }

    @Suppress("TooGenericExceptionCaught")
    private suspend fun startBridge(
        pendingTunnel: PendingTunnel,
        recovery: Boolean,
    ) {
        var createdBridge: Tun2SocksBridge? = null
        var startAttempted = false
        try {
            val tunnelBridge = tun2SocksBridgeFactory.create()
            createdBridge = tunnelBridge
            val attributionCallback =
                flowAttributionBridge?.activateUidPolicy(
                    NativeUidPolicy(
                        mode = pendingTunnel.config.uidPolicyMode,
                        uids = pendingTunnel.config.uidPolicyUids,
                    ),
                )
            vpnHost.finishDirectDnsUnderlay(pendingTunnel.directDnsPrepareToken, DirectDnsUnderlayAction.Commit)
            withTimeout(NativeTunnelStartTimeoutMillis) {
                startAttempted = true
                tunnelBridge.start(pendingTunnel.config, pendingTunnel.session.tunFd, attributionCallback)
            }
            publishBridgeReady(pendingTunnel, tunnelBridge, recovery)
            consumedConfigurationInput = pendingTunnel.configurationInput
            consumedForceTunnelDns = pendingTunnel.forceTunnelDns
            readyEvidence =
                RuntimeTunnelReadyEvidence(
                    pendingTunnel.configurationInput,
                    pendingTunnel.forceTunnelDns,
                    pendingTunnel.resolverDns,
                    pendingTunnel.splitStrictDnsPolicy,
                    pendingTunnel.interfacePolicySignature,
                    pendingTunnel.sharedProxyPath,
                )
        } catch (error: Exception) {
            val rollback =
                createdBridge
                    ?.takeIf { startAttempted }
                    ?.let { withContext(NonCancellable) { rollbackStartedBridge(it) } }
                    ?: BridgeRollbackResult(forwardingStopped = true)
            if (rollback.forwardingStopped) {
                routeLifecycleReceiptStore.markEnded(
                    pendingTunnel.lifecycleGeneration,
                    VpnRouteLifecycleState.FailClosed,
                )
            }
            if (!rollback.forwardingStopped && pendingSession === pendingTunnel.session) {
                tunSession = pendingTunnel.session
                activeRouteLifecycleGeneration = pendingTunnel.lifecycleGeneration
                pendingSession = null
                pendingRouteLifecycleGeneration = null
            }
            rollback.failure?.let(error::addSuppressed)
            flowAttributionBridge?.deactivateUidPolicy()
            vpnHost.finishDirectDnsUnderlay(pendingTunnel.directDnsPrepareToken, DirectDnsUnderlayAction.FailClosed)
            throw error
        }
    }

    private suspend fun rollbackStartedBridge(tunnelBridge: Tun2SocksBridge): BridgeRollbackResult {
        forwardingLease.set(null)
        appliedNetworkReceiptStore.invalidate()
        if (tun2SocksBridge === tunnelBridge) tun2SocksBridge = null
        currentDnsSignature = null
        currentInterfacePolicySignature = null
        currentProfileInterface = null

        var rollbackFailure =
            runCatching {
                pcapCaptureRuntimeController?.retireTunnel(tunnelBridge)
            }.exceptionOrNull()
        var forwardingStopped = false
        val bridgeStopFailure =
            runCatching {
                stopBridgeWorkerIfRunning(tunnelBridge)
                forwardingStopped = true
                retiringBridge = null
            }.exceptionOrNull()
        if (bridgeStopFailure != null) {
            rollbackFailure = rollbackFailure.combineCleanupFailure(bridgeStopFailure)
            retiringBridge = tunnelBridge
        }
        return BridgeRollbackResult(forwardingStopped = forwardingStopped, failure = rollbackFailure)
    }

    private suspend fun publishBridgeReady(
        pendingTunnel: PendingTunnel,
        tunnelBridge: Tun2SocksBridge,
        recovery: Boolean,
    ) {
        tun2SocksBridge = tunnelBridge
        pcapCaptureRuntimeController?.bindTunnel(
            tunnelBridge,
            appSettingsRepository.settings.map { it.pcapCaptureEnabled }.distinctUntilChanged(),
        )
        retiringBridge = null
        tunSession = pendingTunnel.session
        activeRouteLifecycleGeneration = pendingTunnel.lifecycleGeneration
        forwardingLease.set(TunnelForwardingLease(tunnelBridge, pendingTunnel.lifecycleGeneration))
        if (pendingSession === pendingTunnel.session) {
            pendingSession = null
            pendingRouteLifecycleGeneration = null
        }
        currentDnsSignature = pendingTunnel.dnsSignature
        currentInterfacePolicySignature = pendingTunnel.interfacePolicySignature
        currentProfileInterface = pendingTunnel.profileInterface
        val appliedReceipt = appliedNetworkReceiptStore.publish(pendingTunnel.networkParameters, sdkInt)
        routeLifecycleReceiptStore.markBridgeReady(
            generation = pendingTunnel.lifecycleGeneration,
            appliedTunnelReceiptGeneration = appliedReceipt.generation,
        )
        callbacks.onTunnelReady()
        // A switch, handover or settings refresh also rebuilds the tunnel; only a rebuild made to recover from a
        // failure is a recovery retry, which Status shows as a tunnel warning.
        if (recovery) tunnelRecoveryRetryCount += 1
    }

    suspend fun stop() {
        val session = tunSession ?: pendingSession
        val oldSession = retiringSession
        val hasBridge = tun2SocksBridge != null || retiringBridge != null
        if (session == null && oldSession == null && !hasBridge) return
        appliedNetworkReceiptStore.invalidate()
        forwardingLease.set(null)
        try {
            stopOwnedBridge()
        } catch (
            @Suppress("TooGenericExceptionCaught") error: Exception,
        ) {
            markCurrentRouteFailClosed()
            throw RuntimeCleanupPendingException(error)
        }
        val sessionCloseFailure = session?.let { runCatching { it.close() }.exceptionOrNull() }
        if (sessionCloseFailure == null) {
            if (tunSession === session) {
                tunSession = null
                activeRouteLifecycleGeneration = null
            }
            if (pendingSession === session) {
                pendingSession = null
                pendingRouteLifecycleGeneration = null
            }
        }
        val oldSessionCloseFailure =
            oldSession
                ?.takeUnless { it === session }
                ?.let { runCatching { it.close() }.exceptionOrNull() }
        if (oldSessionCloseFailure == null && retiringSession === oldSession) retiringSession = null
        flowAttributionBridge?.deactivateUidPolicy()
        val stopFailure =
            oldSessionCloseFailure?.let { sessionCloseFailure.combineCleanupFailure(it) } ?: sessionCloseFailure
        if (stopFailure != null) {
            markCurrentRouteFailClosed()
            throw RuntimeCleanupPendingException(stopFailure)
        }
    }

    suspend fun pollTelemetry(): RuntimeTelemetryOutcome {
        val bridge = tun2SocksBridge ?: return RuntimeTelemetryOutcome.NoData
        return runCatching { bridge.telemetry() }
            .fold(
                onSuccess = {
                    callbacks.onTunnelTelemetry(it)
                    RuntimeTelemetryOutcome.Snapshot(it)
                },
                onFailure = { error ->
                    RuntimeTelemetryOutcome.EngineError(
                        message = error.message ?: "Tunnel telemetry polling failed",
                        causeClass = error.javaClass.name,
                    )
                },
            )
    }

    suspend fun pollTelemetryAndForwardingEvidence(): RuntimeTelemetryEvidencePoll<TunForwardingEvidence> {
        val lease =
            forwardingLease.get()
                ?: return RuntimeTelemetryEvidencePoll(
                    RuntimeTelemetryOutcome.NoData,
                    RuntimeForwardingEvidence.Unavailable,
                )
        callbacks.afterForwardingLeaseAcquired()
        val bridge = lease.bridge
        val telemetry =
            runCatching { bridge.telemetry() }
                .fold(
                    onSuccess = { snapshot ->
                        callbacks.onTunnelTelemetry(snapshot)
                        RuntimeTelemetryOutcome.Snapshot(snapshot)
                    },
                    onFailure = { error ->
                        if (error is CancellationException || error !is Exception) throw error
                        RuntimeTelemetryOutcome.EngineError(
                            message = error.message ?: "Tunnel telemetry polling failed",
                            causeClass = error.javaClass.name,
                        )
                    },
                )
        val evidence =
            try {
                RuntimeForwardingEvidence.Available(bridge.forwardingEvidence())
            } catch (error: CancellationException) {
                throw error
            } catch (_: Exception) {
                RuntimeForwardingEvidence.Unavailable
            }
        return if (forwardingLease.get() === lease) {
            RuntimeTelemetryEvidencePoll(telemetry, evidence, tunnelGeneration = lease.generation)
        } else {
            RuntimeTelemetryEvidencePoll(RuntimeTelemetryOutcome.NoData, RuntimeForwardingEvidence.Unavailable)
        }
    }

    /** Stops native forwarding while deliberately retaining the installed TUN. */
    suspend fun retainFailClosedBarrier(): Boolean {
        val session = tunSession ?: pendingSession ?: return false
        forwardingLease.set(null)
        appliedNetworkReceiptStore.invalidate()
        markCurrentRouteFailClosed()
        stopOwnedBridge()
        flowAttributionBridge?.deactivateUidPolicy()
        tunSession = session
        return !isForwarding
    }

    private suspend fun stopOwnedBridge() {
        val active = tun2SocksBridge
        val retiring = retiringBridge
        check(active == null || retiring == null || active === retiring) {
            "VPN tunnel has multiple bridges pending retirement"
        }
        val bridge = active ?: retiring ?: return
        retiringBridge = bridge
        tun2SocksBridge = null
        pcapCaptureRuntimeController?.retireTunnel(bridge)
        stopBridgeWorkerIfRunning(bridge)
        retiringBridge = null
    }

    private fun markCurrentRouteFailClosed() {
        (activeRouteLifecycleGeneration ?: pendingRouteLifecycleGeneration)?.let { generation ->
            routeLifecycleReceiptStore.markEnded(generation, VpnRouteLifecycleState.FailClosed)
        }
    }

    suspend fun pollForwardingEvidence(): TunForwardingEvidence? {
        val lease = forwardingLease.get() ?: return null
        return try {
            lease.bridge.forwardingEvidence().takeIf { forwardingLease.get() === lease }
        } catch (error: CancellationException) {
            throw error
        } catch (_: Exception) {
            null
        }
    }

    val routeForwardingEvidenceSink: VpnRouteForwardingEvidenceSink?
        get() =
            activeRouteLifecycleGeneration?.let { generation ->
                VpnRouteForwardingEvidenceSink(generation, routeLifecycleReceiptStore)
            }

    fun resetRuntimeState() {
        appliedNetworkReceiptStore.invalidate()
        currentDnsSignature = null
        currentInterfacePolicySignature = null
        currentProfileInterface = null
        tunnelRecoveryRetryCount = 0L
    }

    private data class PendingTunnel(
        val session: VpnTunnelSession,
        val lifecycleGeneration: Long,
        val config: Tun2SocksConfig,
        val directDnsPrepareToken: Long,
        val dnsSignature: String,
        val interfacePolicySignature: String,
        val profileInterface: VpnProfileInterface?,
        val networkParameters: VpnTunnelNetworkParameters,
        val configurationInput: VpnTunnelConfigurationInput,
        val forceTunnelDns: Boolean,
        val resolverDns: ActiveDnsSettings,
        val splitStrictDnsPolicy: ValidatedSplitStrictDnsPolicy?,
        val sharedProxyPath: Boolean,
    )

    private data class BridgeRollbackResult(
        val forwardingStopped: Boolean,
        val failure: Throwable? = null,
    )
}

private suspend fun stopBridgeWorkerIfRunning(bridge: Tun2SocksBridge) {
    try {
        bridge.stop()
    } catch (_: NativeError.NotRunning) {
    }
}

private suspend fun retireAndStopBridge(
    bridge: Tun2SocksBridge?,
    pcapCaptureRuntimeController: PcapCaptureRuntimeController?,
) {
    bridge ?: return
    pcapCaptureRuntimeController?.retireTunnel(bridge)
    bridge.stop()
}

private class TunnelForwardingLease(
    val bridge: Tun2SocksBridge,
    val generation: Long,
)

private class GenerationBoundVpnTunnelSession(
    private val delegate: VpnTunnelSession,
    private val lifecycleGeneration: Long,
    private val receiptStore: VpnRouteLifecycleReceiptStore,
) : VpnTunnelSession {
    override val tunFd: Int
        get() = delegate.tunFd

    override fun close() {
        delegate.close()
        receiptStore.markEnded(lifecycleGeneration, VpnRouteLifecycleState.Closed)
    }
}

private fun Throwable?.combineCleanupFailure(additionalFailure: Throwable): Throwable =
    this?.also { it.addSuppressed(additionalFailure) } ?: additionalFailure

private fun AppSettings.withProfileInterface(profile: VpnProfileInterface?): AppSettings =
    profile?.let { toBuilder().setIpv6Enable(it.ipv6Enabled).build() } ?: this

internal fun VpnTunnelRuntime.dnsOnlyConfigurationInput(
    requested: VpnTunnelConfigurationInput,
): VpnTunnelConfigurationInput = consumedConfiguration.withRequestedDns(requested)
