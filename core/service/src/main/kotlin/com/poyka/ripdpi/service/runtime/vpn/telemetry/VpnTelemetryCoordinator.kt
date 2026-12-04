package com.poyka.ripdpi.service.runtime.vpn.telemetry

import co.touchlab.kermit.Logger
import com.poyka.ripdpi.core.TunForwardingEvidence
import com.poyka.ripdpi.data.LogTags
import com.poyka.ripdpi.data.NativeRuntimeSnapshot
import com.poyka.ripdpi.data.NetworkHandoverStates
import com.poyka.ripdpi.data.status.FailureReason
import com.poyka.ripdpi.data.status.Mode
import com.poyka.ripdpi.data.status.ServiceStatus
import com.poyka.ripdpi.data.status.toStatus
import com.poyka.ripdpi.service.lifecycle.command.RuntimeStopGuard
import com.poyka.ripdpi.service.platform.device.ScreenStateObserver
import com.poyka.ripdpi.service.protect.VpnProtectFailureMonitor
import com.poyka.ripdpi.service.provider.awg.AmneziaWgRuntimeSupervisor
import com.poyka.ripdpi.service.provider.awg.pollTelemetry
import com.poyka.ripdpi.service.provider.warp.WarpRuntimeSupervisor
import com.poyka.ripdpi.service.relay.supervisor.UpstreamRelaySupervisor
import com.poyka.ripdpi.service.runtime.proxy.ProxyRuntimeSupervisor
import com.poyka.ripdpi.service.runtime.session.VpnCoordinatorHost
import com.poyka.ripdpi.service.runtime.session.VpnHandoverForwardingBaseline
import com.poyka.ripdpi.service.runtime.session.VpnHandoverStatus
import com.poyka.ripdpi.service.runtime.session.VpnRuntimeSession
import com.poyka.ripdpi.service.runtime.vpn.tunnel.VpnTunnelRuntime
import com.poyka.ripdpi.service.runtime.vpn.xray.XrayProviderSessionController
import com.poyka.ripdpi.service.session.LocalProxyEndpoint
import com.poyka.ripdpi.service.telemetry.evidence.DataPlaneCorrelationState
import com.poyka.ripdpi.service.telemetry.evidence.DataPlaneEvidenceCollector
import com.poyka.ripdpi.service.telemetry.evidence.RuntimeForwardingEvidence
import com.poyka.ripdpi.service.telemetry.evidence.captureFinalDataPlaneEvidence
import com.poyka.ripdpi.service.telemetry.snapshot.RuntimeTelemetrySamplingPolicy
import com.poyka.ripdpi.service.telemetry.snapshot.VpnTelemetrySnapshot
import com.poyka.ripdpi.service.telemetry.snapshot.snapshotOrIdle
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.util.concurrent.atomic.AtomicReference

internal interface VpnTelemetryRuntimeDependencies {
    val host: VpnCoordinatorHost
    val ioDispatcher: CoroutineDispatcher
    val mutex: Mutex
    val vpnProtectFailureMonitor: VpnProtectFailureMonitor
    val vpnTunnelRuntime: VpnTunnelRuntime
    val upstreamRelaySupervisor: UpstreamRelaySupervisor
    val warpRuntimeSupervisor: WarpRuntimeSupervisor
    val amneziaWgRuntimeSupervisor: AmneziaWgRuntimeSupervisor
    val proxyRuntimeSupervisor: ProxyRuntimeSupervisor
    val screenStateObserver: ScreenStateObserver
    val telemetryReporter: VpnRuntimeTelemetryReporter
    val xrayController: XrayProviderSessionController?
}

internal interface VpnTelemetryStateAccess {
    fun status(): ServiceStatus

    fun stopping(): Boolean

    fun runtimeSession(): VpnRuntimeSession?

    fun currentLocalProxyEndpoint(): LocalProxyEndpoint?

    fun currentNetworkHandoverState(): String?

    fun applyPendingNetworkHandoverClass(snapshot: NativeRuntimeSnapshot): NativeRuntimeSnapshot
}

internal interface VpnTelemetryFailureCallbacks {
    suspend fun updateStatus(
        status: ServiceStatus,
        failureReason: FailureReason?,
    )

