package com.poyka.ripdpi.service.runtime.vpn

import com.poyka.ripdpi.core.ProxyForwardingEvidence
import com.poyka.ripdpi.core.ProxyRuntimeConfig
import com.poyka.ripdpi.core.ResolvedRipDpiRelayConfig
import com.poyka.ripdpi.core.RipDpiHostAutolearnConfig
import com.poyka.ripdpi.core.RipDpiProtocolConfig
import com.poyka.ripdpi.core.RipDpiProxyCmdPreferences
import com.poyka.ripdpi.core.RipDpiProxyFactory
import com.poyka.ripdpi.core.RipDpiProxyUIPreferences
import com.poyka.ripdpi.core.RipDpiRelayConfig
import com.poyka.ripdpi.core.RipDpiWarpConfig
import com.poyka.ripdpi.core.TunForwardingEvidence
import com.poyka.ripdpi.core.XrayProtectController
import com.poyka.ripdpi.core.decodeRipDpiProxyUiPreferences
import com.poyka.ripdpi.core.relayConfigOrNull
import com.poyka.ripdpi.core.routing.DestinationRoutingAction
import com.poyka.ripdpi.core.routing.DestinationRoutingPolicy
import com.poyka.ripdpi.core.testing.FakeXrayNativeBridge
import com.poyka.ripdpi.core.xray.RipDpiXrayRuntime
import com.poyka.ripdpi.core.xray.XrayProviderOrchestrator
import com.poyka.ripdpi.core.xray.XrayRuntimeOwner
import com.poyka.ripdpi.data.AppSettingsSerializer
import com.poyka.ripdpi.data.NativeRuntimeSnapshot
import com.poyka.ripdpi.data.NetworkHandoverStates
import com.poyka.ripdpi.data.RelayKindHysteria2
import com.poyka.ripdpi.data.RelayKindVlessReality
import com.poyka.ripdpi.data.ServiceEvent
import com.poyka.ripdpi.data.dns.DnsModeEncrypted
import com.poyka.ripdpi.data.dns.DnsModePlainUdp
import com.poyka.ripdpi.data.dns.DnsProviderGoogle
import com.poyka.ripdpi.data.dns.EncryptedDnsProtocolDoh
import com.poyka.ripdpi.data.dns.activeDnsSettings
import com.poyka.ripdpi.data.network.LocalNetworkPermission
import com.poyka.ripdpi.data.profile.xray.XrayProviderSelectionRecord
import com.poyka.ripdpi.data.rules.OutboundTag
import com.poyka.ripdpi.data.rules.RuleEntity
import com.poyka.ripdpi.data.runtime.state.RuntimeConfigurationApplication
import com.poyka.ripdpi.data.status.AppStatus
import com.poyka.ripdpi.data.status.FailureReason
import com.poyka.ripdpi.data.status.Mode
import com.poyka.ripdpi.data.status.RuntimeTelemetryState
import com.poyka.ripdpi.data.status.Sender
import com.poyka.ripdpi.data.status.VpnProviderKind
import com.poyka.ripdpi.data.status.setBlocksTrafficOnEngineFailure
import com.poyka.ripdpi.data.warp.WarpRouteModeRules
import com.poyka.ripdpi.data.xray.XrayProfile
import com.poyka.ripdpi.service.lifecycle.command.TestRuntimeCommandSource
import com.poyka.ripdpi.service.lifecycle.permission.PermissionChangeEvent
import com.poyka.ripdpi.service.packetbackend.LocalPacketBackendRuntime
import com.poyka.ripdpi.service.platform.network.NetworkHandoverEvent
import com.poyka.ripdpi.service.platform.supervision.RuntimeCleanupPendingException
import com.poyka.ripdpi.service.policy.ConnectionPolicyResolution
import com.poyka.ripdpi.service.policy.applied.AppliedRuntimeConfigurationStore
import com.poyka.ripdpi.service.policy.applied.testRuntimeAppliedReceiptConsumer
import com.poyka.ripdpi.service.protect.VpnProtectFailureEvent
import com.poyka.ripdpi.service.provider.awg.ActiveAwgRuntimeRegistry
import com.poyka.ripdpi.service.provider.awg.AmneziaWgRuntimeSupervisor
import com.poyka.ripdpi.service.provider.warp.WarpRuntimeSupervisor
import com.poyka.ripdpi.service.provider.xray.FakeDurableXrayProfileStore
import com.poyka.ripdpi.service.provider.xray.XrayProviderDiagnosticsProbeRunner
import com.poyka.ripdpi.service.provider.xray.XrayProviderRouteBuilder
import com.poyka.ripdpi.service.provider.xray.XrayProviderSnapshotDeriver
import com.poyka.ripdpi.service.provider.xray.XraySelectedProfile
import com.poyka.ripdpi.service.provider.xray.XrayTunnelStartParamsHolder
import com.poyka.ripdpi.service.relay.model.TransportFailoverApplyOutcome
import com.poyka.ripdpi.service.relay.model.TransportFailoverApplyTracker
import com.poyka.ripdpi.service.relay.model.TransportFailoverTarget
import com.poyka.ripdpi.service.relay.model.TransportKindAmneziaWg
import com.poyka.ripdpi.service.relay.supervisor.RelayActiveProbe
import com.poyka.ripdpi.service.relay.supervisor.RelayActiveProbeResult
import com.poyka.ripdpi.service.relay.supervisor.UpstreamRelaySupervisor
import com.poyka.ripdpi.service.routing.app.VpnAppRoutingPlan
import com.poyka.ripdpi.service.routing.destination.DestinationRoutingPolicyCompileResult
import com.poyka.ripdpi.service.routing.destination.DestinationRoutingPolicyCompiler
import com.poyka.ripdpi.service.runtime.coordinator.ServiceRuntimeEnvironment
import com.poyka.ripdpi.service.runtime.coordinator.StartedServiceModel
import com.poyka.ripdpi.service.runtime.policy.NoOpDirectPathPolicyTelemetryConsumer
import com.poyka.ripdpi.service.runtime.proxy.ProxyRuntimeSupervisor
import com.poyka.ripdpi.service.runtime.proxy.ProxyRuntimeSupervisorBundle
import com.poyka.ripdpi.service.runtime.receipt.AutolearnActivationReceipt
import com.poyka.ripdpi.service.runtime.receipt.AutolearnActivationRecorder
import com.poyka.ripdpi.service.runtime.receipt.RuntimeConfigurationLifecycle
import com.poyka.ripdpi.service.runtime.session.DefaultServiceRuntimeRegistry
import com.poyka.ripdpi.service.runtime.session.RuntimePolicyReloadIntent
import com.poyka.ripdpi.service.runtime.session.ServiceRuntimeRegistry
import com.poyka.ripdpi.service.runtime.session.VpnRuntimeSession
import com.poyka.ripdpi.service.runtime.status.ServiceStatusReporter
import com.poyka.ripdpi.service.runtime.vpn.dns.VpnResolverRefreshPlanner
import com.poyka.ripdpi.service.runtime.vpn.tunnel.VpnTunnelRuntime
import com.poyka.ripdpi.service.runtime.vpn.xray.FakeSelectionStore
import com.poyka.ripdpi.service.runtime.vpn.xray.XrayProviderSessionController
import com.poyka.ripdpi.service.session.config.RuntimeConfigurationIdentityFactory
import com.poyka.ripdpi.service.session.config.RuntimeExperimentSelection
import com.poyka.ripdpi.service.session.config.RuntimeExperimentSelectionProvider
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
import com.poyka.ripdpi.service.testsupport.TestRelayCredentialStore
import com.poyka.ripdpi.service.testsupport.TestRelayProfileStore
import com.poyka.ripdpi.service.testsupport.TestRelayRuntime
import com.poyka.ripdpi.service.testsupport.TestRememberedNetworkPolicyStore
import com.poyka.ripdpi.service.testsupport.TestResolverOverrideStore
import com.poyka.ripdpi.service.testsupport.TestRipDpiProxyFactory
import com.poyka.ripdpi.service.testsupport.TestRipDpiRelayFactory
import com.poyka.ripdpi.service.testsupport.TestRipDpiWarpFactory
import com.poyka.ripdpi.service.testsupport.TestScreenStateObserver
import com.poyka.ripdpi.service.testsupport.TestSelectorRelayRuntimeProfileResolver
import com.poyka.ripdpi.service.testsupport.TestServiceClock
import com.poyka.ripdpi.service.testsupport.TestServiceStateStore
import com.poyka.ripdpi.service.testsupport.TestTelemetryFingerprintHasher
import com.poyka.ripdpi.service.testsupport.TestTun2SocksBridge
import com.poyka.ripdpi.service.testsupport.TestTun2SocksBridgeFactory
import com.poyka.ripdpi.service.testsupport.TestUpstreamRelayRuntimeConfigResolver
import com.poyka.ripdpi.service.testsupport.TestVpnProtectFailureMonitor
import com.poyka.ripdpi.service.testsupport.TestVpnServiceHost
import com.poyka.ripdpi.service.testsupport.TestVpnTunnelSession
import com.poyka.ripdpi.service.testsupport.TestVpnTunnelSessionProvider
import com.poyka.ripdpi.service.testsupport.TestWarpRuntime
import com.poyka.ripdpi.service.testsupport.TestWarpRuntimeConfigResolver
import com.poyka.ripdpi.service.testsupport.sampleFingerprint
import com.poyka.ripdpi.service.testsupport.sampleResolution
import com.poyka.ripdpi.service.testsupport.sampleResolvedRelayConfig
import com.poyka.ripdpi.service.testsupport.testAutolearnActivationReceiptPublisher
import com.poyka.ripdpi.service.vpn.dns.VpnEncryptedDnsFailoverController
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.IOException

@OptIn(ExperimentalCoroutinesApi::class)
@Suppress("detekt.LargeClass")
class VpnServiceRuntimeCoordinatorTest {
    internal data class Env(
        val commands: TestRuntimeCommandSource,
        val coordinator: VpnServiceRuntimeCoordinator,
        val store: TestServiceStateStore,
        val host: TestVpnServiceHost,
        val factory: TestRipDpiProxyFactory,
        val relayFactory: TestRipDpiRelayFactory,
        val warpFactory: TestRipDpiWarpFactory,
        val bridgeFactory: TestTun2SocksBridgeFactory,
        val tunnelProvider: TestVpnTunnelSessionProvider,
        val runtimeRegistry: ServiceRuntimeRegistry,
        val resolver: TestConnectionPolicyResolver,
        val handoverMonitor: TestNetworkHandoverMonitor,
        val handoverEvents: TestPolicyHandoverEventStore,
        val permissionWatchdog: TestPermissionWatchdog,
        val vpnProtectFailureMonitor: TestVpnProtectFailureMonitor,
        val resolverOverrides: TestResolverOverrideStore,
        val preferredPaths: TestNetworkDnsPathPreferenceStore,
        val transportFailoverApplyTracker: TransportFailoverApplyTracker,
        val events: MutableList<String>,
        val autolearnReceipts: List<AutolearnActivationReceipt>,
        val configurations: AppliedRuntimeConfigurationStore,
    ) {
        suspend fun startCaptured() =
            commands.start(store.status.value.first == AppStatus.Running && runtimeRegistry.current(Mode.VPN) != null) {
                coordinator.start()
            }
    }

    @Test
    fun successfulStartRunsProxyBeforeTunnel() =
        runTest {
            val env = newEnv()

            env.startCaptured()
            runCurrent()

            assertEquals(
                "statusHistory=${env.store.statusHistory}; events=${env.events}; failures=${env.store.eventHistory}",
                AppStatus.Running to Mode.VPN,
                env.store.status.value,
            )
            assertNotNull(env.runtimeRegistry.current(Mode.VPN))
            assertTrue(env.configurations.applications.value[Mode.VPN] is RuntimeConfigurationApplication.Applied)
            assertEquals(listOf("proxy:start", "vpn:establish", "tunnel:start"), env.events.take(3))
            assertEquals(1, env.host.underlyingNetworkSyncs)
            assertEquals("running", env.store.telemetry.value.proxyTelemetry.state)
            assertEquals(RuntimeTelemetryState.Snapshot, env.store.telemetry.value.proxyTelemetryStatus.state)
            assertEquals(1, env.autolearnReceipts.size)
        }

    @Test
    fun establishedTunStaysFailClosedUntilNativeForwardingIsReady() =
        runTest {
            val nativeReady = CompletableDeferred<Unit>()
            val env = newEnv().also { it.bridgeFactory.bridge.beforeStart = { nativeReady.await() } }

            val startup = backgroundScope.launch { env.startCaptured() }
            runCurrent()

            assertEquals(listOf("proxy:start", "vpn:establish", "tunnel:start"), env.events.take(3))
            assertEquals(AppStatus.Halted to Mode.VPN, env.store.status.value)
            assertFalse(env.tunnelProvider.session.closed)
            assertNull(env.runtimeRegistry.current(Mode.VPN))
            assertFalse(startup.isCompleted)

            nativeReady.complete(Unit)
            runCurrent()

            assertTrue(startup.isCompleted)
            assertEquals(AppStatus.Running to Mode.VPN, env.store.status.value)
            assertNotNull(env.runtimeRegistry.current(Mode.VPN))
        }

    @Test
    fun nativeReadinessTimeoutNeverPublishesRunningAndKeepsTunUntilFailedCleanup() =
        runTest {
            val nativeReady = CompletableDeferred<Unit>()
            val env =
                newEnv().also {
                    it.bridgeFactory.bridge.beforeStart = { nativeReady.await() }
                    it.tunnelProvider.session.beforeClose = {
                        assertTrue(
                            "Failed must be published before a timed-out blocking TUN is released",
                            it.store.eventHistory.lastOrNull() is ServiceEvent.Failed,
                        )
                    }
                }

            val startup = backgroundScope.launch { env.startCaptured() }
            runCurrent()

            assertFalse(env.tunnelProvider.session.closed)
            assertFalse(startup.isCompleted)
            assertTrue(env.store.statusHistory.none { it.first == AppStatus.Running })

            advanceTimeBy(6_001)
            runCurrent()

            assertTrue(startup.isCompleted)
            assertEquals(AppStatus.Halted to Mode.VPN, env.store.status.value)
            assertTrue(env.store.statusHistory.none { it.first == AppStatus.Running })
            assertTrue(env.store.eventHistory.any { it is ServiceEvent.Failed })
            assertTrue(env.tunnelProvider.session.closed)
            assertNull(env.runtimeRegistry.current(Mode.VPN))
        }

    @Test
    fun successfulStartRunsWarpBeforeProxyBeforeTunnelWhenWarpRoutingEnabled() =
        runTest {
            val env =
                newEnv(
                    resolutions =
                        listOf(
                            sampleResolution(
                                mode = Mode.VPN,
                                proxyPreferences =
                                    RipDpiProxyUIPreferences(
                                        warp =
                                            RipDpiWarpConfig(
                                                enabled = true,
                                                routeMode = WarpRouteModeRules,
                                                routeHosts = "example.com",
                                            ),
                                    ),
                            ),
                        ),
                )

            env.startCaptured()
            runCurrent()

            assertEquals(listOf("warp:start", "proxy:start", "vpn:establish", "tunnel:start"), env.events.take(4))
            assertEquals(1, env.warpFactory.runtimes.size)
        }

    @Test
    fun relayExitStopsVpnServiceWhenSettingIsStop() =
        runTest {
            val resolution = relayResolution()
            val settings = TestAppSettingsRepository(resolution.settings)
            val env = newEnv(resolutions = listOf(resolution), appSettingsRepository = settings)

            env.startCaptured()
            runCurrent()
            // The setting is read when the engine dies, not when the VPN starts.
            settings.update { setBlocksTrafficOnEngineFailure(false) }
            env.relayFactory.lastRuntime.complete(17)
            repeat(3) { runCurrent() }

            assertEquals(AppStatus.Halted to Mode.VPN, env.store.status.value)
            assertNull(env.runtimeRegistry.current(Mode.VPN))
            assertTrue(env.store.eventHistory.any { it is ServiceEvent.Failed })
            assertTrue(env.tunnelProvider.session.closed)
            assertEquals(1, env.factory.lastRuntime.stopCount)
            assertEquals(1, env.bridgeFactory.bridge.stopCount)
        }

    @Test
    fun relayExitDefersServiceStopBehindQueuedCommandsWhenSettingIsStop() =
        runTest {
            val resolution = relayResolution()
            val env = newEnv(resolutions = listOf(resolution), appSettingsRepository = stopOnEngineFailure(resolution))

            env.startCaptured()
            runCurrent()
            env.relayFactory.lastRuntime.complete(17)
            repeat(3) { runCurrent() }

            assertNull(env.runtimeRegistry.current(Mode.VPN))
            assertEquals(emptyList<Int?>(), env.host.stopRequests)
            assertEquals(1, env.host.stopsAfterQueuedCommands)
        }

    @Test
    fun discardedCommandBehindRefusedStopKeepsRetainedEngineFailureBarrier() =
        runTest {
            val resolution = relayResolution()
            val env = newEnv(resolutions = listOf(resolution))
            val android = StartedServiceModel()
            android.deliverAndHandle(1)
            env.startCaptured()
            runCurrent()
            // An earlier stop was refused by a newer command, so a settle is due.
            android.deliverAndHandle(2)
            android.requests.request(1)

            env.relayFactory.lastRuntime.complete(17)
            repeat(3) { runCurrent() }
            android.deliverAndHandle(3)
            android.settle { env.coordinator.hasRuntimeSession() }

            assertFalse(android.stopped)
            assertNull(android.requests.settleStartId())
            assertNotNull(env.runtimeRegistry.current(Mode.VPN))
            assertFalse(env.tunnelProvider.session.closed)
            assertEquals(emptyList<Int?>(), env.host.stopRequests)
            assertEquals(0, env.host.stopsAfterQueuedCommands)
        }

