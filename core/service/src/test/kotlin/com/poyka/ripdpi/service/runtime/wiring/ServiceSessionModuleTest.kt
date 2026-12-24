package com.poyka.ripdpi.service.runtime.wiring

import com.poyka.ripdpi.core.RipDpiProxyFactory
import com.poyka.ripdpi.core.testing.FakeXrayNativeBridge
import com.poyka.ripdpi.core.xray.RipDpiXrayRuntime
import com.poyka.ripdpi.core.xray.XrayProviderOrchestrator
import com.poyka.ripdpi.core.xray.XrayRuntimeOwner
import com.poyka.ripdpi.data.AppSettingsSerializer
import com.poyka.ripdpi.data.ServiceStateStore
import com.poyka.ripdpi.data.network.NativeNetworkSnapshotProvider
import com.poyka.ripdpi.data.network.NetworkFingerprintProvider
import com.poyka.ripdpi.data.runtime.AppCoroutineDispatchers
import com.poyka.ripdpi.data.status.Mode
import com.poyka.ripdpi.data.status.Sender
import com.poyka.ripdpi.service.packetbackend.LocalPacketBackendRuntime
import com.poyka.ripdpi.service.platform.device.ServiceClock
import com.poyka.ripdpi.service.policy.applied.AppliedRuntimeConfigurationStore
import com.poyka.ripdpi.service.policy.applied.testRuntimeAppliedReceiptConsumer
import com.poyka.ripdpi.service.protect.InMemoryVpnProtectFailureMonitor
import com.poyka.ripdpi.service.protect.VpnProtectSocketServer
import com.poyka.ripdpi.service.provider.awg.ActiveAwgRuntimeRegistry
import com.poyka.ripdpi.service.provider.awg.AmneziaWgRuntimeSupervisorFactory
import com.poyka.ripdpi.service.provider.warp.WarpRuntimeSupervisor
import com.poyka.ripdpi.service.provider.warp.WarpRuntimeSupervisorFactory
import com.poyka.ripdpi.service.provider.xray.FakeDurableXrayProfileStore
import com.poyka.ripdpi.service.provider.xray.XrayProviderDiagnosticsProbeRunner
import com.poyka.ripdpi.service.provider.xray.XrayProviderRouteBuilder
import com.poyka.ripdpi.service.provider.xray.XrayProviderSnapshotDeriver
import com.poyka.ripdpi.service.provider.xray.XrayRenderedConfigHolder
import com.poyka.ripdpi.service.provider.xray.XraySelectedProfile
import com.poyka.ripdpi.service.provider.xray.XrayTunnelStartParamsHolder
import com.poyka.ripdpi.service.relay.config.RelayRuntimeNetworkMode
import com.poyka.ripdpi.service.relay.model.TransportFailoverApplyTracker
import com.poyka.ripdpi.service.relay.supervisor.UpstreamRelaySupervisor
import com.poyka.ripdpi.service.relay.supervisor.UpstreamRelaySupervisorFactory
import com.poyka.ripdpi.service.routing.app.BindToDeviceProbeOutcome
import com.poyka.ripdpi.service.routing.app.SoBindToDeviceUidPolicyEligibility
import com.poyka.ripdpi.service.routing.attribution.FlowAppAttributionStore
import com.poyka.ripdpi.service.routing.attribution.FlowAttribution
import com.poyka.ripdpi.service.routing.attribution.FlowAttributionBridge
import com.poyka.ripdpi.service.routing.attribution.InvalidUid
import com.poyka.ripdpi.service.runtime.coordinator.ServiceRuntimeEnvironment
import com.poyka.ripdpi.service.runtime.policy.NoOpDirectPathPolicyTelemetryConsumer
import com.poyka.ripdpi.service.runtime.proxy.ProxyRuntimeSupervisor
import com.poyka.ripdpi.service.runtime.proxy.ProxyRuntimeSupervisorBundle
import com.poyka.ripdpi.service.runtime.proxy.ProxyRuntimeSupervisorFactory
import com.poyka.ripdpi.service.runtime.receipt.RuntimeConfigurationLifecycle
import com.poyka.ripdpi.service.runtime.receipt.RuntimeStartReceiptPublishers
import com.poyka.ripdpi.service.runtime.session.DefaultServiceRuntimeRegistry
import com.poyka.ripdpi.service.runtime.status.ServiceStatusReporter
import com.poyka.ripdpi.service.runtime.status.ServiceStatusReporterFactory
import com.poyka.ripdpi.service.runtime.vpn.VpnCoordinatorServices
import com.poyka.ripdpi.service.runtime.vpn.VpnServiceRuntimeDependencies
import com.poyka.ripdpi.service.runtime.vpn.VpnServiceRuntimeDnsDependencies
import com.poyka.ripdpi.service.runtime.vpn.VpnServiceRuntimeStatusDependencies
import com.poyka.ripdpi.service.runtime.vpn.XrayManagedTunnel
import com.poyka.ripdpi.service.runtime.vpn.dns.VpnResolverRefreshPlanner
import com.poyka.ripdpi.service.runtime.vpn.tunnel.VpnTunnelRuntime
import com.poyka.ripdpi.service.runtime.vpn.xray.FakeSelectionStore
import com.poyka.ripdpi.service.runtime.vpn.xray.XrayProviderSessionController
import com.poyka.ripdpi.service.session.config.RuntimeConfigurationIdentityFactory
import com.poyka.ripdpi.service.session.config.RuntimeExperimentSelection
import com.poyka.ripdpi.service.session.config.RuntimeExperimentSelectionProvider
import com.poyka.ripdpi.service.telemetry.snapshot.TelemetryFingerprintHasher
import com.poyka.ripdpi.service.testsupport.NoOpRipDpiAmneziaWgFactory
import com.poyka.ripdpi.service.testsupport.TestAmneziaWgRuntimeConfigResolver
import com.poyka.ripdpi.service.testsupport.TestAppSettingsRepository
import com.poyka.ripdpi.service.testsupport.TestConnectionPolicyResolver
import com.poyka.ripdpi.service.testsupport.TestNaiveProxyRuntimeFactory
import com.poyka.ripdpi.service.testsupport.TestNativeNetworkSnapshotProvider
import com.poyka.ripdpi.service.testsupport.TestNetworkDnsBlockedPathStore
import com.poyka.ripdpi.service.testsupport.TestNetworkDnsPathPreferenceStore
import com.poyka.ripdpi.service.testsupport.TestNetworkFingerprintProvider
import com.poyka.ripdpi.service.testsupport.TestNetworkHandoverMonitor
import com.poyka.ripdpi.service.testsupport.TestPermissionWatchdog
import com.poyka.ripdpi.service.testsupport.TestPolicyHandoverEventStore
import com.poyka.ripdpi.service.testsupport.TestProxyGroupRepository
import com.poyka.ripdpi.service.testsupport.TestProxyRuntime
import com.poyka.ripdpi.service.testsupport.TestProxyServiceHost
import com.poyka.ripdpi.service.testsupport.TestRelayCredentialStore
import com.poyka.ripdpi.service.testsupport.TestRelayProfileStore
import com.poyka.ripdpi.service.testsupport.TestRememberedNetworkPolicyStore
import com.poyka.ripdpi.service.testsupport.TestResolverOverrideStore
import com.poyka.ripdpi.service.testsupport.TestRipDpiRelayFactory
import com.poyka.ripdpi.service.testsupport.TestRipDpiWarpFactory
import com.poyka.ripdpi.service.testsupport.TestScreenStateObserver
import com.poyka.ripdpi.service.testsupport.TestSelectorRelayRuntimeProfileResolver
import com.poyka.ripdpi.service.testsupport.TestServiceStateStore
import com.poyka.ripdpi.service.testsupport.TestTelemetryFingerprintHasher
import com.poyka.ripdpi.service.testsupport.TestTun2SocksBridgeFactory
import com.poyka.ripdpi.service.testsupport.TestVpnServiceHost
import com.poyka.ripdpi.service.testsupport.TestVpnTunnelSessionProvider
import com.poyka.ripdpi.service.testsupport.TestWarpRuntimeConfigResolver
import com.poyka.ripdpi.service.testsupport.sampleFingerprint
import com.poyka.ripdpi.service.testsupport.sampleResolution
import com.poyka.ripdpi.service.testsupport.testAutolearnActivationReceiptPublisher
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