    /** Keeps the barrier instead of stopping after an engine died; false means the caller stops as before. */
    suspend fun retainBarrierAfterEngineFailure(
        failureReason: FailureReason,
        guard: RuntimeStopGuard,
        beforeFailureStatus: suspend () -> Unit,
    ): Boolean = false

    suspend fun failAndStopService(
        failureReason: FailureReason,
        guard: RuntimeStopGuard? = null,
        beforeFailureStatus: suspend () -> Unit = {},
    ): Boolean

    suspend fun stopService(guard: RuntimeStopGuard? = null): Boolean
}

internal class VpnTelemetryCoordinator(
    private val dependencies: VpnTelemetryRuntimeDependencies,
    private val state: VpnTelemetryStateAccess,
    private val callbacks: VpnTelemetryFailureCallbacks,
) {
    private val protectFailureWatcher =
        VpnProtectFailureWatcher(
            dependencies = dependencies,
            state = state,
            callbacks = callbacks,
        )
    private val failureHandler =
        VpnTelemetryFailureHandler(
            dependencies = dependencies,
            state = state,
            callbacks = callbacks,
        )
    private val activeEvidenceCollector = AtomicReference<DataPlaneEvidenceCollector?>()

    fun start(
        tunnelRefreshCoordinator: VpnTunnelRefreshCoordinator,
        replaceTelemetryJob: ((suspend CoroutineScope.() -> Unit) -> Unit),
    ) {
        protectFailureWatcher.start()
        val evidenceCollector = newEvidenceCollector()
        activeEvidenceCollector.set(evidenceCollector)
        replaceTelemetryJob {
            launch { observeBuilderAffectingSettings(tunnelRefreshCoordinator) }
            while (state.status() == ServiceStatus.Connected) {
                val session = state.runtimeSession() ?: return@replaceTelemetryJob
                val keepPolling =
                    try {
                        pollAndHandle(session, tunnelRefreshCoordinator, evidenceCollector)
                    } catch (cancelled: CancellationException) {
                        throw cancelled
                    } catch (
                        @Suppress("TooGenericExceptionCaught") error: Exception,
                    ) {
                        // A store or reporter failure must not escape the service scope and kill the
                        // process with the TUN up; the next poll retries.
                        Logger.w(error, tag = LogTags.SERVICE) { "VPN telemetry poll failed" }
                        true
                    }
                if (!keepPolling) return@replaceTelemetryJob
                delay(nextTelemetryPollInterval())
            }
        }
    }

    /** One telemetry iteration; returns false when the loop must end. */
    private suspend fun pollAndHandle(
        session: VpnRuntimeSession,
        tunnelRefreshCoordinator: VpnTunnelRefreshCoordinator,
        evidenceCollector: DataPlaneEvidenceCollector,
    ): Boolean {
        tunnelRefreshCoordinator.refreshIfNeeded(session)
        if (state.status() != ServiceStatus.Connected) return false
        val failureBoundary = VpnTelemetryFailureBoundary.capture(state, dependencies.xrayController)
        val telemetry = pollCurrentTelemetry(evidenceCollector)
        return activeEvidenceCollector.get() === evidenceCollector &&
            handleTelemetry(session, tunnelRefreshCoordinator, telemetry, failureBoundary)
    }

    private suspend fun handleTelemetry(
        session: VpnRuntimeSession,
        tunnelRefreshCoordinator: VpnTunnelRefreshCoordinator,
        telemetry: VpnTelemetrySnapshot,
        failureBoundary: VpnTelemetryFailureBoundary,
    ): Boolean {
        if (tunnelRefreshCoordinator.recoverAndRefresh(session, telemetry)) {
            if (state.status() != ServiceStatus.Connected) return false
        }
        return when (failureHandler.handleOutcome(telemetry, failureBoundary)) {
            VpnTelemetryFailureHandling.StopAccepted -> {
                false
            }

            VpnTelemetryFailureHandling.DiscardStale -> {
                true
            }

            VpnTelemetryFailureHandling.Continue -> {
                dependencies.telemetryReporter.report(telemetry, state)
                true
            }
        }
    }

    fun stopProtectFailureMonitoring() {
        protectFailureWatcher.stop()
    }

    suspend fun <T> trackHandover(
        session: VpnRuntimeSession,
        restart: suspend () -> T,
    ): T {
        val proxy = dependencies.proxyRuntimeSupervisor
        val tunnel = dependencies.vpnTunnelRuntime
        val priorProxy = proxy.runtime
        val priorTunnel = tunnel.routeForwardingEvidenceSink?.generation
        val result = restart()
        val generation = tunnel.routeForwardingEvidenceSink?.generation
        val xrayGeneration = dependencies.xrayController?.currentGenerationIfActive()
        val reusedTunnel = priorTunnel == generation
        val tun = if (reusedTunnel) tunnel.pollForwardingEvidence() else TunForwardingEvidence()
        val provider =
            when {
                xrayGeneration != null -> tun?.socksPayloadReturns
                priorProxy === proxy.runtime -> proxy.pollForwardingEvidence()?.upstreamApplicationBytes
                else -> 0L
            }
        session.handoverBaseline =
            VpnHandoverForwardingBaseline(generation, xrayGeneration, provider, tun?.tunWriteBytes)
        return result
    }

    suspend fun captureFinalTelemetry() =
        captureFinalDataPlaneEvidence(
            activeCollector = activeEvidenceCollector,
            capture = { evidenceCollector -> pollCurrentTelemetry(evidenceCollector, finalCapture = true) },
            publish = { telemetry -> dependencies.telemetryReporter.report(telemetry, state) },
        )

    private fun newEvidenceCollector(): DataPlaneEvidenceCollector =
        DataPlaneEvidenceCollector(
            mode = Mode.VPN,
            proxyEvidenceProvider = dependencies.proxyRuntimeSupervisor::pollForwardingEvidence,
            tunEvidenceProvider = dependencies.vpnTunnelRuntime::pollForwardingEvidence,
        )

    private suspend fun pollCurrentTelemetry(
        evidenceCollector: DataPlaneEvidenceCollector,
        finalCapture: Boolean = false,
    ): VpnTelemetrySnapshot {
        val handover = state.runtimeSession()?.handoverStatus?.get()
        val xrayGeneration = dependencies.xrayController?.currentGenerationIfActive()
        val routeForwardingEvidenceSink = dependencies.vpnTunnelRuntime.routeForwardingEvidenceSink
        val proxyPoll = dependencies.proxyRuntimeSupervisor.pollTelemetryAndForwardingEvidence()
        val proxyTelemetryOutcome = proxyPoll.telemetry
        val relayTelemetryOutcome = dependencies.upstreamRelaySupervisor.pollTelemetry()
        val warpTelemetryOutcome = dependencies.warpRuntimeSupervisor.pollTelemetry()
        val awgTelemetryOutcome = dependencies.amneziaWgRuntimeSupervisor.pollTelemetry()
        val tunnelPoll = dependencies.vpnTunnelRuntime.pollTelemetryAndForwardingEvidence()
        val tunnelTelemetryOutcome = tunnelPoll.telemetry
        val tunnelTelemetry = tunnelTelemetryOutcome.snapshotOrIdle(source = "tunnel")
        val snapshot =
            VpnTelemetrySnapshot(
                proxyTelemetry = proxyTelemetryOutcome.snapshotOrIdle(source = "proxy"),
                proxyTelemetryStatus = proxyTelemetryOutcome.toStatus(),
                directPathLearningOrigin = proxyPoll.directPathLearningOrigin,
                relayTelemetry = relayTelemetryOutcome.snapshotOrIdle(source = "relay"),
                relayTelemetryStatus = relayTelemetryOutcome.toStatus(),
                warpTelemetry = warpTelemetryOutcome.snapshotOrIdle(source = "warp"),
                warpTelemetryStatus = warpTelemetryOutcome.toStatus(),
                awgTelemetry = awgTelemetryOutcome.snapshotOrIdle(source = "amneziawg"),
                awgTelemetryStatus = awgTelemetryOutcome.toStatus(),
                tunnelTelemetry = state.applyPendingNetworkHandoverClass(tunnelTelemetry),
                tunnelTelemetryStatus = tunnelTelemetryOutcome.toStatus(),
                tunnelGeneration = tunnelPoll.tunnelGeneration,
            )
        val evidenceResult =
            if (finalCapture) {
                evidenceCollector.finalizeAndEnrichWithOutcome(
                    snapshot,
                    proxyPoll.forwardingEvidence,
                    tunnelPoll.forwardingEvidence,
                    routeForwardingEvidenceSink?.generation,
                )
            } else {
                evidenceCollector.enrichWithOutcome(
                    snapshot,
                    proxyPoll.forwardingEvidence,
                    tunnelPoll.forwardingEvidence,
                    routeForwardingEvidenceSink?.generation,
                )
            }
        val forwardingOutcome = evidenceResult.outcome
        if (routeForwardingEvidenceSink != null &&
            routeForwardingEvidenceSink.generation == tunnelPoll.tunnelGeneration
        ) {
            routeForwardingEvidenceSink.record(
                outcome = forwardingOutcome.wireValue,
                terminal = forwardingOutcome.terminalFailure,
                revision = forwardingOutcome.revision,
            )
            if (!finalCapture && handover?.value == NetworkHandoverStates.RuntimeReady) {
                val outbound = (proxyPoll.forwardingEvidence as? RuntimeForwardingEvidence.Available)?.value
                val returned = (tunnelPoll.forwardingEvidence as? RuntimeForwardingEvidence.Available)?.value
                revalidateHandover(
                    handover,
                    routeForwardingEvidenceSink.generation,
                    xrayGeneration,
                    if (xrayGeneration != null) returned?.socksPayloadReturns else outbound?.upstreamApplicationBytes,
                    returned?.tunWriteBytes,
                    forwardingOutcome.wireValue == DataPlaneCorrelationState.CrossLayerReturnObserved.wireValue,
                )
            }
        }
        return evidenceResult.snapshot
    }

    private suspend fun revalidateHandover(
        handover: VpnHandoverStatus,
        generation: Long,
        xrayGeneration: Long?,
        provider: Long?,
        returned: Long?,
        currentRouteForwarded: Boolean,
    ) {
        dependencies.mutex.withLock {
            val session = state.runtimeSession() ?: return@withLock
            if (session.handoverStatus.get() !== handover) return@withLock
            if (dependencies.xrayController?.currentGenerationIfActive() != xrayGeneration) return@withLock
            val baseline = session.handoverBaseline
            val fresh =
                when {
                    baseline?.tunnelGeneration == generation -> {
                        baseline.xrayGeneration == xrayGeneration && baseline.hasFreshForwarding(provider, returned)
                    }

                    xrayGeneration != null -> {
                        (provider ?: 0L) > 0L && (returned ?: 0L) > 0L
                    }

                    else -> {
                        currentRouteForwarded
                    }
                }
            if (!fresh || state.status() != ServiceStatus.Connected || state.stopping()) return@withLock
            if (dependencies.vpnTunnelRuntime.routeForwardingEvidenceSink?.generation == generation) {
                // A newer observation can supersede this sample without replacing the tunnel.
                session.handoverStatus.compareAndSet(handover, VpnHandoverStatus(NetworkHandoverStates.Revalidated))
            }
        }
    }

    private fun nextTelemetryPollInterval(): Long =
        RuntimeTelemetrySamplingPolicy.intervalMillis(dependencies.screenStateObserver.isInteractive.value)

    private suspend fun observeBuilderAffectingSettings(tunnelRefreshCoordinator: VpnTunnelRefreshCoordinator) {
        dependencies.vpnTunnelRuntime.desiredInterfacePolicySignatures.collect {
            if (state.status() != ServiceStatus.Connected) return@collect
            val session = state.runtimeSession() ?: return@collect
            try {
                tunnelRefreshCoordinator.refreshIfNeeded(session, interfacePolicyChangeObserved = true)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (
                @Suppress("TooGenericExceptionCaught") error: Exception,
            ) {
                Logger.w(error, tag = LogTags.SERVICE) { "VPN interface policy refresh failed" }
            }
        }
    }
}