    @Test
    fun unexpectedZeroProxyExitHonorsEngineFailurePolicy() =
        runTest {
            for (block in listOf(true, false)) {
                val resolution = plainDnsResolution()
                val env =
                    newEnv(
                        resolutions = listOf(resolution),
                        appSettingsRepository =
                            if (block) {
                                TestAppSettingsRepository(resolution.settings)
                            } else {
                                stopOnEngineFailure(resolution)
                            },
                    )

                env.startCaptured()
                runCurrent()
                env.factory.lastRuntime.complete(0)
                runCurrent()

                assertEngineExitPolicy(env, block, FailureReason.NativeError("Proxy exited with code 0"))
            }
        }

    @Test
    fun xrayListenerExitHonorsEngineFailurePolicy() =
        runTest {
            for (block in listOf(true, false)) {
                val selectionStore = FakeSelectionStore()
                val profileStore = FakeDurableXrayProfileStore()
                selectionStore.set(XrayProviderSelectionRecord.of(VpnProviderKind.Xray, "default"))
                profileStore.save("default", xrayProfile())
                val xrayBridge = FakeXrayNativeBridge()
                val resolution = plainDnsResolution()
                val env =
                    newEnv(
                        resolutions = listOf(resolution),
                        appSettingsRepository =
                            if (block) {
                                TestAppSettingsRepository(resolution.settings)
                            } else {
                                stopOnEngineFailure(resolution)
                            },
                        xrayProviderSessionControllerFactory = { tunnel, dispatcher ->
                            buildXrayProviderSessionController(
                                tunnel,
                                xrayBridge,
                                selectionStore,
                                profileStore,
                                dispatcher,
                            )
                        },
                    )

                env.startCaptured()
                runCurrent()
                if (block) {
                    val bridge = env.bridgeFactory.bridge
                    bridge.beforeStop = {
                        if (bridge.stopCount == 1) throw IOException("TUN forwarding shutdown failed")
                    }
                }
                xrayBridge.readyAfterPolls = Int.MAX_VALUE
                advanceTimeBy(5_000L)
                runCurrent()

                assertEngineExitPolicy(
                    env,
                    block,
                    FailureReason.NativeError("Xray engine or local listener exited unexpectedly"),
                    expectedBridgeStops = if (block) 2 else 1,
                )
            }
        }

    private fun assertEngineExitPolicy(
        env: Env,
        block: Boolean,
        reason: FailureReason,
        expectedBridgeStops: Int = 1,
    ) {
        assertEquals((if (block) AppStatus.Blocked else AppStatus.Halted) to Mode.VPN, env.store.status.value)
        assertEquals(
            reason,
            env.store.eventHistory
                .filterIsInstance<ServiceEvent.Failed>()
                .lastOrNull()
                ?.reason,
        )
        assertEquals(block, env.runtimeRegistry.current(Mode.VPN) != null)
        assertEquals(!block, env.tunnelProvider.session.closed)
        assertEquals(expectedBridgeStops, env.bridgeFactory.bridge.stopCount)
    }

    @Test
    fun relayExitKeepsTunAsBarrierUntilExplicitStopByDefault() =
        runTest {
            val resolution = relayResolution()
            val env = newEnv(resolutions = listOf(resolution, resolution))

            env.startCaptured()
            runCurrent()
            val barrierSession = env.tunnelProvider.session
            env.relayFactory.lastRuntime.complete(17)
            repeat(3) { runCurrent() }

            assertEquals(AppStatus.Blocked to Mode.VPN, env.store.status.value)
            assertEquals(
                FailureReason.NativeError("Relay exited with code 17"),
                env.store.eventHistory
                    .filterIsInstance<ServiceEvent.Failed>()
                    .last()
                    .reason,
            )
            assertNotNull(env.runtimeRegistry.current(Mode.VPN))
            assertFalse(barrierSession.closed)
            assertEquals(1, env.bridgeFactory.bridge.stopCount)
            assertEquals(1, env.factory.lastRuntime.stopCount)

            env.coordinator.stop()
            runCurrent()

            assertTrue(barrierSession.closed)
            assertNull(env.runtimeRegistry.current(Mode.VPN))

            env.startCaptured()
            runCurrent()

            assertEquals(AppStatus.Running to Mode.VPN, env.store.status.value)
            assertNotNull(env.runtimeRegistry.current(Mode.VPN))
        }

    @Test
    fun secondEngineFailureKeepsTheRetainedBarrierAndFirstReason() =
        runTest {
            val resolution = relayResolution()
            val env =
                newEnv(
                    resolutions = listOf(resolution),
                    // The proxy dies with a crash code while the barrier stops it: a second engine failure.
                    runtimeFactory = { events -> TestProxyRuntime(events).apply { beforeStop = { complete(9) } } },
                )

            env.startCaptured()
            runCurrent()
            val barrierSession = env.tunnelProvider.session
            env.relayFactory.lastRuntime.complete(17)
            repeat(5) { runCurrent() }

            assertEquals(AppStatus.Blocked to Mode.VPN, env.store.status.value)
            assertNotNull(env.runtimeRegistry.current(Mode.VPN))
            assertFalse(barrierSession.closed)
            assertEquals(
                FailureReason.NativeError("Relay exited with code 17"),
                env.store.eventHistory
                    .filterIsInstance<ServiceEvent.Failed>()
                    .last()
                    .reason,
            )
        }

    @Test
    fun tunnelExitKeepsTunAsBarrierUntilExplicitStopByDefault() =
        runTest {
            val env = newEnv(resolutions = listOf(plainDnsResolution()))

            env.startCaptured()
            runCurrent()
            env.bridgeFactory.bridge.telemetry =
                NativeRuntimeSnapshot(
                    source = "tunnel",
                    state = "idle",
                    health = "healthy",
                    lastError = "tunnel process exited",
                )
            advanceTimeBy(1_000L)
            repeat(3) { runCurrent() }

            assertEquals(AppStatus.Blocked to Mode.VPN, env.store.status.value)
            assertEquals(
                FailureReason.NativeError("tunnel process exited"),
                env.store.eventHistory
                    .filterIsInstance<ServiceEvent.Failed>()
                    .last()
                    .reason,
            )
            assertNotNull(env.runtimeRegistry.current(Mode.VPN))
            assertFalse(env.tunnelProvider.session.closed)
            assertEquals(1, env.bridgeFactory.bridge.stopCount)

            env.coordinator.stop()
            runCurrent()

            assertTrue(env.tunnelProvider.session.closed)
            assertNull(env.runtimeRegistry.current(Mode.VPN))
        }

    private fun stopOnEngineFailure(resolution: ConnectionPolicyResolution) =
        TestAppSettingsRepository(
            resolution.settings
                .toBuilder()
                .setBlocksTrafficOnEngineFailure(false)
                .build(),
        )

    @Test
    fun commandLineStartIsRefusedWhileWarpIsEnabled() =
        runTest {
            val settings =
                AppSettingsSerializer.defaultValue
                    .toBuilder()
                    .setWarpEnabled(true)
                    .build()
            val preferences = RipDpiProxyCmdPreferences("--port 1081")
            val env =
                newEnv(
                    resolutions =
                        listOf(
                            sampleResolution(mode = Mode.VPN, settings = settings, proxyPreferences = preferences),
                        ),
                )

            env.startCaptured()
            runCurrent()

            assertEquals(AppStatus.Halted to Mode.VPN, env.store.status.value)
            assertTrue(
                (env.store.eventHistory.single() as ServiceEvent.Failed).reason is FailureReason.RelayConfigRejected,
            )
            assertFalse(env.events.contains("vpn:establish"))
            assertTrue(env.factory.runtimes.isEmpty())
        }

    @Test
    fun unreachableRelayFailsStartWithoutPublishingRunning() =
        runTest {
            val env =
                newEnv(
                    resolutions = listOf(relayResolution()),
                    relayActiveProbe = RelayActiveProbe { _, _, _ -> failingRelayProbe },
                )

            env.startCaptured()
            repeat(3) { runCurrent() }

            assertEquals(AppStatus.Halted to Mode.VPN, env.store.status.value)
            assertTrue(env.store.statusHistory.none { it.first == AppStatus.Running })
            assertEquals(
                FailureReason.InitialTransportSelectionFailed("Relay server could not be reached"),
                (env.store.eventHistory.single() as ServiceEvent.Failed).reason,
            )
            assertFalse(env.events.contains("vpn:establish"))
            assertEquals(1, env.relayFactory.lastRuntime.stopCount)
            assertNull(env.runtimeRegistry.current(Mode.VPN))
        }

    @Test
    fun reachableRelayPublishesRunningOnlyAfterTheProbePasses() =
        runTest {
            val probeResult = CompletableDeferred<RelayActiveProbeResult>()
            val env =
                newEnv(
                    resolutions = listOf(relayResolution()),
                    relayActiveProbe = RelayActiveProbe { _, _, _ -> probeResult.await() },
                )

            val startup = backgroundScope.launch { env.startCaptured() }
            runCurrent()

            assertFalse(env.events.contains("vpn:establish"))
            assertTrue(env.store.statusHistory.none { it.first == AppStatus.Running })

            probeResult.complete(passingRelayProbe)
            repeat(3) { runCurrent() }

            assertTrue(startup.isCompleted)
            assertEquals(AppStatus.Running to Mode.VPN, env.store.status.value)
            assertNotNull(env.runtimeRegistry.current(Mode.VPN))
        }

    @Test
    fun stopDuringRelayProbeCancelsStartAndStopsRelay() =
        runTest {
            val env =
                newEnv(
                    resolutions = listOf(relayResolution()),
                    relayActiveProbe = RelayActiveProbe { _, _, _ -> kotlinx.coroutines.awaitCancellation() },
                )

            val startup = backgroundScope.launch { env.startCaptured() }
            runCurrent()
            // A user stop cancels the accepted start command, then stops the coordinator.
            startup.cancel()
            runCurrent()
            env.coordinator.stop()
            repeat(3) { runCurrent() }

            assertTrue(startup.isCompleted)
            assertEquals(AppStatus.Halted to Mode.VPN, env.store.status.value)
            assertTrue(env.store.statusHistory.none { it.first == AppStatus.Running })
            assertFalse(env.events.contains("vpn:establish"))
            assertEquals(1, env.relayFactory.lastRuntime.stopCount)
            assertNull(env.runtimeRegistry.current(Mode.VPN))
        }

    @Test
    fun handoverRestartDoesNotProbeTheRelayAgain() =
        runTest {
            val initialFingerprint = sampleFingerprint()
            var probes = 0
            val env =
                newEnv(
                    fingerprint = initialFingerprint,
                    resolutions =
                        listOf(
                            relayResolution(policySignature = "initial"),
                            relayResolution(policySignature = "handover"),
                        ),
                    relayActiveProbe =
                        RelayActiveProbe { _, _, _ -> if (probes++ == 0) passingRelayProbe else failingRelayProbe },
                )

            env.startCaptured()
            runCurrent()
            env.handoverMonitor.emit(
                NetworkHandoverEvent(
                    previousFingerprint = initialFingerprint,
                    currentFingerprint = sampleFingerprint(dnsServers = listOf("8.8.4.4")),
                    classification = "transport_switch",
                    occurredAt = 2_000L,
                ),
            )
            repeat(3) { runCurrent() }

            assertEquals(2, env.bridgeFactory.bridge.startedConfigs.size)
            assertEquals(AppStatus.Running to Mode.VPN, env.store.status.value)
            assertTrue(env.store.eventHistory.none { it is ServiceEvent.Failed })
        }

    private fun relayResolution(policySignature: String = "policy-signature") =
        sampleResolution(
            mode = Mode.VPN,
            policySignature = policySignature,
            proxyPreferences =
                RipDpiProxyUIPreferences(
                    protocols = RipDpiProtocolConfig(udpAssociateEnabled = false),
                    relay =
                        RipDpiRelayConfig(
                            enabled = true,
                            kind = RelayKindVlessReality,
                            profileId = "relay-profile",
                        ),
                ),
        )

    @Test
    fun stopStopsTunnelBeforeProxy() =
        runTest {
            val env = newEnv()

            env.startCaptured()
            runCurrent()
            env.coordinator.stop()
            runCurrent()

            assertEquals(AppStatus.Halted to Mode.VPN, env.store.status.value)
            assertTrue(env.events.containsAll(listOf("tunnel:stop", "vpn:session-close", "proxy:stop")))
            assertEquals("tunnel:stop", env.events[3])
        }

    @Test
    fun tunnelStartFailureEmitsFailureAndStopsProxy() =
        runTest {
            val env =
                newEnv().also {
                    it.bridgeFactory.bridge.startFailure = IllegalStateException("boom")
                    it.tunnelProvider.session.beforeClose = {
                        assertTrue(
                            "Failed must be published before the blocking TUN is released",
                            it.store.eventHistory.lastOrNull() is ServiceEvent.Failed,
                        )
                    }
                }

            env.startCaptured()
            runCurrent()

            assertEquals(AppStatus.Halted to Mode.VPN, env.store.status.value)
            assertTrue(env.store.eventHistory.single() is ServiceEvent.Failed)
            assertEquals(1, env.factory.lastRuntime.stopCount)
            assertTrue(env.tunnelProvider.session.closed)
        }

    @Test
    fun stopClearsRuntimeAndTunnelSession() =
        runTest {
            val env = newEnv()

            env.startCaptured()
            runCurrent()
            env.coordinator.stop()
            runCurrent()

            assertEquals(AppStatus.Halted to Mode.VPN, env.store.status.value)
            assertNull(env.runtimeRegistry.current(Mode.VPN))
            assertTrue(env.tunnelProvider.session.closed)
        }

    @Test
    fun resolverRefreshRestartsOnlyTunnelWhenDnsSignatureChanges() =
        runTest {
            val env = newEnv()

            env.startCaptured()
            runCurrent()

            val updatedSettings =
                AppSettingsSerializer.defaultValue
                    .toBuilder()
                    .setDnsMode(DnsModePlainUdp)
                    .setDnsIp("8.8.8.8")
                    .build()
            env.resolver.enqueue(
                sampleResolution(
                    mode = Mode.VPN,
                    settings = updatedSettings,
                    activeDns = updatedSettings.activeDnsSettings(),
                ),
            )

            advanceTimeBy(1_000L)
            repeat(3) { runCurrent() }

            assertEquals(1, env.factory.runtimes.size)
            assertEquals(1, env.bridgeFactory.bridge.stopCount)
            assertEquals("8.8.8.8", env.tunnelProvider.lastDns)
        }

    @Test
    fun vpnTunnelUsesTelemetryResolvedProxyEndpointInsteadOfPersistedProxyPort() =
        runTest {
            val settings =
                AppSettingsSerializer.defaultValue
                    .toBuilder()
                    .setProxyPort(4545)
                    .build()
            val env =
                newEnv(
                    resolutions = listOf(sampleResolution(mode = Mode.VPN, settings = settings)),
                    runtimeFactory = { events ->
                        TestProxyRuntime(events).apply {
                            telemetry = telemetry.copy(listenerAddress = "127.0.0.1:18443")
                        }
                    },
                )

            env.startCaptured()
            runCurrent()

            assertEquals(
                18443,
                env.bridgeFactory.bridge.startedConfig
                    ?.socks5Port,
            )
            assertEquals(
                "127.0.0.1",
                env.bridgeFactory.bridge.startedConfig
                    ?.socks5Address,
            )
            assertNotEquals(
                4545,
                env.bridgeFactory.bridge.startedConfig
                    ?.socks5Port,
            )
        }

    @Test
    fun handoverRestartRotatesProxyCredentialsAndEndpoint() =
        runTest {
            val initialFingerprint = sampleFingerprint()
            val newFingerprint = sampleFingerprint(dnsServers = listOf("8.8.4.4"))
            var runtimeCount = 0
            val env =
                newEnv(
                    fingerprint = initialFingerprint,
                    resolutions =
                        listOf(
                            sampleResolution(mode = Mode.VPN, policySignature = "initial"),
                            sampleResolution(mode = Mode.VPN, policySignature = "handover"),
                        ),
                    runtimeFactory = { events ->
                        runtimeCount += 1
                        TestProxyRuntime(events).apply {
                            telemetry = telemetry.copy(listenerAddress = "127.0.0.1:${18080 + runtimeCount}")
                        }
                    },
                )

            env.startCaptured()
            runCurrent()

            env.handoverMonitor.emit(
                NetworkHandoverEvent(
                    previousFingerprint = initialFingerprint,
                    currentFingerprint = newFingerprint,
                    classification = "transport_switch",
                    occurredAt = 2_000L,
                ),
            )
            repeat(3) { runCurrent() }

            assertEquals(2, env.factory.runtimes.size)
            assertEquals(2, env.bridgeFactory.bridge.startedConfigs.size)
            assertNotEquals(
                env.factory.runtimes[0]
                    .lastPreferences
                    ?.localAuthToken,
                env.factory.runtimes[1]
                    .lastPreferences
                    ?.localAuthToken,
            )
            assertNotEquals(
                env.bridgeFactory.bridge.startedConfigs[0]
                    .password,
                env.bridgeFactory.bridge.startedConfigs[1]
                    .password,
            )
            assertNotEquals(
                env.bridgeFactory.bridge.startedConfigs[0]
                    .socks5Port,
                env.bridgeFactory.bridge.startedConfigs[1]
                    .socks5Port,
            )
            val replacementEstablishedAt = env.events.lastIndexOf("vpn:establish")
            val oldTunnelRetiredAt = env.events.lastIndexOf("tunnel:stop")
            assertTrue(
                "handover must establish the replacement TUN before retiring the old carrier-bound runtime",
                replacementEstablishedAt in 1..<oldTunnelRetiredAt,
            )
            assertEquals(2, env.host.underlyingNetworkSyncs)
            assertEquals(listOf(1L, 2L), env.autolearnReceipts.map { it.generation })
        }

