package com.poyka.ripdpi.service.runtime.coordinator

import com.poyka.ripdpi.data.NativeRuntimeSnapshot
import com.poyka.ripdpi.data.diagnostics.store.RememberedNetworkPolicyStore
import com.poyka.ripdpi.data.runtime.evidence.PolicyHandoverEventStore
import com.poyka.ripdpi.data.status.FailureReason
import com.poyka.ripdpi.data.status.Mode
import com.poyka.ripdpi.service.lifecycle.command.RuntimeStopDisposition
import com.poyka.ripdpi.service.lifecycle.command.RuntimeStopGuard
import com.poyka.ripdpi.service.lifecycle.command.ServiceLifecycleStateMachine
import com.poyka.ripdpi.service.lifecycle.controller.RuntimeLifecycleRunner
import com.poyka.ripdpi.service.lifecycle.permission.PermissionWatchdog
import com.poyka.ripdpi.service.platform.device.ServiceClock
import com.poyka.ripdpi.service.platform.network.NetworkHandoverMonitor
import com.poyka.ripdpi.service.runtime.session.ServiceRuntimeRegistry
import com.poyka.ripdpi.service.runtime.session.ServiceRuntimeSession
import com.poyka.ripdpi.service.runtime.status.ServiceRuntimeLoopOwner
import com.poyka.ripdpi.service.session.HandoverAwareSession
import com.poyka.ripdpi.service.session.ServiceCoordinatorHost
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.sync.Mutex

