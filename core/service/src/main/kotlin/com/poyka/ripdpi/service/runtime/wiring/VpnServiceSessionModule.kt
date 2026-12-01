package com.poyka.ripdpi.service.runtime.wiring

import android.net.VpnService
import com.poyka.ripdpi.core.storage.resolveGeoDatabasePaths
import com.poyka.ripdpi.core.xray.RipDpiXrayRuntime
import com.poyka.ripdpi.core.xray.XrayProviderOrchestrator
import com.poyka.ripdpi.core.xray.XrayRuntimeOwner
import com.poyka.ripdpi.data.mutation.ProfileMutationCoordinator
import com.poyka.ripdpi.data.profile.xray.DurableXrayProfileStore
import com.poyka.ripdpi.data.profile.xray.VpnProviderKind
import com.poyka.ripdpi.data.profile.xray.XrayProviderProbeCoordinator
import com.poyka.ripdpi.data.profile.xray.XrayProviderSelectionStore
import com.poyka.ripdpi.data.runtime.AppCoroutineDispatchers
import com.poyka.ripdpi.data.status.Mode
import com.poyka.ripdpi.data.status.Sender
import com.poyka.ripdpi.data.xray.XrayConfigRenderer
import com.poyka.ripdpi.pcap.PcapCaptureRuntimeController
import com.poyka.ripdpi.service.check.acceptance.RemoteDeviceRecoveryReceiptCollector
import com.poyka.ripdpi.service.lifecycle.permission.PermissionWatchdog
import com.poyka.ripdpi.service.packetbackend.PacketBackendRuntime
import com.poyka.ripdpi.service.protect.InMemoryVpnProtectFailureMonitor
import com.poyka.ripdpi.service.protect.VpnProtectFailureMonitor
import com.poyka.ripdpi.service.protect.VpnProtectSocketServer
import com.poyka.ripdpi.service.protect.VpnServiceXrayProtectController
import com.poyka.ripdpi.service.provider.awg.AmneziaWgRuntimeSupervisor
import com.poyka.ripdpi.service.provider.awg.AmneziaWgRuntimeSupervisorFactory
import com.poyka.ripdpi.service.provider.warp.WarpRuntimeSupervisor
import com.poyka.ripdpi.service.provider.warp.WarpRuntimeSupervisorFactory
import com.poyka.ripdpi.service.provider.xray.XrayProviderDiagnosticsProbeRunner
import com.poyka.ripdpi.service.provider.xray.XrayProviderRouteBuilder
import com.poyka.ripdpi.service.provider.xray.XrayProviderSnapshotDeriver
import com.poyka.ripdpi.service.provider.xray.XrayRenderedConfigHolder
import com.poyka.ripdpi.service.provider.xray.XraySelectedProfile
import com.poyka.ripdpi.service.provider.xray.XrayTunnelStartParamsHolder
import com.poyka.ripdpi.service.relay.config.RelayRuntimeNetworkMode
import com.poyka.ripdpi.service.relay.model.TransportFailoverApplyTracker
import com.poyka.ripdpi.service.relay.selector.SelectorRuntimeLifecycleListener
import com.poyka.ripdpi.service.relay.supervisor.InitialRelayRacePolicy
import com.poyka.ripdpi.service.relay.supervisor.UpstreamRelaySupervisor
import com.poyka.ripdpi.service.relay.supervisor.UpstreamRelaySupervisorFactory
import com.poyka.ripdpi.service.routing.attribution.FlowAttributionBridge
import com.poyka.ripdpi.service.runtime.policy.DirectPathPolicyTelemetryConsumer
import com.poyka.ripdpi.service.runtime.proxy.ProxyRuntimeSupervisor
import com.poyka.ripdpi.service.runtime.proxy.ProxyRuntimeSupervisorFactory
import com.poyka.ripdpi.service.runtime.receipt.AutolearnActivationReceiptPublisher
import com.poyka.ripdpi.service.runtime.receipt.RuntimeConfigurationLifecycle
import com.poyka.ripdpi.service.runtime.session.VpnCoordinatorHost
import com.poyka.ripdpi.service.runtime.status.ServiceStatusReporter
import com.poyka.ripdpi.service.runtime.vpn.VpnServiceRuntimeCoordinator
import com.poyka.ripdpi.service.runtime.vpn.VpnServiceRuntimeRuntimeDependencies
import com.poyka.ripdpi.service.runtime.vpn.VpnServiceRuntimeStatusDependencies
import com.poyka.ripdpi.service.runtime.vpn.XrayManagedTunnel
import com.poyka.ripdpi.service.runtime.vpn.tunnel.VpnTunnelRuntime
import com.poyka.ripdpi.service.runtime.vpn.xray.XrayProviderSessionController
import com.poyka.ripdpi.service.session.ServiceSessionScope
import com.poyka.ripdpi.service.session.VpnServiceSessionComponent
import com.poyka.ripdpi.service.session.config.RuntimeConfigurationIdentityFactory
import com.poyka.ripdpi.service.vpn.dns.VpnEncryptedDnsFailoverController
import com.poyka.ripdpi.service.vpn.route.VpnRouteLifecycleReceiptStore
import com.poyka.ripdpi.service.vpn.tunnel.VpnTunnelAppliedNetworkReceiptStore
import com.poyka.ripdpi.service.vpn.tunnel.VpnTunnelRuntimeCallbacks
import com.poyka.ripdpi.service.vpn.tunnel.VpnTunnelRuntimeEnvironment
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import kotlinx.coroutines.async
import kotlinx.coroutines.withTimeoutOrNull
import java.io.File
import java.util.Optional
import java.util.UUID