    @Test
    fun transportFailoverRecomposesBehindTunWithoutStoppingVpnService() =
        runTest {
            val target = TransportFailoverTarget(RelayKindHysteria2, "transport-failover")
            val env =
                newEnv(
                    resolutions =
                        listOf(
                            sampleResolution(mode = Mode.VPN, policySignature = "initial"),
                            sampleResolution(
                                mode = Mode.VPN,
                                policySignature = "transport-failover",
                                proxyPreferences =
                                    RipDpiProxyUIPreferences(
                                        relay =
                                            RipDpiRelayConfig(
                                                enabled = true,
                                                kind = target.transportKind,
                                                profileId = target.profileId,
                                            ),
                                    ),
                            ),
                        ),
                    relayRuntimeConfig =
                        sampleResolvedRelayConfig(
                            kind = target.transportKind,
                            profileId = target.profileId,
                        ).copy(udpEnabled = true),
                )

            env.startCaptured()
            runCurrent()
            val requestId = env.transportFailoverApplyTracker.begin()
            env.coordinator.restartAfterTransportFailover(requestId, target)
            runCurrent()

            assertEquals(AppStatus.Running to Mode.VPN, env.store.status.value)
            assertEquals(emptyList<Int?>(), env.host.stopRequests)
            assertEquals(2, env.factory.runtimes.size)
            assertEquals(2, env.bridgeFactory.bridge.startedConfigs.size)
            assertEquals(1, env.bridgeFactory.bridge.stopCount)
            assertTrue(env.events.indexOf("proxy:stop") < env.events.lastIndexOf("vpn:establish"))
            assertEquals(
                TransportFailoverApplyOutcome.Applied,
                env.transportFailoverApplyTracker.awaitOutcome(requestId, timeoutMillis = 1L),
            )
            assertEquals(listOf(1L, 2L), env.autolearnReceipts.map { it.generation })
        }

    @Test
    fun cancellationAfterRuntimeMutationKeepsAppliedTransportHealthy() =
        runTest {
            val stopGate = CompletableDeferred<Unit>()
            var runtimeIndex = 0
            val target = TransportFailoverTarget(RelayKindVlessReality, "reserve-profile")
            val env =
                newEnv(
                    resolutions =
                        listOf(
                            sampleResolution(mode = Mode.VPN, policySignature = "initial"),
                            sampleResolution(
                                mode = Mode.VPN,
                                policySignature = "transport-failover",
                                proxyPreferences =
                                    RipDpiProxyUIPreferences(
                                        relay =
                                            RipDpiRelayConfig(
                                                enabled = true,
                                                kind = target.transportKind,
                                                profileId = target.profileId,
                                            ),
                                    ),
                            ),
                        ),
                    runtimeFactory = { events ->
                        TestProxyRuntime(events).also { runtime ->
                            if (runtimeIndex++ == 0) runtime.beforeStop = { stopGate.await() }
                        }
                    },
                    relayRuntimeConfig =
                        sampleResolvedRelayConfig(
                            kind = target.transportKind,
                            profileId = target.profileId,
                        ).copy(udpEnabled = true),
                )
            env.startCaptured()
            runCurrent()
            val requestId = env.transportFailoverApplyTracker.begin()
            val restart =
                backgroundScope.launch {
                    env.coordinator.restartAfterTransportFailover(requestId, target)
                }

            runCurrent()
            restart.cancel()
            stopGate.complete(Unit)
            runCurrent()
            restart.join()

            assertEquals(
                TransportFailoverApplyOutcome.Applied,
                env.transportFailoverApplyTracker.awaitOutcome(requestId, timeoutMillis = 1L),
            )
            assertEquals(AppStatus.Running to Mode.VPN, env.store.status.value)
            assertEquals(2, env.factory.runtimes.size)
            assertEquals(2, env.bridgeFactory.bridge.startedConfigs.size)
        }

    @Test
    fun transportFailoverOutsideConnectedSessionReportsFailedApplication() =
        runTest {
            val env = newEnv()
            val requestId = env.transportFailoverApplyTracker.begin()

            env.coordinator.restartAfterTransportFailover(
                requestId,
                TransportFailoverTarget(RelayKindVlessReality, "reality-1"),
            )

            assertEquals(
                TransportFailoverApplyOutcome.RollbackSafeFailure,
                env.transportFailoverApplyTracker.awaitOutcome(requestId, timeoutMillis = 1L),
            )
            assertEquals(AppStatus.Halted to Mode.VPN, env.store.status.value)
        }

    @Test
    fun transportFailoverTargetMismatchKeepsExistingRuntimeHealthy() =
        runTest {
            val resolvedTarget = TransportFailoverTarget(RelayKindVlessReality, "resolved-profile")
            val requestedTarget = TransportFailoverTarget(RelayKindVlessReality, "requested-profile")
            val env =
                newEnv(
                    resolutions =
                        listOf(
                            sampleResolution(mode = Mode.VPN, policySignature = "initial"),
                            sampleResolution(
                                mode = Mode.VPN,
                                policySignature = "resolved-profile",
                                proxyPreferences =
                                    RipDpiProxyUIPreferences(
                                        relay =
                                            RipDpiRelayConfig(
                                                enabled = true,
                                                kind = resolvedTarget.transportKind,
                                                profileId = resolvedTarget.profileId,
                                            ),
                                    ),
                            ),
                        ),
                )
            env.startCaptured()
            runCurrent()
            val requestId = env.transportFailoverApplyTracker.begin()

            env.coordinator.restartAfterTransportFailover(requestId, requestedTarget)
            runCurrent()

            assertEquals(
                TransportFailoverApplyOutcome.RollbackSafeFailure,
                env.transportFailoverApplyTracker.awaitOutcome(requestId, timeoutMillis = 1L),
            )
            assertEquals(AppStatus.Running to Mode.VPN, env.store.status.value)
            assertEquals(1, env.factory.runtimes.size)
            assertEquals(1, env.bridgeFactory.bridge.startedConfigs.size)
        }

    @Test
    fun transportFailoverDeadlineRetainsPendingProxyCleanup() =
        runTest {
            val stopGate = CompletableDeferred<Unit>()
            var runtimeIndex = 0
            val target = TransportFailoverTarget(RelayKindVlessReality, "reserve-profile")
            val env =
                newEnv(
                    resolutions =
                        listOf(
                            sampleResolution(mode = Mode.VPN, policySignature = "initial"),
                            sampleResolution(
                                mode = Mode.VPN,
                                policySignature = "reserve",
                                proxyPreferences =
                                    RipDpiProxyUIPreferences(
                                        relay =
                                            RipDpiRelayConfig(
                                                enabled = true,
                                                kind = target.transportKind,
                                                profileId = target.profileId,
                                            ),
                                    ),
                            ),
                        ),
                    runtimeFactory = { events ->
                        TestProxyRuntime(events).also { runtime ->
                            if (runtimeIndex++ == 0) runtime.beforeStop = { stopGate.await() }
                        }
                    },
                    relayRuntimeConfig =
                        sampleResolvedRelayConfig(
                            kind = target.transportKind,
                            profileId = target.profileId,
                        ),
                    transportFailoverRuntimeTimeoutMillis = 50L,
                )
            env.startCaptured()
            runCurrent()
            val requestId = env.transportFailoverApplyTracker.begin()
            val restart =
                async {
                    runCatching { env.coordinator.restartAfterTransportFailover(requestId, target) }
                }

            runCurrent()
            advanceTimeBy(51L)
            runCurrent()
            assertTrue(restart.await().exceptionOrNull() is RuntimeCleanupPendingException)

            assertEquals(
                TransportFailoverApplyOutcome.TimedOutInFlight,
                env.transportFailoverApplyTracker.awaitOutcome(requestId, timeoutMillis = 1L),
            )
            assertEquals(AppStatus.Blocked to Mode.VPN, env.store.status.value)
            assertFalse(stopGate.isCompleted)
            val originalRuntime =
                env.factory.runtimes
                    .single()
            assertEquals(1, originalRuntime.stopCount)
            assertEquals(1, env.bridgeFactory.bridge.stopCount)
            assertFalse(env.tunnelProvider.session.closed)
            assertTrue(env.transportFailoverApplyTracker.begin() > requestId)
            assertEquals(AppStatus.Blocked to Mode.VPN, env.store.status.value)
        }

    @Test
    fun failedTransportReplacementClosesTunBeforeReportingRollbackSafe() =
        runTest {
            var runtimeIndex = 0
            val target = TransportFailoverTarget(RelayKindVlessReality, "broken-replacement")
            val env =
                newEnv(
                    resolutions =
                        listOf(
                            sampleResolution(mode = Mode.VPN, policySignature = "initial"),
                            sampleResolution(
                                mode = Mode.VPN,
                                policySignature = "broken-replacement",
                                proxyPreferences =
                                    RipDpiProxyUIPreferences(
                                        relay =
                                            RipDpiRelayConfig(
                                                enabled = true,
                                                kind = target.transportKind,
                                                profileId = target.profileId,
                                            ),
                                    ),
                            ),
                        ),
                    runtimeFactory = { events ->
                        TestProxyRuntime(events).also { runtime ->
                            if (runtimeIndex++ == 1) {
                                runtime.startFailure = IOException("replacement relay unavailable")
                            }
                        }
                    },
                    relayRuntimeConfig =
                        sampleResolvedRelayConfig(
                            kind = target.transportKind,
                            profileId = target.profileId,
                        ),
                )
            env.startCaptured()
            runCurrent()
            val requestId = env.transportFailoverApplyTracker.begin()

            val failure =
                runCatching {
                    env.coordinator.restartAfterTransportFailover(requestId, target)
                }.exceptionOrNull()
            runCurrent()

            assertEquals(
                listOf(
                    true,
                    TransportFailoverApplyOutcome.RollbackSafeFailure,
                    true,
                    1,
                    null,
                    listOf<Int?>(null),
                    AppStatus.Halted to Mode.VPN,
                ),
                listOf(
                    failure != null,
                    env.transportFailoverApplyTracker.awaitOutcome(requestId, timeoutMillis = 1L),
                    env.tunnelProvider.session.closed,
                    env.bridgeFactory.bridge.stopCount,
                    env.runtimeRegistry.current(Mode.VPN),
                    env.host.stopRequests,
                    env.store.status.value,
                ),
            )
        }

    @Test
    fun cancelledTransportFailoverCommandCannotMutateOrDemoteRuntime() =
        runTest {
            val env = newEnv()
            env.startCaptured()
            runCurrent()
            val requestId = env.transportFailoverApplyTracker.begin()
            env.transportFailoverApplyTracker.cancel(requestId)

            env.coordinator.restartAfterTransportFailover(
                requestId,
                TransportFailoverTarget(RelayKindVlessReality, "stale-profile"),
            )
            runCurrent()

            assertEquals(AppStatus.Running to Mode.VPN, env.store.status.value)
            assertEquals(1, env.factory.runtimes.size)
            assertEquals(1, env.bridgeFactory.bridge.startedConfigs.size)
        }

    @Test
    fun failedStartupCanBeStartedAgainWithReplacementPolicy() =
        runTest {
            var runtimeCount = 0
            val env =
                newEnv(
                    resolutions =
                        listOf(
                            sampleResolution(mode = Mode.VPN, policySignature = "failed-primary"),
                            sampleResolution(mode = Mode.VPN, policySignature = "startup-fallback"),
                        ),
                    runtimeFactory = { events ->
                        runtimeCount += 1
                        TestProxyRuntime(events).apply {
                            if (runtimeCount == 1) startFailure = IOException("primary startup failed")
                        }
                    },
                )

            env.startCaptured()
            runCurrent()
            assertEquals(AppStatus.Halted to Mode.VPN, env.store.status.value)

            env.startCaptured()
            runCurrent()

            assertEquals(AppStatus.Running to Mode.VPN, env.store.status.value)
            assertEquals(2, env.factory.runtimes.size)
        }

    @Test
    fun dnsRefreshReusesCurrentProxyEndpointAndCredentials() =
        runTest {
            val env =
                newEnv(
                    runtimeFactory = { events ->
                        TestProxyRuntime(events).apply {
                            telemetry = telemetry.copy(listenerAddress = "127.0.0.1:19090")
                        }
                    },
                )

            env.startCaptured()
            runCurrent()

            val initialTunnelConfig = requireNotNull(env.bridgeFactory.bridge.startedConfig)
            val updatedSettings =
                AppSettingsSerializer.defaultValue
                    .toBuilder()
                    .setDnsMode(DnsModePlainUdp)
                    .setDnsIp("8.8.8.8")
                    .setWebrtcProtectionEnabled(!AppSettingsSerializer.defaultValue.webrtcProtectionEnabled)
                    .setStrategyChainYaml("version: 1\nstrategies: []")
                    .build()
            val savedResolution =
                sampleResolution(
                    mode = Mode.VPN,
                    settings = updatedSettings,
                    activeDns = updatedSettings.activeDnsSettings(),
                )
            env.configurations.observeSaved(Mode.VPN, savedResolution.requestedConfiguration.identity)
            env.resolver.enqueue(savedResolution)

            advanceTimeBy(1_000L)
            repeat(3) { runCurrent() }

            val refreshedTunnelConfig =
                env.bridgeFactory.bridge.startedConfigs
                    .last()
            assertEquals(1, env.factory.runtimes.size)
            assertEquals(initialTunnelConfig.socks5Port, refreshedTunnelConfig.socks5Port)
            assertEquals(initialTunnelConfig.password, refreshedTunnelConfig.password)
            assertEquals(initialTunnelConfig.webrtcProtectionEnabled, refreshedTunnelConfig.webrtcProtectionEnabled)
            assertEquals(initialTunnelConfig.strategyChainYaml, refreshedTunnelConfig.strategyChainYaml)
            assertEquals(
                com.poyka.ripdpi.data.runtime.state.RuntimeConfigurationPendingStatus.SavedChangesPending,
                env.configurations.pendingChanges.value[Mode.VPN],
            )
        }

    @Test
    fun xrayHandoverRequiresAResponseThroughItsSocksInbound() =
        runTest {
            val initial = sampleFingerprint()
            val selection = FakeSelectionStore()
            selection.set(XrayProviderSelectionRecord.of(VpnProviderKind.Xray, "default"))
            val profiles = FakeDurableXrayProfileStore()
            profiles.save("default", xrayProfile())
            val xray = FakeXrayNativeBridge()
            val replacement = TestTun2SocksBridge()
            val env =
                newEnv(
                    fingerprint = initial,
                    resolutions = listOf(plainDnsResolution(), plainDnsResolution()),
                    additionalTunnelBridges = listOf(replacement),
                    xrayProviderSessionControllerFactory = { tunnel, dispatcher ->
                        buildXrayProviderSessionController(tunnel, xray, selection, profiles, dispatcher)
                    },
                )
            env.startCaptured()
            runCurrent()
            env.tunnelProvider.session = TestVpnTunnelSession(tunFd = 8)
            env.handoverMonitor.emit(
                NetworkHandoverEvent(initial, initial.copy(transport = "cellular"), "transport_switch", 2_000L),
            )
            runCurrent()
            replacement.forwardingEvidence = TunForwardingEvidence(tunReadBytes = 144, tunWriteBytes = 120)
            advanceTimeBy(1_000L)
            runCurrent()
            assertEquals(NetworkHandoverStates.RuntimeReady, env.store.telemetry.value.networkHandoverState)
            replacement.forwardingEvidence =
                TunForwardingEvidence(tunReadBytes = 200, tunWriteBytes = 180, socksPayloadReturns = 1)
            advanceTimeBy(1_000L)
            runCurrent()
            assertEquals(NetworkHandoverStates.Revalidated, env.store.telemetry.value.networkHandoverState)
        }

