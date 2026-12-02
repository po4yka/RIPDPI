package com.poyka.ripdpi.service.lifecycle.controller

import android.content.Intent
import android.net.VpnService
import co.touchlab.kermit.Logger
import com.poyka.ripdpi.data.LogTags
import com.poyka.ripdpi.data.status.startAction
import com.poyka.ripdpi.data.status.stopAction
import com.poyka.ripdpi.service.lifecycle.command.RuntimeCommandStartAuthority
import com.poyka.ripdpi.service.lifecycle.command.RuntimeStopGuard
import com.poyka.ripdpi.service.lifecycle.command.ServiceStopProvenance
import com.poyka.ripdpi.service.relay.model.TransportFailoverTarget
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.concurrent.atomic.AtomicBoolean

const val explicitUserIntentGenerationExtra = "explicit_user_intent_generation"
const val durableIntentGenerationExtra = "durable_user_intent_generation"

const val vpnStartGenerationExtra = "vpn_start_generation"

internal fun Intent?.vpnStartGeneration(): Long? =
    this?.takeIf { it.hasExtra(vpnStartGenerationExtra) }?.getLongExtra(vpnStartGenerationExtra, -1L)

internal fun Intent?.explicitUserIntentGeneration(): Long? =
    this
        ?.takeIf {
            it.hasExtra(
                explicitUserIntentGenerationExtra,
            )
        }?.getLongExtra(explicitUserIntentGenerationExtra, -1L)

internal const val notificationStopAction = "notification_stop"
internal const val diagnosticsStopAction = "diagnostics_stop"
internal const val diagnosticsStartAction = "diagnostics_start"
internal const val diagnosticsCompensatingStopAction = "diagnostics_compensating_stop"
internal const val transportFailoverRestartAction = "transport_failover_restart"
internal const val transportActivationStartAction = "transport_activation_start"
internal const val transportFailoverRequestIdExtra = "transport_failover_request_id"
internal const val transportFailoverTargetKindExtra = "transport_failover_target_kind"
internal const val transportFailoverTargetProfileIdExtra = "transport_failover_target_profile_id"
internal const val startupFallbackStartAction = "startup_fallback_start"
internal const val bootRecoveryStartAction = "boot_recovery_start"
internal const val packageReplacedRecoveryStartAction = "package_replaced_recovery_start"
internal const val processDeathRecoveryStartAction = "process_death_recovery_start"

internal fun isServiceRecoveryStartAction(action: String?): Boolean =
    action == null ||
        action == VpnService.SERVICE_INTERFACE ||
        action == bootRecoveryStartAction ||
        action == packageReplacedRecoveryStartAction ||
        action == processDeathRecoveryStartAction

internal class TransportFailoverCommandHandler(
    val restart: suspend (Long, TransportFailoverTarget) -> Unit,
    val reject: (Long) -> Unit = {},
    val activate: (suspend (Long, TransportFailoverTarget) -> Unit)? = null,
)

internal sealed interface AcceptedServiceStop {
    val processGeneration: Long

    data class Prepared(
        override val processGeneration: Long,
        val reference: com.poyka.ripdpi.data.runtime.state.PauseAuthorityRef,
    ) : AcceptedServiceStop

    data class Notification(
        override val processGeneration: Long,
    ) : AcceptedServiceStop
}

internal class ServiceShellIntentCallbacks(
    val acceptedStart: () -> Unit = {},
    val acceptedStop: suspend (AcceptedServiceStop) -> com.poyka.ripdpi.data.runtime.state.PauseAuthorityRef?,
)