class ServiceSessionModuleTest {
    @Test
    fun proxySessionModuleUsesInjectedFactories() =
        runTest {
            val relayFactory = RecordingUpstreamRelaySupervisorFactory()
            val warpFactory = RecordingWarpRuntimeSupervisorFactory()
            val proxyFactory = RecordingProxyRuntimeSupervisorFactory()
            val statusFactory = RecordingServiceStatusReporterFactory()
            val host = TestProxyServiceHost(backgroundScope)
            val dispatchers = testDispatchers()
            val upstreamRelaySupervisor =
                ProxySupervisorModule.provideUpstreamRelaySupervisor(host, relayFactory, dispatchers)
            val warpRuntimeSupervisor =
                ProxySupervisorModule.provideWarpRuntimeSupervisor(host, warpFactory, dispatchers)
            val proxyRuntimeSupervisor =
                ProxySupervisorModule.provideProxyRuntimeSupervisor(
                    host = host,
                    factory = proxyFactory,
                    networkSnapshotProvider = TestNativeNetworkSnapshotProvider(),
                    dispatchers = dispatchers,
                )
            val statusReporter =
                ProxyServiceSessionModule.provideProxyStatusReporter(
                    stateInitializer =
                        ServiceSessionStateInitializer(TestServiceStateStore()).also {
                            it.initialize(Mode.Proxy)
                        },
                    networkFingerprintProvider = TestNetworkFingerprintProvider(sampleFingerprint()),
                    telemetryFingerprintHasher = TestTelemetryFingerprintHasher(),
                    factory = statusFactory,
                )
            val amneziaWgRuntimeSupervisor =
                ProxySupervisorModule.provideProxyAmneziaWgRuntimeSupervisor(
                    host = host,
                    factory = NoOpAmneziaWgRuntimeSupervisorFactory(),
                    dispatchers = dispatchers,
                )
            val supervisors =
                ProxyRuntimeSupervisorBundle(
                    upstreamRelaySupervisor = upstreamRelaySupervisor,
                    warpRuntimeSupervisor = warpRuntimeSupervisor,
                    amneziaWgRuntimeSupervisor = amneziaWgRuntimeSupervisor,
                    proxyRuntimeSupervisor = proxyRuntimeSupervisor,
                    ruleServerRelays = null,
                )
            val coordinator =
                ProxyServiceSessionModule.provideProxyCoordinator(
                    receipts =
                        RuntimeStartReceiptPublishers(
                            testAutolearnActivationReceiptPublisher(),
                            RuntimeConfigurationLifecycle(
                                AppliedRuntimeConfigurationStore(
                                    testRuntimeAppliedReceiptConsumer(
                                        com.poyka.ripdpi.data
                                            .testPauseAuthority(),
                                    ),
                                ),
                                RuntimeConfigurationIdentityFactory(),
                            ),
                        ),
                    selectorListeners = emptySet(),
                    host = host,
                    supervisors = supervisors,
                    statusReporter = statusReporter,
                    screenStateObserver = TestScreenStateObserver(),
                    directPathPolicyTelemetryConsumer = NoOpDirectPathPolicyTelemetryConsumer,
                    packetBackendRuntime = LocalPacketBackendRuntime,
                    environment =
                        ServiceRuntimeEnvironment(
                            connectionPolicyResolver =
                                TestConnectionPolicyResolver(sampleResolution(mode = Mode.Proxy)),
                            serviceRuntimeRegistry = DefaultServiceRuntimeRegistry(),
                            rememberedNetworkPolicyStore = TestRememberedNetworkPolicyStore(),
                            networkHandoverMonitor = TestNetworkHandoverMonitor(),
                            policyHandoverEventStore = TestPolicyHandoverEventStore(),
                            permissionWatchdog = TestPermissionWatchdog(),
                        ),
                )

            assertProxyFactoriesInvoked(proxyFactory, relayFactory, warpFactory, statusFactory, dispatchers)
            assertNotNull(coordinator)
        }