internal data class VpnCoordinatorServices(
    val upstreamRelaySupervisor: UpstreamRelaySupervisor,
    val warpRuntimeSupervisor: WarpRuntimeSupervisor,
    val amneziaWgRuntimeSupervisor: AmneziaWgRuntimeSupervisor,
    val proxyRuntimeSupervisor: ProxyRuntimeSupervisor,
    val autolearnActivationReceiptPublisher: AutolearnActivationReceiptPublisher,
    val statusReporter: ServiceStatusReporter,
    val directPathPolicyTelemetryConsumer: DirectPathPolicyTelemetryConsumer,
    val packetBackendRuntime: PacketBackendRuntime,
    val xrayProviderSessionController: XrayProviderSessionController,
)

@Module
@InstallIn(VpnServiceSessionComponent::class)
@Suppress("TooManyFunctions")
internal object VpnServiceSessionModule {
    @Provides
    @ServiceSessionScope
    fun provideVpnProtectFailureMonitor(): VpnProtectFailureMonitor = InMemoryVpnProtectFailureMonitor()

    @Provides
    @ServiceSessionScope
    fun provideVpnProtectSocketServer(
        vpnService: VpnService,
        protectFailureMonitor: VpnProtectFailureMonitor,
    ): VpnProtectSocketServer =
        VpnProtectSocketServer(
            vpnService = vpnService,
            socketPath = vpnProtectSocketPath(vpnService.filesDir),
            protectFailureMonitor = protectFailureMonitor,
        )

    @Provides
    @ServiceSessionScope
    fun provideVpnTunnelRuntime(
        vpnService: VpnService,
        host: VpnCoordinatorHost,
        dependencies: VpnServiceRuntimeRuntimeDependencies,
        protectSocketServer: VpnProtectSocketServer,
        packetBackendRuntime: PacketBackendRuntime,
        flowAttributionBridge: FlowAttributionBridge,
        recoveryReceiptCollector: RemoteDeviceRecoveryReceiptCollector,
        appliedNetworkReceiptStore: VpnTunnelAppliedNetworkReceiptStore,
        routeLifecycleReceiptStore: VpnRouteLifecycleReceiptStore,
        pcapCaptureRuntimeController: PcapCaptureRuntimeController,
    ): VpnTunnelRuntime =
        createVpnTunnelRuntime(
            host = host,
            dependencies = dependencies,
            protectSocketServer = protectSocketServer,
            packetBackendRuntime = packetBackendRuntime,
            flowAttributionBridge = flowAttributionBridge,
            recoveryReceiptCollector = recoveryReceiptCollector,
            appliedNetworkReceiptStore = appliedNetworkReceiptStore,
            routeLifecycleReceiptStore = routeLifecycleReceiptStore,
            pcapCaptureRuntimeController = pcapCaptureRuntimeController,
            ownPackageName = vpnService.packageName,
            recoveryServiceInstanceId = host.recoveryServiceInstanceId,
            recoveryGenerationProvider = { host.activeRecoveryGeneration },
            geositeDbPath = resolveGeoDatabasePaths(vpnService).geositeDbPath,
            proxySocketDirectory = vpnService.filesDir,
        )