    @Test
    fun dnsRefreshForXrayReusesActiveProviderEndpoint() =
        runTest {
            val selectionStore = FakeSelectionStore()
            val profileStore = FakeDurableXrayProfileStore()
            val inboundPort = 20810
            selectionStore.set(XrayProviderSelectionRecord.of(VpnProviderKind.Xray, "default"))
            profileStore.save("default", xrayProfile().copy(inbound = XrayProfile.LocalInbound(port = inboundPort)))
            val xrayBridge = FakeXrayNativeBridge()
            val refreshBridge = TestTun2SocksBridge()
            val env =
                newEnv(
                    resolutions = listOf(sampleResolution(mode = Mode.VPN, policySignature = "xray-initial")),
                    additionalTunnelBridges = listOf(refreshBridge),
                    xrayProviderSessionControllerFactory = { tunnelRuntime, dispatcher ->
                        buildXrayProviderSessionController(
                            vpnTunnelRuntime = tunnelRuntime,
                            xrayBridge = xrayBridge,
                            selectionStore = selectionStore,
                            profileStore = profileStore,
                            dispatcher = dispatcher,
                        )
                    },
                )

            env.startCaptured()
            runCurrent()

            assertEquals(0, env.factory.runtimes.size)
            assertEquals(1, xrayBridge.startCount)
            val applied = env.configurations.applications.value[Mode.VPN] as RuntimeConfigurationApplication.Applied
            assertEquals("xray", applied.configuration.effectiveSelection.provider)
            assertEquals("default", applied.configuration.effectiveSelection.profileId)
            val initialTunnelConfig = requireNotNull(env.bridgeFactory.bridge.startedConfig)
            assertEquals("127.0.0.1", initialTunnelConfig.socks5Address)
            assertEquals(inboundPort, initialTunnelConfig.socks5Port)
            // tun2socks authenticates to the Xray inbound with the session credentials in its rendered config.
            val inboundPassword = checkNotNull(initialTunnelConfig.password)
            assertTrue(xrayBridge.startedConfig.orEmpty().contains("\"pass\":\"$inboundPassword\""))

            val updatedSettings =
                AppSettingsSerializer.defaultValue
                    .toBuilder()
                    .setDnsMode(DnsModePlainUdp)
                    .setDnsIp("8.8.8.8")
                    .build()
            env.resolver.enqueue(
                sampleResolution(
                    mode = Mode.VPN,
                    settings = updatedSettings,
                    activeDns = updatedSettings.activeDnsSettings(),
                ).copy(
                    catalogGeneration =
                        checkNotNull(
                            env.commands.authority.states.value,
                        ).profileUtility.catalogGeneration,
                ),
            )
            env.tunnelProvider.session = TestVpnTunnelSession(tunFd = 8, events = env.events)

            advanceTimeBy(1_000L)
            repeat(3) { runCurrent() }

            val refreshedTunnelConfig = requireNotNull(refreshBridge.startedConfig)
            assertEquals(0, env.factory.runtimes.size)
            assertEquals(1, env.bridgeFactory.bridge.startedConfigs.size)
            assertEquals("127.0.0.1", refreshedTunnelConfig.socks5Address)
            assertEquals(inboundPort, refreshedTunnelConfig.socks5Port)
            assertEquals(inboundPassword, refreshedTunnelConfig.password)
            assertNull(env.runtimeRegistry.current(Mode.VPN)?.diagnosticsInPathRouteLease)
            assertEquals(AppStatus.Running to Mode.VPN, env.store.status.value)
            assertFalse(env.tunnelProvider.session.closed)
        }

    @Test
    fun routingPolicyRefreshReconfiguresProxyBehindExistingTunForEncryptedAndPlainDns() =
        runTest {
            listOf(DnsModeEncrypted, DnsModePlainUdp).forEach { dnsMode ->
                val settings =
                    AppSettingsSerializer.defaultValue
                        .toBuilder()
                        .setDnsMode(dnsMode)
                        .build()
                val initialPolicy = destinationPolicy(DestinationRoutingAction.TUNNELED)
                val updatedPolicy = destinationPolicy(DestinationRoutingAction.DIRECT)
                val initialResolution =
                    sampleResolution(
                        mode = Mode.VPN,
                        settings = settings,
                        activeDns = settings.activeDnsSettings(),
                        proxyPreferences = RipDpiProxyUIPreferences(destinationRouting = initialPolicy),
                        policySignature = "route-a-$dnsMode",
                        appliedPolicy = null,
                    ).copy(destinationRoutingDigest = initialPolicy.canonicalDigest)
                val updatedResolution =
                    sampleResolution(
                        mode = Mode.VPN,
                        settings = settings,
                        activeDns = settings.activeDnsSettings(),
                        proxyPreferences = RipDpiProxyUIPreferences(destinationRouting = updatedPolicy),
                        policySignature = "route-b-$dnsMode",
                        appliedPolicy = null,
                    ).copy(destinationRoutingDigest = updatedPolicy.canonicalDigest)
                val env = newEnv(resolutions = listOf(initialResolution))

                env.startCaptured()
                runCurrent()
                env.resolver.enqueue(updatedResolution)
                env.tunnelProvider.session = TestVpnTunnelSession(tunFd = 8, events = env.events)

                advanceTimeBy(1_000L)
                repeat(3) { runCurrent() }

                assertEquals(2, env.factory.runtimes.size)
                assertEquals(
                    updatedPolicy.canonicalDigest,
                    decodeRipDpiProxyUiPreferences(
                        requireNotNull(
                            env.factory.runtimes
                                .last()
                                .lastPreferences,
                        ).toNativeConfigJson(),
                    )?.destinationRouting?.canonicalDigest,
                )
                val establishIndices = env.events.indices.filter { env.events[it] == "vpn:establish" }
                val firstSessionClose = env.events.indexOf("vpn:session-close")
                assertEquals(2, establishIndices.size)
                assertTrue(firstSessionClose > establishIndices.last())
                assertEquals(
                    updatedPolicy.canonicalDigest,
                    (env.runtimeRegistry.current(Mode.VPN) as VpnRuntimeSession).currentDestinationRoutingDigest,
                )
                assertEquals(listOf(1L, 2L), env.autolearnReceipts.map { it.generation })

                env.coordinator.stop()
                runCurrent()
            }
        }

    @Test
    fun routingPolicyRefreshProxyFailureKeepsExistingTunAndReportsFailure() =
        runTest {
            val initialResolution = routingResolution(DestinationRoutingAction.TUNNELED, "route-a")
            val updatedResolution = routingResolution(DestinationRoutingAction.DIRECT, "route-b")
            var runtimeCount = 0
            val env =
                newEnv(
                    resolutions = listOf(initialResolution),
                    runtimeFactory = { events ->
                        runtimeCount += 1
                        TestProxyRuntime(events).apply {
                            if (runtimeCount > 1) startFailure = IOException("replacement proxy failed")
                        }
                    },
                )

            env.startCaptured()
            runCurrent()
            val existingTun = env.tunnelProvider.session
            env.resolver.enqueue(updatedResolution)

            advanceTimeBy(1_000L)
            repeat(3) { runCurrent() }

            assertTrue(env.store.eventHistory.last() is ServiceEvent.Failed)
            assertFalse(existingTun.closed)
            assertNotNull(env.runtimeRegistry.current(Mode.VPN))
            assertEquals(1, env.events.count { it == "vpn:establish" })
        }

    @Test
    fun routingPolicySourceUnavailableKeepsActiveBlockPolicyAndTunFailClosed() =
        runTest {
            val initialResolution = routingResolution(DestinationRoutingAction.BLOCK, "route-block")
            val env = newEnv(resolutions = listOf(initialResolution))

            env.startCaptured()
            runCurrent()
            val existingTun = env.tunnelProvider.session
            val activeSession = env.runtimeRegistry.current(Mode.VPN) as VpnRuntimeSession
            val originalPolicy = activeSession.currentActiveConnectionPolicy
            env.resolver.enqueueFailure(IllegalStateException("destination routing policy unavailable"))

            advanceTimeBy(1_000L)
            repeat(3) { runCurrent() }
            val currentProxyPolicyDigest =
                decodeRipDpiProxyUiPreferences(
                    requireNotNull(
                        env.factory.runtimes
                            .single()
                            .lastPreferences,
                    ).toNativeConfigJson(),
                )?.destinationRouting?.canonicalDigest

            assertTrue(env.store.eventHistory.last() is ServiceEvent.Failed)
            assertFalse(existingTun.closed)
            assertEquals(0, env.bridgeFactory.bridge.stopCount)
            assertEquals(1, env.events.count { it == "vpn:establish" })
            assertEquals(1, env.factory.runtimes.size)
            assertEquals(originalPolicy, activeSession.currentActiveConnectionPolicy)
            assertEquals(initialResolution.destinationRoutingDigest, activeSession.currentDestinationRoutingDigest)
            assertEquals(
                initialResolution.destinationRoutingDigest,
                currentProxyPolicyDigest,
            )
        }

    @Test
    fun routingPolicyRefreshProxyStopFailureKeepsExistingTunAndSkipsReplacementEstablish() =
        runTest {
            val initialResolution = routingResolution(DestinationRoutingAction.TUNNELED, "route-a")
            val updatedResolution = routingResolution(DestinationRoutingAction.DIRECT, "route-b")
            val env = newEnv(resolutions = listOf(initialResolution))

            env.startCaptured()
            runCurrent()
            val existingTun = env.tunnelProvider.session
            env.factory.runtimes
                .single()
                .stopFailure = IOException("existing proxy stop failed")
            env.resolver.enqueue(updatedResolution)

            advanceTimeBy(1_000L)
            repeat(3) { runCurrent() }

            // A failed native stop waits for the bounded proxy-job cleanup before reporting failure.
            advanceTimeBy(5_000L)
            repeat(3) { runCurrent() }

            assertTrue(env.store.eventHistory.last() is ServiceEvent.Failed)
            assertFalse(existingTun.closed)
            assertNotNull(env.runtimeRegistry.current(Mode.VPN))
            assertEquals(1, env.events.count { it == "vpn:establish" })
        }

    @Test
    fun routingPolicyRefreshTunEstablishFailureKeepsExistingTunAndReportsFailure() =
        runTest {
            val initialResolution = routingResolution(DestinationRoutingAction.TUNNELED, "route-a")
            val updatedResolution = routingResolution(DestinationRoutingAction.DIRECT, "route-b")
            val env = newEnv(resolutions = listOf(initialResolution))

            env.startCaptured()
            runCurrent()
            val existingTun = env.tunnelProvider.session
            env.resolver.enqueue(updatedResolution)
            env.tunnelProvider.establishFailure = IllegalStateException("replacement establish failed")

            advanceTimeBy(1_000L)
            repeat(3) { runCurrent() }

            assertTrue(env.store.eventHistory.last() is ServiceEvent.Failed)
            assertFalse(existingTun.closed)
            assertNotNull(env.runtimeRegistry.current(Mode.VPN))
            assertEquals(2, env.events.count { it == "vpn:establish" })
        }

    @Test
    fun preferredEncryptedDnsPathDoesNotTriggerTunnelRebuildLoopOrFallbackWarning() =
        runTest {
            val persistedSettings = AppSettingsSerializer.defaultValue
            val preferredSettings =
                persistedSettings
                    .toBuilder()
                    .setDnsMode(DnsModeEncrypted)
                    .setDnsProviderId(DnsProviderGoogle)
                    .setDnsIp("8.8.8.8")
                    .setEncryptedDnsProtocol(EncryptedDnsProtocolDoh)
                    .setEncryptedDnsHost("dns.google")
                    .setEncryptedDnsPort(443)
                    .setEncryptedDnsTlsServerName("dns.google")
                    .clearEncryptedDnsBootstrapIps()
                    .addAllEncryptedDnsBootstrapIps(listOf("8.8.8.8", "8.8.4.4"))
                    .setEncryptedDnsDohUrl("https://dns.google/dns-query")
                    .build()
            val env =
                newEnv(
                    resolutions =
                        listOf(
                            sampleResolution(
                                mode = Mode.VPN,
                                settings = persistedSettings,
                                activeDns = preferredSettings.activeDnsSettings(),
                                networkScopeKey = sampleFingerprint().scopeKey(),
                            ),
                        ),
                )

            env.startCaptured()
            runCurrent()

            val initialConfig = env.bridgeFactory.bridge.startedConfig
            assertEquals("dns.google", initialConfig?.encryptedDnsHost)
            assertEquals(false, initialConfig?.resolverFallbackActive)
            assertEquals(null, initialConfig?.resolverFallbackReason)

            advanceTimeBy(3_000L)
            repeat(3) { runCurrent() }

            assertEquals(1, env.factory.runtimes.size)
            assertEquals(0, env.bridgeFactory.bridge.stopCount)
            assertEquals("198.18.0.53", env.tunnelProvider.lastDns)
        }

    @Test
    fun tunnelTelemetryFailureTransitionsToFailedThenStoppedWhenSettingIsStop() =
        runTest {
            val resolution = plainDnsResolution()
            val env =
                newEnv(resolutions = listOf(resolution), appSettingsRepository = stopOnEngineFailure(resolution))

            env.startCaptured()
            runCurrent()
            env.bridgeFactory.bridge.telemetryFailure = IOException("telemetry boom")

            advanceTimeBy(1_000L)
            repeat(3) { runCurrent() }

            assertEquals(AppStatus.Halted to Mode.VPN, env.store.status.value)
            assertEquals(
                listOf(
                    ServiceEvent.Failed(Sender.VPN, FailureReason.NativeError("telemetry boom")),
                ),
                env.store.eventHistory,
            )
            assertTrue(env.tunnelProvider.session.closed)
        }

    @Test
    fun dnsFailoverRestartsOnlyTunnelAndKeepsProxyRuntimeAlive() =
        runTest {
            val env = newEnv()

            env.startCaptured()
            runCurrent()
            env.bridgeFactory.bridge.telemetry =
                NativeRuntimeSnapshot(
                    source = "tunnel",
                    state = "running",
                    health = "healthy",
                    dnsQueriesTotal = 1,
                    dnsFailuresTotal = 1,
                    lastDnsError = "resolver timeout",
                )

            advanceTimeBy(1_000L)
            repeat(3) { runCurrent() }

            env.bridgeFactory.bridge.telemetry =
                NativeRuntimeSnapshot(
                    source = "tunnel",
                    state = "running",
                    health = "healthy",
                    dnsQueriesTotal = 2,
                    dnsFailuresTotal = 2,
                    lastDnsError = "resolver timeout",
                )

            advanceTimeBy(1_000L)
            repeat(3) { runCurrent() }

            val override = env.resolverOverrides.override.value
            assertEquals(1, env.factory.runtimes.size)
            assertEquals(1, env.bridgeFactory.bridge.stopCount)
            assertNotNull(override)
            assertEquals("vpn_encrypted_dns_auto_failover: timeout", override?.reason)
            assertEquals(
                override?.resolverId,
                env.bridgeFactory.bridge.startedConfig
                    ?.encryptedDnsResolverId,
            )
            assertEquals(
                override?.protocol,
                env.bridgeFactory.bridge.startedConfig
                    ?.encryptedDnsProtocol,
            )
        }

    @Test
    fun dnsFailoverStoreFailureKeepsTelemetryLoopAliveAndRetries() =
        runTest {
            val env = newEnv()
            env.resolverOverrides.setFailure = java.io.IOException("resolver override store unavailable")

            env.startCaptured()
            runCurrent()
            repeat(2) { round ->
                env.bridgeFactory.bridge.telemetry =
                    NativeRuntimeSnapshot(
                        source = "tunnel",
                        state = "running",
                        health = "healthy",
                        dnsQueriesTotal = round + 1L,
                        dnsFailuresTotal = round + 1L,
                        lastDnsError = "resolver timeout",
                    )
                advanceTimeBy(1_000L)
                repeat(3) { runCurrent() }
            }
            assertNull(env.resolverOverrides.override.value)

            // The store recovers: the next failover poll must still run.
            env.resolverOverrides.setFailure = null
            repeat(2) { round ->
                env.bridgeFactory.bridge.telemetry =
                    NativeRuntimeSnapshot(
                        source = "tunnel",
                        state = "running",
                        health = "healthy",
                        dnsQueriesTotal = round + 3L,
                        dnsFailuresTotal = round + 3L,
                        lastDnsError = "resolver timeout",
                    )
                advanceTimeBy(1_000L)
                repeat(3) { runCurrent() }
            }

            assertNotNull(env.resolverOverrides.override.value)
            assertEquals(AppStatus.Running to Mode.VPN, env.store.status.value)
        }

    @Suppress("LongMethod")
    @Test
    fun dnsFailoverSuccessPersistsWinningPathWithoutRestartingProxy() =
        runTest {
            val scopeKey = sampleFingerprint().scopeKey()
            val env =
                newEnv(
                    resolutions =
                        listOf(
                            sampleResolution(
                                mode = Mode.VPN,
                                networkScopeKey = scopeKey,
                            ),
                        ),
                )

            env.startCaptured()
            runCurrent()

            env.bridgeFactory.bridge.telemetry =
                NativeRuntimeSnapshot(
                    source = "tunnel",
                    state = "running",
                    health = "healthy",
                    dnsQueriesTotal = 1,
                    dnsFailuresTotal = 1,
                    lastDnsError = "resolver timeout",
                )

            advanceTimeBy(1_000L)
            repeat(3) { runCurrent() }

            env.bridgeFactory.bridge.telemetry =
                NativeRuntimeSnapshot(
                    source = "tunnel",
                    state = "running",
                    health = "healthy",
                    dnsQueriesTotal = 2,
                    dnsFailuresTotal = 2,
                    lastDnsError = "resolver timeout",
                )

            advanceTimeBy(1_000L)
            repeat(3) { runCurrent() }

            val override = requireNotNull(env.resolverOverrides.override.value)
            assertEquals(1, env.factory.runtimes.size)
            assertEquals(
                true,
                env.bridgeFactory.bridge.startedConfig
                    ?.resolverFallbackActive,
            )
            assertEquals(
                override.reason,
                env.bridgeFactory.bridge.startedConfig
                    ?.resolverFallbackReason,
            )

            env.bridgeFactory.bridge.telemetry =
                NativeRuntimeSnapshot(
                    source = "tunnel",
                    state = "running",
                    health = "healthy",
                    dnsQueriesTotal = 1,
                    dnsFailuresTotal = 0,
                    lastDnsError = null,
                )
            advanceTimeBy(1_000L)
            repeat(3) { runCurrent() }

            env.bridgeFactory.bridge.telemetry =
                NativeRuntimeSnapshot(
                    source = "tunnel",
                    state = "running",
                    health = "healthy",
                    dnsQueriesTotal = 2,
                    dnsFailuresTotal = 0,
                    lastDnsError = null,
                )
            advanceTimeBy(1_000L)
            repeat(3) { runCurrent() }

            assertEquals(1, env.factory.runtimes.size)
            assertEquals(1, env.bridgeFactory.bridge.stopCount)
            assertEquals(
                env.bridgeFactory.bridge.startedConfig
                    ?.encryptedDnsHost,
                env.preferredPaths.getPreferredPath(scopeKey)?.host,
            )
            assertEquals(
                env.bridgeFactory.bridge.startedConfig
                    ?.encryptedDnsDohUrl,
                env.preferredPaths.getPreferredPath(scopeKey)?.dohUrl,
            )
        }

