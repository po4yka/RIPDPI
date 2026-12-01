package com.poyka.ripdpi.service.runtime.coordinator

import co.touchlab.kermit.Logger
import com.poyka.ripdpi.data.LogTags
import com.poyka.ripdpi.data.diagnostics.schema.policy.RememberedNetworkPolicyEntity
import com.poyka.ripdpi.data.diagnostics.store.RememberedNetworkPolicyStore
import com.poyka.ripdpi.data.status.FailureReason
import com.poyka.ripdpi.data.status.Mode
import com.poyka.ripdpi.data.status.ServiceStatus
import com.poyka.ripdpi.service.lifecycle.command.PauseResumeAuthority
import com.poyka.ripdpi.service.lifecycle.command.RuntimeCleanupIncompleteFailure
import com.poyka.ripdpi.service.lifecycle.command.RuntimeCommandStartAuthority
import com.poyka.ripdpi.service.lifecycle.command.RuntimeStopDisposition
import com.poyka.ripdpi.service.lifecycle.command.RuntimeStopGuard
import com.poyka.ripdpi.service.lifecycle.command.RuntimeStopOutcome
import com.poyka.ripdpi.service.lifecycle.command.TerminalTelemetryAttemptTimeoutMillis
import com.poyka.ripdpi.service.lifecycle.command.TerminalTelemetryCaptureAttempts
import com.poyka.ripdpi.service.lifecycle.command.TerminalTelemetryRetryDelayMillis
import com.poyka.ripdpi.service.lifecycle.controller.ExplicitRuntimeStartAuthority
import com.poyka.ripdpi.service.lifecycle.controller.ExplicitUserStartGuard
import com.poyka.ripdpi.service.lifecycle.controller.RuntimeLifecycleRunner
import com.poyka.ripdpi.service.platform.device.ServiceClock
import com.poyka.ripdpi.service.platform.supervision.RuntimeCleanupPendingException
import com.poyka.ripdpi.service.platform.supervision.unwrapSupervisorStartupFailure
import com.poyka.ripdpi.service.policy.ConnectionPolicyResolution
import com.poyka.ripdpi.service.policy.applied.RuntimeStartEvidence
import com.poyka.ripdpi.service.runtime.policy.NetworkHandoverProcessor
import com.poyka.ripdpi.service.runtime.session.ServiceRuntimeRegistry
import com.poyka.ripdpi.service.runtime.session.ServiceRuntimeSession
import com.poyka.ripdpi.service.runtime.status.ServiceRuntimeLoopOwner
import com.poyka.ripdpi.service.session.HandoverAwareSession
import com.poyka.ripdpi.service.session.ServiceCoordinatorHost
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.isActive
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