    internal fun createVpnTunnelRuntime(
        host: VpnCoordinatorHost,
        dependencies: VpnServiceRuntimeRuntimeDependencies,
        protectSocketServer: VpnProtectSocketServer,
        packetBackendRuntime: PacketBackendRuntime,
        flowAttributionBridge: FlowAttributionBridge,
        recoveryReceiptCollector: RemoteDeviceRecoveryReceiptCollector? = null,
        recoveryServiceInstanceId: String? = null,
        recoveryGenerationProvider: () -> String? = { null },
        geositeDbPath: String? = null,
        appliedNetworkReceiptStore: VpnTunnelAppliedNetworkReceiptStore = VpnTunnelAppliedNetworkReceiptStore(),
        routeLifecycleReceiptStore: VpnRouteLifecycleReceiptStore = VpnRouteLifecycleReceiptStore(),
        pcapCaptureRuntimeController: PcapCaptureRuntimeController? = null,
        ownPackageName: String? = null,
        proxySocketDirectory: File? = null,
    ): VpnTunnelRuntime =
        VpnTunnelRuntime(
            vpnHost = host,
            appSettingsRepository = dependencies.appSettingsRepository,
            proxyGroupRepository = dependencies.proxyGroupRepository,
            tun2SocksBridgeFactory = dependencies.tun2SocksBridgeFactory,
            vpnTunnelSessionProvider = dependencies.vpnTunnelSessionProvider,
            environment =
                VpnTunnelRuntimeEnvironment(
                    protectPath = protectSocketServer.socketPath,
                    // Jail the TUN egress strategy loader to the app's absolute lua dir
                    // instead of "." — both the protect socket and the lua dir live
                    // directly under <filesDir>, so derive it from the socket's parent
                    // ("lua" mirrors LuaAssetManager's target directory name).
                    luaScriptBaseDir = File(File(protectSocketServer.socketPath).parentFile, "lua").absolutePath,
                    packetBackendSocketPathProvider = { packetBackendRuntime.socketPath },
                    geositeDbPath = geositeDbPath,
                    proxySocketDirectory = proxySocketDirectory,
                ),
            flowAttributionBridge = flowAttributionBridge,
            appliedNetworkReceiptStore = appliedNetworkReceiptStore,
            routeLifecycleReceiptStore = routeLifecycleReceiptStore,
            pcapCaptureRuntimeController = pcapCaptureRuntimeController,
            ownPackageName = ownPackageName,
            callbacks =
                VpnTunnelRuntimeCallbacks(
                    onTunnelReady = {
                        if (recoveryServiceInstanceId != null) {
                            recoveryGenerationProvider()?.let { generation ->
                                recoveryReceiptCollector?.recordTunReady(generation)
                            }
                        }
                    },
                    onTunnelTelemetry = { telemetry ->
                        if (recoveryServiceInstanceId != null) {
                            recoveryGenerationProvider()?.let { generation ->
                                recoveryReceiptCollector?.recordTunnelTelemetry(generation, telemetry)
                            }
                        }
                    },
                ),
        )