    // T1 — proxy session graph must not wire VPN-only infrastructure.
    // VpnProtectSocketServer and VpnTunnelRuntime are VPN-specific: the proxy module
    // must not declare @Provides methods for them.  We verify this structurally so
    // a future accidental addition is caught at test time without running a full DI
    // graph that requires an Android service context.
    @Test
    fun proxySessionModuleDoesNotProvideVpnProtectSocketServer() {
        val methodNames =
            listOf(ProxyServiceSessionModule::class, ProxySupervisorModule::class)
                .flatMap { it.java.declaredMethods.map { method -> method.name } }
        assertTrue(
            "ProxyServiceSessionModule must not have a provideVpnProtectSocketServer method",
            methodNames.none { it.contains("VpnProtect", ignoreCase = true) },
        )
    }

    @Test
    fun proxySessionModuleDoesNotProvideVpnTunnelRuntime() {
        val methodNames =
            listOf(ProxyServiceSessionModule::class, ProxySupervisorModule::class)
                .flatMap { it.java.declaredMethods.map { method -> method.name } }
        assertTrue(
            "ProxyServiceSessionModule must not have a provideVpnTunnelRuntime method",
            methodNames.none { it.contains("VpnTunnel", ignoreCase = true) },
        )
    }

    @Test
    fun bootstrapProxySessionModuleUsesInjectedDispatcher() =
        runTest {
            val proxyFactory = RecordingProxyRuntimeSupervisorFactory()
            val dispatchers = testDispatchers()

            val supervisor =
                BootstrapProxySessionModule.provideBootstrapProxyRuntimeSupervisor(
                    sessionScope = backgroundScope,
                    factory = proxyFactory,
                    networkSnapshotProvider = TestNativeNetworkSnapshotProvider(),
                    dispatchers = dispatchers,
                )

            assertEquals(1, proxyFactory.createCalls)
            assertSame(dispatchers.io, proxyFactory.createdDispatchers.single())
            assertNotNull(supervisor)
        }