    @Test
    fun handoverRestartPublishesPolicyEvent() =
        runTest {
            val initialFingerprint = sampleFingerprint()
            val newFingerprint =
                sampleFingerprint(dnsServers = listOf("8.8.4.4")).copy(
                    networkValidated = false,
                    captivePortalDetected = false,
                )
            val env =
                newEnv(
                    fingerprint = initialFingerprint,
                    resolutions =
                        listOf(
                            sampleResolution(mode = Mode.VPN, policySignature = "initial"),
                            sampleResolution(mode = Mode.VPN, policySignature = "handover"),
                        ),
                )

            env.startCaptured()
            runCurrent()

            env.handoverMonitor.emit(
                NetworkHandoverEvent(
                    previousFingerprint = initialFingerprint,
                    currentFingerprint = newFingerprint,
                    classification = "transport_switch",
                    occurredAt = 2_000L,
                ),
            )
            repeat(3) { runCurrent() }

            assertEquals(2, env.factory.runtimes.size)
            assertTrue(
                env.handoverEvents.published
                    .single()
                    .deliveryId
                    .startsWith("policy-handover:"),
            )
            assertEquals(
                false,
                env.handoverEvents.published
                    .single()
                    .currentNetworkValidated,
            )
            assertEquals(
                false,
                env.handoverEvents.published
                    .single()
                    .currentCaptivePortalDetected,
            )
        }

    @Test
    fun samePhysicalRouteRetainsProxyAndRebuildsOnlyChangedDns() =
        runTest {
            val initial = sampleFingerprint().copy(physicalRouteSignature = "route-a")
            val proxyPreferences =
                RipDpiProxyUIPreferences(
                    hostAutolearn = RipDpiHostAutolearnConfig(networkScopeKey = initial.scopeKey()),
                )
            val resolution =
                plainDnsResolution().copy(
                    physicalRouteSignature = initial.physicalRouteSignature,
                    proxyPreferences = proxyPreferences,
                )
            val env = newEnv(fingerprint = initial, resolutions = listOf(resolution))
            val originalTun = env.tunnelProvider.session
            env.startCaptured()
            runCurrent()
            val originalProxy = env.factory.lastRuntime
            originalProxy.forwardingEvidence = ProxyForwardingEvidence(upstreamApplicationBytes = 100)
            env.bridgeFactory.bridge.forwardingEvidence = TunForwardingEvidence(tunWriteBytes = 90)
            advanceTimeBy(1_000L)
            runCurrent()
            val metadataChange = initial.copy(dnsServers = listOf("192.0.2.53"))
            env.resolver.enqueue(
                resolution.copy(
                    proxyPreferences =
                        proxyPreferences.withSessionOverrides(
                            networkScopeKey = metadataChange.scopeKey(),
                        ),
                ),
            )
            env.handoverMonitor.emit(NetworkHandoverEvent(initial, metadataChange, "link_refresh", 2_000L))
            runCurrent()

            assertSame(originalProxy, env.factory.lastRuntime)
            assertEquals(1, env.bridgeFactory.bridge.startedConfigs.size)
            assertFalse(originalTun.closed)
            assertEquals(1, env.handoverEvents.published.size)

            advanceTimeBy(1_000L)
            runCurrent()
            assertEquals(NetworkHandoverStates.RuntimeReady, env.store.telemetry.value.networkHandoverState)
            originalProxy.forwardingEvidence = ProxyForwardingEvidence(upstreamApplicationBytes = 110)
            advanceTimeBy(1_000L)
            runCurrent()
            assertEquals(NetworkHandoverStates.RuntimeReady, env.store.telemetry.value.networkHandoverState)
            env.bridgeFactory.bridge.forwardingEvidence = TunForwardingEvidence(tunWriteBytes = 98)
            advanceTimeBy(1_000L)
            runCurrent()
            assertEquals(NetworkHandoverStates.Revalidated, env.store.telemetry.value.networkHandoverState)

            val newTun = TestVpnTunnelSession(tunFd = 8)
            env.tunnelProvider.session = newTun
            val newDns = resolution.activeDns.copy(dnsIp = "192.0.2.54")
            val dnsChange = metadataChange.copy(dnsServers = listOf("192.0.2.54"))
            env.resolver.enqueue(
                resolution.copy(
                    activeDns = newDns,
                    proxyPreferences = proxyPreferences.withSessionOverrides(networkScopeKey = dnsChange.scopeKey()),
                ),
            )
            env.handoverMonitor.emit(NetworkHandoverEvent(metadataChange, dnsChange, "link_refresh", 3_000L))
            runCurrent()

            assertSame(originalProxy, env.factory.lastRuntime)
            assertEquals(0, originalProxy.stopCount)
            assertEquals(2, env.bridgeFactory.bridge.startedConfigs.size)
            assertTrue(originalTun.closed)
            assertFalse(newTun.closed)
            assertEquals(2, env.handoverEvents.published.size)
        }

    @Test
    fun metadataRefreshCannotReuseRuntimeFromAnotherPhysicalRoute() =
        runTest {
            val applied = sampleFingerprint().copy(physicalRouteSignature = "route-a")
            val observed = applied.copy(physicalRouteSignature = "route-b")
            val resolution = plainDnsResolution().copy(physicalRouteSignature = applied.physicalRouteSignature)
            val env = newEnv(fingerprint = applied, resolutions = listOf(resolution))
            val originalTun = env.tunnelProvider.session
            env.startCaptured()
            runCurrent()
            val originalProxy = env.factory.lastRuntime
            env.tunnelProvider.session = TestVpnTunnelSession(tunFd = 8)
            val next = observed.copy(dnsServers = listOf("192.0.2.53"))

            // A newer observation on B can supersede A-to-B while A is still applied.
            env.handoverMonitor.emit(NetworkHandoverEvent(observed, next, "link_refresh", 2_000L))
            runCurrent()

            assertTrue(originalTun.closed)
            assertEquals(1, originalProxy.stopCount)
            assertEquals(2, env.events.count { it == "proxy:start" })
        }

    @Test
    fun handoverRestartUpdatesExplicitHandoverState() =
        runTest {
            val initialFingerprint = sampleFingerprint()
            val newFingerprint = sampleFingerprint(dnsServers = listOf("8.8.4.4"))
            val replacementBridge = TestTun2SocksBridge()
            val env =
                newEnv(
                    fingerprint = initialFingerprint,
                    additionalTunnelBridges = listOf(replacementBridge),
                    resolutions =
                        listOf(
                            sampleResolution(mode = Mode.VPN, policySignature = "initial"),
                            sampleResolution(mode = Mode.VPN, policySignature = "handover"),
                        ),
                )

            env.startCaptured()
            runCurrent()
            env.factory.lastRuntime.forwardingEvidence = ProxyForwardingEvidence(upstreamApplicationBytes = 100)
            env.bridgeFactory.bridge.forwardingEvidence = TunForwardingEvidence(tunWriteBytes = 128)
            advanceTimeBy(1_000L)
            runCurrent()
            env.tunnelProvider.session = TestVpnTunnelSession(tunFd = 8)

            env.handoverMonitor.emit(
                NetworkHandoverEvent(
                    previousFingerprint = initialFingerprint,
                    currentFingerprint = newFingerprint,
                    classification = "transport_switch",
                    occurredAt = 2_000L,
                ),
            )
            repeat(3) { runCurrent() }
            advanceTimeBy(1_000L)
            repeat(3) { runCurrent() }

            assertEquals(NetworkHandoverStates.RuntimeReady, env.store.telemetry.value.networkHandoverState)
            assertEquals("transport_switch", env.store.telemetry.value.tunnelTelemetry.networkHandoverClass)

            env.factory.lastRuntime.forwardingEvidence = ProxyForwardingEvidence(upstreamApplicationBytes = 50)
            advanceTimeBy(1_000L)
            runCurrent()
            assertEquals(NetworkHandoverStates.RuntimeReady, env.store.telemetry.value.networkHandoverState)

            replacementBridge.forwardingEvidence = TunForwardingEvidence(tunWriteBytes = 64)
            advanceTimeBy(1_000L)
            runCurrent()
            assertEquals(NetworkHandoverStates.Revalidated, env.store.telemetry.value.networkHandoverState)
        }

    @Test
    fun firstExchangeOnReplacementTunnelRevalidatesBeforeAnotherRequest() =
        runTest {
            val initial = sampleFingerprint()
            val replacement = TestTun2SocksBridge()
            val env =
                newEnv(
                    fingerprint = initial,
                    additionalTunnelBridges = listOf(replacement),
                    resolutions = listOf(plainDnsResolution(), plainDnsResolution()),
                )
            env.startCaptured()
            runCurrent()
            env.tunnelProvider.session = TestVpnTunnelSession(tunFd = 8)
            env.handoverMonitor.emit(
                NetworkHandoverEvent(initial, initial.copy(transport = "cellular"), "transport_switch", 2_000L),
            )
            runCurrent()
            env.factory.lastRuntime.forwardingEvidence = ProxyForwardingEvidence(upstreamApplicationBytes = 7)
            replacement.forwardingEvidence = TunForwardingEvidence(tunWriteBytes = 3)
            advanceTimeBy(1_000L)
            runCurrent()
            assertEquals(NetworkHandoverStates.Revalidated, env.store.telemetry.value.networkHandoverState)
        }

    @Test
    fun tunnelStoppedUnexpectedlyTransitionsToFailed() =
        runTest {
            val env = newEnv(resolutions = listOf(plainDnsResolution()))

            env.startCaptured()
            runCurrent()

            env.bridgeFactory.bridge.telemetry =
                NativeRuntimeSnapshot(
                    source = "tunnel",
                    state = "idle",
                    health = "healthy",
                    lastError = "tunnel process exited",
                )

            advanceTimeBy(1_000L)
            repeat(3) { runCurrent() }

            assertEquals(AppStatus.Blocked to Mode.VPN, env.store.status.value)
            assertTrue(env.store.eventHistory.any { it is ServiceEvent.Failed })
        }

    @Test
    fun tunnelStoppedUnexpectedlyTransitionsToFailedWhileEncryptedDnsFailoverIsPending() =
        runTest {
            val env = newEnv()

            env.startCaptured()
            runCurrent()
            val session = env.runtimeRegistry.current(Mode.VPN) as VpnRuntimeSession
            assertTrue(session.currentDns?.isEncrypted == true)

            env.bridgeFactory.bridge.telemetry =
                NativeRuntimeSnapshot(
                    source = "tunnel",
                    state = "idle",
                    health = "healthy",
                    lastError = "tunnel process exited",
                )

            advanceTimeBy(1_000L)
            repeat(3) { runCurrent() }

            assertEquals(AppStatus.Blocked to Mode.VPN, env.store.status.value)
            assertTrue(env.store.eventHistory.any { it is ServiceEvent.Failed })
        }

    @Test
    fun tunnelTelemetryEngineErrorStopsWithEncryptedDnsActiveWhenSettingIsStop() =
        runTest {
            val resolution = sampleResolution(mode = Mode.VPN)
            val env =
                newEnv(resolutions = listOf(resolution), appSettingsRepository = stopOnEngineFailure(resolution))

            env.startCaptured()
            runCurrent()
            val session = env.runtimeRegistry.current(Mode.VPN) as VpnRuntimeSession
            assertTrue(session.currentDns?.isEncrypted == true)
            env.bridgeFactory.bridge.telemetryFailure = IOException("telemetry boom")

            advanceTimeBy(1_000L)
            repeat(3) { runCurrent() }

            assertEquals(AppStatus.Halted to Mode.VPN, env.store.status.value)
            assertEquals(AppStatus.Halted, env.store.telemetry.value.status)
            assertEquals(
                FailureReason.NativeError("telemetry boom"),
                (env.store.eventHistory.single() as ServiceEvent.Failed).reason,
            )
            assertNull(env.runtimeRegistry.current(Mode.VPN))
            assertEquals(1, env.bridgeFactory.bridge.stopCount)
            assertTrue(env.tunnelProvider.session.closed)
            assertEquals(1, env.factory.lastRuntime.stopCount)
        }

    @Test
    fun vpnTunnelEstablishFailureHaltsAndClosesProxy() =
        runTest {
            val env =
                newEnv().also {
                    it.tunnelProvider.establishFailure = IllegalStateException("VPN permission denied")
                }

            env.startCaptured()
            runCurrent()

            assertEquals(AppStatus.Halted to Mode.VPN, env.store.status.value)
            assertTrue(env.store.eventHistory.single() is ServiceEvent.Failed)
            assertEquals(1, env.factory.lastRuntime.stopCount)
        }

    @Test
    fun vpnConsentRevocationTransitionsToPermissionFailureAndStops() =
        runTest {
            val env = newEnv()

            env.startCaptured()
            runCurrent()

            env.permissionWatchdog.emit(
                PermissionChangeEvent(
                    kind = PermissionChangeEvent.KIND_VPN_CONSENT,
                    detectedAt = 2_000L,
                ),
            )
            repeat(3) { runCurrent() }

            assertEquals(AppStatus.Halted to Mode.VPN, env.store.status.value)
            val failure = env.store.eventHistory.last() as ServiceEvent.Failed
            assertEquals(FailureReason.PermissionLost("VPN"), failure.reason)
            assertNull(env.runtimeRegistry.current(Mode.VPN))
        }

    @Test
    fun vpnConsentRevocationIsPublishedWhileTransportFailoverHoldsTheLifecycleMutex() =
        runTest {
            val stopGate = CompletableDeferred<Unit>()
            var runtimeIndex = 0
            val target = TransportFailoverTarget(RelayKindVlessReality, "reserve-profile")
            val env =
                newEnv(
                    resolutions =
                        listOf(
                            sampleResolution(mode = Mode.VPN, policySignature = "initial"),
                            sampleResolution(
                                mode = Mode.VPN,
                                policySignature = "transport-failover",
                                proxyPreferences =
                                    RipDpiProxyUIPreferences(
                                        relay =
                                            RipDpiRelayConfig(
                                                enabled = true,
                                                kind = target.transportKind,
                                                profileId = target.profileId,
                                            ),
                                    ),
                            ),
                        ),
                    runtimeFactory = { events ->
                        TestProxyRuntime(events).also { runtime ->
                            if (runtimeIndex++ == 0) runtime.beforeStop = { stopGate.await() }
                        }
                    },
                    relayRuntimeConfig =
                        sampleResolvedRelayConfig(
                            kind = target.transportKind,
                            profileId = target.profileId,
                        ).copy(udpEnabled = true),
                )
            env.startCaptured()
            runCurrent()
            val requestId = env.transportFailoverApplyTracker.begin()
            backgroundScope.launch { env.coordinator.restartAfterTransportFailover(requestId, target) }
            runCurrent()

            env.permissionWatchdog.emit(
                PermissionChangeEvent(kind = PermissionChangeEvent.KIND_VPN_CONSENT, detectedAt = 2_000L),
            )
            runCurrent()

            val failure = env.store.eventHistory.last() as ServiceEvent.Failed
            assertEquals(FailureReason.PermissionLost("VPN"), failure.reason)
            assertEquals(AppStatus.Halted to Mode.VPN, env.store.status.value)
            assertNotNull(env.runtimeRegistry.current(Mode.VPN))

            stopGate.complete(Unit)
            repeat(3) { runCurrent() }

            assertEquals(AppStatus.Halted to Mode.VPN, env.store.status.value)
            assertTrue(env.store.eventHistory.last() is ServiceEvent.Failed)
            assertNull(env.runtimeRegistry.current(Mode.VPN))
            assertTrue(env.tunnelProvider.session.closed)
        }

    @Test
    fun localNetworkRevocationStopsOnlyDependentVpnRuntime() =
        runTest {
            val env =
                newEnv(
                    resolutions = listOf(sampleResolution(mode = Mode.VPN, localNetworkDependent = true)),
                )

            env.startCaptured()
            runCurrent()
            env.permissionWatchdog.emit(
                PermissionChangeEvent(PermissionChangeEvent.KIND_LOCAL_NETWORK, detectedAt = 2_000L),
            )
            repeat(3) { runCurrent() }

            assertEquals(AppStatus.Halted to Mode.VPN, env.store.status.value)
            val failure = env.store.eventHistory.last() as ServiceEvent.Failed
            assertEquals(FailureReason.PermissionLost(LocalNetworkPermission), failure.reason)
            assertNull(env.runtimeRegistry.current(Mode.VPN))
        }

    @Test
    fun localNetworkRevocationLeavesPublicVpnRuntimeRunning() =
        runTest {
            val env = newEnv()

            env.startCaptured()
            runCurrent()
            env.permissionWatchdog.emit(
                PermissionChangeEvent(PermissionChangeEvent.KIND_LOCAL_NETWORK, detectedAt = 2_000L),
            )
            repeat(3) { runCurrent() }

            assertEquals(AppStatus.Running to Mode.VPN, env.store.status.value)
            assertTrue(env.store.eventHistory.none { it is ServiceEvent.Failed })
            assertNotNull(env.runtimeRegistry.current(Mode.VPN))
        }

    @Test
    fun vpnProtectFailureTransitionsToFailedAndStops() =
        runTest {
            val env = newEnv()

            env.startCaptured()
            runCurrent()

            env.vpnProtectFailureMonitor.report(
                VpnProtectFailureEvent(
                    fd = 42,
                    reason = FailureReason.PermissionLost("VPN"),
                    detail = "VpnService.protect() returned false",
                    detectedAt = 2_000L,
                ),
            )
            repeat(3) { runCurrent() }

            assertEquals(AppStatus.Halted to Mode.VPN, env.store.status.value)
            val failure = env.store.eventHistory.last() as ServiceEvent.Failed
            assertEquals(FailureReason.PermissionLost("VPN"), failure.reason)
            assertNull(env.runtimeRegistry.current(Mode.VPN))
        }