    @Provides
    @ServiceSessionScope
    fun provideVpnEncryptedDnsFailoverController(
        runtimeDependencies: VpnServiceRuntimeRuntimeDependencies,
        statusDependencies: VpnServiceRuntimeStatusDependencies,
    ): VpnEncryptedDnsFailoverController =
        VpnEncryptedDnsFailoverController(
            resolverOverrideStore = runtimeDependencies.resolverOverrideStore,
            networkDnsPathPreferenceStore = runtimeDependencies.dnsDependencies.networkDnsPathPreferenceStore,
            networkDnsBlockedPathStore = runtimeDependencies.dnsDependencies.networkDnsBlockedPathStore,
            networkFingerprintProvider = statusDependencies.networkFingerprintProvider,
        )

    @Provides
    @ServiceSessionScope
    fun provideVpnUpstreamRelaySupervisor(
        host: VpnCoordinatorHost,
        factory: UpstreamRelaySupervisorFactory,
        dispatchers: AppCoroutineDispatchers,
    ): UpstreamRelaySupervisor =
        factory.create(
            scope = host.serviceScope,
            dispatcher = dispatchers.io,
            networkMode = RelayRuntimeNetworkMode.Vpn,
        )

    @Provides
    @ServiceSessionScope
    fun provideVpnWarpRuntimeSupervisor(
        host: VpnCoordinatorHost,
        factory: WarpRuntimeSupervisorFactory,
        dispatchers: AppCoroutineDispatchers,
    ): WarpRuntimeSupervisor =
        factory.create(
            scope = host.serviceScope,
            dispatcher = dispatchers.io,
            networkMode = RelayRuntimeNetworkMode.Vpn,
        )

    @Provides
    @ServiceSessionScope
    fun provideVpnAmneziaWgRuntimeSupervisor(
        host: VpnCoordinatorHost,
        factory: AmneziaWgRuntimeSupervisorFactory,
        dispatchers: AppCoroutineDispatchers,
    ): AmneziaWgRuntimeSupervisor =
        factory.create(
            scope = host.serviceScope,
            dispatcher = dispatchers.io,
            resolveWsEndpoint = { hostname ->
                val lookup = host.serviceScope.async(dispatchers.io) { host.resolveHost(hostname).toList() }
                try {
                    withTimeoutOrNull(AwgBootstrapTimeoutMillis) { lookup.await() }
                        ?: error("AmneziaWG WS underlay bootstrap timed out")
                } finally {
                    lookup.cancel()
                }
            },
        )

    @Provides
    @ServiceSessionScope
    fun provideVpnProxyRuntimeSupervisor(
        host: VpnCoordinatorHost,
        factory: ProxyRuntimeSupervisorFactory,
        dependencies: VpnServiceRuntimeRuntimeDependencies,
        dispatchers: AppCoroutineDispatchers,
    ): ProxyRuntimeSupervisor =
        factory.create(
            scope = host.serviceScope,
            dispatcher = dispatchers.io,
            networkSnapshotProvider = dependencies.networkSnapshotProvider,
            appliesPendingHostAutolearnErase = true,
        )

    @Provides
    @ServiceSessionScope
    fun provideVpnStatusReporter(
        dependencies: VpnServiceRuntimeStatusDependencies,
        stateInitializer: ServiceSessionStateInitializer,
    ): ServiceStatusReporter =
        dependencies.serviceStatusReporterFactory.create(
            mode = Mode.VPN,
            sender = Sender.VPN,
            serviceStateStore = stateInitializer.requireInitialized(),
            networkFingerprintProvider = dependencies.networkFingerprintProvider,
            telemetryFingerprintHasher = dependencies.telemetryFingerprintHasher,
        )

    @Provides
    @ServiceSessionScope
    fun provideXrayTunnelStartParamsHolder(): XrayTunnelStartParamsHolder = XrayTunnelStartParamsHolder()

    @Provides
    @ServiceSessionScope
    fun provideXrayRenderedConfigHolder(): XrayRenderedConfigHolder = XrayRenderedConfigHolder()