    @Test
    @Suppress("LongMethod")
    fun vpnSessionModuleUsesInjectedFactories() =
        runTest {
            val relayFactory = RecordingUpstreamRelaySupervisorFactory()
            val warpFactory = RecordingWarpRuntimeSupervisorFactory()
            val proxyFactory = RecordingProxyRuntimeSupervisorFactory()
            val statusFactory = RecordingServiceStatusReporterFactory()
            val overrides = TestResolverOverrideStore()
            val resolver = TestConnectionPolicyResolver(sampleResolution(mode = Mode.VPN))
            val host = TestVpnServiceHost(backgroundScope)
            val dispatchers = testDispatchers()
            val runtimeDependencies = createVpnRuntimeDependencies(resolver, overrides)
            val statusDependencies = createVpnStatusDependencies(statusFactory)
            val protectSocketServer =
                VpnProtectSocketServer(
                    socketPath = "/tmp/ripdpi-test-protect.sock",
                    protectFailureMonitor = InMemoryVpnProtectFailureMonitor(),
                    fdProtector = { true },
                )
            val vpnTunnelRuntime =
                VpnServiceSessionModule.createVpnTunnelRuntime(
                    host = host,
                    dependencies = runtimeDependencies,
                    protectSocketServer = protectSocketServer,
                    packetBackendRuntime = LocalPacketBackendRuntime,
                    flowAttributionBridge = testFlowAttributionBridge(),
                )
            val encryptedDnsFailoverController =
                VpnCoordinatorModule.provideVpnEncryptedDnsFailoverController(
                    runtimeDependencies = runtimeDependencies,
                    statusDependencies = statusDependencies,
                )
            val upstreamRelaySupervisor =
                VpnSupervisorModule.provideVpnUpstreamRelaySupervisor(host, relayFactory, dispatchers)
            val warpRuntimeSupervisor =
                VpnSupervisorModule.provideVpnWarpRuntimeSupervisor(host, warpFactory, dispatchers)
            val proxyRuntimeSupervisor =
                VpnSupervisorModule.provideVpnProxyRuntimeSupervisor(
                    host = host,
                    factory = proxyFactory,
                    networkSnapshotProvider = TestNativeNetworkSnapshotProvider(),
                    dispatchers = dispatchers,
                )
            val statusReporter =
                VpnCoordinatorModule.provideVpnStatusReporter(
                    dependencies = statusDependencies,
                    stateInitializer =
                        ServiceSessionStateInitializer(statusDependencies.serviceStateStore).also {
                            it.initialize(Mode.VPN)
                        },
                )
            val vpnProtectFailureMonitor = VpnServiceSessionModule.provideVpnProtectFailureMonitor()
            val coordinator =
                VpnCoordinatorModule.provideVpnCoordinator(
                    selectorListeners = emptySet(),
                    host = host,
                    runtimeDependencies = runtimeDependencies,
                    environment =
                        ServiceRuntimeEnvironment(
                            connectionPolicyResolver = resolver,
                            serviceRuntimeRegistry = DefaultServiceRuntimeRegistry(),
                            rememberedNetworkPolicyStore = TestRememberedNetworkPolicyStore(),
                            networkHandoverMonitor = TestNetworkHandoverMonitor(),
                            policyHandoverEventStore = TestPolicyHandoverEventStore(),
                            permissionWatchdog = TestPermissionWatchdog(),
                        ),
                    vpnProtectFailureMonitor = vpnProtectFailureMonitor,
                    vpnTunnelRuntime = vpnTunnelRuntime,
                    encryptedDnsFailoverController = encryptedDnsFailoverController,
                    xrayProviderSessionController = buildTestXrayProviderSessionController(vpnTunnelRuntime),
                    services =
                        VpnCoordinatorServices(
                            supervisors =
                                ProxyRuntimeSupervisorBundle(
                                    upstreamRelaySupervisor = upstreamRelaySupervisor,
                                    warpRuntimeSupervisor = warpRuntimeSupervisor,
                                    amneziaWgRuntimeSupervisor =
                                        VpnSupervisorModule.provideVpnAmneziaWgRuntimeSupervisor(
                                            host,
                                            NoOpAmneziaWgRuntimeSupervisorFactory(),
                                            dispatchers,
                                        ),
                                    proxyRuntimeSupervisor = proxyRuntimeSupervisor,
                                    ruleServerRelays = null,
                                ),
                            configurationLifecycle =
                                RuntimeConfigurationLifecycle(
                                    AppliedRuntimeConfigurationStore(
                                        testRuntimeAppliedReceiptConsumer(
                                            com.poyka.ripdpi.data
                                                .testPauseAuthority(),
                                        ),
                                    ),
                                    RuntimeConfigurationIdentityFactory(),
                                ),
                            transportFailoverApplyTracker = TransportFailoverApplyTracker(),
                            appSettingsRepository = runtimeDependencies.appSettingsRepository,
                            screenStateObserver = TestScreenStateObserver(),
                            autolearnActivationReceiptPublisher = testAutolearnActivationReceiptPublisher(),
                            statusReporter = statusReporter,
                            directPathPolicyTelemetryConsumer = NoOpDirectPathPolicyTelemetryConsumer,
                            packetBackendRuntime = LocalPacketBackendRuntime,
                        ),
                )

            assertVpnFactoriesInvoked(proxyFactory, relayFactory, warpFactory, statusFactory, dispatchers)
            assertNotNull(coordinator)
        }