internal class ServiceRuntimeStartStopOrchestrator<TSession>(
    private val dependencies: ServiceRuntimeStartStopDependencies<TSession>,
    private val callbacks: ServiceRuntimeStartStopCallbacks<TSession>,
) where TSession : ServiceRuntimeSession, TSession : HandoverAwareSession {
    private val log = Logger.withTag(LogTags.SERVICE)

    suspend fun start(
        stopSelfStartId: Int? = null,
        transaction: RuntimeStartTransaction? = null,
    ) {
        log.i { "Starting ${dependencies.serviceLabel()}" }

        val context = currentCoroutineContext()
        val originalIntent =
            checkNotNull(context[RuntimeCommandStartAuthority]) {
                "Runtime start command was not captured"
            }.original
        var matchedRememberedPolicy: RememberedNetworkPolicyEntity? = null
        val failure =
            dependencies.lifecycleRunner.start(
                shouldRecoverRunning = { callbacks.currentStatus() == ServiceStatus.Failed },
                recoverRunningBlock = {
                    dependencies.handoverProcessor.cancel()
                    finalizeRuntimeStop(
                        skipRuntimeShutdown = false,
                        requestServiceStop = null,
                    )
                },
            ) {
                val pauseResume = currentCoroutineContext()[PauseResumeAuthority]
                pauseResume?.ensureCurrent()
                val session = callbacks.createRuntimeSession()
                session.captureOriginalAppliedIntent(originalIntent)
                session.pauseResumeIntent = pauseResume?.intent
                callbacks.setRuntimeSession(session)
                session.networkHandoverState = null
                dependencies.handoverProcessor.prepareMonitoring()
                val resolution = callbacks.resolveInitialConnectionPolicy()
                transaction?.beforeStart?.invoke(resolution)
                matchedRememberedPolicy = resolution.matchedNetworkPolicy
                callbacks.applyActiveConnectionPolicy(
                    session,
                    resolution,
                    "initial_start",
                    dependencies.clock.nowMillis(),
                )
                val runtimeStartEvidence =
                    callbacks.startResolvedRuntime(
                        session,
                        resolution,
                    )
                currentCoroutineContext().ensureActive()
                pauseResume?.ensureCurrent()
                val authority = currentCoroutineContext()[ExplicitRuntimeStartAuthority]?.guard
                authority?.ensureCurrentStart()
                publishStartedSession(session, resolution, runtimeStartEvidence, pauseResume)
                callbacks.statusHooks.reportConnected()
                dependencies.handoverProcessor.startMonitoring()
                callbacks.startModeTelemetryUpdates()
                dependencies.loopOwner.startPermissionWatchdog(session.runtimeId)
                transaction?.onStarted?.invoke()
            }
                ?: return
        val cancellation = (failure as? CancellationException)?.takeUnless { currentCoroutineContext().isActive }
        try {
            if (cancellation == null) {
                val error =
                    failure as? Exception ?: IllegalStateException(
                        "Failed to start ${dependencies.serviceLabel()}",
                        failure,
                    )
                val classifiedError = error.unwrapSupervisorStartupFailure()
                log.e(classifiedError) { "Failed to start ${dependencies.serviceLabel()}" }
                matchedRememberedPolicy?.let { policy ->
                    runCatching { dependencies.rememberedNetworkPolicyStore.recordFailure(policy) }
                        .onFailure {
                            log.e(it) { "Failed to record remembered policy startup failure" }
                        }
                }
                val failureReason = callbacks.statusHooks.classifyStartupFailure(classifiedError)
                callbacks.statusHooks.updateStatus(ServiceStatus.Failed, failureReason)
            }
        } finally {
            withContext(NonCancellable) { stop(stopSelfStartId = stopSelfStartId) }
        }
        if (cancellation != null) throw cancellation
    }

    private suspend fun publishStartedSession(
        session: TSession,
        resolution: ConnectionPolicyResolution,
        runtimeStartEvidence: RuntimeStartEvidence,
        pauseResume: PauseResumeAuthority?,
    ) {
        callbacks.evidencePublication.publish(
            session,
            resolution,
            runtimeStartEvidence,
        )
        currentCoroutineContext().ensureActive()
        pauseResume?.ensureGeneration()
        // ACK completes with Store -> linearizer -> authority lock order before publication takes its gate.
        callbacks.evidencePublication.complete(session, resolution, runtimeStartEvidence)
        val publish = {
            dependencies.serviceRuntimeRegistry.register(session)
            callbacks.statusHooks.publishConnected()
        }
        val published = callbacks.evidencePublication.publishCaptured(session, publish)
        if (!published) throw CancellationException("Start intent superseded before publication")
    }

    suspend fun stop(
        stopSelfStartId: Int? = null,
        skipRuntimeShutdown: Boolean = false,
        guard: RuntimeStopGuard? = null,
        disposition: RuntimeStopDisposition = RuntimeStopDisposition.StopService,
        afterQueuedCommands: Boolean = false,
    ): RuntimeStopOutcome =
        stopInternal(
            skipRuntimeShutdown = skipRuntimeShutdown,
            guard = guard,
            terminalFailure = guard?.failureReason,
            requestServiceStop =
                when {
                    disposition != RuntimeStopDisposition.StopService -> null
                    afterQueuedCommands -> dependencies.host::requestStopAfterQueuedCommands
                    else -> ({ dependencies.host.requestStopSelf(stopSelfStartId) })
                },
        )

    suspend fun failAndStop(
        failureReason: FailureReason,
        guard: RuntimeStopGuard? = null,
        beforeStopFinalization: suspend () -> Unit,
    ): RuntimeStopOutcome =
        stopInternal(
            skipRuntimeShutdown = false,
            guard = guard,
            terminalFailure = failureReason,
            beforeStopFinalization = beforeStopFinalization,
            requestServiceStop = dependencies.host::requestStopAfterQueuedCommands,
        )

    /** [requestServiceStop] asks Android to stop the service once the runtime is released; null keeps the service. */
    private suspend fun stopInternal(
        skipRuntimeShutdown: Boolean,
        guard: RuntimeStopGuard?,
        terminalFailure: FailureReason?,
        beforeStopFinalization: suspend () -> Unit = {},
        requestServiceStop: (() -> Unit)?,
    ): RuntimeStopOutcome {
        log.i { "Stopping ${dependencies.serviceLabel()}" }
        if (guard == null) dependencies.handoverProcessor.cancel()
        var terminalTelemetryCancellation: CancellationException? = null
        val outcome =
            try {
                val accepted =
                    dependencies.lifecycleRunner.stop(guard) {
                        if (guard != null) dependencies.handoverProcessor.cancel()
                        terminalTelemetryCancellation =
                            finalizeAfterStopCallback(beforeStopFinalization) {
                                finalizeRuntimeStop(
                                    skipRuntimeShutdown = skipRuntimeShutdown,
                                    requestServiceStop = requestServiceStop,
                                    terminalFailure = terminalFailure,
                                )
                            }
                    }
                if (accepted) RuntimeStopOutcome.FullyReleased else RuntimeStopOutcome.Superseded
            } catch (_: RuntimeCleanupPendingException) {
                // Native cleanup is unconfirmed. Keep ownership so stop can be retried.
                callbacks.statusHooks.updateStatus(
                    ServiceStatus.Failed,
                    RuntimeCleanupIncompleteFailure,
                )
                RuntimeStopOutcome.CleanupPending
            }
        terminalTelemetryCancellation?.let { throw it }
        return outcome
    }

    private suspend fun finalizeRuntimeStop(
        skipRuntimeShutdown: Boolean,
        requestServiceStop: (() -> Unit)?,
        terminalFailure: FailureReason? = null,
    ): CancellationException? {
        dependencies.loopOwner.cancelPermissionWatchdog()
        var terminalTelemetryCancellation: CancellationException? = null
        try {
            captureFinalTelemetryWithRetry()
        } catch (failure: CancellationException) {
            terminalTelemetryCancellation = failure
        }
        withContext(NonCancellable) {
            runCatching { callbacks.stopModeRuntime(skipRuntimeShutdown) }
                .onFailure { failure ->
                    throw if (failure is RuntimeCleanupPendingException) {
                        failure
                    } else {
                        RuntimeCleanupPendingException(
                            failure,
                        )
                    }
                }

            val session = callbacks.currentSession()
            runCatching {
                callbacks.statusHooks.updateStatus(
                    if (terminalFailure == null) ServiceStatus.Disconnected else ServiceStatus.Failed,
                    terminalFailure,
                )
            }.onFailure { failure ->
                Logger.e(
                    failure,
                    tag = LogTags.SERVICE,
                ) { "Failed to publish stopped ${dependencies.serviceLabel()} status" }
            }
            dependencies.loopOwner.cancelTelemetry()
            runCatching { callbacks.onAfterStopCleanup(session) }
                .onFailure { failure ->
                    throw RuntimeCleanupPendingException(failure)
                }
            runCatching { session?.clearActiveConnectionPolicy() }
                .onFailure { failure ->
                    Logger.e(
                        failure,
                        tag = LogTags.SERVICE,
                    ) { "Failed to clear stopped ${dependencies.serviceLabel()} policy" }
                }
            session?.let { activeSession ->
                runCatching {
                    dependencies.serviceRuntimeRegistry.unregister(
                        mode = dependencies.mode,
                        runtimeId = activeSession.runtimeId,
                    )
                }.onFailure { failure ->
                    Logger.e(
                        failure,
                        tag = LogTags.SERVICE,
                    ) { "Failed to unregister stopped ${dependencies.serviceLabel()} runtime" }
                }
            }
            callbacks.setRuntimeSession(null)
            requestServiceStop?.invoke()
        }
        return terminalTelemetryCancellation
    }

    private suspend fun captureFinalTelemetryWithRetry() {
        repeat(TerminalTelemetryCaptureAttempts) { attempt ->
            when (val outcome = captureFinalTelemetryAttempt()) {
                TerminalTelemetryCaptureOutcome.Completed -> {
                    return
                }

                TerminalTelemetryCaptureOutcome.TimedOut -> {
                    Logger.e(tag = LogTags.SERVICE) {
                        "Timed out capturing final ${dependencies.serviceLabel()} telemetry " +
                            "(attempt ${attempt + 1}/$TerminalTelemetryCaptureAttempts)"
                    }
                }

                is TerminalTelemetryCaptureOutcome.Failed -> {
                    Logger.e(outcome.failure, tag = LogTags.SERVICE) {
                        "Failed to capture final ${dependencies.serviceLabel()} telemetry " +
                            "(attempt ${attempt + 1}/$TerminalTelemetryCaptureAttempts)"
                    }
                }
            }
            if (attempt + 1 < TerminalTelemetryCaptureAttempts) {
                delay(TerminalTelemetryRetryDelayMillis)
            }
        }
    }

    private suspend fun captureFinalTelemetryAttempt(): TerminalTelemetryCaptureOutcome {
        val result =
            runCatching {
                withTimeoutOrNull(TerminalTelemetryAttemptTimeoutMillis) {
                    callbacks.captureFinalTelemetry()
                    true
                } == true
            }
        val failure = result.exceptionOrNull()
        return when {
            failure is CancellationException -> throw failure
            failure is Exception -> TerminalTelemetryCaptureOutcome.Failed(failure)
            failure != null -> throw failure
            result.getOrThrow() -> TerminalTelemetryCaptureOutcome.Completed
            else -> TerminalTelemetryCaptureOutcome.TimedOut
        }
    }
}