    @Provides
    @ServiceSessionScope
    fun provideVpnServiceXrayProtectController(
        vpnService: VpnService,
        protectFailureMonitor: VpnProtectFailureMonitor,
    ): VpnServiceXrayProtectController =
        VpnServiceXrayProtectController(
            // Direct-JNI protect: wrap VpnService.protect(int) directly (the
            // libXray DialerController.protectFd transport), reporting denials
            // through the SAME monitor the native ProtectSocketFdProtector uses.
            // See .claude/rules/vpnservice-protect-invariant.md.
            fdProtector = vpnService::protect,
            protectFailureMonitor = protectFailureMonitor,
        )

    @Provides
    @ServiceSessionScope
    fun provideXrayProviderSessionController(
        configurationIdentities: RuntimeConfigurationIdentityFactory,
        profileMutations: ProfileMutationCoordinator,
        host: VpnCoordinatorHost,
        selectionStore: XrayProviderSelectionStore,
        profileStore: DurableXrayProfileStore,
        xrayRuntimeOwner: XrayRuntimeOwner,
        vpnTunnelRuntime: VpnTunnelRuntime,
        protectController: VpnServiceXrayProtectController,
        startParamsHolder: XrayTunnelStartParamsHolder,
        renderedConfigHolder: XrayRenderedConfigHolder,
        probeCoordinator: XrayProviderProbeCoordinator,
    ): XrayProviderSessionController {
        val orchestrator =
            XrayProviderOrchestrator(
                xrayRuntimeFactory = { cfg -> RipDpiXrayRuntime(xrayRuntimeOwner, cfg) },
                tunnel =
                    XrayManagedTunnel(
                        vpnTunnelRuntime = vpnTunnelRuntime,
                        startParamsProvider = startParamsHolder::require,
                    ),
                protectController = protectController,
                // Synchronous provider reads the secret-bearing config the
                // controller staged just before start; cleared right after.
                renderedConfigProvider = { renderedConfigHolder.require() },
            )
        val controller =
            XrayProviderSessionController(
                tunnelReady = vpnTunnelRuntime::requireReadyEvidence,
                configurationIdentities = configurationIdentities,
                readSelectedProfile = {
                    profileMutations.readRecovered {
                        val selection = selectionStore.current()
                        XraySelectedProfile(
                            selection,
                            if (selection.kind ==
                                VpnProviderKind.Xray
                            ) {
                                profileStore.load(selection.activeProfileId)
                            } else {
                                null
                            },
                        )
                    }
                },
                routeBuilder =
                    XrayProviderRouteBuilder(
                        resolveEndpoint = { hostname ->
                            kotlinx.coroutines.withTimeoutOrNull(XrayBootstrapTimeoutMillis) {
                                xrayRuntimeOwner
                                    .resolveEndpoint {
                                        host.resolveHost(hostname).toList()
                                    }.await()
                            } ?: error("Xray relay bootstrap timed out")
                        },
                        renderer = XrayConfigRenderer(),
                    ),
                orchestrator = orchestrator,
                snapshotDeriver = XrayProviderSnapshotDeriver(),
                probeRunner = XrayProviderDiagnosticsProbeRunner(),
                startParamsHolder = startParamsHolder,
                runtimeOwner = xrayRuntimeOwner,
                renderedConfigSink = { config ->
                    renderedConfigHolder.current = config
                    if (config != null) {
                        protectController.clearLastFailure()
                    }
                },
                lastProtectFailureDetail = { protectController.lastFailureDetail },
                probeCoordinator = probeCoordinator,
            )
        protectController.providerGenerationProvider = controller::currentGenerationIfActive
        return controller
    }