    private fun assertProxyFactoriesInvoked(
        proxyFactory: RecordingProxyRuntimeSupervisorFactory,
        relayFactory: RecordingUpstreamRelaySupervisorFactory,
        warpFactory: RecordingWarpRuntimeSupervisorFactory,
        statusFactory: RecordingServiceStatusReporterFactory,
        dispatchers: AppCoroutineDispatchers,
    ) {
        assertEquals(1, proxyFactory.createCalls)
        assertEquals(1, relayFactory.createCalls)
        assertEquals(1, warpFactory.createCalls)
        assertSame(dispatchers.io, proxyFactory.createdDispatchers.single())
        assertSame(dispatchers.io, relayFactory.createdDispatchers.single())
        assertEquals(
            RelayRuntimeNetworkMode.Proxy,
            relayFactory.networkModes.single(),
        )
        assertSame(dispatchers.io, warpFactory.createdDispatchers.single())
        assertEquals(Mode.Proxy, statusFactory.createdModes.single())
        assertEquals(Sender.Proxy, statusFactory.createdSenders.single())
    }

    private fun assertVpnFactoriesInvoked(
        proxyFactory: RecordingProxyRuntimeSupervisorFactory,
        relayFactory: RecordingUpstreamRelaySupervisorFactory,
        warpFactory: RecordingWarpRuntimeSupervisorFactory,
        statusFactory: RecordingServiceStatusReporterFactory,
        dispatchers: AppCoroutineDispatchers,
    ) {
        assertEquals(1, proxyFactory.createCalls)
        assertEquals(1, relayFactory.createCalls)
        assertEquals(1, warpFactory.createCalls)
        assertSame(dispatchers.io, proxyFactory.createdDispatchers.single())
        assertSame(dispatchers.io, relayFactory.createdDispatchers.single())
        assertEquals(
            RelayRuntimeNetworkMode.Vpn,
            relayFactory.networkModes.single(),
        )
        assertSame(dispatchers.io, warpFactory.createdDispatchers.single())
        assertEquals(Mode.VPN, statusFactory.createdModes.single())
        assertEquals(Sender.VPN, statusFactory.createdSenders.single())
    }

