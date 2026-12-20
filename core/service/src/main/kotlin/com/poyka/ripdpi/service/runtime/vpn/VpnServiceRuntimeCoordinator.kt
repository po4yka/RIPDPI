package com.poyka.ripdpi.service.runtime.vpn

import co.touchlab.kermit.Logger
import com.poyka.ripdpi.data.LogTags
import com.poyka.ripdpi.data.dns.ResolverOverrideStore
import com.poyka.ripdpi.data.status.FailureReason
import com.poyka.ripdpi.data.status.Mode
import com.poyka.ripdpi.data.status.ServiceStatus
import com.poyka.ripdpi.data.status.blocksTrafficOnEngineFailure
import com.poyka.ripdpi.data.status.classifyFailureReason
import com.poyka.ripdpi.service.lifecycle.command.RuntimeStopGuard
import com.poyka.ripdpi.service.platform.device.ServiceClock
import com.poyka.ripdpi.service.platform.device.SystemServiceClock
import com.poyka.ripdpi.service.platform.supervision.RuntimeCleanupPendingException
import com.poyka.ripdpi.service.policy.ConnectionPolicyResolution
import com.poyka.ripdpi.service.policy.applied.RuntimeStartEvidence
import com.poyka.ripdpi.service.protect.VpnProtectFailureMonitor
import com.poyka.ripdpi.service.relay.model.TransportFailoverTarget
import com.poyka.ripdpi.service.relay.model.startWindowMillis
import com.poyka.ripdpi.service.relay.selector.SelectorRuntimeLifecycleListener
import com.poyka.ripdpi.service.relay.supervisor.InitialRelayRacePolicy
import com.poyka.ripdpi.service.runtime.coordinator.BaseServiceRuntimeCoordinator
import com.poyka.ripdpi.service.runtime.coordinator.RuntimeStartTransaction
import com.poyka.ripdpi.service.runtime.coordinator.ServiceRuntimeEnvironment
import com.poyka.ripdpi.service.runtime.coordinator.ServiceRuntimeHandoverHooks
import com.poyka.ripdpi.service.runtime.coordinator.ServiceRuntimeModeHooks
import com.poyka.ripdpi.service.runtime.coordinator.ServiceRuntimePermissionHooks
import com.poyka.ripdpi.service.runtime.coordinator.ServiceRuntimeStartHooks
import com.poyka.ripdpi.service.runtime.coordinator.ServiceRuntimeStatusHooks
import com.poyka.ripdpi.service.runtime.coordinator.ServiceRuntimeStopHooks
import com.poyka.ripdpi.service.runtime.receipt.completion
import com.poyka.ripdpi.service.runtime.receipt.starting
import com.poyka.ripdpi.service.runtime.session.VpnCoordinatorHost
import com.poyka.ripdpi.service.runtime.session.VpnRuntimeSession
import com.poyka.ripdpi.service.runtime.session.toActiveConnectionPolicy
import com.poyka.ripdpi.service.runtime.status.ServiceStatusPublication
import com.poyka.ripdpi.service.runtime.vpn.dns.VpnDnsPolicyCoordinator
import com.poyka.ripdpi.service.runtime.vpn.dns.VpnResolverRefreshPlanner
import com.poyka.ripdpi.service.runtime.vpn.telemetry.VpnTunnelRefreshCallbacks
import com.poyka.ripdpi.service.runtime.vpn.telemetry.VpnTunnelRefreshCoordinator
import com.poyka.ripdpi.service.runtime.vpn.telemetry.VpnTunnelRefreshDependencies
import com.poyka.ripdpi.service.runtime.vpn.tunnel.VpnTunnelRuntime
import com.poyka.ripdpi.service.runtime.vpn.xray.XrayProviderSessionController
import com.poyka.ripdpi.service.vpn.dns.VpnEncryptedDnsFailoverController
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout

/**
 * Concrete VPN-mode runtime coordinator. Composes the VPN tunnel, the proxy
 * runtime stack, DNS policy, relay supervision, and the protect server into a
 * running VPN session and drives start / stop / handover. The coordinator
 * (DI-wiring) half of the `service` layer over the `services` implementations.
 */
