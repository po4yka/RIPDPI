package com.poyka.ripdpi.service.runtime.proxy

import co.touchlab.kermit.Logger
import com.poyka.ripdpi.data.LogTags
import com.poyka.ripdpi.data.network.NetworkFingerprint
import com.poyka.ripdpi.data.runtime.state.RuntimeConfigurationApplyFailure
import com.poyka.ripdpi.data.status.FailureReason
import com.poyka.ripdpi.data.status.Mode
import com.poyka.ripdpi.data.status.ServiceStatus
import com.poyka.ripdpi.data.status.classifyFailureReason
import com.poyka.ripdpi.service.lifecycle.command.RuntimeStopGuard
import com.poyka.ripdpi.service.lifecycle.permission.PermissionChangeEvent
import com.poyka.ripdpi.service.packetbackend.LocalPacketBackendRuntime
import com.poyka.ripdpi.service.packetbackend.PacketBackendRuntime
import com.poyka.ripdpi.service.platform.device.ScreenStateObserver
import com.poyka.ripdpi.service.platform.device.ServiceClock
import com.poyka.ripdpi.service.platform.device.SystemServiceClock
import com.poyka.ripdpi.service.policy.ConnectionPolicyResolution
import com.poyka.ripdpi.service.policy.applied.RuntimeStartEvidence
import com.poyka.ripdpi.service.relay.selector.SelectorRuntimeLifecycleListener
import com.poyka.ripdpi.service.runtime.coordinator.BaseServiceRuntimeCoordinator
import com.poyka.ripdpi.service.runtime.coordinator.ServiceRuntimeEnvironment
import com.poyka.ripdpi.service.runtime.coordinator.ServiceRuntimeHandoverHooks
import com.poyka.ripdpi.service.runtime.coordinator.ServiceRuntimeModeHooks
import com.poyka.ripdpi.service.runtime.coordinator.ServiceRuntimePermissionHooks
import com.poyka.ripdpi.service.runtime.coordinator.ServiceRuntimeStartHooks
import com.poyka.ripdpi.service.runtime.coordinator.ServiceRuntimeStatusHooks
import com.poyka.ripdpi.service.runtime.coordinator.ServiceRuntimeStopHooks
import com.poyka.ripdpi.service.runtime.coordinator.TelemetryJobReplacer
import com.poyka.ripdpi.service.runtime.policy.DeferredPacketBackend
import com.poyka.ripdpi.service.runtime.policy.DirectPathPolicyTelemetryConsumer
import com.poyka.ripdpi.service.runtime.policy.NoOpDirectPathPolicyTelemetryConsumer
import com.poyka.ripdpi.service.runtime.receipt.AutolearnActivationReceiptPublisher
import com.poyka.ripdpi.service.runtime.receipt.RuntimeConfigurationLifecycle
import com.poyka.ripdpi.service.runtime.receipt.completion
import com.poyka.ripdpi.service.runtime.receipt.starting
import com.poyka.ripdpi.service.runtime.session.ProxyRuntimeSession
import com.poyka.ripdpi.service.runtime.session.toActiveConnectionPolicy
import com.poyka.ripdpi.service.runtime.status.ServiceStatusReporter
import com.poyka.ripdpi.service.session.ServiceCoordinatorHost
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/**
 * Concrete proxy-mode runtime coordinator. Composes the upstream relay
 * supervisor and the proxy runtime into a running proxy session and drives
 * start / stop / handover. The coordinator (DI-wiring) half of the `service`
 * layer over the `services` implementations.
 */