    private fun testDispatchers(): AppCoroutineDispatchers {
        val dispatcher = StandardTestDispatcher()
        return AppCoroutineDispatchers(
            default = dispatcher,
            io = dispatcher,
            main = dispatcher,
        )
    }

    /**
     * Build an [XrayProviderSessionController] for the coordinator-wiring test
     * using the offline test fakes (no Android Context / Keystore / gomobile).
     * The session itself is never started here — the test only asserts the
     * coordinator constructs — so a fake bridge/tunnel/stores suffice.
     */
    private fun buildTestXrayProviderSessionController(
        vpnTunnelRuntime: VpnTunnelRuntime,
    ): XrayProviderSessionController {
        val bridge = FakeXrayNativeBridge()
        val selectionStore = FakeSelectionStore()
        val profileStore = FakeDurableXrayProfileStore()
        val renderedConfigHolder = XrayRenderedConfigHolder()
        val startParamsHolder = XrayTunnelStartParamsHolder()
        val owner = XrayRuntimeOwner(bridge, kotlinx.coroutines.Dispatchers.Unconfined)
        val orchestrator =
            XrayProviderOrchestrator(
                xrayRuntimeFactory = { cfg -> RipDpiXrayRuntime(owner, cfg) },
                tunnel = XrayManagedTunnel(vpnTunnelRuntime, startParamsHolder::require),
                protectController = { true },
                renderedConfigProvider = { renderedConfigHolder.require() },
            )
        return XrayProviderSessionController(
            tunnelReady = vpnTunnelRuntime::requireReadyEvidence,
            configurationIdentities = RuntimeConfigurationIdentityFactory(),
            readSelectedProfile = {
                val selection = selectionStore.current()
                XraySelectedProfile(
                    selection,
                    if (selection.kind ==
                        com.poyka.ripdpi.data.status.VpnProviderKind.Xray
                    ) {
                        profileStore.load(selection.activeProfileId)
                    } else {
                        null
                    },
                )
            },
            routeBuilder = XrayProviderRouteBuilder(resolveEndpoint = { listOf("192.0.2.1") }),
            orchestrator = orchestrator,
            snapshotDeriver = XrayProviderSnapshotDeriver(),
            probeRunner = XrayProviderDiagnosticsProbeRunner(),
            startParamsHolder = startParamsHolder,
            runtimeOwner = owner,
            renderedConfigSink = { renderedConfigHolder.current = it },
            lastProtectFailureDetail = { null },
        )
    }