    @Test
    fun `protect failure keeps the VPN running while the consent is held`() =
        runTest {
            val env = newEnv()
            env.host.vpnConsentRevoked = false

            env.startCaptured()
            runCurrent()

            env.vpnProtectFailureMonitor.report(
                VpnProtectFailureEvent(
                    fd = 42,
                    reason = FailureReason.PermissionLost("VPN"),
                    detail = "VpnService.protect() returned false",
                    detectedAt = 2_000L,
                ),
            )
            repeat(3) { runCurrent() }

            assertTrue(env.store.eventHistory.none { it is ServiceEvent.Failed })
            assertNotNull(env.runtimeRegistry.current(Mode.VPN))
        }

    @Test
    fun vpnProtectFailureImmediatelyAfterStartIsObserved() =
        runTest {
            val env = newEnv()
            env.startCaptured()
            env.vpnProtectFailureMonitor.report(
                VpnProtectFailureEvent(
                    fd = 42,
                    reason = FailureReason.PermissionLost("VPN"),
                    detail = "VpnService.protect() returned false",
                    detectedAt = 2_000L,
                ),
            )
            repeat(3) { runCurrent() }

            assertEquals(AppStatus.Halted to Mode.VPN, env.store.status.value)
            assertNull(env.runtimeRegistry.current(Mode.VPN))
        }

    @Test
    fun handoverFailureInVpnModeRetainsFailClosedTunUntilExplicitStop() =
        runTest {
            val initialFingerprint = sampleFingerprint()
            val newFingerprint = sampleFingerprint(dnsServers = listOf("8.8.4.4"))
            var callCount = 0
            val env =
                newEnv(
                    fingerprint = initialFingerprint,
                    resolutions =
                        listOf(
                            sampleResolution(mode = Mode.VPN, policySignature = "initial"),
                            sampleResolution(mode = Mode.VPN, policySignature = "handover"),
                        ),
                    runtimeFactory = { events ->
                        callCount += 1
                        if (callCount > 1) {
                            TestProxyRuntime(events).apply { startFailure = IOException("restart boom") }
                        } else {
                            TestProxyRuntime(events)
                        }
                    },
                )

            env.startCaptured()
            runCurrent()

            env.handoverMonitor.emit(
                NetworkHandoverEvent(
                    previousFingerprint = initialFingerprint,
                    currentFingerprint = newFingerprint,
                    classification = "transport_switch",
                    occurredAt = 2_000L,
                ),
            )
            // Exhaust exponential backoff retries: 2s + 4s + 8s + 16s = 30s
            advanceTimeBy(31_000L)
            repeat(6) { runCurrent() }

            assertEquals(AppStatus.Blocked to Mode.VPN, env.store.status.value)
            assertTrue(env.store.eventHistory.any { it is ServiceEvent.Failed })
            assertNotNull(env.runtimeRegistry.current(Mode.VPN))
            assertFalse(env.tunnelProvider.session.closed)

            env.coordinator.stop()
            runCurrent()

            assertTrue(env.tunnelProvider.session.closed)
            assertNull(env.runtimeRegistry.current(Mode.VPN))
        }

    @Test
    fun networkReturnRecoversExhaustedHandoverWithTunBarrier() =
        runTest {
            val initial = sampleFingerprint()
            val obsoleteBridge = TestTun2SocksBridge()
            val replacementBridge = TestTun2SocksBridge()
            var proxyStartupFails = false
            val env =
                newEnv(
                    fingerprint = initial,
                    resolutions = listOf(plainDnsResolution()),
                    additionalTunnelBridges = listOf(obsoleteBridge, replacementBridge),
                    runtimeFactory = { events ->
                        TestProxyRuntime(events).apply {
                            if (proxyStartupFails) startFailure = IOException("network unavailable")
                        }
                    },
                )
            val originalTun = env.tunnelProvider.session

            env.startCaptured()
            runCurrent()
            val originalRuntime = checkNotNull(env.runtimeRegistry.current(Mode.VPN))
            proxyStartupFails = true
            val lost = initial.copy(dnsServers = listOf("192.0.2.53"))
            env.handoverMonitor.emit(NetworkHandoverEvent(initial, lost, "link_refresh", 2_000L))
            advanceTimeBy(31_000L)
            runCurrent()

            assertEquals(AppStatus.Blocked to Mode.VPN, env.store.status.value)
            assertFalse(originalTun.closed)
            assertEquals(1, env.bridgeFactory.bridge.stopCount)
            assertEquals(6, env.events.count { it == "proxy:start" })

            env.handoverMonitor.emit(NetworkHandoverEvent(lost, null, "connectivity_loss", 33_000L))
            val unvalidated = initial.copy(networkValidated = false)
            env.handoverMonitor.emit(NetworkHandoverEvent(null, unvalidated, "connectivity_restore", 34_000L))
            runCurrent()
            assertEquals(AppStatus.Blocked to Mode.VPN, env.store.status.value)
            assertFalse(originalTun.closed)

            proxyStartupFails = false
            val obsoleteTun = TestVpnTunnelSession(tunFd = 8)
            val allowObsoleteStart = CompletableDeferred<Unit>()
            obsoleteBridge.beforeStart = { allowObsoleteStart.await() }
            env.tunnelProvider.session = obsoleteTun
            env.tunnelProvider.beforeEstablish = { assertFalse(originalTun.closed) }
            env.handoverMonitor.emit(NetworkHandoverEvent(unvalidated, initial, "link_refresh", 35_000L))
            runCurrent()
            assertEquals(obsoleteTun.tunFd, obsoleteBridge.startedTunFd)

            env.handoverMonitor.emit(NetworkHandoverEvent(initial, null, "connectivity_loss", 36_000L))
            runCurrent()
            allowObsoleteStart.complete(Unit)
            runCurrent()
            assertEquals(AppStatus.Blocked to Mode.VPN, env.store.status.value)
            assertEquals(1, obsoleteBridge.stopCount)
            assertFalse(obsoleteTun.closed)

            val replacementTun = TestVpnTunnelSession(tunFd = 9)
            env.tunnelProvider.session = replacementTun
            env.tunnelProvider.beforeEstablish = { assertFalse(obsoleteTun.closed) }
            env.handoverMonitor.emit(NetworkHandoverEvent(null, initial, "connectivity_restore", 37_000L))
            advanceTimeBy(1_000L)
            runCurrent()

            assertEquals(AppStatus.Running to Mode.VPN, env.store.status.value)
            assertSame(originalRuntime, env.runtimeRegistry.current(Mode.VPN))
            assertTrue(originalTun.closed)
            assertFalse(replacementTun.closed)
            assertEquals(replacementTun.tunFd, replacementBridge.startedTunFd)
            assertEquals(
                NetworkHandoverStates.RuntimeReady,
                env.store.telemetry.value.networkHandoverState,
            )
            assertEquals(0, env.host.stopsAfterQueuedCommands)
        }

    @Test
    fun exhaustedHandoverResolutionFailureRevokesDiagnosticsRouteLease() =
        runTest {
            val initialFingerprint = sampleFingerprint()
            val newFingerprint = sampleFingerprint(dnsServers = listOf("8.8.4.4"))
            val env =
                newEnv(
                    fingerprint = initialFingerprint,
                    resolutions = listOf(sampleResolution(mode = Mode.VPN, policySignature = "initial")),
                )

            env.startCaptured()
            runCurrent()
            assertNotNull(env.runtimeRegistry.current(Mode.VPN)?.diagnosticsInPathRouteLease)
            env.resolver.handoverFailure = IllegalStateException("handover policy unavailable")

            env.handoverMonitor.emit(
                NetworkHandoverEvent(
                    previousFingerprint = initialFingerprint,
                    currentFingerprint = newFingerprint,
                    classification = "transport_switch",
                    occurredAt = 2_000L,
                ),
            )
            listOf(2_000L, 4_000L, 8_000L, 16_000L).forEach { delay ->
                advanceTimeBy(delay)
                runCurrent()
            }
            runCurrent()

            assertEquals(5, env.resolver.calls.count { it.handoverClassification == "transport_switch" })
            assertEquals(1, env.bridgeFactory.bridge.stopCount)
            assertEquals(AppStatus.Blocked to Mode.VPN, env.store.status.value)
            assertNotNull(env.runtimeRegistry.current(Mode.VPN))
            assertFalse(env.tunnelProvider.session.closed)
            assertNull(env.runtimeRegistry.current(Mode.VPN)?.diagnosticsInPathRouteLease)
        }

    @Test
    fun xrayFailureStatusWaitsForPausedFailClosedBarrier() =
        runTest {
            val initialFingerprint = sampleFingerprint()
            val newFingerprint = sampleFingerprint(dnsServers = listOf("8.8.4.4"))
            val selectionStore = FakeSelectionStore()
            val profileStore = FakeDurableXrayProfileStore()
            selectionStore.set(XrayProviderSelectionRecord.of(VpnProviderKind.Xray, "default"))
            profileStore.save("default", xrayProfile())
            val xrayBridge = FakeXrayNativeBridge()
            val env =
                newEnv(
                    fingerprint = initialFingerprint,
                    resolutions = listOf(sampleResolution(mode = Mode.VPN, policySignature = "initial")),
                    xrayProviderSessionControllerFactory = { tunnelRuntime, dispatcher ->
                        buildXrayProviderSessionController(
                            vpnTunnelRuntime = tunnelRuntime,
                            xrayBridge = xrayBridge,
                            selectionStore = selectionStore,
                            profileStore = profileStore,
                            dispatcher = dispatcher,
                        )
                    },
                )
            val stopEntered = CompletableDeferred<Unit>()
            val allowStop = CompletableDeferred<Unit>()

            env.startCaptured()
            runCurrent()
            env.bridgeFactory.bridge.beforeStop = {
                stopEntered.complete(Unit)
                allowStop.await()
            }
            repeat(5) {
                env.resolver.enqueueFailure(IllegalStateException("handover policy unavailable"))
            }

            env.handoverMonitor.emit(
                NetworkHandoverEvent(
                    previousFingerprint = initialFingerprint,
                    currentFingerprint = newFingerprint,
                    classification = "transport_switch",
                    occurredAt = 2_000L,
                ),
            )
            advanceTimeBy(31_000L)
            repeat(6) { runCurrent() }

            assertTrue(stopEntered.isCompleted)
            assertEquals(AppStatus.Running to Mode.VPN, env.store.status.value)
            assertEquals(1, env.bridgeFactory.bridge.stopCount)
            assertFalse(env.tunnelProvider.session.closed)

            allowStop.complete(Unit)
            repeat(6) { runCurrent() }

            assertEquals(AppStatus.Blocked to Mode.VPN, env.store.status.value)
            assertFalse(env.tunnelProvider.session.closed)
            assertEquals(1, env.bridgeFactory.bridge.stopCount)
        }

    @Test
    fun stopDuringPausedXrayFailureRetentionWaitsForCleanupGeneration() =
        runTest {
            val initialFingerprint = sampleFingerprint()
            val newFingerprint = sampleFingerprint(dnsServers = listOf("8.8.4.4"))
            val selectionStore = FakeSelectionStore()
            val profileStore = FakeDurableXrayProfileStore()
            selectionStore.set(XrayProviderSelectionRecord.of(VpnProviderKind.Xray, "default"))
            profileStore.save("default", xrayProfile())
            val xrayBridge = FakeXrayNativeBridge()
            val env =
                newEnv(
                    fingerprint = initialFingerprint,
                    resolutions = listOf(sampleResolution(mode = Mode.VPN, policySignature = "initial")),
                    xrayProviderSessionControllerFactory = { tunnelRuntime, dispatcher ->
                        buildXrayProviderSessionController(
                            vpnTunnelRuntime = tunnelRuntime,
                            xrayBridge = xrayBridge,
                            selectionStore = selectionStore,
                            profileStore = profileStore,
                            dispatcher = dispatcher,
                        )
                    },
                )
            val stopEntered = CompletableDeferred<Unit>()
            val allowStop = CompletableDeferred<Unit>()

            env.startCaptured()
            runCurrent()
            env.bridgeFactory.bridge.beforeStop = {
                stopEntered.complete(Unit)
                allowStop.await()
            }
            repeat(5) {
                env.resolver.enqueueFailure(IllegalStateException("handover policy unavailable"))
            }
            env.handoverMonitor.emit(
                NetworkHandoverEvent(
                    previousFingerprint = initialFingerprint,
                    currentFingerprint = newFingerprint,
                    classification = "transport_switch",
                    occurredAt = 2_000L,
                ),
            )
            advanceTimeBy(31_000L)
            repeat(6) { runCurrent() }
            assertTrue(stopEntered.isCompleted)
            assertEquals(AppStatus.Running to Mode.VPN, env.store.status.value)

            val stopJob = launch { env.coordinator.stop() }
            runCurrent()

            assertFalse(stopJob.isCompleted)
            assertFalse(env.tunnelProvider.session.closed)
            assertEquals(1, env.bridgeFactory.bridge.stopCount)

            allowStop.complete(Unit)
            repeat(8) { runCurrent() }
            stopJob.join()

            assertTrue(env.tunnelProvider.session.closed)
            assertNull(env.runtimeRegistry.current(Mode.VPN))
            assertEquals(1, env.bridgeFactory.bridge.stopCount)
        }

    @Test
    fun exhaustedHandoverResolutionFailureQuiescesActiveXrayForwarding() =
        runTest {
            val initialFingerprint = sampleFingerprint()
            val newFingerprint = sampleFingerprint(dnsServers = listOf("8.8.4.4"))
            val selectionStore = FakeSelectionStore()
            val profileStore = FakeDurableXrayProfileStore()
            selectionStore.set(XrayProviderSelectionRecord.of(VpnProviderKind.Xray, "default"))
            profileStore.save("default", xrayProfile())
            val xrayBridge = FakeXrayNativeBridge()
            val env =
                newEnv(
                    fingerprint = initialFingerprint,
                    resolutions = listOf(sampleResolution(mode = Mode.VPN, policySignature = "initial")),
                    xrayProviderSessionControllerFactory = { tunnelRuntime, dispatcher ->
                        buildXrayProviderSessionController(
                            vpnTunnelRuntime = tunnelRuntime,
                            xrayBridge = xrayBridge,
                            selectionStore = selectionStore,
                            profileStore = profileStore,
                            dispatcher = dispatcher,
                        )
                    },
                )

            env.startCaptured()
            runCurrent()
            assertNotNull(env.runtimeRegistry.current(Mode.VPN))
            assertEquals(1, xrayBridge.startCount)
            assertTrue(
                env.bridgeFactory.bridge.startedConfigs
                    .isNotEmpty(),
            )
            assertEquals(0, env.bridgeFactory.bridge.stopCount)
            repeat(5) {
                env.resolver.enqueueFailure(IllegalStateException("handover policy unavailable"))
            }

            env.handoverMonitor.emit(
                NetworkHandoverEvent(
                    previousFingerprint = initialFingerprint,
                    currentFingerprint = newFingerprint,
                    classification = "transport_switch",
                    occurredAt = 2_000L,
                ),
            )
            advanceTimeBy(31_000L)
            repeat(6) { runCurrent() }

            assertEquals(AppStatus.Blocked to Mode.VPN, env.store.status.value)
            assertNotNull(env.runtimeRegistry.current(Mode.VPN))
            assertFalse(env.tunnelProvider.session.closed)
            assertEquals(1, env.bridgeFactory.bridge.stopCount)
        }

    @Test
    fun exhaustedHandoverWithProxyStopFailureStillSealsTunForwarding() =
        runTest {
            val initialFingerprint = sampleFingerprint()
            val newFingerprint = sampleFingerprint(dnsServers = listOf("8.8.4.4"))
            var runtimeCount = 0
            val env =
                newEnv(
                    fingerprint = initialFingerprint,
                    resolutions =
                        listOf(
                            sampleResolution(mode = Mode.VPN, policySignature = "initial"),
                            sampleResolution(mode = Mode.VPN, policySignature = "handover"),
                        ),
                    runtimeFactory = { events ->
                        runtimeCount += 1
                        TestProxyRuntime(events).apply {
                            if (runtimeCount > 1) {
                                startFailure = IOException("proxy restart boom")
                                stopFailure = IOException("proxy stop boom")
                            }
                        }
                    },
                )

            env.startCaptured()
            runCurrent()
            env.handoverMonitor.emit(
                NetworkHandoverEvent(
                    previousFingerprint = initialFingerprint,
                    currentFingerprint = newFingerprint,
                    classification = "transport_switch",
                    occurredAt = 2_000L,
                ),
            )
            advanceTimeBy(31_000L)
            repeat(5) { runCurrent() }

            assertEquals(AppStatus.Blocked to Mode.VPN, env.store.status.value)
            assertNotNull(env.runtimeRegistry.current(Mode.VPN))
            assertFalse(env.tunnelProvider.session.closed)
            assertEquals(1, env.bridgeFactory.bridge.stopCount)
        }

    @Test
    fun incompleteProxyStopPreventsVpnReplacementSession() =
        runTest {
            val env = buildStaleProxyExitEnv()

            env.startCaptured()
            runCurrent()
            val originalSession = env.runtimeRegistry.current(Mode.VPN)

            env.handoverMonitor.emit(
                NetworkHandoverEvent(
                    previousFingerprint = env.initialFingerprint,
                    currentFingerprint = env.newFingerprint,
                    classification = "transport_switch",
                    occurredAt = 2_000L,
                ),
            )
            advanceTimeBy(5_000L)
            repeat(4) { runCurrent() }

            env.oldRuntime.complete(23)
            repeat(3) { runCurrent() }

            assertEquals(AppStatus.Blocked to Mode.VPN, env.store.status.value)
            assertTrue(env.store.eventHistory.any { it is ServiceEvent.Failed })
            // The engine death keeps the original session as a blocking barrier instead of a replacement.
            assertSame(originalSession, env.runtimeRegistry.current(Mode.VPN))
        }