internal class ProxyServiceRuntimeCoordinator(
    host: ServiceCoordinatorHost,
    environment: ServiceRuntimeEnvironment,
    private val supervisors: ProxyRuntimeSupervisorBundle,
    private val autolearnActivationReceiptPublisher: AutolearnActivationReceiptPublisher,
    private val statusReporter: ServiceStatusReporter,
    private val configurationLifecycle: RuntimeConfigurationLifecycle,
    private val screenStateObserver: ScreenStateObserver,
    private val directPathPolicyTelemetryConsumer:
        DirectPathPolicyTelemetryConsumer = NoOpDirectPathPolicyTelemetryConsumer,
    ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
    clock: ServiceClock = SystemServiceClock,
    private val packetBackendRuntime: PacketBackendRuntime = LocalPacketBackendRuntime,
    selectorListeners: Set<SelectorRuntimeLifecycleListener> = emptySet(),
) : BaseServiceRuntimeCoordinator<ProxyRuntimeSession>(
        mode = Mode.Proxy,
        host = host,
        environment = environment,
        ioDispatcher = ioDispatcher,
        clock = clock,
        selectorListeners = selectorListeners,
    ) {
    private val proxyRuntimeStack = supervisors.createStack(statusReporter)

    // Each start installs exit callbacks bound to the session it starts the supervisors for.
    private suspend fun startProxy(
        session: ProxyRuntimeSession,
        resolution: ConnectionPolicyResolution,
    ) = supervisors.startProxy(proxyRuntimeStack, statusReporter, session, resolution) { reason ->
        failAndStopFromCallback(session.runtimeId, reason)
    }

    private val telemetryCoordinator =
        ProxyTelemetryCoordinator(
            host = host,
            supervisors = supervisors,
            statusReporter = statusReporter,
            screenStateObserver = screenStateObserver,
            directPathPolicyTelemetryConsumer = directPathPolicyTelemetryConsumer,
            currentStatus = { status },
            currentSession = { runtimeSession },
            consumePendingNetworkHandoverClass = consumePendingNetworkHandoverClass,
            currentNetworkHandoverState = currentNetworkHandoverState,
            refreshDestinationRoutingPolicy = ::refreshDestinationRoutingPolicy,
        )

    override val runtimeHooks =
        ServiceRuntimeModeHooks(
            serviceLabel = "proxy",
            startHooks =
                ServiceRuntimeStartHooks(
                    createRuntimeSession = { ProxyRuntimeSession() },
                    resolveInitialConnectionPolicy = { connectionPolicyResolver.resolve(mode = Mode.Proxy) },
                    applyActiveConnectionPolicy = ::applyActiveConnectionPolicy,
                    startResolvedRuntime = { session, resolution ->
                        configurationLifecycle.starting(session) { startProxy(session, resolution) }
                    },
                    evidencePublication =
                        com.poyka.ripdpi.service.runtime.coordinator.RuntimeStartEvidencePublication(
                            publish = ::publishRuntimeStartEvidence,
                            complete = configurationLifecycle.completion(clock),
                            publishCaptured = configurationLifecycle::publishIfCurrent,
                        ),
                    startModeTelemetryUpdates = ::startModeTelemetryUpdates,
                ),
            stopHooks =
                ServiceRuntimeStopHooks(
                    stopModeRuntime = ::stopModeRuntime,
                    captureFinalTelemetry = telemetryCoordinator::captureFinalTelemetry,
                ),
            handoverHooks =
                ServiceRuntimeHandoverHooks(
                    resolveConnectionPolicy = ::resolveHandoverConnectionPolicy,
                    restartAfterHandover = { session, resolution, appliedAt ->
                        restartResolvedRuntime(session, resolution, appliedAt, "network_handover")
                    },
                    classifyFailure = { classifyFailureReason(it) },
                ),
            statusHooks =
                ServiceRuntimeStatusHooks(
                    publishConnected = ::publishConnected,
                    reportConnected = ::reportConnected,
                    updateStatus = ::updateStatus,
                    classifyStartupFailure = { classifyFailureReason(it) },
                    reportCallbackFailure = { reason ->
                        reportStatusEffects(
                            ServiceStatus.Failed,
                            reason,
                            com.poyka.ripdpi.service.runtime.status.ServiceStatusPublication.Apply,
                        )
                    },
                ),
            permissionHooks = ServiceRuntimePermissionHooks(::onPermissionRevoked),
        )

    private suspend fun resolveHandoverConnectionPolicy(
        fingerprint: NetworkFingerprint,
        handoverClassification: String,
    ): ConnectionPolicyResolution =
        connectionPolicyResolver.resolve(
            mode = Mode.Proxy,
            fingerprint = fingerprint,
            handoverClassification = handoverClassification,
        )

    private suspend fun applyActiveConnectionPolicy(
        session: ProxyRuntimeSession,
        resolution: ConnectionPolicyResolution,
        restartReason: String,
        appliedAt: Long,
    ) {
        configurationLifecycle.begin(session, resolution, restartReason)
        session.localNetworkDependent = resolution.localNetworkDependent
        session.currentDestinationRoutingDigest = resolution.destinationRoutingDigest
        session.updateActiveConnectionPolicy(resolution.toActiveConnectionPolicy(Mode.Proxy, restartReason, appliedAt))
    }

    private suspend fun publishRuntimeStartEvidence(
        session: ProxyRuntimeSession,
        resolution: ConnectionPolicyResolution,
        evidence: RuntimeStartEvidence,
    ) {
        if (evidence !is RuntimeStartEvidence.ProxySnapshot) return
        autolearnActivationReceiptPublisher.publish(
            session = session,
            resolution = resolution,
            evidence = evidence,
            observedAt = clock.nowMillis(),
        )
        statusReporter.reportRuntimeStartTelemetry(
            activePolicy = session.currentActiveConnectionPolicy,
            currentNetworkHandoverState = currentNetworkHandoverState,
            proxyTelemetry = evidence.snapshot,
            tunnelRecoveryRetryCount = 0,
        )
    }

    private suspend fun stopModeRuntime(skipRuntimeShutdown: Boolean) {
        try {
            proxyRuntimeStack.stop(skipRuntimeShutdown)
        } finally {
            packetBackendRuntime.stopFor(Mode.Proxy)
        }
    }

    private fun startModeTelemetryUpdates(replaceTelemetryJob: TelemetryJobReplacer) {
        telemetryCoordinator.start(replaceTelemetryJob)
        monitorPacketBackend(packetBackendRuntime)
    }

    override suspend fun reloadResolvedRuntime(
        session: ProxyRuntimeSession,
        resolution: ConnectionPolicyResolution,
        appliedAt: Long,
    ) = restartResolvedRuntime(session, resolution, appliedAt, "selector_reload")

    private suspend fun restartResolvedRuntime(
        session: ProxyRuntimeSession,
        resolution: ConnectionPolicyResolution,
        appliedAt: Long,
        restartReason: String,
    ) {
        applyActiveConnectionPolicy(
            session = session,
            resolution = resolution,
            restartReason = restartReason,
            appliedAt = appliedAt,
        )
        proxyRuntimeStack.stop(skipRuntimeShutdown = false)
        val evidence = startProxy(session, resolution)
        publishRuntimeStartEvidence(session, resolution, evidence)
        runtimeHooks.startHooks.evidencePublication.complete(session, resolution, evidence)
        monitorPacketBackend(packetBackendRuntime)
    }

    private suspend fun refreshDestinationRoutingPolicy() {
        val observedSession = runtimeSession ?: return
        val backend = DeferredPacketBackend()
        val resolution = withContext(backend) { resolveDestinationRoutingPolicy(observedSession) } ?: return
        if (observedSession.currentDestinationRoutingDigest != resolution.destinationRoutingDigest) {
            mutex.withLock {
                rebuildForDestinationRoutingPolicy(observedSession, resolution, backend)
            }
        }
    }

    @Suppress("TooGenericExceptionCaught")
    private suspend fun resolveDestinationRoutingPolicy(
        observedSession: ProxyRuntimeSession,
    ): ConnectionPolicyResolution? =
        try {
            connectionPolicyResolver.resolve(mode = Mode.Proxy)
        } catch (error: CancellationException) {
            throw error
        } catch (error: Exception) {
            mutex.withLock {
                if (runtimeSession?.runtimeId == observedSession.runtimeId && status == ServiceStatus.Connected) {
                    stopRuntimeBestEffort()
                    val reason = classifyFailureReason(error)
                    updateStatus(ServiceStatus.Failed, reason)
                    stopFailedDestinationRoutingSession(observedSession, reason)
                }
            }
            null
        }

    @Suppress("TooGenericExceptionCaught")
    private suspend fun rebuildForDestinationRoutingPolicy(
        observedSession: ProxyRuntimeSession,
        resolution: ConnectionPolicyResolution,
        backend: DeferredPacketBackend,
    ) {
        val session = runtimeSession
        if (!isCurrentDestinationRoutingRefresh(session, observedSession, resolution)) return
        checkNotNull(session)
        handoverRestarting = true
        try {
            val prepared = backend.prepare(resolution)
            proxyRuntimeStack.stop(skipRuntimeShutdown = false)
            applyActiveConnectionPolicy(
                session = session,
                resolution = prepared,
                restartReason = "destination_policy_changed",
                appliedAt = clock.nowMillis(),
            )
            val evidence = runtimeHooks.startHooks.startResolvedRuntime(session, prepared)
            publishRuntimeStartEvidence(session, prepared, evidence)
            runtimeHooks.startHooks.evidencePublication.complete(session, prepared, evidence)
            monitorPacketBackend(packetBackendRuntime)
        } catch (cancelled: CancellationException) {
            stopRuntimeBestEffort()
            throw cancelled
        } catch (error: Exception) {
            stopRuntimeBestEffort()
            val reason = classifyFailureReason(error)
            updateStatus(ServiceStatus.Failed, reason)
            stopFailedDestinationRoutingSession(session, reason)
        } finally {
            handoverRestarting = false
        }
    }

    @Suppress("TooGenericExceptionCaught")
    private suspend fun stopRuntimeBestEffort() {
        withContext(NonCancellable) {
            try {
                proxyRuntimeStack.stop(skipRuntimeShutdown = false)
            } catch (_: Exception) {
                // Preserve the original policy-resolution or rebuild failure.
            }
        }
    }

    private fun stopFailedDestinationRoutingSession(
        session: ProxyRuntimeSession,
        reason: FailureReason,
    ) {
        host.serviceScope.launch(ioDispatcher) {
            stop(
                afterQueuedCommands = true,
                guard =
                    RuntimeStopGuard(
                        isCurrent = {
                            runtimeSession?.runtimeId == session.runtimeId && status == ServiceStatus.Failed
                        },
                        failureReason = reason,
                    ),
            )
        }
    }

    private fun isCurrentDestinationRoutingRefresh(
        session: ProxyRuntimeSession?,
        observedSession: ProxyRuntimeSession,
        resolution: ConnectionPolicyResolution,
    ): Boolean {
        if (session == null) return false
        return session.runtimeId == observedSession.runtimeId &&
            status == ServiceStatus.Connected &&
            session.currentDestinationRoutingDigest != resolution.destinationRoutingDigest
    }

    private fun updateStatus(
        newStatus: ServiceStatus,
        failureReason: FailureReason?,
    ) {
        Logger.d(tag = LogTags.SERVICE) { "Proxy status: $status -> $newStatus" }
        if (newStatus ==
            ServiceStatus.Failed
        ) {
            configurationLifecycle.failed(runtimeSession, RuntimeConfigurationApplyFailure.RuntimeRejected)
        }
        if (newStatus == ServiceStatus.Disconnected) configurationLifecycle.stopped(runtimeSession)
        status = newStatus
        reportStatusEffects(
            newStatus,
            failureReason,
            com.poyka.ripdpi.service.runtime.status.ServiceStatusPublication.Apply,
        )
    }

    private fun publishConnected() {
        status = ServiceStatus.Connected
        statusReporter.publishConnectedState()
    }

    private fun reportConnected() =
        reportStatusEffects(
            ServiceStatus.Connected,
            null,
            com.poyka.ripdpi.service.runtime.status.ServiceStatusPublication.ConnectedAlreadyPublished,
        )

    private fun reportStatusEffects(
        newStatus: ServiceStatus,
        failureReason: FailureReason?,
        publication: com.poyka.ripdpi.service.runtime.status.ServiceStatusPublication,
    ) {
        statusReporter.reportStatus(
            publication,
            newStatus = newStatus,
            activePolicy = runtimeSession?.currentActiveConnectionPolicy,
            consumePendingNetworkHandoverClass = consumePendingNetworkHandoverClass,
            currentNetworkHandoverState = currentNetworkHandoverState,
            tunnelRecoveryRetryCount = 0,
            failureReason = failureReason,
        )
    }

    private fun onPermissionRevoked(
        runtimeId: String,
        event: PermissionChangeEvent,
    ) {
        when (event.kind) {
            PermissionChangeEvent.KIND_NOTIFICATIONS -> {
                Logger.i(tag = LogTags.SERVICE) { "Notification permission revoked while proxy running" }
            }

            PermissionChangeEvent.KIND_LOCAL_NETWORK -> {
                if (runtimeSession?.localNetworkDependent == true ||
                    supervisors.upstreamRelaySupervisor.localNetworkDependent
                ) {
                    Logger.e(
                        tag = LogTags.SERVICE,
                    ) { "Local network permission revoked while LAN-dependent proxy runtime is active" }
                    failAndStopFromCallback(
                        runtimeId,
                        FailureReason.PermissionLost(com.poyka.ripdpi.data.network.LocalNetworkPermission),
                    )
                }
            }
        }
    }
}