/** Always finalizes an accepted stop, then propagates cancellation or failure without hiding pending cleanup. */
private suspend fun finalizeAfterStopCallback(
    beforeFinalization: suspend () -> Unit,
    finalize: suspend () -> CancellationException?,
): CancellationException? {
    val callbackFailure = runCatching { beforeFinalization() }.exceptionOrNull()
    val cleanup = runCatching { finalize() }
    val cleanupFailure = cleanup.exceptionOrNull()
    val failure = cleanupFailure ?: callbackFailure
    if (failure != null) {
        val suppressed = if (cleanupFailure != null) callbackFailure else cleanup.getOrNull()
        if (suppressed != null && suppressed !== failure) failure.addSuppressed(suppressed)
        throw failure
    }
    return cleanup.getOrNull()
}

/** Runs inside lifecycle serialization, before side effects and after complete startup respectively. */
internal class RuntimeStartTransaction(
    val beforeStart: (ConnectionPolicyResolution) -> Unit,
    val onStarted: () -> Unit,
)

private sealed interface TerminalTelemetryCaptureOutcome {
    data object Completed : TerminalTelemetryCaptureOutcome

    data object TimedOut : TerminalTelemetryCaptureOutcome

    data class Failed(
        val failure: Exception,
    ) : TerminalTelemetryCaptureOutcome
}