internal class ServiceRuntimeSessionLifecycle<TSession>(
    private val dependencies: ServiceRuntimeSessionLifecycleDependencies<TSession>,
    private val hooks: ServiceRuntimeModeHooks<TSession>,
) where TSession : ServiceRuntimeSession, TSession : HandoverAwareSession {
    private var stopAfterHandoverFailure: (suspend (RuntimeStopGuard) -> Unit)? = null

    private val lifecycleRunner =
        RuntimeLifecycleRunner(
            mutex = dependencies.mutex,
            lifecycleState = dependencies.lifecycleState,
            serviceLabel = { hooks.serviceLabel },
            isStopping = dependencies.state.isStopping,
            setStopping = dependencies.state.setStopping,
        )
    private val loopOwner =
        ServiceRuntimeLoopOwner(
            scope = dependencies.host.serviceScope,
            dispatcher = dependencies.ioDispatcher,
            permissionWatchdog = dependencies.permissionWatchdog,
            onPermissionRevoked = hooks.permissionHooks.onPermissionRevoked,
        )
    private val handoverCoordinator =
        ServiceRuntimeHandoverCoordinator(
            dependencies =
                ServiceRuntimeHandoverDependencies(
                    mode = dependencies.mode,
                    scope = dependencies.host.serviceScope,
                    dispatcher = dependencies.ioDispatcher,
                    mutex = dependencies.mutex,
                    networkHandoverMonitor = dependencies.networkHandoverMonitor,
                    policyHandoverEventStore = dependencies.policyHandoverEventStore,
                    clock = dependencies.clock,
                    state = dependencies.state,
                ),
            hooks = hooks,
            stopService = { guard -> stopAfterHandoverFailure?.invoke(guard) },
            resumeTelemetry = { hooks.startHooks.startModeTelemetryUpdates(::replaceTelemetryJob) },
        )
    private val startStopOrchestrator =
        ServiceRuntimeStartStopOrchestrator(
            dependencies =
                ServiceRuntimeStartStopDependencies(
                    mode = dependencies.mode,
                    serviceLabel = { hooks.serviceLabel },
                    lifecycleRunner = lifecycleRunner,
                    serviceRuntimeRegistry = dependencies.serviceRuntimeRegistry,
                    rememberedNetworkPolicyStore = dependencies.rememberedNetworkPolicyStore,
                    loopOwner = loopOwner,
                    handoverProcessor = handoverCoordinator.processor,
                    clock = dependencies.clock,
                    host = dependencies.host,
                ),
            callbacks =
                ServiceRuntimeStartStopCallbacks(
                    currentStatus = dependencies.state.currentStatus,
                    currentSession = dependencies.state.currentSession,
                    setRuntimeSession = dependencies.state.setRuntimeSession,
                    createRuntimeSession = hooks.startHooks.createRuntimeSession,
                    resolveInitialConnectionPolicy = hooks.startHooks.resolveInitialConnectionPolicy,
                    applyActiveConnectionPolicy = hooks.startHooks.applyActiveConnectionPolicy,
                    startResolvedRuntime = hooks.startHooks.startResolvedRuntime,
                    evidencePublication = hooks.startHooks.evidencePublication,
                    stopModeRuntime = hooks.stopHooks.stopModeRuntime,
                    captureFinalTelemetry = hooks.stopHooks.captureFinalTelemetry,
                    startModeTelemetryUpdates = {
                        hooks.startHooks.startModeTelemetryUpdates(::replaceTelemetryJob)
                    },
                    onAfterStopCleanup = hooks.stopHooks.onAfterStopCleanup,
                    statusHooks = hooks.statusHooks,
                ),
        )

    init {
        stopAfterHandoverFailure = { guard ->
            startStopOrchestrator.stop(guard = guard, afterQueuedCommands = true)
        }
    }

    suspend fun start(
        stopSelfStartId: Int? = null,
        transaction: RuntimeStartTransaction? = null,
    ) = startStopOrchestrator.start(stopSelfStartId = stopSelfStartId, transaction = transaction)

    suspend fun stop(
        stopSelfStartId: Int? = null,
        skipRuntimeShutdown: Boolean = false,
        guard: RuntimeStopGuard? = null,
        disposition: RuntimeStopDisposition = RuntimeStopDisposition.StopService,
        afterQueuedCommands: Boolean = false,
    ) = startStopOrchestrator.stop(
        stopSelfStartId = stopSelfStartId,
        afterQueuedCommands = afterQueuedCommands,
        skipRuntimeShutdown = skipRuntimeShutdown,
        guard = guard,
        disposition = disposition,
    )

    suspend fun failAndStop(
        failureReason: FailureReason,
        guard: RuntimeStopGuard? = null,
        beforeStopFinalization: suspend () -> Unit,
    ) = startStopOrchestrator.failAndStop(
        failureReason = failureReason,
        guard = guard,
        beforeStopFinalization = beforeStopFinalization,
    )

    fun onDestroy() {
        loopOwner.cancelTelemetry()
        handoverCoordinator.cancel()
        loopOwner.cancelPermissionWatchdog()
    }

    fun replaceTelemetryJob(block: suspend CoroutineScope.() -> Unit) {
        loopOwner.replaceTelemetryJob(block)
    }

    fun consumePendingNetworkHandoverClass(): String? = handoverCoordinator.consumePendingNetworkHandoverClass()

    fun currentNetworkHandoverState(): String? = handoverCoordinator.currentNetworkHandoverState()

    fun applyPendingNetworkHandoverClass(snapshot: NativeRuntimeSnapshot): NativeRuntimeSnapshot =
        handoverCoordinator.applyPendingNetworkHandoverClass(snapshot)
}

@Suppress("LongParameterList")
internal class ServiceRuntimeSessionLifecycleDependencies<TSession>(
    val mode: Mode,
    val host: ServiceCoordinatorHost,
    val serviceRuntimeRegistry: ServiceRuntimeRegistry,
    val rememberedNetworkPolicyStore: RememberedNetworkPolicyStore,
    val networkHandoverMonitor: NetworkHandoverMonitor,
    val policyHandoverEventStore: PolicyHandoverEventStore,
    val permissionWatchdog: PermissionWatchdog,
    val ioDispatcher: CoroutineDispatcher,
    val clock: ServiceClock,
    val mutex: Mutex,
    val lifecycleState: ServiceLifecycleStateMachine,
    val state: ServiceRuntimeSharedState<TSession>,
) where TSession : ServiceRuntimeSession, TSession : HandoverAwareSession
