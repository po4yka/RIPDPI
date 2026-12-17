package com.poyka.ripdpi.services

import android.content.Intent
import androidx.lifecycle.LifecycleService
import androidx.lifecycle.lifecycleScope
import co.touchlab.kermit.Logger
import com.poyka.ripdpi.data.LogTags
import com.poyka.ripdpi.data.ServiceStateStore
import com.poyka.ripdpi.data.TunnelStats
import com.poyka.ripdpi.data.runtime.evidence.DeviceRuntimeForegroundCallKind
import com.poyka.ripdpi.data.runtime.evidence.DeviceRuntimeForegroundServiceType
import com.poyka.ripdpi.data.runtime.evidence.DeviceRuntimeLifecyclePhase
import com.poyka.ripdpi.data.status.AppStatus
import com.poyka.ripdpi.data.status.Mode
import com.poyka.ripdpi.data.status.Sender
import com.poyka.ripdpi.service.lifecycle.alert.ConnectionNotificationTarget
import com.poyka.ripdpi.service.lifecycle.command.RoomServiceStopProvenanceRecorder
import com.poyka.ripdpi.service.lifecycle.command.RuntimeCleanupIncompleteFailure
import com.poyka.ripdpi.service.lifecycle.command.RuntimeResumeIntentTracker
import com.poyka.ripdpi.service.lifecycle.command.RuntimeStopDisposition
import com.poyka.ripdpi.service.lifecycle.command.RuntimeStopGuard
import com.poyka.ripdpi.service.lifecycle.command.RuntimeStopOutcome
import com.poyka.ripdpi.service.lifecycle.command.ServiceStopRequests
import com.poyka.ripdpi.service.lifecycle.command.capturedRuntimeActivation
import com.poyka.ripdpi.service.lifecycle.command.capturedRuntimeStop
import com.poyka.ripdpi.service.lifecycle.controller.AcceptedUserStopRecorder
import com.poyka.ripdpi.service.lifecycle.controller.ActiveSessionOwnership
import com.poyka.ripdpi.service.lifecycle.controller.ServiceInstanceTeardown
import com.poyka.ripdpi.service.lifecycle.controller.ServiceIntentArbiter
import com.poyka.ripdpi.service.lifecycle.controller.ServiceShellDelegate
import com.poyka.ripdpi.service.lifecycle.controller.ServiceShellIntentCallbacks
import com.poyka.ripdpi.service.lifecycle.controller.durableAuthorityReference
import com.poyka.ripdpi.service.lifecycle.controller.explicitUserIntentGeneration
import com.poyka.ripdpi.service.lifecycle.controller.hasStaleServiceCommand
import com.poyka.ripdpi.service.lifecycle.controller.isServiceRecoveryStartAction
import com.poyka.ripdpi.service.lifecycle.controller.isUserServiceStopAction
import com.poyka.ripdpi.service.lifecycle.controller.transportActivationStartAction
import com.poyka.ripdpi.service.packetbackend.PacketBackendRuntime
import com.poyka.ripdpi.service.platform.supervision.RuntimeCleanupPendingException
import com.poyka.ripdpi.service.relay.selector.SelectorRuntimeLifecycleListener
import com.poyka.ripdpi.service.runtime.proxy.ProxyServiceRuntimeCoordinator
import com.poyka.ripdpi.service.runtime.wiring.ProxyServiceSessionEntryPoint
import com.poyka.ripdpi.service.runtime.wiring.ServiceSessionStateInitializer
import com.poyka.ripdpi.service.session.ProxyServiceSessionComponent
import com.poyka.ripdpi.service.session.ProxyServiceSessionComponentBuilder
import com.poyka.ripdpi.service.session.ServiceCoordinatorHost
import com.poyka.ripdpi.service.telemetry.evidence.AndroidRuntimeEvidenceReporter
import dagger.hilt.EntryPoints
import dagger.hilt.android.AndroidEntryPoint
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.withLock
import javax.inject.Inject
import javax.inject.Provider

/**
 * Proxy-mode foreground `Service` — the Android entry point for proxy mode.
 * Hosts the proxy session component; runtime orchestration is delegated to
 * `ProxyServiceRuntimeCoordinator`. Lifecycle-callback behavior is frozen —
 * see this module's `README.md`.
 */