    private fun createVpnRuntimeDependencies(
        resolver: TestConnectionPolicyResolver,
        overrides: TestResolverOverrideStore,
    ): VpnServiceRuntimeDependencies =
        VpnServiceRuntimeDependencies(
            appSettingsRepository = TestAppSettingsRepository(AppSettingsSerializer.defaultValue),
            proxyGroupRepository = TestProxyGroupRepository(),
            tun2SocksBridgeFactory = TestTun2SocksBridgeFactory(),
            vpnTunnelSessionProvider = TestVpnTunnelSessionProvider(),
            resolverOverrideStore = overrides,
            dnsDependencies = createVpnDnsDependencies(resolver, overrides),
        )

    private fun createVpnDnsDependencies(
        resolver: TestConnectionPolicyResolver,
        overrides: TestResolverOverrideStore,
    ): VpnServiceRuntimeDnsDependencies =
        VpnServiceRuntimeDnsDependencies(
            networkDnsPathPreferenceStore = TestNetworkDnsPathPreferenceStore(),
            networkDnsBlockedPathStore = TestNetworkDnsBlockedPathStore(),
            resolverRefreshPlanner =
                VpnResolverRefreshPlanner(
                    connectionPolicyResolver = resolver,
                    resolverOverrideStore = overrides,
                ),
        )

    private fun createVpnStatusDependencies(
        statusFactory: RecordingServiceStatusReporterFactory,
    ): VpnServiceRuntimeStatusDependencies =
        VpnServiceRuntimeStatusDependencies(
            serviceStateStore = TestServiceStateStore(),
            networkFingerprintProvider = TestNetworkFingerprintProvider(sampleFingerprint()),
            telemetryFingerprintHasher = TestTelemetryFingerprintHasher(),
            serviceStatusReporterFactory = statusFactory,
        )

    private class RecordingUpstreamRelaySupervisorFactory :
        UpstreamRelaySupervisorFactory(
            TestRipDpiRelayFactory(),
            TestRelayProfileStore(),
            TestRelayCredentialStore(),
            TestSelectorRelayRuntimeProfileResolver(),
        ) {
        var createCalls: Int = 0
        val createdDispatchers = mutableListOf<CoroutineDispatcher>()
        val networkModes = mutableListOf<RelayRuntimeNetworkMode>()

        override fun create(
            scope: CoroutineScope,
            dispatcher: CoroutineDispatcher,
            networkMode: RelayRuntimeNetworkMode,
        ): UpstreamRelaySupervisor {
            createCalls += 1
            createdDispatchers += dispatcher
            networkModes += networkMode
            return UpstreamRelaySupervisor(
                scope = scope,
                dispatcher = dispatcher,
                relayFactory = TestRipDpiRelayFactory(),
                naiveProxyRuntimeFactory = TestNaiveProxyRuntimeFactory(),
                relayProfileStore = TestRelayProfileStore(),
                selectorRelayRuntimeProfileResolver = TestSelectorRelayRuntimeProfileResolver(),
                relayCredentialStore = TestRelayCredentialStore(),
                networkMode = networkMode,
            )
        }
    }

    private class RecordingWarpRuntimeSupervisorFactory :
        WarpRuntimeSupervisorFactory(
            TestRipDpiWarpFactory(),
            TestWarpRuntimeConfigResolver(),
        ) {
        var createCalls: Int = 0
        val createdDispatchers = mutableListOf<CoroutineDispatcher>()

        override fun create(
            scope: CoroutineScope,
            dispatcher: CoroutineDispatcher,
            networkMode: RelayRuntimeNetworkMode,
        ): WarpRuntimeSupervisor {
            createCalls += 1
            createdDispatchers += dispatcher
            return WarpRuntimeSupervisor(
                scope = scope,
                dispatcher = dispatcher,
                warpFactory = TestRipDpiWarpFactory(),
                runtimeConfigResolver = TestWarpRuntimeConfigResolver(),
                networkMode = networkMode,
            )
        }
    }