    @Provides
    @ServiceSessionScope
    fun provideVpnCoordinatorServices(
        upstreamRelaySupervisor: UpstreamRelaySupervisor,
        warpRuntimeSupervisor: WarpRuntimeSupervisor,
        amneziaWgRuntimeSupervisor: AmneziaWgRuntimeSupervisor,
        proxyRuntimeSupervisor: ProxyRuntimeSupervisor,
        autolearnActivationReceiptPublisher: AutolearnActivationReceiptPublisher,
        statusReporter: ServiceStatusReporter,
        directPathPolicyTelemetryConsumer: DirectPathPolicyTelemetryConsumer,
        packetBackendRuntime: PacketBackendRuntime,
        xrayProviderSessionController: XrayProviderSessionController,
    ): VpnCoordinatorServices =
        VpnCoordinatorServices(
            upstreamRelaySupervisor,
            warpRuntimeSupervisor,
            amneziaWgRuntimeSupervisor,
            proxyRuntimeSupervisor,
            autolearnActivationReceiptPublisher,
            statusReporter,
            directPathPolicyTelemetryConsumer,
            packetBackendRuntime,
            xrayProviderSessionController,
        )

    @Provides
    @ServiceSessionScope
    fun provideVpnCoordinator(
        configurationLifecycle: RuntimeConfigurationLifecycle,
        selectorListeners: Set<@JvmSuppressWildcards SelectorRuntimeLifecycleListener>,
        host: VpnCoordinatorHost,
        runtimeDependencies: VpnServiceRuntimeRuntimeDependencies,
        permissionWatchdog: PermissionWatchdog,
        vpnProtectFailureMonitor: VpnProtectFailureMonitor,
        vpnTunnelRuntime: VpnTunnelRuntime,
        encryptedDnsFailoverController: VpnEncryptedDnsFailoverController,
        transportFailoverApplyTracker: TransportFailoverApplyTracker,
        services: VpnCoordinatorServices,
        initialRelayRacePolicy: Optional<InitialRelayRacePolicy> = Optional.empty(),
    ): VpnServiceRuntimeCoordinator =
        VpnServiceRuntimeCoordinator(
            selectorListeners = selectorListeners,
            vpnHost = host,
            connectionPolicyResolver = runtimeDependencies.connectionPolicyResolver,
            resolverOverrideStore = runtimeDependencies.resolverOverrideStore,
            serviceRuntimeRegistry = runtimeDependencies.serviceRuntimeRegistry,
            rememberedNetworkPolicyStore = runtimeDependencies.rememberedNetworkPolicyStore,
            networkHandoverMonitor = runtimeDependencies.networkHandoverMonitor,
            policyHandoverEventStore = runtimeDependencies.policyHandoverEventStore,
            permissionWatchdog = permissionWatchdog,
            vpnProtectFailureMonitor = vpnProtectFailureMonitor,
            vpnTunnelRuntime = vpnTunnelRuntime,
            resolverRefreshPlanner = runtimeDependencies.dnsDependencies.resolverRefreshPlanner,
            encryptedDnsFailoverController = encryptedDnsFailoverController,
            upstreamRelaySupervisor = services.upstreamRelaySupervisor,
            warpRuntimeSupervisor = services.warpRuntimeSupervisor,
            amneziaWgRuntimeSupervisor = services.amneziaWgRuntimeSupervisor,
            proxyRuntimeSupervisor = services.proxyRuntimeSupervisor,
            autolearnActivationReceiptPublisher = services.autolearnActivationReceiptPublisher,
            statusReporter = services.statusReporter,
            appSettingsRepository = runtimeDependencies.appSettingsRepository,
            configurationLifecycle = configurationLifecycle,
            transportFailoverApplyTracker = transportFailoverApplyTracker,
            screenStateObserver = runtimeDependencies.screenStateObserver,
            directPathPolicyTelemetryConsumer = services.directPathPolicyTelemetryConsumer,
            packetBackendRuntime = services.packetBackendRuntime,
            xrayProviderSessionController = services.xrayProviderSessionController,
            initialRelayRacePolicy = initialRelayRacePolicy.orElse(null),
        )
}

private const val XrayBootstrapTimeoutMillis = 5_000L

internal fun vpnProtectSocketPath(filesDir: File): String =
    File(filesDir, "vp-${UUID.randomUUID().toString().replace("-", "")}").absolutePath

private const val AwgBootstrapTimeoutMillis = 10_000L