@AndroidEntryPoint
class RipDpiProxyService :
    LifecycleService(),
    ServiceCoordinatorHost {
    @Inject
    lateinit var serviceStateStore: ServiceStateStore

    @Inject
    internal lateinit var packetBackendRuntimeProvider: Provider<PacketBackendRuntime>
    private val packetBackendRuntime get() = packetBackendRuntimeProvider.get()

    @Inject
    internal lateinit var sessionComponentBuilderProvider: Provider<ProxyServiceSessionComponentBuilder>

    @Inject
    lateinit var runtimeResumeIntentTracker: RuntimeResumeIntentTracker

    @Inject
    lateinit var serviceIntentArbiter: ServiceIntentArbiter

    @Inject
    lateinit var acceptedUserStopRecorder: AcceptedUserStopRecorder

    @Inject
    lateinit var runtimeEvidenceReporter: AndroidRuntimeEvidenceReporter

    @Inject
    internal lateinit var serviceStopProvenanceRecorder: RoomServiceStopProvenanceRecorder

    @Inject
    lateinit var selectorRuntimeLifecycleListenersProvider:
        Provider<Set<@JvmSuppressWildcards SelectorRuntimeLifecycleListener>>
    private val selectorRuntimeLifecycleListeners get() = selectorRuntimeLifecycleListenersProvider.get()

    @Inject lateinit var profileRecovery: com.poyka.ripdpi.data.ProfileMutationRecoveryAccess

    @Inject lateinit var pauseController: TimedPauseController

    @Inject lateinit var pauseAuthority: com.poyka.ripdpi.data.runtime.PauseIntentAuthority

    private val activeOwnership = ActiveSessionOwnership()
    private val activeSessionAttached get() = activeOwnership.hasOwnership

    @Volatile private var lastPausedStartId = 0

    private val stopRequests = ServiceStopRequests(::stopSelfResult, ::stopSelf) { pauseAuthority.snapshot() != null }
    private val entryMutex = kotlinx.coroutines.sync.Mutex()
    private var destroyCleanupJob: kotlinx.coroutines.Job? = null

    private var sessionComponent: ProxyServiceSessionComponent? = null
    private var stateInitializer: ServiceSessionStateInitializer? = null
    private var sessionStateStore: ServiceStateStore? = null
    private var coordinator: ProxyServiceRuntimeCoordinator? = null
    private var shellDelegate: ServiceShellDelegate? = null

    override val serviceScope = lifecycleScope

    private val notificationController =
        ForegroundNotificationController(
            service = this,
            target = ConnectionNotificationTarget.Proxy,
            telemetry = { sessionStateStore?.telemetry?.value },
            pauseIntent = { pauseAuthority.snapshot() },
            pausedNotification = { pausedNotification(this, it, ConnectionNotificationTarget.Proxy.channelId) },
        )

    override fun onCreate() {
        super.onCreate()
        runtimeEvidenceReporter.recordLifecycle(Mode.Proxy, DeviceRuntimeLifecyclePhase.Created)
        notificationController.registerChannel()
        serviceScope.observeConnectionFailures(serviceStateStore, Sender.Proxy, notificationController)
        pauseController.attach(pauseHost)
    }

    private suspend fun ensureActiveSession() {
        if (activeOwnership.attached) return
        teardown.awaitPrevious(destroyCleanupJob)
        runCatching {
            activeOwnership.attach {
                activeOwnership.own("proxy_state_initializer") { stateInitializer?.close() }
                activeOwnership.own("proxy_runtime_coordinator") { coordinator?.onDestroy() }
                activeOwnership.own("proxy_shell_delegate") { shellDelegate?.close() }

                sessionComponent = sessionComponentBuilderProvider.get().host(this).build()
                val sessionEntryPoint =
                    EntryPoints.get(
                        checkNotNull(sessionComponent),
                        ProxyServiceSessionEntryPoint::class.java,
                    )
                runCatching {
                    val initializer = sessionEntryPoint.stateInitializer()
                    stateInitializer = initializer
                    val stateStore = initializer.initialize(Mode.Proxy)
                    val runtimeCoordinator = sessionEntryPoint.coordinator()
                    val ownedPacketBackend = packetBackendRuntime
                    activeOwnership.own("proxy_packet_backend") { ownedPacketBackend.stopOnDestroy(Mode.Proxy) }
                    sessionStateStore = stateStore
                    coordinator = runtimeCoordinator
                    shellDelegate =
                        ServiceShellDelegate(
                            serviceScope = lifecycleScope,
                            serviceIntentArbiter = serviceIntentArbiter,
                            serviceLabel = "proxy",
                            onStart = runtimeCoordinator::start,
                            onStartWithId = { _, startId -> runtimeCoordinator.start(stopSelfStartId = startId) },
                            onStop = { startId, provenance ->
                                serviceStopProvenanceRecorder.record(Mode.Proxy, provenance)
                                runtimeCoordinator.stop(startId)
                            },
                            intentCallbacks =
                                ServiceShellIntentCallbacks(
                                    acceptedStart = runtimeResumeIntentTracker::recordAcceptedStart,
                                    acceptedStop = acceptedUserStopRecorder::record,
                                ),
                            isCompensatingStopCurrent = runtimeResumeIntentTracker::isCurrentIntentStopped,
                        )
                }.getOrThrow()
                selectorRuntimeLifecycleListeners.forEach { listener ->
                    activeOwnership.own("proxy_selector_listener") { listener.stop(Mode.Proxy) }
                    listener.start(Mode.Proxy)
                }
            }
        }.onFailure { failure ->
            if (failure !is Exception) throw failure
            if (activeOwnership.hasOwnership) {
                pauseController.retainPartialCleanup(
                    pauseHost,
                )
            } else {
                clearSessionReferences()
            }
        }.getOrThrow()
    }

    /** Called only under entryMutex; native and ancillary ownership must both be released. */
    private suspend fun releaseActiveSession(guard: RuntimeStopGuard): RuntimeStopOutcome =
        when {
            !guard.isCurrent() -> {
                RuntimeStopOutcome.Superseded
            }

            !activeSessionAttached -> {
                RuntimeStopOutcome.FullyReleased
            }

            !activeOwnership.attached -> {
                activeOwnership.release().also {
                    if (it ==
                        RuntimeStopOutcome.FullyReleased
                    ) {
                        clearSessionReferences()
                    }
                }
            }

            else -> {
                val result =
                    checkNotNull(coordinator).stop(
                        guard = guard,
                        disposition = RuntimeStopDisposition.RetainPausedShell,
                    )
                val outcome = if (result == RuntimeStopOutcome.FullyReleased) activeOwnership.release() else result
                if (outcome == RuntimeStopOutcome.FullyReleased) clearSessionReferences()
                outcome
            }
        }.also { if (it == RuntimeStopOutcome.FullyReleased) scheduleStopSettle() }

    private val pauseHost by lazy {
        PausedServiceHost(
            identity = this,
            mode = Mode.Proxy,
            scope = serviceScope,
            release = { intent ->
                entryMutex.withLock {
                    releaseActiveSession(RuntimeStopGuard(isCurrent = { pauseAuthority.isCurrent(intent) }))
                }
            },
            resume = { intent ->
                entryMutex.withLock {
                    if (pauseAuthority.isCurrent(intent)) {
                        ensureActiveSession()
                        checkNotNull(coordinator).start()
                    }
                }
            },
            showPaused = { intent ->
                lastPausedStartId = stopRequests.latestStartId ?: 0
                notificationController.showPaused(intent)
            },
            stopShell = { lease ->
                entryMutex.withLock {
                    val guard = RuntimeStopGuard(isCurrent = { serviceIntentArbiter.isCurrent(lease) })
                    val outcome = releaseActiveSession(guard)
                    if (outcome == RuntimeStopOutcome.FullyReleased && guard.isCurrent()) stopSelf()
                    if (guard.isCurrent()) outcome else RuntimeStopOutcome.Superseded
                }
            },
            discardIdleShell = { old ->
                entryMutex.withLock {
                    if (!activeSessionAttached && pauseAuthority.snapshot() == null) {
                        if (pauseAuthority.reference().generation != old.generation && lastPausedStartId > 0) {
                            stopSelfResult(lastPausedStartId)
                        }
                    }
                }
            },
        )
    }

    override fun onDestroy() {
        notificationController.close()
        pauseController.detach(this)
        runtimeEvidenceReporter.recordLifecycle(Mode.Proxy, DeviceRuntimeLifecyclePhase.Destroyed)
        destroyCleanupJob =
            teardown.enqueue {
                entryMutex.withLock {
                    releaseActiveSession(RuntimeStopGuard(isCurrent = { true }))
                }
            }
        super.onDestroy()
    }

    override fun onStartCommand(
        intent: Intent?,
        flags: Int,
        startId: Int,
    ): Int {
        super.onStartCommand(intent, flags, startId)
        stopRequests.commandDelivered(startId)
        notificationController.refresh()
        serviceScope.launch(kotlinx.coroutines.Dispatchers.IO) {
            runCatching {
                entryMutex.withLock {
                    try {
                        profileRecovery.recover()
                        if (!pauseController.handleShellStart(pauseHost, intent)) dispatchAfterRecovery(intent, startId)
                    } finally {
                        stopRequests.serviceStageEnded()
                        scheduleStopSettle()
                    }
                }
            }.onFailure { failure ->
                if (failure !is Exception || failure is kotlinx.coroutines.CancellationException) throw failure
                Logger.e(
                    tag = LogTags.SERVICE,
                ) { "Proxy recovery prerequisite failed: ${failure::class.java.simpleName}" }
                if (failure is RuntimeCleanupPendingException) {
                    serviceStateStore.emitFailed(Sender.Proxy, RuntimeCleanupIncompleteFailure)
                }
                if (activeOwnership.hasOwnership) {
                    pauseController.retainPartialCleanup(pauseHost)
                } else {
                    stopSelf(startId)
                }
            }
        }
        return START_STICKY
    }

    private suspend fun dispatchAfterRecovery(
        intent: Intent?,
        startId: Int,
    ): Int {
        val action = intent?.action
        if (action == null || action == android.net.VpnService.SERVICE_INTERFACE) {
            return dispatchStickyRecovery(startId)
        }
        return when {
            intent.hasStaleServiceCommand(serviceIntentArbiter) -> {
                if (pauseAuthority.snapshot()?.mode ==
                    Mode.Proxy.preferenceValue
                ) {
                    START_STICKY
                } else {
                    discardIdleStart(startId)
                }
            }

            action == TimedPauseController.PauseRestoreAction ||
                (isUserServiceStopAction(action) && !activeSessionAttached) -> {
                discardIdleStart(startId)
            }

            isServiceRecoveryStartAction(
                action,
            ) && intent.capturedRuntimeActivation(pauseAuthority, Mode.Proxy) == null -> {
                discardIdleStart(startId)
            }

            (action == com.poyka.ripdpi.data.status.startAction || action == transportActivationStartAction) &&
                intent.capturedRuntimeActivation(pauseAuthority, Mode.Proxy) == null -> {
                discardIdleStart(startId)
            }

            else -> {
                dispatchActiveCommand(intent, startId)
            }
        }
    }

    private suspend fun dispatchStickyRecovery(startId: Int): Int {
        if (activeSessionAttached) return START_STICKY
        val recovery =
            createStickyRecoveryCommand(
                this@RipDpiProxyService,
                pauseAuthority,
                serviceIntentArbiter,
                Mode.Proxy,
            )
        return if (recovery == null) discardIdleStart(startId) else dispatchActiveCommand(recovery, startId)
    }

    private fun discardIdleStart(startId: Int): Int {
        if (!activeSessionAttached) stopSelf(startId)
        return if (activeSessionAttached) START_STICKY else START_NOT_STICKY
    }

    private suspend fun dispatchActiveCommand(
        intent: Intent?,
        startId: Int,
    ): Int {
        ensureActiveSession()
        runtimeEvidenceReporter.recordLifecycle(Mode.Proxy, DeviceRuntimeLifecyclePhase.StartCommand)
        runtimeEvidenceReporter.runForegroundCall(
            Mode.Proxy,
            DeviceRuntimeForegroundCallKind.Initial,
            DeviceRuntimeForegroundServiceType.SpecialUse,
        ) {
            notificationController.onCommandAccepted(intent?.action)
        }
        // A null action is a START_STICKY re-delivery after a process kill (LMK /
        // memory limiter). Publish Reconnecting ONLY from a Halted baseline (a genuinely
        // fresh process): a null re-delivery to a still-Running service must not be
        // demoted to Reconnecting, since the follow-up start is rejected as
        // already-running and would never restore Running, leaving it stuck.
        // Running/Halted resolves it once the runtime settles.
        val stateStore = checkNotNull(sessionStateStore) { "Proxy service session has not been created" }
        if (intent?.action == null && stateStore.status.value.first == AppStatus.Halted) {
            stateStore.setStatus(AppStatus.Reconnecting, Mode.Proxy)
        }
        return checkNotNull(shellDelegate) { "Proxy service shell has not been created" }.onStartCommand(
            intent?.action,
            startId,
            explicitUserIntentGeneration = intent.explicitUserIntentGeneration(),
            durableReference = intent.durableAuthorityReference(),
            activation = intent.capturedRuntimeActivation(pauseAuthority, Mode.Proxy),
            stopSnapshot = intent.capturedRuntimeStop(),
        )
    }

    override fun updateNotification(
        tunnelStats: TunnelStats,
        interactive: Boolean,
    ) = notificationController.update(tunnelStats, interactive)

    override fun requestStopSelf(stopSelfStartId: Int?) {
        if (stopRequests.request(stopSelfStartId)) launchStopSettle()
    }

    override fun requestStopAfterQueuedCommands() {
        stopRequests.requestAfterQueuedCommands()
        launchStopSettle()
    }

    private fun launchStopSettle() = stopRequests.launchSettle(serviceScope, entryMutex, ::scheduleStopSettle)

    /** Called under entryMutex, so the settle queues behind every shell command of the commands handled so far. */
    private suspend fun scheduleStopSettle() =
        stopRequests.scheduleSettle(shellDelegate?.let { it::enqueueAfterQueuedCommands }) {
            coordinator?.hasRuntimeSession() == true
        }

    private fun clearSessionReferences() {
        shellDelegate = null
        coordinator = null
        sessionStateStore = null
        stateInitializer = null
        sessionComponent = null
    }

    private companion object {
        val teardown = ServiceInstanceTeardown()
    }
}