internal class ServiceRuntimeStartStopDependencies<TSession>(
    val mode: Mode,
    val serviceLabel: () -> String,
    val lifecycleRunner: RuntimeLifecycleRunner,
    val serviceRuntimeRegistry: ServiceRuntimeRegistry,
    val rememberedNetworkPolicyStore: RememberedNetworkPolicyStore,
    val loopOwner: ServiceRuntimeLoopOwner,
    val handoverProcessor: NetworkHandoverProcessor<TSession>,
    val clock: ServiceClock,
    val host: ServiceCoordinatorHost,
) where TSession : ServiceRuntimeSession, TSession : HandoverAwareSession

internal class ServiceRuntimeStartStopCallbacks<TSession>(
    val currentStatus: () -> ServiceStatus,
    val currentSession: () -> TSession?,
    val setRuntimeSession: (TSession?) -> Unit,
    val createRuntimeSession: () -> TSession,
    val resolveInitialConnectionPolicy: suspend () -> ConnectionPolicyResolution,
    val applyActiveConnectionPolicy: suspend (TSession, ConnectionPolicyResolution, String, Long) -> Unit,
    val startResolvedRuntime: suspend (TSession, ConnectionPolicyResolution) -> RuntimeStartEvidence,
    val evidencePublication: RuntimeStartEvidencePublication<TSession>,
    val captureFinalTelemetry: suspend () -> Unit = {},
    val stopModeRuntime: suspend (Boolean) -> Unit,
    val startModeTelemetryUpdates: () -> Unit,
    val onAfterStopCleanup: (TSession?) -> Unit,
    val statusHooks: ServiceRuntimeStatusHooks,
) where TSession : ServiceRuntimeSession, TSession : HandoverAwareSession

private fun ExplicitUserStartGuard.ensureCurrentStart() {
    if (!isCurrent()) throw CancellationException("Start intent superseded")
}

/** Suspended startup publications precede the synchronous final readiness commit. */
internal class RuntimeStartEvidencePublication<TSession>(
    val publish: suspend (TSession, ConnectionPolicyResolution, RuntimeStartEvidence) -> Unit,
    val complete: (TSession, ConnectionPolicyResolution, RuntimeStartEvidence) -> Unit,
    val publishCaptured: (TSession, () -> Unit) -> Boolean,
)