    private class RecordingProxyRuntimeSupervisorFactory : ProxyRuntimeSupervisorFactory {
        var createCalls: Int = 0
        val createdDispatchers = mutableListOf<CoroutineDispatcher>()

        override fun create(
            scope: CoroutineScope,
            dispatcher: CoroutineDispatcher,
            networkSnapshotProvider: NativeNetworkSnapshotProvider,
            appliesPendingHostAutolearnErase: Boolean,
        ): ProxyRuntimeSupervisor {
            createCalls += 1
            createdDispatchers += dispatcher
            return ProxyRuntimeSupervisor(
                scope = scope,
                dispatcher = dispatcher,
                ripDpiProxyFactory =
                    object : RipDpiProxyFactory {
                        override fun create() = TestProxyRuntime()
                    },
                networkSnapshotProvider = networkSnapshotProvider,
            )
        }
    }

    private class RecordingServiceStatusReporterFactory : ServiceStatusReporterFactory {
        val createdModes = mutableListOf<Mode>()
        val createdSenders = mutableListOf<Sender>()

        override fun create(
            mode: Mode,
            sender: Sender,
            serviceStateStore: ServiceStateStore,
            networkFingerprintProvider: NetworkFingerprintProvider,
            telemetryFingerprintHasher: TelemetryFingerprintHasher,
            clock: ServiceClock,
        ): ServiceStatusReporter {
            createdModes += mode
            createdSenders += sender
            return ServiceStatusReporter(
                mode = mode,
                sender = sender,
                serviceStateStore = serviceStateStore,
                networkFingerprintProvider = networkFingerprintProvider,
                telemetryFingerprintHasher = telemetryFingerprintHasher,
                runtimeExperimentSelectionProvider =
                    object : RuntimeExperimentSelectionProvider {
                        override fun current(): RuntimeExperimentSelection = RuntimeExperimentSelection()
                    },
                clock = clock,
            )
        }
    }
}

private fun testFlowAttributionBridge(): FlowAttributionBridge =
    FlowAttributionBridge(
        NoOpFlowAppAttributionStore,
        null,
        SoBindToDeviceUidPolicyEligibility.forTest(
            sdkInt = android.os.Build.VERSION_CODES.S,
            kernelRelease = "5.10.0-android",
            probe = { BindToDeviceProbeOutcome.Supported },
        ),
    )

/** No-op [AmneziaWgRuntimeSupervisorFactory] for module wiring tests — proxy mode never starts AWG. */
private class NoOpAmneziaWgRuntimeSupervisorFactory :
    AmneziaWgRuntimeSupervisorFactory(
        NoOpRipDpiAmneziaWgFactory(),
        TestAmneziaWgRuntimeConfigResolver(),
        ActiveAwgRuntimeRegistry(),
        { error("proxy mode never reads the AWG cohort catalog") },
    )

/** No-op [FlowAppAttributionStore] for constructing a [FlowAttributionBridge] in module wiring tests. */
internal object NoOpFlowAppAttributionStore : FlowAppAttributionStore {
    override fun noteFlow(
        protocol: Int,
        localIp: String,
        localPort: Int,
        remoteIp: String,
        remotePort: Int,
    ) = Unit

    override fun resolveFlowUidOnly(
        protocol: Int,
        localIp: String,
        localPort: Int,
        remoteIp: String,
        remotePort: Int,
    ): Int = InvalidUid

    override fun lookup(ipSetDigest: String): FlowAttribution.Attributed? = null

    override fun invalidateOnAppUpdate(
        packageName: String,
        newVersionCode: Long,
    ) = Unit

    override fun clear() = Unit
}