    private data class StaleProxyExitEnv(
        val commands: TestRuntimeCommandSource,
        val coordinator: VpnServiceRuntimeCoordinator,
        val store: TestServiceStateStore,
        val handoverMonitor: TestNetworkHandoverMonitor,
        val runtimeRegistry: DefaultServiceRuntimeRegistry,
        val oldRuntime: DelayedStopVpnProxyRuntime,
        val newFingerprint: com.poyka.ripdpi.data.network.NetworkFingerprint,
        val initialFingerprint: com.poyka.ripdpi.data.network.NetworkFingerprint,
    ) {
        suspend fun startCaptured() =
            commands.start(store.status.value.first == AppStatus.Running && runtimeRegistry.current(Mode.VPN) != null) {
                coordinator.start()
            }
    }

    private fun TestScope.buildStaleProxyExitEnv(): StaleProxyExitEnv {
        val commands = TestRuntimeCommandSource(Mode.VPN)
        val dispatcher = StandardTestDispatcher(testScheduler)
        val store = TestServiceStateStore()
        val events = mutableListOf<String>()
        val host = TestVpnServiceHost(backgroundScope)
        val initialFingerprint = sampleFingerprint()
        val newFingerprint = sampleFingerprint(dnsServers = listOf("8.8.8.8"))
        val resolver =
            TestConnectionPolicyResolver(
                sampleResolution(mode = Mode.VPN, policySignature = "initial"),
            ).also {
                it.enqueue(
                    sampleResolution(mode = Mode.VPN, policySignature = "initial"),
                    sampleResolution(mode = Mode.VPN, policySignature = "handover"),
                )
            }
        val runtimeRegistry = DefaultServiceRuntimeRegistry()
        val handoverMonitor = TestNetworkHandoverMonitor()
        val oldRuntime = DelayedStopVpnProxyRuntime(events)
        val newRuntime =
            TestProxyRuntime(events).apply {
                telemetry = telemetry.copy(listenerAddress = "127.0.0.1:18081")
            }
        val proxyFactory =
            object : RipDpiProxyFactory {
                private var calls = 0

                override fun create() =
                    when (calls++) {
                        0 -> oldRuntime
                        else -> newRuntime
                    }
            }
        val coordinator =
            buildStaleProxyExitCoordinator(
                commands = commands,
                dispatcher = dispatcher,
                store = store,
                events = events,
                host = host,
                initialFingerprint = initialFingerprint,
                resolver = resolver,
                runtimeRegistry = runtimeRegistry,
                handoverMonitor = handoverMonitor,
                proxyFactory = proxyFactory,
            )
        return StaleProxyExitEnv(
            commands = commands,
            coordinator = coordinator,
            store = store,
            handoverMonitor = handoverMonitor,
            runtimeRegistry = runtimeRegistry,
            oldRuntime = oldRuntime,
            newFingerprint = newFingerprint,
            initialFingerprint = initialFingerprint,
        )
    }

    private fun TestScope.buildStaleProxyExitCoordinator(
        commands: TestRuntimeCommandSource,
        dispatcher: kotlinx.coroutines.CoroutineDispatcher,
        store: TestServiceStateStore,
        events: MutableList<String>,
        host: TestVpnServiceHost,
        initialFingerprint: com.poyka.ripdpi.data.network.NetworkFingerprint,
        resolver: TestConnectionPolicyResolver,
        runtimeRegistry: DefaultServiceRuntimeRegistry,
        handoverMonitor: TestNetworkHandoverMonitor,
        proxyFactory: RipDpiProxyFactory,
    ): VpnServiceRuntimeCoordinator {
        val overrides = TestResolverOverrideStore()
        val clock = TestServiceClock(now = 1_000L)
        val appSettingsRepository = TestAppSettingsRepository()
        val tunnelRuntime = buildTestVpnTunnelRuntime(host, appSettingsRepository, events)
        return VpnServiceRuntimeCoordinator(
            vpnHost = host,
            resolverOverrideStore = overrides,
            vpnProtectFailureMonitor = TestVpnProtectFailureMonitor(),
            vpnTunnelRuntime = tunnelRuntime,
            resolverRefreshPlanner =
                VpnResolverRefreshPlanner(connectionPolicyResolver = resolver, resolverOverrideStore = overrides),
            encryptedDnsFailoverController =
                VpnEncryptedDnsFailoverController(
                    resolverOverrideStore = overrides,
                    networkDnsPathPreferenceStore = TestNetworkDnsPathPreferenceStore(),
                    networkDnsBlockedPathStore = TestNetworkDnsBlockedPathStore(),
                    networkFingerprintProvider = TestNetworkFingerprintProvider(initialFingerprint),
                    clock = clock,
                ),
            ioDispatcher = dispatcher,
            clock = clock,
            environment =
                ServiceRuntimeEnvironment(
                    connectionPolicyResolver = resolver,
                    serviceRuntimeRegistry = runtimeRegistry,
                    rememberedNetworkPolicyStore = TestRememberedNetworkPolicyStore(),
                    networkHandoverMonitor = handoverMonitor,
                    policyHandoverEventStore = TestPolicyHandoverEventStore(),
                    permissionWatchdog = TestPermissionWatchdog(),
                ),
            services =
                VpnCoordinatorServices(
                    supervisors =
                        ProxyRuntimeSupervisorBundle(
                            upstreamRelaySupervisor = buildTestUpstreamRelaySupervisor(backgroundScope, dispatcher),
                            warpRuntimeSupervisor = buildTestWarpRuntimeSupervisor(backgroundScope, dispatcher),
                            amneziaWgRuntimeSupervisor =
                                buildTestAmneziaWgRuntimeSupervisor(
                                    backgroundScope,
                                    dispatcher,
                                ),
                            proxyRuntimeSupervisor =
                                ProxyRuntimeSupervisor(
                                    scope = backgroundScope,
                                    dispatcher = dispatcher,
                                    ripDpiProxyFactory = proxyFactory,
                                    networkSnapshotProvider = TestNativeNetworkSnapshotProvider(),
                                ),
                            ruleServerRelays = null,
                        ),
                    autolearnActivationReceiptPublisher = testAutolearnActivationReceiptPublisher(),
                    statusReporter =
                        ServiceStatusReporter(
                            mode = Mode.VPN,
                            sender = com.poyka.ripdpi.data.status.Sender.VPN,
                            serviceStateStore = store,
                            networkFingerprintProvider = TestNetworkFingerprintProvider(initialFingerprint),
                            telemetryFingerprintHasher = TestTelemetryFingerprintHasher(),
                            runtimeExperimentSelectionProvider = StaticRuntimeExperimentSelectionProvider,
                            clock = clock,
                        ),
                    appSettingsRepository = appSettingsRepository,
                    configurationLifecycle =
                        RuntimeConfigurationLifecycle(
                            AppliedRuntimeConfigurationStore(
                                testRuntimeAppliedReceiptConsumer(
                                    commands.authority,
                                ),
                            ),
                            RuntimeConfigurationIdentityFactory(),
                        ),
                    transportFailoverApplyTracker = TransportFailoverApplyTracker(),
                    screenStateObserver = TestScreenStateObserver(),
                    directPathPolicyTelemetryConsumer = NoOpDirectPathPolicyTelemetryConsumer,
                    packetBackendRuntime = LocalPacketBackendRuntime,
                ),
        )
    }

    private fun buildTestVpnTunnelRuntime(
        host: TestVpnServiceHost,
        appSettingsRepository: TestAppSettingsRepository,
        events: MutableList<String>,
    ): VpnTunnelRuntime =
        VpnTunnelRuntime(
            vpnHost = host,
            appSettingsRepository = appSettingsRepository,
            proxyGroupRepository = TestProxyGroupRepository(),
            tun2SocksBridgeFactory = TestTun2SocksBridgeFactory(TestTun2SocksBridge(events)),
            vpnTunnelSessionProvider =
                TestVpnTunnelSessionProvider(
                    events = events,
                    session = TestVpnTunnelSession(events = events),
                ),
        )

    private fun buildXrayProviderSessionController(
        vpnTunnelRuntime: VpnTunnelRuntime,
        xrayBridge: FakeXrayNativeBridge,
        selectionStore: FakeSelectionStore,
        profileStore: FakeDurableXrayProfileStore,
        dispatcher: kotlinx.coroutines.CoroutineDispatcher,
    ): XrayProviderSessionController {
        val renderedConfig = arrayOfNulls<String>(1)
        val startParamsHolder = XrayTunnelStartParamsHolder()
        val owner = XrayRuntimeOwner(xrayBridge, dispatcher)
        val orchestrator =
            XrayProviderOrchestrator(
                xrayRuntimeFactory = { cfg -> RipDpiXrayRuntime(owner, cfg) },
                tunnel =
                    XrayManagedTunnel(
                        vpnTunnelRuntime = vpnTunnelRuntime,
                        startParamsProvider = startParamsHolder::require,
                    ),
                protectController = XrayProtectController { true },
                renderedConfigProvider = { checkNotNull(renderedConfig[0]) },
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
            renderedConfigSink = { renderedConfig[0] = it },
            lastProtectFailureDetail = { null },
        )
    }

    private fun xrayProfile(): XrayProfile =
        XrayProfile(
            name = "Tokyo",
            outbound =
                XrayProfile.Outbound(
                    serverAddress = "198.51.100.1",
                    serverPort = 8443,
                    uuid = "11111111-2222-3333-4444-555555555555",
                    security = XrayProfile.Security.REALITY,
                    network = XrayProfile.Network.TCP,
                    reality =
                        XrayProfile.Reality(
                            publicKey = "AAECAwQFBgcICQoLDA0ODxAREhMUFRYXGBkaGxwdHh8",
                            serverName = "www.cloudflare.com",
                            shortId = "ab12",
                        ),
                ),
        )

    private fun destinationPolicy(action: DestinationRoutingAction): DestinationRoutingPolicy =
        (
            DestinationRoutingPolicyCompiler.compile(
                listOf(
                    RuleEntity(
                        id = 1,
                        domains = "direct.example",
                        outboundTag =
                            when (action) {
                                DestinationRoutingAction.TUNNELED -> OutboundTag.Proxy
                                DestinationRoutingAction.DIRECT -> OutboundTag.Bypass
                                DestinationRoutingAction.BLOCK -> OutboundTag.Block
                                DestinationRoutingAction.UPSTREAM -> OutboundTag.Profile(1)
                            },
                    ),
                ),
            ) as DestinationRoutingPolicyCompileResult.Success
        ).policy

    private fun routingResolution(
        action: DestinationRoutingAction,
        signature: String,
    ): ConnectionPolicyResolution {
        val policy = destinationPolicy(action)
        val settings =
            AppSettingsSerializer.defaultValue
                .toBuilder()
                .setDnsMode(DnsModeEncrypted)
                .build()
        return sampleResolution(
            mode = Mode.VPN,
            settings = settings,
            activeDns = settings.activeDnsSettings(),
            proxyPreferences = RipDpiProxyUIPreferences(destinationRouting = policy),
            policySignature = signature,
            appliedPolicy = null,
        ).copy(destinationRoutingDigest = policy.canonicalDigest)
    }

    private fun buildTestUpstreamRelaySupervisor(
        scope: kotlinx.coroutines.CoroutineScope,
        dispatcher: kotlinx.coroutines.CoroutineDispatcher,
    ): UpstreamRelaySupervisor =
        UpstreamRelaySupervisor(
            scope = scope,
            dispatcher = dispatcher,
            relayFactory = TestRipDpiRelayFactory(),
            naiveProxyRuntimeFactory = TestNaiveProxyRuntimeFactory(),
            relayProfileStore = TestRelayProfileStore(),
            selectorRelayRuntimeProfileResolver = TestSelectorRelayRuntimeProfileResolver(),
            relayCredentialStore = TestRelayCredentialStore(),
        )

    private fun buildTestWarpRuntimeSupervisor(
        scope: kotlinx.coroutines.CoroutineScope,
        dispatcher: kotlinx.coroutines.CoroutineDispatcher,
    ): WarpRuntimeSupervisor =
        WarpRuntimeSupervisor(
            scope = scope,
            dispatcher = dispatcher,
            warpFactory = TestRipDpiWarpFactory(),
            runtimeConfigResolver = TestWarpRuntimeConfigResolver(),
        )

    private fun buildTestAmneziaWgRuntimeSupervisor(
        scope: kotlinx.coroutines.CoroutineScope,
        dispatcher: kotlinx.coroutines.CoroutineDispatcher,
    ): AmneziaWgRuntimeSupervisor =
        AmneziaWgRuntimeSupervisor(
            scope = scope,
            dispatcher = dispatcher,
            amneziaWgFactory = NoOpRipDpiAmneziaWgFactory(),
            runtimeConfigResolver = TestAmneziaWgRuntimeConfigResolver(),
            activeRegistry = ActiveAwgRuntimeRegistry(),
        )

    @Test
    fun stopPreventsPendingResolverRefreshFromRebuildingTunnel() =
        runTest {
            val env = newEnv()

            env.startCaptured()
            runCurrent()

            val updatedSettings =
                AppSettingsSerializer.defaultValue
                    .toBuilder()
                    .setDnsMode(DnsModePlainUdp)
                    .setDnsIp("8.8.8.8")
                    .build()
            env.resolver.enqueue(
                sampleResolution(
                    mode = Mode.VPN,
                    settings = updatedSettings,
                    activeDns = updatedSettings.activeDnsSettings(),
                ),
            )

            env.coordinator.stop()
            runCurrent()
            advanceTimeBy(2_000L)
            repeat(4) { runCurrent() }

            assertEquals(AppStatus.Halted to Mode.VPN, env.store.status.value)
            assertEquals(1, env.bridgeFactory.bridge.startedConfigs.size)
            assertEquals(1, env.bridgeFactory.bridge.stopCount)
            assertEquals(1, env.factory.runtimes.size)
        }

    @Test
    fun connectedAppRoutingPresetChangeWaitsForExplicitPolicyApply() =
        runTest {
            val initialSettings =
                AppSettingsSerializer.defaultValue
                    .toBuilder()
                    .setAppRoutingPolicyMode("off")
                    .clearAppRoutingEnabledPresetIds()
                    .build()
            val updatedSettings =
                initialSettings
                    .toBuilder()
                    .setAppRoutingPolicyMode("prompt")
                    .addAppRoutingEnabledPresetIds("russian-mainstream")
                    .build()
            val repository = TestAppSettingsRepository(initialSettings)
            val env =
                newEnv(
                    resolutions =
                        listOf(
                            sampleResolution(
                                mode = Mode.VPN,
                                settings = initialSettings,
                                activeDns = initialSettings.activeDnsSettings(),
                            ),
                        ),
                    appSettingsRepository = repository,
                )
            env.host.appRoutingPlanResolver = { settings, _, _ ->
                VpnAppRoutingPlan.Disallow(settings.appRoutingEnabledPresetIdsList.toSet())
            }

            env.startCaptured()
            runCurrent()
            env.resolver.enqueue(
                sampleResolution(
                    mode = Mode.VPN,
                    settings = updatedSettings,
                    activeDns = updatedSettings.activeDnsSettings(),
                ),
            )
            repository.replace(updatedSettings)
            runCurrent()

            assertEquals(1, env.bridgeFactory.bridge.startedConfigs.size)
            assertEquals(0, env.bridgeFactory.bridge.stopCount)
            assertEquals(1, env.events.count { it == "vpn:establish" })
            assertTrue(
                requireNotNull(
                    env.runtimeRegistry.current(Mode.VPN),
                ).reloadConnectionPolicy(RuntimePolicyReloadIntent.Automatic) {
                    true
                },
            )
            runCurrent()
            assertEquals(2, env.bridgeFactory.bridge.startedConfigs.size)
            assertEquals(1, env.bridgeFactory.bridge.stopCount)
            assertEquals(2, env.events.count { it == "vpn:establish" })
        }

    @Test
    fun tunnelRefreshFailureTransitionsToFailedAndKeepsReplacementTunOpen() =
        runTest {
            val env = newEnv()
            env.startCaptured()
            runCurrent()
            val originalSession = env.tunnelProvider.session
            val replacementSession = TestVpnTunnelSession(tunFd = 8, events = env.events)
            env.tunnelProvider.session = replacementSession
            env.bridgeFactory.bridge.startFailure = IllegalStateException("replacement tunnel failed")
            env.resolver.enqueue(plainDnsResolution())

            advanceTimeBy(1_000L)
            repeat(3) { runCurrent() }

            assertTrue(env.store.eventHistory.last() is ServiceEvent.Failed)
            assertTrue(originalSession.closed)
            assertFalse(replacementSession.closed)
            assertNotNull(env.runtimeRegistry.current(Mode.VPN))
            assertEquals(2, env.bridgeFactory.bridge.stopCount)
        }

