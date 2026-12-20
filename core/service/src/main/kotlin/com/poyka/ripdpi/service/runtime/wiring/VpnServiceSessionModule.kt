package com.poyka.ripdpi.service.runtime.wiring

import android.net.VpnService
import com.poyka.ripdpi.core.storage.resolveGeoDatabasePaths
import com.poyka.ripdpi.core.xray.RipDpiXrayRuntime
import com.poyka.ripdpi.core.xray.XrayProviderOrchestrator
import com.poyka.ripdpi.core.xray.XrayRuntimeOwner
import com.poyka.ripdpi.pcap.PcapCaptureRuntimeController
import com.poyka.ripdpi.service.check.acceptance.RemoteDeviceRecoveryReceiptCollector
import com.poyka.ripdpi.service.packetbackend.PacketBackendRuntime
import com.poyka.ripdpi.service.protect.InMemoryVpnProtectFailureMonitor
import com.poyka.ripdpi.service.protect.VpnProtectFailureMonitor
import com.poyka.ripdpi.service.protect.VpnProtectSocketServer
import com.poyka.ripdpi.service.protect.VpnServiceXrayProtectController
import com.poyka.ripdpi.service.provider.xray.XrayRenderedConfigHolder
import com.poyka.ripdpi.service.provider.xray.XrayTunnelStartParamsHolder
import com.poyka.ripdpi.service.routing.attribution.FlowAttributionBridge
import com.poyka.ripdpi.service.runtime.session.VpnCoordinatorHost
import com.poyka.ripdpi.service.runtime.vpn.VpnServiceRuntimeDependencies
import com.poyka.ripdpi.service.runtime.vpn.XrayManagedTunnel
import com.poyka.ripdpi.service.runtime.vpn.tunnel.VpnTunnelRuntime
import com.poyka.ripdpi.service.session.ServiceSessionScope
import com.poyka.ripdpi.service.session.VpnServiceSessionComponent
import com.poyka.ripdpi.service.vpn.route.VpnRouteLifecycleReceiptStore
import com.poyka.ripdpi.service.vpn.tunnel.VpnTunnelAppliedNetworkReceiptStore
import com.poyka.ripdpi.service.vpn.tunnel.VpnTunnelRuntimeCallbacks
import com.poyka.ripdpi.service.vpn.tunnel.VpnTunnelRuntimeEnvironment
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import java.io.File
import java.util.UUID

@Module
@InstallIn(VpnServiceSessionComponent::class)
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
        dependencies: VpnServiceRuntimeDependencies,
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
        dependencies: VpnServiceRuntimeDependencies,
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
    fun provideXrayProviderOrchestrator(
        xrayRuntimeOwner: XrayRuntimeOwner,
        vpnTunnelRuntime: VpnTunnelRuntime,
        protectController: VpnServiceXrayProtectController,
        startParamsHolder: XrayTunnelStartParamsHolder,
        renderedConfigHolder: XrayRenderedConfigHolder,
    ): XrayProviderOrchestrator =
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
}

internal fun vpnProtectSocketPath(filesDir: File): String =
    File(filesDir, "vp-${UUID.randomUUID().toString().replace("-", "")}").absolutePath
