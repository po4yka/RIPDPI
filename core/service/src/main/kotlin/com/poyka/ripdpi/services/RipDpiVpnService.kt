package com.poyka.ripdpi.services

import android.app.PendingIntent
import android.content.Intent
import android.content.pm.PackageManager
import android.net.IpPrefix
import android.os.Build
import androidx.annotation.Keep
import androidx.lifecycle.lifecycleScope
import co.touchlab.kermit.Logger
import com.poyka.ripdpi.data.LogTags
import com.poyka.ripdpi.data.ServiceStateStore
import com.poyka.ripdpi.data.TunnelStats
import com.poyka.ripdpi.data.mutation.ProfileMutationCoordinator
import com.poyka.ripdpi.data.runtime.evidence.DeviceRuntimeForegroundCallKind
import com.poyka.ripdpi.data.runtime.evidence.DeviceRuntimeForegroundServiceType
import com.poyka.ripdpi.data.runtime.evidence.DeviceRuntimeLifecyclePhase
import com.poyka.ripdpi.data.status.AppStatus
import com.poyka.ripdpi.data.status.Mode
import com.poyka.ripdpi.data.status.Sender
import com.poyka.ripdpi.data.subscription.singbox.PackageRoutingRule
import com.poyka.ripdpi.proto.AppSettings
import com.poyka.ripdpi.service.check.acceptance.RemoteDeviceRecoveryReceiptCollector
import com.poyka.ripdpi.service.check.acceptance.isRecoveryReceiptStartAction
import com.poyka.ripdpi.service.dns.DirectDnsUnderlayAuthority
import com.poyka.ripdpi.service.lifecycle.alert.ConnectionNotificationTarget
import com.poyka.ripdpi.service.lifecycle.boot.RecoveryUserUnlockReceiverLifecycle
import com.poyka.ripdpi.service.lifecycle.command.RoomServiceStopProvenanceRecorder
import com.poyka.ripdpi.service.lifecycle.command.RuntimeCleanupIncompleteFailure
import com.poyka.ripdpi.service.lifecycle.command.RuntimeResumeIntentTracker
import com.poyka.ripdpi.service.lifecycle.command.RuntimeStopGuard
import com.poyka.ripdpi.service.lifecycle.command.RuntimeStopOutcome
import com.poyka.ripdpi.service.lifecycle.command.ServiceStopRequests
import com.poyka.ripdpi.service.lifecycle.command.capturedRuntimeActivation
import com.poyka.ripdpi.service.lifecycle.command.capturedRuntimeStop
import com.poyka.ripdpi.service.lifecycle.command.isAlwaysOnStart
import com.poyka.ripdpi.service.lifecycle.command.launchStartCommand
import com.poyka.ripdpi.service.lifecycle.command.runStartCommand
import com.poyka.ripdpi.service.lifecycle.controller.AcceptedUserStopRecorder
import com.poyka.ripdpi.service.lifecycle.controller.ActiveSessionOwnership
import com.poyka.ripdpi.service.lifecycle.controller.ExplicitUserStartPreparer
import com.poyka.ripdpi.service.lifecycle.controller.ServiceInstanceTeardown
import com.poyka.ripdpi.service.lifecycle.controller.ServiceIntentArbiter
import com.poyka.ripdpi.service.lifecycle.controller.ServiceShellDelegate
import com.poyka.ripdpi.service.lifecycle.controller.ShellDelegateSlot
import com.poyka.ripdpi.service.lifecycle.controller.allowsServiceStop
import com.poyka.ripdpi.service.lifecycle.controller.decodeTransportFailoverCommand
import com.poyka.ripdpi.service.lifecycle.controller.durableAuthorityReference
import com.poyka.ripdpi.service.lifecycle.controller.explicitUserIntentGeneration
import com.poyka.ripdpi.service.lifecycle.controller.hasStaleServiceCommand
import com.poyka.ripdpi.service.lifecycle.controller.isServiceRecoveryStartAction
import com.poyka.ripdpi.service.lifecycle.controller.isUserServiceStopAction
import com.poyka.ripdpi.service.lifecycle.controller.transportActivationStartAction
import com.poyka.ripdpi.service.lifecycle.controller.vpnStartGeneration
import com.poyka.ripdpi.service.packetbackend.PacketBackendRuntime
import com.poyka.ripdpi.service.platform.network.PhysicalNetworkObserver
import com.poyka.ripdpi.service.platform.supervision.RuntimeCleanupPendingException
import com.poyka.ripdpi.service.protect.ActiveProtectSocketPathProvider
import com.poyka.ripdpi.service.relay.model.TransportFailoverApplyTracker
import com.poyka.ripdpi.service.routing.app.InstalledPackagesProvider
import com.poyka.ripdpi.service.routing.app.VpnAppExclusionPolicy
import com.poyka.ripdpi.service.routing.app.VpnAppRoutingPlan
import com.poyka.ripdpi.service.routing.app.VpnDhtMitigationPolicy
import com.poyka.ripdpi.service.runtime.session.VpnCoordinatorHost
import com.poyka.ripdpi.service.runtime.session.VpnTunnelBuilder
import com.poyka.ripdpi.service.runtime.vpn.dns.vpnBuilderDnsServers
import com.poyka.ripdpi.service.runtime.wiring.VpnServiceSessionComponentBuilder
import com.poyka.ripdpi.service.session.DirectDnsUnderlayAction
import com.poyka.ripdpi.service.telemetry.evidence.AndroidRuntimeEvidenceReporter
import com.poyka.ripdpi.service.vpn.killswitch.AndroidHardKillSwitchSnapshot
import com.poyka.ripdpi.service.vpn.killswitch.AndroidHardKillSwitchStateReader
import com.poyka.ripdpi.service.vpn.killswitch.AndroidHardKillSwitchStateStore
import com.poyka.ripdpi.service.vpn.killswitch.LiveVpnLockdownReader
import com.poyka.ripdpi.service.vpn.route.VpnRouteObservationAuthority
import com.poyka.ripdpi.service.vpn.route.VpnUnderlyingNetworkBinder
import com.poyka.ripdpi.service.vpn.tunnel.LifecycleVpnService
import com.poyka.ripdpi.service.vpn.tunnel.ParcelFileDescriptorVpnTunnelSession
import com.poyka.ripdpi.service.vpn.tunnel.VpnProfileInterface
import com.poyka.ripdpi.service.vpn.tunnel.VpnTunnelNetworkParameters
import com.poyka.ripdpi.service.vpn.tunnel.VpnTunnelNetworkPolicy
import com.poyka.ripdpi.service.vpn.tunnel.VpnTunnelSession
import com.poyka.ripdpi.service.vpn.tunnel.applyTunnelRoutePlan
import com.poyka.ripdpi.service.vpn.tunnel.routePlan
import com.poyka.ripdpi.service.vpn.tunnel.vpnTunnelRoutePlan
import dagger.hilt.android.AndroidEntryPoint
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.sync.withLock
import java.util.Optional
import java.util.UUID
import javax.inject.Inject
import javax.inject.Provider