internal class ServiceShellDelegate(
    private val serviceScope: CoroutineScope,
    private val serviceIntentArbiter: ServiceIntentArbiter,
    private val serviceLabel: String,
    private val onStart: suspend () -> Unit,
    private val onStartWithId: suspend (String?, Int) -> Unit = { _, _ -> onStart() },
    private val onStop: suspend (Int?, ServiceStopProvenance) -> Unit,
    private val transportFailoverCommandHandler: TransportFailoverCommandHandler =
        TransportFailoverCommandHandler(restart = { _, _ -> onStart() }),
    private val beforeUserStart: suspend (ExplicitUserStartGuard) -> Unit = {},
    private val shouldPrepareUserStart: () -> Boolean = { true },
    private val isStopAllowed: (String) -> Boolean = { true },
    private val intentCallbacks: ServiceShellIntentCallbacks,
    private val isCompensatingStopCurrent: () -> Boolean = { true },
    private val onRevoke: (suspend () -> Unit)? = null,
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
) {
    private class QueuedCommand(
        val block: suspend () -> Unit,
        val onDrop: () -> Unit,
        val onCompletion: () -> Unit,
        val cancellableByUserStop: Boolean,
        val acceptedStopEpoch: Long,
    ) {
        private val dispositionClaimed = AtomicBoolean(false)
        private val executionStarted = AtomicBoolean(false)
        private val completionClaimed = AtomicBoolean(false)

        fun markStarted() {
            executionStarted.set(true)
        }

        fun completeStart() {
            if (completionClaimed.compareAndSet(false, true)) onCompletion()
        }

        fun markExecuted() {
            dispositionClaimed.compareAndSet(false, true)
            completeStart()
        }

        fun cancelWithoutExecution() {
            if (dispositionClaimed.compareAndSet(false, true)) {
                try {
                    onDrop()
                } finally {
                    if (!executionStarted.get()) completeStart()
                }
            }
        }
    }

    private data class ActiveCommand(
        val command: QueuedCommand,
        val job: Job,
    )

    private val commandStateLock = Any()
    private var acceptedStopEpoch = 0L
    private var activeCommand: ActiveCommand? = null

    private val commandQueue =
        Channel<QueuedCommand>(
            capacity = Channel.UNLIMITED,
            onUndeliveredElement = QueuedCommand::cancelWithoutExecution,
        )
    private val commandConsumer =
        serviceScope.launch(ioDispatcher) {
            for (command in commandQueue) {
                executeQueuedCommand(command)
            }
        }

    init {
        commandConsumer.invokeOnCompletion {
            commandQueue.cancel()
        }
    }

    fun close() {
        synchronized(commandStateLock) { activeCommand?.job?.cancel() }
        commandQueue.cancel()
        commandConsumer.cancel()
    }

    fun onStartCommand(
        action: String?,
        startId: Int,
        transportFailoverRequestId: Long? = null,
        transportFailoverTarget: TransportFailoverTarget? = null,
        explicitUserIntentGeneration: Long? = null,
        vpnStartGeneration: Long? = null,
        durableReference: com.poyka.ripdpi.data.runtime.state.PauseAuthorityRef?,
        activation: com.poyka.ripdpi.data.runtime.state.RuntimeAppliedIntent?,
        stopSnapshot: com.poyka.ripdpi.data.runtime.state.RuntimeAuthoritySnapshot?,
    ): Int =
        when (action) {
            // null is a sticky restart after process death. Android's Always-on
            // controller starts VpnService with SERVICE_INTERFACE after boot.
            null,
            VpnService.SERVICE_INTERFACE,
            bootRecoveryStartAction,
            packageReplacedRecoveryStartAction,
            processDeathRecoveryStartAction,
            -> {
                enqueueInitialStart(action, startId, vpnStartGeneration, durableReference, activation)
                android.app.Service.START_STICKY
            }

            startAction -> {
                enqueueExplicitUserStart(
                    action,
                    startId,
                    explicitUserIntentGeneration,
                    vpnStartGeneration,
                    durableReference,
                    activation,
                )
                android.app.Service.START_STICKY
            }

            diagnosticsStartAction -> {
                enqueueInitialStart(action, startId, vpnStartGeneration, durableReference, activation)
                android.app.Service.START_STICKY
            }

            transportFailoverRestartAction -> {
                enqueueTransportFailoverRestart(
                    transportFailoverRequestId,
                    transportFailoverTarget,
                    vpnStartGeneration = vpnStartGeneration,
                )
                android.app.Service.START_STICKY
            }

            transportActivationStartAction -> {
                enqueueExplicitTransportActivation(
                    transportFailoverRequestId,
                    transportFailoverTarget,
                    explicitUserIntentGeneration,
                    vpnStartGeneration,
                    durableReference,
                    activation,
                )
                android.app.Service.START_STICKY
            }

            startupFallbackStartAction -> {
                enqueueInitialStart(action, startId, vpnStartGeneration, durableReference, activation)
                android.app.Service.START_STICKY
            }

            stopAction, notificationStopAction -> {
                enqueueUserStop(action, startId, explicitUserIntentGeneration, durableReference)
            }

            diagnosticsStopAction -> {
                enqueueDiagnosticsStop(
                    action,
                    startId,
                    explicitUserIntentGeneration,
                    durableReference,
                    stopSnapshot,
                )
            }

            diagnosticsCompensatingStopAction -> {
                enqueueDiagnosticsCompensatingStop(
                    action,
                    startId,
                    explicitUserIntentGeneration,
                    durableReference,
                    stopSnapshot,
                )
            }

            else -> {
                Logger.w(tag = LogTags.SERVICE) { "Unknown action for $serviceLabel service: $action" }
                vpnStartGeneration?.let(serviceIntentArbiter::completeVpnStart)
                android.app.Service.START_STICKY
            }
        }

    private fun enqueueDiagnosticsStop(
        action: String,
        startId: Int,
        explicitUserIntentGeneration: Long?,
        durableReference: com.poyka.ripdpi.data.runtime.state.PauseAuthorityRef?,
        snapshot: com.poyka.ripdpi.data.runtime.state.RuntimeAuthoritySnapshot?,
    ): Int {
        return if (isStopAllowed(action)) {
            val guard =
                acceptCapturedStop(explicitUserIntentGeneration, durableReference)
                    ?: return android.app.Service.START_STICKY
            enqueue {
                if (guard.isCurrent()) {
                    stopWithProvenance(
                        startId,
                        ServiceStopProvenance.DiagnosticsRawPathScan,
                        RuntimeStopGuard(isCurrent = {
                            isStopAllowed(action) && guard.isCurrent() && snapshot != null &&
                                serviceIntentArbiter.durableSnapshot() == snapshot
                        }),
                    )
                }
            }
            android.app.Service.START_NOT_STICKY
        } else {
            // A stop intent carries no start command, so it must not start a runtime.
            Logger.w(
                tag = LogTags.SERVICE,
            ) { "Ignoring diagnostics stop for $serviceLabel service while disconnect is blocked" }
            android.app.Service.START_STICKY
        }
    }

    private fun enqueueDiagnosticsCompensatingStop(
        action: String,
        startId: Int,
        explicitUserIntentGeneration: Long?,
        durableReference: com.poyka.ripdpi.data.runtime.state.PauseAuthorityRef?,
        snapshot: com.poyka.ripdpi.data.runtime.state.RuntimeAuthoritySnapshot?,
    ): Int {
        return if (isStopAllowed(action) && isCompensatingStopCurrent()) {
            val guard =
                acceptCapturedStop(explicitUserIntentGeneration, durableReference)
                    ?.takeIf { serviceIntentArbiter.capturedStopIsCurrent(it, snapshot) }
                    ?: return android.app.Service.START_STICKY
            enqueue {
                if (serviceIntentArbiter.capturedStopIsCurrent(guard, snapshot) && isCompensatingStopCurrent()) {
                    stopWithProvenance(
                        startId,
                        ServiceStopProvenance.DiagnosticsCompensation,
                        RuntimeStopGuard(isCurrent = {
                            serviceIntentArbiter.capturedStopIsCurrent(guard, snapshot) && isCompensatingStopCurrent()
                        }),
                    )
                }
            }
            android.app.Service.START_NOT_STICKY
        } else {
            Logger.d(tag = LogTags.SERVICE) { "Skipping stale diagnostics stop for $serviceLabel service" }
            android.app.Service.START_STICKY
        }
    }

    private fun enqueueInitialStart(
        action: String?,
        startId: Int,
        vpnStartGeneration: Long?,
        durable: com.poyka.ripdpi.data.runtime.state.PauseAuthorityRef?,
        activation: com.poyka.ripdpi.data.runtime.state.RuntimeAppliedIntent?,
    ) {
        if (durable == null || activation == null) {
            vpnStartGeneration?.let(serviceIntentArbiter::completeVpnStart)
            return
        }
        val guard =
            serviceIntentArbiter.explicitUserStartGuard(
                serviceIntentArbiter.captureExplicitUserIntentGeneration(),
                durable,
            )
        enqueue(cancellableByUserStop = true, vpnStartGeneration = vpnStartGeneration) {
            withContext(RuntimeCommandStartAuthority(activation)) {
                runUnderIntentGuard(guard) { if (guard.isCurrent()) onStartWithId(action, startId) }
            }
        }
    }

    private fun enqueueUserStop(
        action: String,
        startId: Int,
        generation: Long?,
        durableReference: com.poyka.ripdpi.data.runtime.state.PauseAuthorityRef?,
    ): Int {
        if (!isStopAllowed(action)) {
            // A stop intent carries no start command, so it must not start a runtime.
            Logger.w(
                tag = LogTags.SERVICE,
            ) { "Ignoring stop action for $serviceLabel service while disconnect is blocked" }
            return android.app.Service.START_STICKY
        }
        val acceptedGuard =
            serviceIntentArbiter.serialize {
                val superseded =
                    when {
                        action != stopAction -> false
                        generation == null || durableReference == null -> true
                        else -> !serviceIntentArbiter.explicitUserStartGuard(generation, durableReference).isCurrent()
                    }
                if (superseded) {
                    null
                } else {
                    if (action == notificationStopAction) serviceIntentArbiter.userStop {}
                    cancelStartsAcceptedBeforeUserStop()
                    serviceIntentArbiter.explicitUserStartGuard(
                        serviceIntentArbiter.captureExplicitUserIntentGeneration(),
                        serviceIntentArbiter.durableReference(),
                    )
                }
            }
        return if (acceptedGuard != null) {
            val provenance =
                if (action == notificationStopAction) {
                    ServiceStopProvenance.NotificationAction
                } else {
                    ServiceStopProvenance.UserRequest
                }
            enqueue {
                if (acceptedGuard.isCurrent()) {
                    val currentGeneration = serviceIntentArbiter.captureExplicitUserIntentGeneration()
                    val command =
                        if (action ==
                            notificationStopAction
                        ) {
                            AcceptedServiceStop.Notification(currentGeneration)
                        } else {
                            AcceptedServiceStop.Prepared(currentGeneration, checkNotNull(durableReference))
                        }
                    val recorded = intentCallbacks.acceptedStop(command)
                    if (recorded != null &&
                        serviceIntentArbiter.explicitUserStartGuard(currentGeneration, recorded).isCurrent()
                    ) {
                        val finalGuard = serviceIntentArbiter.explicitUserStartGuard(currentGeneration, recorded)
                        stopWithProvenance(startId, provenance, RuntimeStopGuard(isCurrent = finalGuard::isCurrent))
                    }
                }
            }
            android.app.Service.START_NOT_STICKY
        } else {
            android.app.Service.START_STICKY
        }
    }

    private fun acceptExplicitUserStart(
        generation: Long?,
        durable: com.poyka.ripdpi.data.runtime.state.PauseAuthorityRef?,
    ): ExplicitUserStartGuard? {
        if (generation == null || durable == null) return null
        val guard = serviceIntentArbiter.explicitUserStartGuard(generation, durable)
        return guard.takeIf { it.runIfCurrent(intentCallbacks.acceptedStart) }
    }

    private fun enqueueExplicitUserStart(
        action: String,
        startId: Int,
        generation: Long?,
        vpnStartGeneration: Long? = null,
        durable: com.poyka.ripdpi.data.runtime.state.PauseAuthorityRef?,
        activation: com.poyka.ripdpi.data.runtime.state.RuntimeAppliedIntent?,
    ) {
        val guard = acceptExplicitUserStart(generation, durable)
        if (guard == null || activation == null) {
            vpnStartGeneration?.let(serviceIntentArbiter::completeVpnStart)
            return
        }
        val prepareUserStart = shouldPrepareUserStart()
        enqueue(cancellableByUserStop = true, vpnStartGeneration = vpnStartGeneration) {
            withContext(RuntimeCommandStartAuthority(activation)) {
                runUnderIntentGuard(guard) {
                    if (prepareUserStart) beforeUserStart(guard)
                    if (guard.isCurrent()) onStartWithId(action, startId)
                }
            }
        }
    }

    private suspend fun runUnderIntentGuard(
        guard: ExplicitUserStartGuard,
        block: suspend () -> Unit,
    ) = coroutineScope {
        val startJob = currentCoroutineContext().job
        val watcher =
            launch(start = CoroutineStart.UNDISPATCHED) {
                kotlinx.coroutines.flow
                    .combine(
                        serviceIntentArbiter.explicitUserIntentGeneration,
                        serviceIntentArbiter.durableIntentStates,
                    ) { _, _ -> guard.isCurrent() }
                    .first {
                        !it
                    }
                startJob.cancel(CancellationException("$serviceLabel start intent superseded"))
            }
        try {
            withContext(ExplicitRuntimeStartAuthority(guard)) { if (guard.isCurrent()) block() }
        } finally {
            watcher.cancel()
        }
    }

    private suspend fun stopWithProvenance(
        startId: Int,
        provenance: ServiceStopProvenance,
        guard: RuntimeStopGuard,
    ) {
        if (guard.isCurrent()) {
            kotlinx.coroutines.withContext(
                RuntimeStopAuthority(guard),
            ) { onStop(startId, provenance) }
        }
    }

    private fun acceptCapturedStop(
        generation: Long?,
        reference: com.poyka.ripdpi.data.runtime.state.PauseAuthorityRef?,
    ): ExplicitUserStartGuard? {
        if (generation == null || reference == null) return null
        return serviceIntentArbiter.explicitUserStartGuard(generation, reference).takeIf { it.isCurrent() }
    }

    private fun enqueueExplicitTransportActivation(
        requestId: Long?,
        target: TransportFailoverTarget?,
        generation: Long?,
        vpnStartGeneration: Long?,
        durable: com.poyka.ripdpi.data.runtime.state.PauseAuthorityRef?,
        activation: com.poyka.ripdpi.data.runtime.state.RuntimeAppliedIntent?,
    ) {
        val guard = acceptExplicitUserStart(generation, durable)
        if (guard == null || activation == null) {
            requestId?.let(transportFailoverCommandHandler.reject)
            vpnStartGeneration?.let(serviceIntentArbiter::completeVpnStart)
        } else {
            enqueueTransportFailoverRestart(requestId, target, guard, vpnStartGeneration, activation)
        }
    }

    private fun enqueueTransportFailoverRestart(
        requestId: Long?,
        target: TransportFailoverTarget?,
        explicitGuard: ExplicitUserStartGuard? = null,
        vpnStartGeneration: Long? = null,
        activation: com.poyka.ripdpi.data.runtime.state.RuntimeAppliedIntent? = null,
    ) {
        if (requestId == null || target == null) {
            requestId?.let(transportFailoverCommandHandler.reject)
            Logger.w(tag = LogTags.SERVICE) { "Ignoring transport failover restart without request identity" }
            vpnStartGeneration?.let(serviceIntentArbiter::completeVpnStart)
            return
        }
        val apply =
            if (explicitGuard !=
                null
            ) {
                transportFailoverCommandHandler.activate
            } else {
                transportFailoverCommandHandler.restart
            }
        if (apply == null) {
            transportFailoverCommandHandler.reject(requestId)
            vpnStartGeneration?.let(serviceIntentArbiter::completeVpnStart)
            return
        }
        enqueue(
            block = {
                if (explicitGuard == null) {
                    apply(requestId, target)
                } else if (explicitGuard.isCurrent() && activation != null) {
                    withContext(RuntimeCommandStartAuthority(activation)) {
                        runUnderIntentGuard(explicitGuard) { apply(requestId, target) }
                    }
                } else {
                    transportFailoverCommandHandler.reject(requestId)
                }
            },
            onDrop = { transportFailoverCommandHandler.reject(requestId) },
            cancellableByUserStop = true,
            vpnStartGeneration = vpnStartGeneration,
        )
    }

    fun onRevoke() {
        val revokeHandler = onRevoke ?: return
        enqueue(block = revokeHandler)
    }

    /** Runs [block] after every command queued before it has finished. */
    fun enqueueAfterQueuedCommands(block: suspend () -> Unit) = enqueue(block = block)

    @Suppress("TooGenericExceptionCaught")
    private suspend fun executeCommand(block: suspend () -> Unit) {
        try {
            block()
        } catch (failure: CancellationException) {
            throw failure
        } catch (failure: Exception) {
            Logger.e(failure, tag = LogTags.SERVICE) { "$serviceLabel service command failed" }
        }
    }

    private suspend fun executeQueuedCommand(command: QueuedCommand) {
        val job =
            serviceScope.launch(ioDispatcher, start = CoroutineStart.LAZY) {
                try {
                    executeCommand(command.block)
                } finally {
                    command.markExecuted()
                }
            }
        val superseded =
            synchronized(commandStateLock) {
                if (command.cancellableByUserStop && command.acceptedStopEpoch != acceptedStopEpoch) {
                    true
                } else {
                    activeCommand = ActiveCommand(command, job)
                    false
                }
            }
        if (superseded) {
            command.cancelWithoutExecution()
            job.cancel(CancellationException("$serviceLabel start superseded by user stop"))
            return
        }

        try {
            command.markStarted()
            job.start()
            job.join()
        } finally {
            command.completeStart()
            synchronized(commandStateLock) {
                if (activeCommand?.job === job) {
                    activeCommand = null
                }
            }
        }
    }

    private fun cancelStartsAcceptedBeforeUserStop() {
        val commandToCancel =
            synchronized(commandStateLock) {
                acceptedStopEpoch += 1
                activeCommand?.takeIf { it.command.cancellableByUserStop }
            }
        commandToCancel?.command?.cancelWithoutExecution()
        commandToCancel?.job?.cancel(CancellationException("$serviceLabel start superseded by user stop"))
    }

    private fun enqueue(
        onDrop: () -> Unit = {},
        cancellableByUserStop: Boolean = false,
        vpnStartGeneration: Long? = null,
        block: suspend () -> Unit,
    ) {
        val command =
            synchronized(commandStateLock) {
                QueuedCommand(
                    block = block,
                    onDrop = onDrop,
                    onCompletion = { vpnStartGeneration?.let(serviceIntentArbiter::completeVpnStart) },
                    cancellableByUserStop = cancellableByUserStop,
                    acceptedStopEpoch = acceptedStopEpoch,
                )
            }
        if (commandQueue.trySend(command).isFailure) {
            command.cancelWithoutExecution()
            Logger.w(tag = LogTags.SERVICE) { "Dropping $serviceLabel service command after queue closure" }
        }
    }
}

private fun ServiceIntentArbiter.capturedStopIsCurrent(
    guard: ExplicitUserStartGuard,
    snapshot: com.poyka.ripdpi.data.runtime.state.RuntimeAuthoritySnapshot?,
): Boolean = guard.isCurrent() && snapshot != null && durableSnapshot() == snapshot

internal fun Intent?.durableAuthorityReference(): com.poyka.ripdpi.data.runtime.state.PauseAuthorityRef? =
    this
        ?.takeIf { it.hasExtra(durableIntentGenerationExtra) }
        ?.getLongExtra(durableIntentGenerationExtra, -1L)
        ?.takeIf { it >= 0 }
        ?.let {
            com.poyka.ripdpi.data.runtime.state
                .PauseAuthorityRef(it)
        }