internal class VpnServiceRuntimeCoordinator(
    vpnHost: VpnCoordinatorHost,
    environment: ServiceRuntimeEnvironment,
    private val services: VpnCoordinatorServices,
    private val resolverOverrideStore: ResolverOverrideStore,
    private val vpnProtectFailureMonitor: VpnProtectFailureMonitor,
    private val vpnTunnelRuntime: VpnTunnelRuntime,
    private val resolverRefreshPlanner: VpnResolverRefreshPlanner,
    private val encryptedDnsFailoverController: VpnEncryptedDnsFailoverController,
    ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
    clock: ServiceClock = SystemServiceClock,
    private val transportFailoverRuntimeTimeoutMillis: Long = 60_000L,
    /**
     * Optional embedded-Xray provider seam. Null when the provider is not wired;
     * non-null in production (provided by `XrayProviderSessionModule`). It only
     * takes over when the durable selection is Xray — the native path is
     * untouched otherwise.
     */
    private val xrayProviderSessionController: XrayProviderSessionController? = null,
    private val initialRelayRacePolicy: InitialRelayRacePolicy? = null,
    selectorListeners: Set<SelectorRuntimeLifecycleListener> = emptySet(),
) : BaseServiceRuntimeCoordinator<VpnRuntimeSession>(
        mode = Mode.VPN,
        host = vpnHost,
        environment = environment,
        ioDispatcher = ioDispatcher,
        clock = clock,
        selectorListeners = selectorListeners,
    ) {
    private val log = Logger.withTag(LogTags.SERVICE)

    private val statusReporter = services.statusReporter
    private val configurationLifecycle = services.configurationLifecycle
    private val transportFailoverApplyTracker = services.transportFailoverApplyTracker
    private val packetBackendRuntime = services.packetBackendRuntime
    private val proxyRuntimeStack = services.proxyRuntimeStack
    private val dnsPolicyCoordinator =
        VpnDnsPolicyCoordinator(
            resolverRefreshPlanner = resolverRefreshPlanner,
            encryptedDnsFailoverController = encryptedDnsFailoverController,
        )
    private val permissionRevocationHandler =
        VpnPermissionRevocationHandler(
            isLocalNetworkDependent = {
                runtimeSession?.localNetworkDependent == true ||
                    services.supervisors.upstreamRelaySupervisor.localNetworkDependent
            },
            failAndStop = ::failAndStopFromCallback,
        )

    private val runtimeCompositionCoordinator =
        VpnRuntimeCompositionCoordinator(
            proxyRuntimeStack = proxyRuntimeStack,
            packetBackendRuntime = packetBackendRuntime,
            vpnTunnelRuntime = vpnTunnelRuntime,
            // Each start installs exit callbacks bound to the session it starts the supervisors for.
            supervisorExitHandlerFor = { session ->
                services.exitHandler { reason ->
                    failAndStopFromCallback(session.runtimeId, reason, engineFailure = true)
                }
            },
            applyActiveConnectionPolicy = ::applyActiveConnectionPolicy,
            providerController = xrayProviderSessionController,
            initialRelayRacePolicy = initialRelayRacePolicy,
            ioDispatcher = ioDispatcher,
        )
    private val telemetryState =
        VpnRuntimeTelemetryState(
            VpnRuntimeTelemetryStateBindings(
                currentStatus = { status },
                isStopping = { stopping || handoverRestarting },
                currentSession = { runtimeSession },
                currentLocalProxyEndpoint = { runtimeCompositionCoordinator.currentLocalProxyEndpoint },
                currentNetworkHandoverState = { currentNetworkHandoverState() },
                applyPendingNetworkHandoverClass = { snapshot -> applyPendingNetworkHandoverClass(snapshot) },
            ),
        )
    private val telemetryCoordinator =
        createVpnRuntimeTelemetryCoordinator(
            runtimePorts =
                VpnRuntimeTelemetryRuntimePorts(
                    host = vpnHost,
                    ioDispatcher = ioDispatcher,
                    mutex = mutex,
                    protectFailureMonitor = vpnProtectFailureMonitor,
                    tunnelRuntime = vpnTunnelRuntime,
                    xrayController = xrayProviderSessionController,
                ),
            supervisors = services.supervisors,
            reporterPorts =
                VpnRuntimeTelemetryReporterPorts(
                    statusReporter = statusReporter,
                    screenStateObserver = services.screenStateObserver,
                    directPathPolicyTelemetryConsumer = services.directPathPolicyTelemetryConsumer,
                ),
            state = telemetryState,
            actions =
                VpnRuntimeTelemetryActions(
                    updateStatus = { status, failureReason ->
                        if (status == ServiceStatus.Failed) {
                            updateFailedStatusAfterRetainingProviderBarrier(failureReason)
                        } else {
                            updateStatus(status, failureReason)
                        }
                    },
                    retainBarrierAfterEngineFailure = { failureReason, guard, beforeFailureStatus ->
                        retainBarrierAfterEngineFailure(guard.isCurrent, failureReason, beforeFailureStatus)
                    },
                    failAndStopService = { failureReason, guard, beforeFailureStatus ->
                        failAndStopAfterRetainingProviderBarrier(
                            failureReason = failureReason,
                            guard = guard,
                            beforeFailureStatus = beforeFailureStatus,
                        )
                    },
                    stopService = { guard ->
                        stop(guard = guard, afterQueuedCommands = true) !=
                            com.poyka.ripdpi.service.lifecycle.command.RuntimeStopOutcome.Superseded
                    },
                ),
        )
    private val tunnelRefreshCoordinator =
        VpnTunnelRefreshCoordinator(
            dependencies =
                object : VpnTunnelRefreshDependencies {
                    override val mutex = this@VpnServiceRuntimeCoordinator.mutex
                    override val vpnTunnelRuntime = this@VpnServiceRuntimeCoordinator.vpnTunnelRuntime
                    override val dnsPolicyCoordinator = this@VpnServiceRuntimeCoordinator.dnsPolicyCoordinator
                },
            state = telemetryState,
            callbacks =
                object : VpnTunnelRefreshCallbacks {
                    override suspend fun recomposeRuntimeForPolicyChange(
                        session: VpnRuntimeSession,
                        resolution: ConnectionPolicyResolution,
                    ) {
                        if (runtimeSession?.runtimeId != session.runtimeId) return
                        withContext(NonCancellable) {
                            val startResult =
                                runtimeCompositionCoordinator.restartAfterPolicyChange(
                                    session = session,
                                    resolution = resolution,
                                    appliedAt = clock.nowMillis(),
                                    restartReason = "routing_policy_refresh",
                                )
                            publishReplacementEvidence(session, resolution, startResult)
                        }
                    }

                    override fun beginDnsRefresh(
                        session: VpnRuntimeSession,
                        resolution: ConnectionPolicyResolution,
                    ) {
                        configurationLifecycle.beginDns(session, resolution)
                    }

                    override fun confirmDnsRefresh(
                        session: VpnRuntimeSession,
                        resolution: ConnectionPolicyResolution,
                    ) {
                        configurationLifecycle.dnsReady(
                            session,
                            clock.nowMillis(),
                            vpnTunnelRuntime.requireReadyEvidence(),
                        )
                    }

                    override fun updateRuntimeDnsState(
                        session: VpnRuntimeSession,
                        resolution: ConnectionPolicyResolution,
                    ) {
                        runtimeCompositionCoordinator.updateRuntimeDnsState(session, resolution)
                    }

                    override suspend fun failTunnelRefresh(
                        session: VpnRuntimeSession,
                        error: Exception,
                    ) {
                        if (runtimeSession?.runtimeId != session.runtimeId) return
                        updateFailedStatusAfterRetainingProviderBarrier(
                            failureReason = classifyFailureReason(error, isTunnelContext = true),
                            lifecycleMutexHeld = true,
                        )
                    }
                },
        )

    override val runtimeHooks =
        ServiceRuntimeModeHooks(
            serviceLabel = "VPN",
            startHooks =
                ServiceRuntimeStartHooks(
                    createRuntimeSession = { VpnRuntimeSession() },
                    resolveInitialConnectionPolicy = ::resolveInitialConnectionPolicy,
                    applyActiveConnectionPolicy = ::applyActiveConnectionPolicy,
                    startResolvedRuntime = { session, resolution ->
                        configurationLifecycle.starting(session) {
                            runtimeCompositionCoordinator.start(session, resolution)
                        }
                    },
                    evidencePublication =
                        com.poyka.ripdpi.service.runtime.coordinator.RuntimeStartEvidencePublication(
                            publish = ::publishRuntimeStartEvidence,
                            complete = configurationLifecycle.completion(clock),
                            publishCaptured = configurationLifecycle::publishIfCurrent,
                        ),
                    startModeTelemetryUpdates = { replaceTelemetryJob ->
                        telemetryCoordinator.start(tunnelRefreshCoordinator, replaceTelemetryJob)
                        monitorPacketBackend(packetBackendRuntime, ::retainProviderFailClosedBarrierIfActiveLocked)
                    },
                ),
            stopHooks =
                ServiceRuntimeStopHooks(
                    stopModeRuntime = { skipRuntimeShutdown ->
                        runtimeSession?.revokeInPathLease()
                        runtimeCompositionCoordinator.stop(skipRuntimeShutdown)
                    },
                    captureFinalTelemetry = telemetryCoordinator::captureFinalTelemetry,
                    onAfterStopCleanup = { session ->
                        telemetryCoordinator.stopProtectFailureMonitoring()
                        resolverOverrideStore.clear()
                        runtimeCompositionCoordinator.resetAfterStop(session)
                    },
                ),
            handoverHooks =
                ServiceRuntimeHandoverHooks(
                    resolveConnectionPolicy = { fingerprint, handoverClassification ->
                        connectionPolicyResolver.resolve(
                            mode = Mode.VPN,
                            resolverOverride = resolverOverrideStore.override.value,
                            fingerprint = fingerprint,
                            handoverClassification = handoverClassification,
                        )
                    },
                    restartAfterHandover = ::restartAfterHandover,
                    classifyFailure = ::classifyRuntimeFailure,
                    retainFailClosedAfterExhaustion = {
                        runtimeSession?.revokeInPathLease()
                        runtimeCompositionCoordinator.retainFailClosedAfterHandoverFailure()
                    },
                    reportRetainedHandoverFailure = { updateStatus(ServiceStatus.Failed, it, retainClaim = true) },
                ),
            statusHooks =
                ServiceRuntimeStatusHooks(
                    publishConnected = {
                        status = ServiceStatus.Connected
                        statusReporter.publishConnectedState()
                    },
                    reportConnected = {
                        reportStatusEffects(
                            ServiceStatus.Connected,
                            null,
                            ServiceStatusPublication.ConnectedAlreadyPublished,
                        )
                    },
                    updateStatus = { status, reason -> updateStatus(status, reason) },
                    classifyStartupFailure = ::classifyRuntimeFailure,
                    reportCallbackFailure = { reason ->
                        runtimeSession?.revokeInPathLease()
                        reportStatusEffects(ServiceStatus.Failed, reason, ServiceStatusPublication.Apply)
                    },
                ),
            permissionHooks = ServiceRuntimePermissionHooks(permissionRevocationHandler::handle),
        )

    private suspend fun resolveInitialConnectionPolicy(): ConnectionPolicyResolution =
        connectionPolicyResolver.resolve(
            mode = Mode.VPN,
            resolverOverride = resolverOverrideStore.override.value,
        )

    private suspend fun applyActiveConnectionPolicy(
        session: VpnRuntimeSession,
        resolution: ConnectionPolicyResolution,
        restartReason: String,
        appliedAt: Long,
    ) {
        configurationLifecycle.begin(session, resolution, restartReason)
        session.localNetworkDependent = resolution.localNetworkDependent
        session.updateActiveConnectionPolicy(
            resolution.toActiveConnectionPolicy(
                mode = Mode.VPN,
                restartReason = restartReason,
                appliedAt = appliedAt,
            ),
        )
    }

    private suspend fun publishRuntimeStartEvidence(
        session: VpnRuntimeSession,
        resolution: ConnectionPolicyResolution,
        evidence: RuntimeStartEvidence,
    ) {
        if (evidence !is RuntimeStartEvidence.ProxySnapshot) return
        services.autolearnActivationReceiptPublisher.publish(
            session = session,
            resolution = resolution,
            evidence = evidence,
            observedAt = clock.nowMillis(),
        )
        statusReporter.reportRuntimeStartTelemetry(
            activePolicy = session.currentActiveConnectionPolicy,
            currentNetworkHandoverState = currentNetworkHandoverState,
            proxyTelemetry = evidence.snapshot,
            tunnelRecoveryRetryCount = vpnTunnelRuntime.tunnelRecoveryRetryCount,
            xrayProviderSnapshot = xrayProviderSessionController?.currentSnapshotOrNull(),
        )
    }

    override fun onDestroy() {
        xrayProviderSessionController?.closeServiceOwner()
        super.onDestroy()
    }

    override suspend fun reloadResolvedRuntime(
        session: VpnRuntimeSession,
        resolution: ConnectionPolicyResolution,
        appliedAt: Long,
    ) {
        val result =
            runtimeCompositionCoordinator.restartAfterPolicyChange(
                session,
                resolution,
                appliedAt,
                "selector_reload",
            )
        publishReplacementEvidence(session, resolution, result)
        monitorPacketBackend(packetBackendRuntime, ::retainProviderFailClosedBarrierIfActiveLocked)
    }

    private suspend fun restartAfterHandover(
        session: VpnRuntimeSession,
        resolution: ConnectionPolicyResolution,
        appliedAt: Long,
    ) {
        val startResult =
            telemetryCoordinator.trackHandover(session) {
                runtimeCompositionCoordinator.restartAfterHandover(session, resolution, appliedAt)
            }
        publishReplacementEvidence(session, resolution, startResult)
        monitorPacketBackend(packetBackendRuntime, ::retainProviderFailClosedBarrierIfActiveLocked)
    }

    /**
     * Applies a transport failover inside the active VPN session.
     *
     * The installed TUN remains the fail-closed barrier while the proxy/relay stack is
     * replaced, so Android lockdown never has to permit a user-style service Stop.
     */
    @Suppress("TooGenericExceptionCaught")
    suspend fun restartAfterTransportFailover(
        requestId: Long,
        expectedTarget: TransportFailoverTarget,
    ) {
        var terminalFailure: Exception? = null
        mutex.withLock {
            var runtimeClaimed = false
            var runtimeApplied = false
            try {
                withContext(NonCancellable) {
                    withTimeout(expectedTarget.startWindowMillis(transportFailoverRuntimeTimeoutMillis)) {
                        val preparation = prepareTransportFailover(requestId, expectedTarget) ?: return@withTimeout
                        runtimeClaimed = true
                        handoverRestarting = true
                        val startResult =
                            runtimeCompositionCoordinator.restartAfterPolicyChange(
                                session = preparation.session,
                                resolution = preparation.resolution,
                                appliedAt = clock.nowMillis(),
                                restartReason = "transport_failover",
                            )
                        publishReplacementEvidence(preparation.session, preparation.resolution, startResult)
                        check(transportFailoverApplyTracker.recordApplied(requestId)) {
                            "Transport failover apply request expired before runtime acknowledgement"
                        }
                        runtimeApplied = true
                    }
                }
            } catch (cancelled: CancellationException) {
                if (!handleTransportFailoverFailure(requestId, cancelled, runtimeClaimed, runtimeApplied)) {
                    terminalFailure = cancelled
                }
            } catch (failure: Exception) {
                if (handleTransportFailoverFailure(requestId, failure, runtimeClaimed, runtimeApplied)) {
                    return@withLock
                }
                terminalFailure = failure
            } finally {
                if (runtimeClaimed) {
                    transportFailoverApplyTracker.releaseRuntimeOwnership(requestId)
                }
                handoverRestarting = false
            }
        }
        terminalFailure?.let { failure ->
            val rollbackSafe = failure !is RuntimeCleanupPendingException && stopFailedReplacement(requestId)
            transportFailoverApplyTracker.recordRuntimeFailure(requestId, rollbackSafe = rollbackSafe)
            if (failure !is CancellationException) {
                throw failure
            }
        }
    }

    /** Explicit editor activation supports cold start and barrier-preserving replacement. */
    suspend fun activateTransport(
        requestId: Long,
        expectedTarget: TransportFailoverTarget,
    ) {
        if (mutex.withLock { status == ServiceStatus.Connected && !stopping }) {
            restartAfterTransportFailover(requestId, expectedTarget)
            return
        }
        var claimed = false
        var applied = false
        try {
            withContext(NonCancellable) {
                withTimeout(expectedTarget.startWindowMillis(transportFailoverRuntimeTimeoutMillis)) {
                    startTransaction(
                        RuntimeStartTransaction(
                            beforeStart = { resolution ->
                                check(resolution.transportFailoverTargetOrNull() == expectedTarget) {
                                    "Selected transport changed before startup"
                                }
                                check(transportFailoverApplyTracker.claimApplying(requestId)) {
                                    "Transport activation request expired before startup"
                                }
                                claimed = true
                            },
                            onStarted = {
                                check(transportFailoverApplyTracker.recordApplied(requestId)) {
                                    "Transport activation acknowledgement rejected"
                                }
                                applied = true
                            },
                        ),
                    )
                }
            }
        } finally {
            if (!applied) {
                val rollbackSafe = !claimed || (!proxyRuntimeStack.hasOwnedRuntime && stopFailedReplacement(requestId))
                transportFailoverApplyTracker.recordRuntimeFailure(requestId, rollbackSafe)
            }
            if (claimed) transportFailoverApplyTracker.releaseRuntimeOwnership(requestId)
        }
    }

    private suspend fun publishReplacementEvidence(
        session: VpnRuntimeSession,
        resolution: ConnectionPolicyResolution,
        startResult: RuntimeStartEvidence,
    ) {
        publishRuntimeStartEvidence(session, resolution, startResult)
        runtimeHooks.startHooks.evidencePublication.complete(session, resolution, startResult)
    }

    private suspend fun handleTransportFailoverFailure(
        requestId: Long,
        failure: Exception,
        runtimeClaimed: Boolean,
        runtimeApplied: Boolean,
    ): Boolean =
        when {
            runtimeApplied -> {
                log.i { "Transport failover request=$requestId completed before command cancellation" }
                true
            }

            !runtimeClaimed -> {
                transportFailoverApplyTracker.recordRollbackSafeFailure(requestId)
                log.w(failure) { "Transport failover failed before runtime mutation request=$requestId" }
                true
            }

            else -> {
                if (failure is RuntimeCleanupPendingException && !runtimeCompositionCoordinator.retainVpnBarrier()) {
                    log.e { "Failed to retain VPN barrier during pending transport cleanup" }
                }
                updateFailedStatusAfterRetainingProviderBarrier(
                    failureReason = classifyFailureReason(failure, isTunnelContext = true),
                    lifecycleMutexHeld = true,
                )
                false
            }
        }

    private suspend fun stopFailedReplacement(requestId: Long): Boolean =
        withContext(NonCancellable) {
            runCatching { stop() }
                .onFailure { cleanupFailure ->
                    log.e(cleanupFailure) { "Failed to terminate transport replacement request=$requestId" }
                }
            val cleanupCompleted = runtimeSession == null && runtimeCompositionCoordinator.isStopped
            if (!cleanupCompleted) {
                log.e { "Transport replacement cleanup remained in flight request=$requestId" }
            }
            cleanupCompleted
        }

    private data class TransportFailoverPreparation(
        val session: VpnRuntimeSession,
        val resolution: ConnectionPolicyResolution,
    )

    private suspend fun prepareTransportFailover(
        requestId: Long,
        expectedTarget: TransportFailoverTarget,
    ): TransportFailoverPreparation? {
        val session = runtimeSession
        if (status != ServiceStatus.Connected || stopping || session == null) {
            log.w { "Ignoring transport failover restart while VPN runtime is not connected" }
            transportFailoverApplyTracker.recordRollbackSafeFailure(requestId)
            return null
        }
        val resolution =
            resolveVpnTransportFailoverPolicy(
                requestId,
                expectedTarget,
                transportFailoverApplyTracker,
                ::resolveInitialConnectionPolicy,
            )
        return when {
            resolution == null -> {
                null
            }

            transportFailoverApplyTracker.claimApplying(requestId) -> {
                TransportFailoverPreparation(session, resolution)
            }

            else -> {
                log.i { "Ignoring stale transport failover request=$requestId before runtime mutation" }
                null
            }
        }
    }

    private suspend fun updateFailedStatusAfterRetainingProviderBarrier(
        failureReason: FailureReason?,
        lifecycleMutexHeld: Boolean = false,
    ) {
        val updateFailed =
            suspend {
                retainProviderFailClosedBarrierIfActiveLocked()
                updateStatus(ServiceStatus.Failed, failureReason)
            }
        if (lifecycleMutexHeld) {
            updateFailed()
        } else {
            mutex.withLock { updateFailed() }
        }
    }

    private suspend fun failAndStopAfterRetainingProviderBarrier(
        failureReason: FailureReason,
        guard: RuntimeStopGuard?,
        beforeFailureStatus: suspend () -> Unit,
    ): Boolean =
        failAndStopRuntime(
            failureReason = failureReason,
            guard = guard,
        ) {
            beforeFailureStatus()
            retainProviderFailClosedBarrierIfActiveLocked()
        } != com.poyka.ripdpi.service.lifecycle.command.RuntimeStopOutcome.Superseded

    private suspend fun retainProviderFailClosedBarrierIfActiveLocked() {
        if (xrayProviderSessionController?.isActive != true) return
        val retained =
            withContext(NonCancellable) {
                runtimeCompositionCoordinator.retainFailClosedAfterHandoverFailure()
            }
        if (!retained && vpnTunnelRuntime.isForwarding) {
            log.e { "Failed to retain Xray fail-closed VPN barrier before status failure" }
        }
    }

    override suspend fun beforeCallbackFailureStop() = retainProviderFailClosedBarrierIfActiveLocked()

    override suspend fun shouldRetainBarrierOnEngineFailure(): Boolean =
        services.appSettingsRepository.snapshot().blocksTrafficOnEngineFailure()

    private fun updateStatus(
        newStatus: ServiceStatus,
        failureReason: FailureReason?,
        retainClaim: Boolean = false,
    ) {
        log.d { "VPN status: $status -> $newStatus" }
        if (newStatus == ServiceStatus.Failed) {
            runtimeSession?.revokeInPathLease()
        }
        configurationLifecycle.serviceStatusChanged(runtimeSession, newStatus, retainClaim)
        val publication =
            if (newStatus == ServiceStatus.Failed && runtimeSession != null && vpnTunnelRuntime.hasTrafficBarrier) {
                ServiceStatusPublication.RetainedBarrier
            } else {
                ServiceStatusPublication.Apply
            }
        status = newStatus
        reportStatusEffects(newStatus, failureReason, publication)
    }

    private fun reportStatusEffects(
        newStatus: ServiceStatus,
        failureReason: FailureReason?,
        publication: ServiceStatusPublication,
    ) {
        statusReporter.reportStatus(
            publication,
            newStatus = newStatus,
            activePolicy = runtimeSession?.currentActiveConnectionPolicy,
            consumePendingNetworkHandoverClass = consumePendingNetworkHandoverClass,
            currentNetworkHandoverState = currentNetworkHandoverState,
            tunnelRecoveryRetryCount = vpnTunnelRuntime.tunnelRecoveryRetryCount,
            failureReason = failureReason,
            xrayProviderSnapshot = xrayProviderSessionController?.currentSnapshotOrNull(),
        )
    }
}

private fun classifyRuntimeFailure(error: Exception): FailureReason =
    classifyFailureReason(error, isTunnelContext = true)