/**
 * VPN-mode foreground `VpnService` — the Android entry point for VPN mode.
 * Hosts the VPN session lifecycle, the foreground notification, underlying-
 * network binding, and `onRevoke`; runtime orchestration is delegated to
 * `VpnServiceRuntimeCoordinator`. Lifecycle-callback behavior is frozen — see
 * this module's `README.md`.
 */
@AndroidEntryPoint
class RipDpiVpnService :
    LifecycleVpnService(),
    VpnCoordinatorHost {
    @Inject
    lateinit var serviceStateStore: ServiceStateStore

    @Inject
    lateinit var vpnAppExclusionPolicy: VpnAppExclusionPolicy

    @Inject
    lateinit var installedPackagesProvider: InstalledPackagesProvider

    @Inject
    lateinit var vpnDhtMitigationPolicy: VpnDhtMitigationPolicy

    @Inject
    internal lateinit var packetBackendRuntimeProvider: Provider<PacketBackendRuntime>
    private val packetBackendRuntime get() = packetBackendRuntimeProvider.get()

    @Inject
    lateinit var hardKillSwitchStateStore: AndroidHardKillSwitchStateStore

    @Inject
    lateinit var runtimeEvidenceReporter: AndroidRuntimeEvidenceReporter

    @Inject
    internal lateinit var serviceStopProvenanceRecorder: RoomServiceStopProvenanceRecorder

    @Inject
    internal lateinit var sessionComponentBuilderProvider: Provider<VpnServiceSessionComponentBuilder>

    @Inject
    internal lateinit var activeProtectSocketPathProvider: ActiveProtectSocketPathProvider

    @Inject
    lateinit var runtimeResumeIntentTracker: RuntimeResumeIntentTracker

    @Inject
    lateinit var serviceIntentArbiter: ServiceIntentArbiter

    @Inject
    lateinit var acceptedUserStopRecorder: AcceptedUserStopRecorder

    @Inject
    lateinit var profileMutationCoordinator: ProfileMutationCoordinator

    @Inject
    lateinit var explicitUserStartPreparer: Optional<ExplicitUserStartPreparer>

    @Inject
    internal lateinit var recoveryReceiptCollector: RemoteDeviceRecoveryReceiptCollector

    @Inject
    internal lateinit var directDnsUnderlayAuthority: DirectDnsUnderlayAuthority

    @Inject
    internal lateinit var vpnRouteObservationAuthority: VpnRouteObservationAuthority

    @Inject
    internal lateinit var transportFailoverApplyTracker: TransportFailoverApplyTracker

    @Inject
    lateinit var selectorRuntimeLifecycleListenersProvider:
        Provider<Set<@JvmSuppressWildcards com.poyka.ripdpi.service.relay.selector.SelectorRuntimeLifecycleListener>>
    private val selectorRuntimeLifecycleListeners get() = selectorRuntimeLifecycleListenersProvider.get()

    @Inject lateinit var pauseController: TimedPauseController

    @Inject lateinit var pauseAuthority: com.poyka.ripdpi.data.runtime.PauseIntentAuthority

    private val activeOwnership = ActiveSessionOwnership()
    private val activeSessionAttached get() = activeOwnership.hasOwnership

    @Volatile private var lastPausedStartId = 0

    private val stopRequests = ServiceStopRequests(::stopSelfResult, ::stopSelf) { pauseAuthority.snapshot() != null }

    @Volatile
    internal var permissionRevoked = false
        private set
    private val entryMutex = kotlinx.coroutines.sync.Mutex()
    private var destroyCleanupJob: kotlinx.coroutines.Job? = null

    private lateinit var sessionLifecycle: VpnServiceSessionLifecycle
    private val shellDelegate = ShellDelegateSlot(ServiceShellDelegate::onRevoke)
    private lateinit var notificationController: ForegroundNotificationController
    private lateinit var recoveryUserUnlockReceiver: RecoveryUserUnlockReceiverLifecycle
    override val recoveryServiceInstanceId: String = UUID.randomUUID().toString()

    @Volatile
    override var activeRecoveryGeneration: String? = null
        internal set
    internal lateinit var underlyingNetworkBinder: VpnUnderlyingNetworkBinder

    @Inject
    internal lateinit var physicalNetworkObserver: PhysicalNetworkObserver
    override val serviceScope = lifecycleScope

    @Inject lateinit var liveVpnLockdownReader: LiveVpnLockdownReader

    private val runtimeCommands = RuntimeCommands()

    override fun onCreate() {
        super.onCreate()
        runtimeEvidenceReporter.recordLifecycle(Mode.VPN, DeviceRuntimeLifecyclePhase.Created)
        notificationController =
            ForegroundNotificationController(
                service = this,
                target = ConnectionNotificationTarget.Vpn,
                telemetry = { serviceStateStore.telemetry.value },
                pauseIntent = { pauseAuthority.snapshot() },
                pausedNotification = { pausedNotification(this, it, ConnectionNotificationTarget.Vpn.channelId) },
                allowsStop = { action -> AndroidHardKillSwitchStateReader.read(this).allowsServiceStop(action) },
            )
        recoveryUserUnlockReceiver =
            RecoveryUserUnlockReceiverLifecycle(
                context = this,
                generationProvider = { activeRecoveryGeneration },
                onUnlocked = recoveryReceiptCollector::recordUserUnlocked,
            )
        notificationController.registerChannel()
        serviceScope.observeConnectionFailures(serviceStateStore, Sender.VPN, notificationController)
        refreshHardKillSwitchState()
        liveVpnLockdownReader.register(this, ::refreshHardKillSwitchState)
        pauseController.attach(pauseHost)
    }

    private suspend fun ensureActiveSession() {
        if (activeOwnership.attached) return
        teardown.awaitPrevious(destroyCleanupJob)
        runCatching {
            activeOwnership.attach {
                // Drop a revoke recorded by an earlier attach that failed before its delegate existed.
                shellDelegate.discardPendingRevoke()
                activeOwnership.own("vpn_underlying_network_binder") {
                    if (::underlyingNetworkBinder.isInitialized) underlyingNetworkBinder.stop()
                }
                activeOwnership.own("vpn_route_observation") { vpnRouteObservationAuthority.stop() }
                activeOwnership.own("vpn_session_lifecycle") {
                    if (::sessionLifecycle.isInitialized) sessionLifecycle.destroy()
                }
                activeOwnership.own("vpn_shell_delegate") { shellDelegate.release()?.close() }

                underlyingNetworkBinder = VpnUnderlyingNetworkBinder(this, directDnsUnderlayAuthority)
                underlyingNetworkBinder.start()
                vpnRouteObservationAuthority.start()
                sessionLifecycle =
                    VpnServiceSessionLifecycle(
                        service = this,
                        sessionComponentBuilderProvider = sessionComponentBuilderProvider,
                        activeProtectSocketPathProvider = activeProtectSocketPathProvider,
                        runtimeResumeIntentTracker = runtimeResumeIntentTracker,
                        serviceIntentArbiter = serviceIntentArbiter,
                        acceptedUserStopRecorder = acceptedUserStopRecorder,
                        transportFailoverApplyTracker = transportFailoverApplyTracker,
                        serviceStopProvenanceRecorder = serviceStopProvenanceRecorder,
                        beforeUserStart = { guard ->
                            explicitUserStartPreparer.orElse(null)?.prepare(Mode.VPN, guard)
                        },
                        recoverProfileMutations = profileMutationCoordinator::recover,
                        awaitRecoveryUnderlay = underlyingNetworkBinder::awaitEligibleUnderlay,
                    )
                shellDelegate.install(sessionLifecycle.createShellDelegate())
                val ownedPacketBackend = packetBackendRuntime
                activeOwnership.own("vpn_packet_backend") { ownedPacketBackend.stopOnDestroy(Mode.VPN) }
                // Start the selector-runtime loops (member hot-reload + latency failover)
                // for the lifetime of the service. Each listener is idempotent.
                selectorRuntimeLifecycleListeners.forEach { listener ->
                    activeOwnership.own("vpn_selector_listener") { listener.stop(Mode.VPN) }
                    listener.start(Mode.VPN)
                }
            }
        }.onFailure { failure ->
            if (failure !is Exception) throw failure
            if (activeOwnership.hasOwnership) pauseController.retainPartialCleanup(pauseHost)
        }.getOrThrow()
    }

    /** Called only under entryMutex; native and ancillary ownership must both be released. */
    private val pauseHost by lazy {
        PausedServiceHost(
            identity = this,
            mode = Mode.VPN,
            scope = serviceScope,
            release = { intent ->
                entryMutex.withLock {
                    runtimeCommands.releaseActiveSession(
                        RuntimeStopGuard(isCurrent = { pauseAuthority.isCurrent(intent) }),
                    )
                }
            },
            resume = { intent ->
                entryMutex.withLock {
                    if (pauseAuthority.isCurrent(intent)) {
                        ensureActiveSession()
                        sessionLifecycle.startForPauseResume()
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
                    val outcome = runtimeCommands.releaseActiveSession(guard)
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
        liveVpnLockdownReader.unregister(this)
        recoveryUserUnlockReceiver.close()
        recoveryReceiptCollector.cancelServiceInstance(recoveryServiceInstanceId)
        activeRecoveryGeneration = null
        runtimeEvidenceReporter.recordLifecycle(Mode.VPN, DeviceRuntimeLifecyclePhase.Destroyed)
        pauseController.detach(this)
        destroyCleanupJob =
            teardown.enqueue {
                entryMutex.withLock {
                    if (::sessionLifecycle.isInitialized) sessionLifecycle.closeRefreshReceiver()
                    runtimeCommands.releaseActiveSession(RuntimeStopGuard(isCurrent = { true }))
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
        val startGeneration = intent.vpnStartGeneration()
        val completeStart: () -> Unit = { startGeneration?.let(serviceIntentArbiter::completeVpnStart) }
        serviceScope.launchStartCommand(Dispatchers.IO, completeIfUnstarted = completeStart) {
            runCatching {
                runStartCommand(
                    entryMutex = entryMutex,
                    consumeShellStartHandoff = runtimeCommands::consumeShellStartHandoff,
                    completeStart = completeStart,
                ) {
                    try {
                        profileMutationCoordinator.recover()
                        if (!pauseController.handleShellStart(
                                pauseHost,
                                intent,
                            )
                        ) {
                            runtimeCommands.dispatchAfterRecovery(intent, startId)
                        }
                    } finally {
                        stopRequests.serviceStageEnded()
                        runtimeCommands.scheduleStopSettle()
                    }
                }
            }.onFailure { failure ->
                if (failure !is Exception || failure is kotlinx.coroutines.CancellationException) throw failure
                co.touchlab.kermit.Logger
                    .e { "VPN recovery prerequisite failed: ${failure::class.java.simpleName}" }
                if (failure is RuntimeCleanupPendingException) {
                    // The previous instance still holds the native runtime. Say so, or Connect
                    // appears to do nothing.
                    serviceStateStore.emitFailed(Sender.VPN, RuntimeCleanupIncompleteFailure)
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

    override fun onRevoke() {
        permissionRevoked = true
        try {
            refreshHardKillSwitchState()
            if (activeSessionAttached) {
                // A revoke can land while ensureActiveSession is still building the delegate on IO.
                shellDelegate.onRevoke()
            } else {
                pauseAuthority.snapshot()?.let {
                    pauseAuthority.transition(
                        it,
                        com.poyka.ripdpi.data.runtime.state.PausePhase.Deferred,
                        com.poyka.ripdpi.data.runtime.state.PauseFailure.ConsentRequired,
                    )
                }
            }
        } finally {
            // The platform requests destruction; its retained-owner job completes pending cleanup.
            super.onRevoke()
        }
    }

    override fun updateNotification(
        tunnelStats: TunnelStats,
        interactive: Boolean,
    ) = notificationController.update(tunnelStats, interactive)

    internal fun refreshForegroundNotification() {
        runtimeEvidenceReporter.runForegroundCall(
            Mode.VPN,
            DeviceRuntimeForegroundCallKind.Refresh,
            DeviceRuntimeForegroundServiceType.SpecialUse,
        ) {
            notificationController.refresh()
        }
    }

    override fun requestStopSelf(stopSelfStartId: Int?) {
        if (stopRequests.request(stopSelfStartId)) runtimeCommands.launchStopSettle()
    }

    override fun requestStopAfterQueuedCommands() {
        stopRequests.requestAfterQueuedCommands()
        runtimeCommands.launchStopSettle()
    }

    override suspend fun resolveAppRoutingPlan(
        settings: AppSettings,
        packageRoutingRules: Collection<PackageRoutingRule>,
        installedPackages: Set<String>,
    ): VpnAppRoutingPlan =
        vpnAppExclusionPolicy.appRoutingPlan(
            ownPackage = applicationContext.packageName,
            settings = settings,
            packageRoutingRules = packageRoutingRules,
            installedPackages = installedPackages,
        )

    override fun currentInstalledPackages(): Set<String> = installedPackagesProvider.installedPackages()

    override fun observeInstalledPackages(): Flow<Set<String>> = installedPackagesProvider.observeInstalledPackages()

    override suspend fun createTunnelBuilder(
        dns: String,
        ipv6: Boolean,
        appRoutingPlan: VpnAppRoutingPlan,
        interfaceSettings: AppSettings,
        httpProxyPort: Int?,
        networkParameters: VpnTunnelNetworkParameters,
        profileInterface: VpnProfileInterface?,
    ): VpnTunnelBuilder =
        AndroidVpnTunnelBuilder(
            builder =
                runtimeCommands.createBuilder(
                    dns,
                    ipv6,
                    appRoutingPlan,
                    interfaceSettings,
                    httpProxyPort,
                    networkParameters,
                    profileInterface,
                ),
        )

    private var preparedDirectDnsUnderlayToken: Long = 0L

    @android.annotation.SuppressLint("MissingPermission")
    override fun prepareDirectDnsUnderlay(
        candidates: List<String>,
        leaseGeneration: Long?,
    ): Long {
        refreshHardKillSwitchState()
        return underlyingNetworkBinder.preparePolicy(candidates, leaseGeneration).also { token ->
            preparedDirectDnsUnderlayToken = token
        }
    }

    override fun finishDirectDnsUnderlay(
        token: Long,
        action: DirectDnsUnderlayAction,
    ): Boolean =
        when (action) {
            DirectDnsUnderlayAction.Commit -> {
                underlyingNetworkBinder.commitPreparedLease(token)
            }

            DirectDnsUnderlayAction.Abort -> {
                underlyingNetworkBinder.abortPreparedLease(token)
                false
            }

            DirectDnsUnderlayAction.FailClosed -> {
                underlyingNetworkBinder.failClosedPreparedLease(token)
                false
            }
        }

    override fun isVpnConsentRevoked(): Boolean = permissionRevoked || android.net.VpnService.prepare(this) != null

    /** Resolve bootstrap hostnames on the underlying network for the native VPN callback. */
    @Keep
    override fun resolveHost(host: String): Array<String> = underlyingNetworkBinder.resolveHost(host)

    @android.annotation.SuppressLint("MissingPermission")
    override fun currentTunnelNetworkParameters(): VpnTunnelNetworkParameters {
        val physical = physicalNetworkObserver.selectedPhysicalSnapshot()
        return VpnTunnelNetworkPolicy.parameters(physical?.links, physical?.capabilities)
    }

    internal fun refreshHardKillSwitchState(): AndroidHardKillSwitchSnapshot {
        val snapshot = AndroidHardKillSwitchStateReader.read(this)
        hardKillSwitchStateStore.update(snapshot)
        runtimeEvidenceReporter.recordVpnPolicy(snapshot)
        return snapshot
    }

    /** Native session commands retain access only to their owning service instance. */
    private inner class RuntimeCommands {
        fun launchStopSettle() = stopRequests.launchSettle(serviceScope, entryMutex, ::scheduleStopSettle)

        /** Called under entryMutex, so the settle queues behind every shell command of the commands handled so far. */
        suspend fun scheduleStopSettle() =
            stopRequests.scheduleSettle(shellDelegate.current?.let { it::enqueueAfterQueuedCommands }) {
                ::sessionLifecycle.isInitialized && sessionLifecycle.hasRuntimeSession()
            }

        suspend fun createBuilder(
            dns: String,
            ipv6: Boolean,
            appRoutingPlan: VpnAppRoutingPlan,
            interfaceSettings: AppSettings,
            httpProxyPort: Int?,
            networkParameters: VpnTunnelNetworkParameters,
            profileInterface: VpnProfileInterface?,
        ): Builder {
            val dnsServers = vpnBuilderDnsServers(dns, ipv6, profileInterface)
            Logger.v(tag = LogTags.SERVICE) { "DNS configured" }
            val builder = Builder()
            underlyingNetworkBinder.applyToBuilder(builder, preparedDirectDnsUnderlayToken)
            builder.setSession("RIPDPI")
            builder.setMtu(networkParameters.tunnelMtu)
            builder.setConfigureIntent(
                PendingIntent.getActivity(
                    this@RipDpiVpnService,
                    0,
                    packageManager.getLaunchIntentForPackage(packageName),
                    PendingIntent.FLAG_IMMUTABLE,
                ),
            )

            builder.applyTunnelRoutePlan(profileInterface?.routePlan(dns) ?: vpnTunnelRoutePlan(ipv6))

            dnsServers.forEach(builder::addDnsServer)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                builder.setMetered(networkParameters.metered)
                if (httpProxyPort != null) {
                    builder.setHttpProxy(buildHttpProxyInfo(httpProxyPort))
                }
            }

            // Android forbids mixing addAllowedApplication and addDisallowedApplication on the same
            // Builder, so the policy returns exactly one shape. The caller passes the same immutable
            // plan to this builder and the native UID guard so they cannot observe different generations.
            when (val plan = appRoutingPlan) {
                is VpnAppRoutingPlan.Disallow -> {
                    plan.packages.forEach { pkg ->
                        try {
                            builder.addDisallowedApplication(pkg)
                        } catch (_: PackageManager.NameNotFoundException) {
                            // App not installed, skip silently
                        }
                    }
                }

                is VpnAppRoutingPlan.AllowOnly -> {
                    var registered = false
                    plan.packages.forEach { pkg ->
                        try {
                            builder.addAllowedApplication(pkg)
                            registered = true
                        } catch (_: PackageManager.NameNotFoundException) {
                            // App not installed, skip silently
                        }
                    }
                    check(registered) { "No selected VPN application is installed" }
                }
            }

            applyDhtMitigation(builder, interfaceSettings)
            refreshHardKillSwitchState()
            return builder
        }

        suspend fun releaseActiveSession(guard: RuntimeStopGuard): RuntimeStopOutcome =
            when {
                !guard.isCurrent() -> {
                    RuntimeStopOutcome.Superseded
                }

                !activeSessionAttached -> {
                    RuntimeStopOutcome.FullyReleased
                }

                !activeOwnership.attached -> {
                    activeOwnership.release()
                }

                else -> {
                    val result = sessionLifecycle.releaseRetainingShell(guard)
                    if (result == RuntimeStopOutcome.FullyReleased) activeOwnership.release() else result
                }
            }.also { if (it == RuntimeStopOutcome.FullyReleased) scheduleStopSettle() }

        // Guarded by entryMutex: set when an intent reaches the shell delegate, which then owns it.
        private var shellStartHandedOff = false

        fun consumeShellStartHandoff(): Boolean = shellStartHandedOff.also { shellStartHandedOff = false }

        suspend fun dispatchAfterRecovery(
            intent: Intent?,
            startId: Int,
        ): Int {
            val action = intent?.action
            if (action == null || action == android.net.VpnService.SERVICE_INTERFACE) {
                val alwaysOnActive = Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q && isAlwaysOn
                return dispatchStickyRecovery(startId, isAlwaysOnStart(action, alwaysOnActive))
            }
            return when {
                intent.hasStaleServiceCommand(serviceIntentArbiter) -> {
                    if (pauseAuthority.snapshot()?.mode ==
                        Mode.VPN.preferenceValue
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

                isServiceRecoveryStartAction(action) &&
                    intent.capturedRuntimeActivation(pauseAuthority, Mode.VPN) == null -> {
                    discardIdleStart(startId)
                }

                (action == com.poyka.ripdpi.data.status.startAction || action == transportActivationStartAction) &&
                    intent.capturedRuntimeActivation(pauseAuthority, Mode.VPN) == null -> {
                    discardIdleStart(startId)
                }

                else -> {
                    dispatchActiveCommand(intent, startId)
                }
            }
        }

        private suspend fun dispatchStickyRecovery(
            startId: Int,
            alwaysOn: Boolean,
        ): Int {
            if (activeSessionAttached) return START_STICKY
            return if (alwaysOn && android.net.VpnService.prepare(this@RipDpiVpnService) != null) {
                discardIdleStart(startId)
            } else {
                val recovery =
                    createStickyRecoveryCommand(
                        this@RipDpiVpnService,
                        pauseAuthority,
                        serviceIntentArbiter,
                        Mode.VPN,
                        alwaysOn,
                    )
                if (recovery == null) discardIdleStart(startId) else dispatchActiveCommand(recovery, startId)
            }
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
            val startAction = intent?.action
            val recoveryGeneration =
                if (isRecoveryReceiptStartAction(startAction)) {
                    recoveryReceiptCollector.beginStart(
                        action = startAction,
                        serviceInstanceId = recoveryServiceInstanceId,
                    )
                } else {
                    null
                }
            activeRecoveryGeneration = recoveryGeneration ?: activeRecoveryGeneration
            runtimeEvidenceReporter.recordLifecycle(Mode.VPN, DeviceRuntimeLifecyclePhase.StartCommand)
            runtimeEvidenceReporter.runForegroundCall(
                Mode.VPN,
                DeviceRuntimeForegroundCallKind.Initial,
                DeviceRuntimeForegroundServiceType.SpecialUse,
            ) {
                notificationController.onCommandAccepted(startAction)
            }
            val policy = refreshHardKillSwitchState()
            if (recoveryGeneration != null) {
                val userUnlocked =
                    runCatching {
                        getSystemService(android.os.UserManager::class.java)?.isUserUnlocked
                    }.getOrNull()
                recoveryReceiptCollector.recordForegroundService(
                    generation = recoveryGeneration,
                    userUnlocked = userUnlocked,
                    policy = policy,
                )
                recoveryUserUnlockReceiver.observeIfLocked(userUnlocked)
            }
            // A null action is Android re-delivering a START_STICKY intent after the
            // process was killed (LMK / memory limiter). Publish Reconnecting ONLY from
            // a Halted baseline — i.e. a genuinely fresh process whose store re-init'd to
            // Halted. Guarding on Halted is load-bearing: a null re-delivery to a process
            // whose service is still Running must not demote it to Reconnecting (which
            // would also wipe serviceStartedAt), because the runtime start that follows
            // is then rejected as already-running and would never restore Running —
            // leaving the status stuck. Reconnecting is overwritten by Running on connect
            // or Halted if the resume fails.
            val sessionStateStore = sessionLifecycle.stateStore
            if (isServiceRecoveryStartAction(intent?.action) &&
                sessionStateStore.status.value.first == AppStatus.Halted
            ) {
                sessionStateStore.setStatus(AppStatus.Reconnecting, Mode.VPN)
            }
            val transportFailoverCommand = intent.decodeTransportFailoverCommand()
            return checkNotNull(shellDelegate.current) { "VPN shell delegate is not attached" }
                .onStartCommand(
                    action = intent?.action,
                    startId = startId,
                    transportFailoverRequestId = transportFailoverCommand.requestId,
                    transportFailoverTarget = transportFailoverCommand.target,
                    explicitUserIntentGeneration = intent.explicitUserIntentGeneration(),
                    durableReference = intent.durableAuthorityReference(),
                    activation = intent.capturedRuntimeActivation(pauseAuthority, Mode.VPN),
                    stopSnapshot = intent.capturedRuntimeStop(),
                    vpnStartGeneration = intent.vpnStartGeneration(),
                ).also { shellStartHandedOff = true }
        }

        fun applyDhtMitigation(
            builder: Builder,
            settings: AppSettings,
        ) {
            val supportsRouteExclusion = Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU
            val plan =
                vpnDhtMitigationPolicy.buildPlan(
                    settings = settings,
                    supportsRouteExclusion = supportsRouteExclusion,
                )

            if (supportsRouteExclusion) {
                plan.excludedRoutes.forEach { route ->
                    runCatching {
                        builder.excludeRoute(
                            IpPrefix(java.net.InetAddress.getByName(route.address), route.prefixLength),
                        )
                    }.onFailure { error ->
                        Logger.w(error, tag = LogTags.SERVICE) {
                            "Failed to exclude DHT trigger route ${route.address}/${route.prefixLength}"
                        }
                    }
                }
            }

            plan.warningMessage?.let { warning ->
                Logger.w(tag = LogTags.SERVICE) { warning }
            }
        }
    }

    private class AndroidVpnTunnelBuilder(
        private val builder: Builder,
    ) : VpnTunnelBuilder {
        override fun establish(): VpnTunnelSession? = builder.establish()?.let(::ParcelFileDescriptorVpnTunnelSession)
    }

    companion object {
        internal val teardown = ServiceInstanceTeardown()

        /** Loopback hosts/addresses excluded from the advertised HTTP proxy. */
        internal val httpProxyExclusionList: List<String> = listOf("localhost", "127.0.0.1", "::1")

        /**
         * Builds the [android.net.ProxyInfo] to advertise via
         * [android.net.VpnService.Builder.setHttpProxy] on Android Q+.
         * Extracted for unit-testability (no [android.net.VpnService] context needed).
         */
        @androidx.annotation.RequiresApi(android.os.Build.VERSION_CODES.Q)
        internal fun buildHttpProxyInfo(port: Int): android.net.ProxyInfo =
            android.net.ProxyInfo.buildDirectProxy("127.0.0.1", port, httpProxyExclusionList)
    }
}