    @Test
    fun failedRuntimeStartClosesRetainedTunAndCreatesFreshSession() =
        runTest {
            val env = newEnv()
            env.startCaptured()
            runCurrent()
            val failedSession = TestVpnTunnelSession(tunFd = 8, events = env.events)
            env.tunnelProvider.session = failedSession
            env.bridgeFactory.bridge.startFailure = IllegalStateException("replacement tunnel failed")
            env.resolver.enqueue(plainDnsResolution())

            advanceTimeBy(1_000L)
            repeat(3) { runCurrent() }

            assertEquals(AppStatus.Blocked to Mode.VPN, env.store.status.value)
            assertFalse(failedSession.closed)

            val recoveredSession = TestVpnTunnelSession(tunFd = 9, events = env.events)
            env.tunnelProvider.session = recoveredSession
            env.bridgeFactory.bridge.startFailure = null
            env.resolver.enqueue(sampleResolution(mode = Mode.VPN, policySignature = "recovered"))

            env.startCaptured()
            runCurrent()

            assertEquals(AppStatus.Running to Mode.VPN, env.store.status.value)
            assertTrue(failedSession.closed)
            assertFalse(recoveredSession.closed)
            assertNotNull(env.runtimeRegistry.current(Mode.VPN))
            assertEquals(emptyList<Int?>(), env.host.stopRequests)
        }

    @Test
    fun explicitTransportActivationStartsColdRuntimeAndAcknowledgesExactTarget() =
        runTest {
            val target = TransportFailoverTarget(RelayKindVlessReality, "editor-profile")
            val resolution =
                sampleResolution(
                    mode = Mode.VPN,
                    proxyPreferences =
                        RipDpiProxyUIPreferences(
                            relay =
                                RipDpiRelayConfig(
                                    enabled = true,
                                    kind = target.transportKind,
                                    profileId = target.profileId,
                                ),
                        ),
                )
            val env =
                newEnv(
                    resolutions = listOf(resolution),
                    relayRuntimeConfig =
                        sampleResolvedRelayConfig(
                            kind = target.transportKind,
                            profileId = target.profileId,
                        ).copy(udpEnabled = true),
                )
            val requestId = env.transportFailoverApplyTracker.begin()
            env.commands.start(false) { env.coordinator.activateTransport(requestId, target) }
            runCurrent()
            assertEquals(
                TransportFailoverApplyOutcome.Applied,
                env.transportFailoverApplyTracker.awaitOutcome(requestId, timeoutMillis = 1L),
            )
            assertEquals(AppStatus.Running to Mode.VPN, env.store.status.value)
            assertEquals(1, env.bridgeFactory.bridge.startedConfigs.size)
            assertEquals(emptyList<Int?>(), env.host.stopRequests)
        }

    @Test
    fun explicitTransportActivationRetainsPendingNativeProxy() =
        runTest {
            val target = TransportFailoverTarget(RelayKindVlessReality, "editor-profile")
            val runtime =
                TestProxyRuntime().apply {
                    awaitReadyFailure = IOException("readiness failed")
                    stopFailure = IOException("stop failed")
                }
            val env =
                newEnv(
                    resolutions =
                        listOf(
                            sampleResolution(
                                mode = Mode.VPN,
                                proxyPreferences =
                                    RipDpiProxyUIPreferences(
                                        relay =
                                            RipDpiRelayConfig(
                                                enabled = true,
                                                kind = target.transportKind,
                                                profileId = target.profileId,
                                            ),
                                    ),
                            ),
                        ),
                    runtimeFactory = { runtime },
                    relayRuntimeConfig =
                        sampleResolvedRelayConfig(
                            kind = target.transportKind,
                            profileId = target.profileId,
                        ).copy(udpEnabled = true),
                )
            val requestId = env.transportFailoverApplyTracker.begin()

            env.commands.start(false) { env.coordinator.activateTransport(requestId, target) }

            assertEquals(
                TransportFailoverApplyOutcome.TimedOutInFlight,
                env.transportFailoverApplyTracker.awaitOutcome(requestId, timeoutMillis = 1L),
            )
            assertTrue(runtime.stopCount > 0)
            assertTrue(
                env.bridgeFactory.bridge.startedConfigs
                    .isEmpty(),
            )
        }

    @Test
    fun explicitTransportActivationRetainsPendingRelayAfterProxyCleanup() =
        runTest {
            val target = TransportFailoverTarget(RelayKindVlessReality, "editor-profile")
            val env =
                newEnv(
                    resolutions =
                        listOf(
                            sampleResolution(
                                mode = Mode.VPN,
                                proxyPreferences =
                                    RipDpiProxyUIPreferences(
                                        relay =
                                            RipDpiRelayConfig(
                                                enabled = true,
                                                kind = target.transportKind,
                                                profileId = target.profileId,
                                            ),
                                    ),
                            ),
                        ),
                    runtimeFactory = { events ->
                        TestProxyRuntime(events).apply { awaitReadyFailure = IOException("readiness failed") }
                    },
                    relayRuntimeFactory = { events ->
                        TestRelayRuntime(events).apply { stopFailure = IOException("stop failed") }
                    },
                    relayRuntimeConfig =
                        sampleResolvedRelayConfig(
                            kind = target.transportKind,
                            profileId = target.profileId,
                        ).copy(udpEnabled = true),
                )
            val requestId = env.transportFailoverApplyTracker.begin()

            env.commands.start(false) { env.coordinator.activateTransport(requestId, target) }

            assertEquals(
                TransportFailoverApplyOutcome.TimedOutInFlight,
                env.transportFailoverApplyTracker.awaitOutcome(requestId, timeoutMillis = 1L),
            )
            assertEquals(1, env.relayFactory.lastRuntime.stopCount)
            assertTrue(
                env.bridgeFactory.bridge.startedConfigs
                    .isEmpty(),
            )
        }

    @Test
    fun explicitTransportActivationRejectsMismatchedColdTargetBeforeStartingProxy() =
        runTest {
            val env = newEnv()
            val requestId = env.transportFailoverApplyTracker.begin()
            env.commands.start(false) {
                env.coordinator.activateTransport(requestId, TransportFailoverTarget(TransportKindAmneziaWg, "missing"))
            }
            runCurrent()
            assertEquals(
                TransportFailoverApplyOutcome.RollbackSafeFailure,
                env.transportFailoverApplyTracker.awaitOutcome(requestId, timeoutMillis = 1L),
            )
            assertTrue(env.factory.runtimes.isEmpty())
            assertTrue(
                env.bridgeFactory.bridge.startedConfigs
                    .isEmpty(),
            )
        }

    private fun plainDnsResolution(): ConnectionPolicyResolution {
        val settings =
            AppSettingsSerializer.defaultValue
                .toBuilder()
                .setDnsMode(DnsModePlainUdp)
                .setDnsIp("8.8.8.8")
                .build()
        return sampleResolution(mode = Mode.VPN, settings = settings, activeDns = settings.activeDnsSettings())
    }

    @Suppress("LongMethod")
    internal fun TestScope.newEnv(
        fingerprint: com.poyka.ripdpi.data.network.NetworkFingerprint? = sampleFingerprint(),
        resolutions: List<com.poyka.ripdpi.service.policy.ConnectionPolicyResolution> =
            listOf(sampleResolution(mode = Mode.VPN)),
        appSettingsRepository: TestAppSettingsRepository =
            TestAppSettingsRepository(resolutions.firstOrNull()?.settings ?: AppSettingsSerializer.defaultValue),
        runtimeFactory: (MutableList<String>) -> TestProxyRuntime = { events -> TestProxyRuntime(events) },
        relayRuntimeFactory: (MutableList<String>) -> TestRelayRuntime = { events -> TestRelayRuntime(events) },
        relayRuntimeConfig: ResolvedRipDpiRelayConfig = sampleResolvedRelayConfig(),
        transportFailoverRuntimeTimeoutMillis: Long = 60_000L,
        xrayProviderSessionControllerFactory:
            ((VpnTunnelRuntime, kotlinx.coroutines.CoroutineDispatcher) -> XrayProviderSessionController)? = null,
        additionalTunnelBridges: List<TestTun2SocksBridge> = emptyList(),
        relayActiveProbe: RelayActiveProbe = RelayActiveProbe { _, _, _ -> passingRelayProbe },
    ): Env {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val events = mutableListOf<String>()
        val store = TestServiceStateStore()
        val host = TestVpnServiceHost(backgroundScope)
        val commands = TestRuntimeCommandSource(Mode.VPN)
        val references =
            resolutions
                .mapNotNull { resolution ->
                    resolution.proxyPreferences
                        .relayConfigOrNull()
                        ?.takeIf { it.enabled }
                        ?.profileId
                        ?.takeIf(String::isNotBlank)
                        ?.let(com.poyka.ripdpi.data.runtime.state.ProfileUtilityReference::NativeRelay)
                }.toSet() +
                buildSet<com.poyka.ripdpi.data.runtime.state.ProfileUtilityReference> {
                    if (resolutions.any { it.proxyPreferences.relayConfigOrNull()?.enabled == true }) {
                        add(
                            com.poyka.ripdpi.data.runtime.state.ProfileUtilityReference
                                .NativeRelay(relayRuntimeConfig.profileId),
                        )
                    }
                    if (xrayProviderSessionControllerFactory != null) {
                        add(
                            com.poyka.ripdpi.data.runtime.state.ProfileUtilityReference
                                .Xray("default"),
                        )
                    }
                }
        if (references.isNotEmpty()) commands.authority.profileUtility.replaceCatalog(references)
        val catalog = checkNotNull(commands.authority.states.value).profileUtility.catalogGeneration
        val capturedResolutions = resolutions.map { it.copy(catalogGeneration = catalog) }
        val resolver = TestConnectionPolicyResolver(capturedResolutions.first())
        resolver.enqueue(*capturedResolutions.toTypedArray())
        val fingerprintProvider = TestNetworkFingerprintProvider(fingerprint)
        val factory = TestRipDpiProxyFactory { runtimeFactory(events) }
        val relayFactory = TestRipDpiRelayFactory { relayRuntimeFactory(events) }
        val warpFactory = TestRipDpiWarpFactory { TestWarpRuntime(events) }
        val bridgeFactory = TestTun2SocksBridgeFactory(TestTun2SocksBridge(events), additionalTunnelBridges)
        val tunnelProvider =
            TestVpnTunnelSessionProvider(
                events = events,
                session = TestVpnTunnelSession(events = events),
            )
        val runtimeRegistry = DefaultServiceRuntimeRegistry()
        val handoverMonitor = TestNetworkHandoverMonitor()
        val handoverEvents = TestPolicyHandoverEventStore()
        val permissionWatchdog = TestPermissionWatchdog()
        val vpnProtectFailureMonitor = TestVpnProtectFailureMonitor()
        val overrides = TestResolverOverrideStore()
        val preferredPaths = TestNetworkDnsPathPreferenceStore()
        val clock = TestServiceClock(now = 1_000L)
        val transportFailoverApplyTracker = TransportFailoverApplyTracker()
        val autolearnReceipts = mutableListOf<AutolearnActivationReceipt>()
        val tunnelRuntime =
            VpnTunnelRuntime(
                vpnHost = host,
                appSettingsRepository = appSettingsRepository,
                proxyGroupRepository = TestProxyGroupRepository(),
                tun2SocksBridgeFactory = bridgeFactory,
                vpnTunnelSessionProvider = tunnelProvider,
            )
        val xrayProviderSessionController =
            xrayProviderSessionControllerFactory?.invoke(tunnelRuntime, dispatcher)
        val configurations =
            AppliedRuntimeConfigurationStore(
                testRuntimeAppliedReceiptConsumer(
                    commands.authority,
                ),
            )
        val coordinator =
            VpnServiceRuntimeCoordinator(
                vpnHost = host,
                resolverOverrideStore = overrides,
                vpnProtectFailureMonitor = vpnProtectFailureMonitor,
                vpnTunnelRuntime = tunnelRuntime,
                resolverRefreshPlanner =
                    VpnResolverRefreshPlanner(
                        connectionPolicyResolver = resolver,
                        resolverOverrideStore = overrides,
                    ),
                encryptedDnsFailoverController =
                    VpnEncryptedDnsFailoverController(
                        resolverOverrideStore = overrides,
                        networkDnsPathPreferenceStore = preferredPaths,
                        networkDnsBlockedPathStore = TestNetworkDnsBlockedPathStore(),
                        networkFingerprintProvider = fingerprintProvider,
                        clock = clock,
                    ),
                ioDispatcher = dispatcher,
                clock = clock,
                transportFailoverRuntimeTimeoutMillis = transportFailoverRuntimeTimeoutMillis,
                xrayProviderSessionController = xrayProviderSessionController,
                environment =
                    ServiceRuntimeEnvironment(
                        connectionPolicyResolver = resolver,
                        serviceRuntimeRegistry = runtimeRegistry,
                        rememberedNetworkPolicyStore = TestRememberedNetworkPolicyStore(),
                        networkHandoverMonitor = handoverMonitor,
                        policyHandoverEventStore = handoverEvents,
                        permissionWatchdog = permissionWatchdog,
                    ),
                services =
                    VpnCoordinatorServices(
                        supervisors =
                            ProxyRuntimeSupervisorBundle(
                                upstreamRelaySupervisor =
                                    UpstreamRelaySupervisor(
                                        scope = backgroundScope,
                                        dispatcher = dispatcher,
                                        relayFactory = relayFactory,
                                        naiveProxyRuntimeFactory = TestNaiveProxyRuntimeFactory(),
                                        runtimeConfigResolver =
                                            TestUpstreamRelayRuntimeConfigResolver(
                                                relayRuntimeConfig,
                                            ),
                                        relayActiveProbe = relayActiveProbe,
                                    ),
                                warpRuntimeSupervisor =
                                    WarpRuntimeSupervisor(
                                        scope = backgroundScope,
                                        dispatcher = dispatcher,
                                        warpFactory = warpFactory,
                                        runtimeConfigResolver = TestWarpRuntimeConfigResolver(),
                                    ),
                                amneziaWgRuntimeSupervisor =
                                    AmneziaWgRuntimeSupervisor(
                                        scope = backgroundScope,
                                        dispatcher = dispatcher,
                                        amneziaWgFactory = NoOpRipDpiAmneziaWgFactory(),
                                        runtimeConfigResolver = TestAmneziaWgRuntimeConfigResolver(),
                                        activeRegistry = ActiveAwgRuntimeRegistry(),
                                    ),
                                proxyRuntimeSupervisor =
                                    ProxyRuntimeSupervisor(
                                        scope = backgroundScope,
                                        dispatcher = dispatcher,
                                        ripDpiProxyFactory = factory,
                                        networkSnapshotProvider = TestNativeNetworkSnapshotProvider(),
                                    ),
                                ruleServerRelays = null,
                            ),
                        autolearnActivationReceiptPublisher =
                            testAutolearnActivationReceiptPublisher(
                                AutolearnActivationRecorder { autolearnReceipts += it },
                            ),
                        statusReporter =
                            ServiceStatusReporter(
                                mode = Mode.VPN,
                                sender = com.poyka.ripdpi.data.status.Sender.VPN,
                                serviceStateStore = store,
                                networkFingerprintProvider = fingerprintProvider,
                                telemetryFingerprintHasher = TestTelemetryFingerprintHasher(),
                                runtimeExperimentSelectionProvider = StaticRuntimeExperimentSelectionProvider,
                                clock = clock,
                            ),
                        appSettingsRepository = appSettingsRepository,
                        configurationLifecycle =
                            RuntimeConfigurationLifecycle(
                                configurations,
                                RuntimeConfigurationIdentityFactory(),
                            ),
                        transportFailoverApplyTracker = transportFailoverApplyTracker,
                        screenStateObserver = TestScreenStateObserver(),
                        directPathPolicyTelemetryConsumer = NoOpDirectPathPolicyTelemetryConsumer,
                        packetBackendRuntime = LocalPacketBackendRuntime,
                    ),
            )
        return Env(
            commands = commands,
            coordinator = coordinator,
            store = store,
            host = host,
            factory = factory,
            relayFactory = relayFactory,
            warpFactory = warpFactory,
            bridgeFactory = bridgeFactory,
            tunnelProvider = tunnelProvider,
            runtimeRegistry = runtimeRegistry,
            resolver = resolver,
            handoverMonitor = handoverMonitor,
            handoverEvents = handoverEvents,
            permissionWatchdog = permissionWatchdog,
            vpnProtectFailureMonitor = vpnProtectFailureMonitor,
            resolverOverrides = overrides,
            preferredPaths = preferredPaths,
            transportFailoverApplyTracker = transportFailoverApplyTracker,
            events = events,
            autolearnReceipts = autolearnReceipts,
            configurations = configurations,
        )
    }
}

private object StaticRuntimeExperimentSelectionProvider : RuntimeExperimentSelectionProvider {
    override fun current(): RuntimeExperimentSelection = RuntimeExperimentSelection()
}

private class DelayedStopVpnProxyRuntime(
    private val events: MutableList<String>,
) : com.poyka.ripdpi.core.RipDpiProxyRuntime {
    private val exitCode = CompletableDeferred<Int>()
    private val telemetry =
        NativeRuntimeSnapshot(
            source = "proxy",
            state = "running",
            health = "healthy",
            listenerAddress = "127.0.0.1:18080",
        )

    override suspend fun startProxy(preferences: ProxyRuntimeConfig): Int {
        events += "proxy:start"
        return exitCode.await()
    }

    override suspend fun awaitReady(timeoutMillis: Long) = Unit

    override suspend fun stopProxy() {
        events += "proxy:stop"
    }

    override suspend fun pollTelemetry(): NativeRuntimeSnapshot = telemetry

    override suspend fun updateNetworkSnapshot(snapshot: com.poyka.ripdpi.data.network.NativeNetworkSnapshot) = Unit

    fun complete(code: Int) {
        if (!exitCode.isCompleted) {
            exitCode.complete(code)
        }
    }
}

private val passingRelayProbe = RelayActiveProbeResult(succeeded = true, statusCode = 204, latencyMs = 1)

private val failingRelayProbe = RelayActiveProbeResult(succeeded = false, latencyMs = 1, failure = "tcp_connect")
