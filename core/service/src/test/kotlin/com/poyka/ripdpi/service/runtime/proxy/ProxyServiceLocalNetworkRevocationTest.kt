package com.poyka.ripdpi.service.runtime.proxy

import com.poyka.ripdpi.core.RipDpiProxyPreferences
import com.poyka.ripdpi.core.RipDpiProxyUIPreferences
import com.poyka.ripdpi.data.RelayKindTrojan
import com.poyka.ripdpi.data.RelayProfileRecord
import com.poyka.ripdpi.data.ServiceEvent
import com.poyka.ripdpi.data.network.LocalNetworkPermission
import com.poyka.ripdpi.data.rules.OutboundTag
import com.poyka.ripdpi.data.rules.RuleEntity
import com.poyka.ripdpi.data.rules.ruleTargetId
import com.poyka.ripdpi.data.status.AppStatus
import com.poyka.ripdpi.data.status.FailureReason
import com.poyka.ripdpi.data.status.Mode
import com.poyka.ripdpi.service.lifecycle.command.TestRuntimeCommandSource
import com.poyka.ripdpi.service.lifecycle.permission.PermissionChangeEvent
import com.poyka.ripdpi.service.policy.applied.AppliedRuntimeConfigurationStore
import com.poyka.ripdpi.service.policy.applied.testRuntimeAppliedReceiptConsumer
import com.poyka.ripdpi.service.provider.awg.ActiveAwgRuntimeRegistry
import com.poyka.ripdpi.service.provider.awg.AmneziaWgRuntimeSupervisor
import com.poyka.ripdpi.service.provider.warp.WarpRuntimeSupervisor
import com.poyka.ripdpi.service.relay.supervisor.RuleServerRelays
import com.poyka.ripdpi.service.relay.supervisor.UpstreamRelaySupervisor
import com.poyka.ripdpi.service.routing.destination.DestinationRoutingPolicyCompileResult
import com.poyka.ripdpi.service.routing.destination.DestinationRoutingPolicyCompiler
import com.poyka.ripdpi.service.runtime.coordinator.ServiceRuntimeEnvironment
import com.poyka.ripdpi.service.runtime.receipt.AutolearnActivationRecorder
import com.poyka.ripdpi.service.runtime.receipt.RuntimeConfigurationLifecycle
import com.poyka.ripdpi.service.runtime.session.DefaultServiceRuntimeRegistry
import com.poyka.ripdpi.service.runtime.session.ServiceRuntimeRegistry
import com.poyka.ripdpi.service.runtime.status.ServiceStatusReporter
import com.poyka.ripdpi.service.session.config.RuntimeConfigurationIdentityFactory
import com.poyka.ripdpi.service.session.config.RuntimeExperimentSelection
import com.poyka.ripdpi.service.session.config.RuntimeExperimentSelectionProvider
import com.poyka.ripdpi.service.testsupport.NoOpRipDpiAmneziaWgFactory
import com.poyka.ripdpi.service.testsupport.TestAmneziaWgRuntimeConfigResolver
import com.poyka.ripdpi.service.testsupport.TestConnectionPolicyResolver
import com.poyka.ripdpi.service.testsupport.TestNaiveProxyRuntimeFactory
import com.poyka.ripdpi.service.testsupport.TestNativeNetworkSnapshotProvider
import com.poyka.ripdpi.service.testsupport.TestNetworkFingerprintProvider
import com.poyka.ripdpi.service.testsupport.TestNetworkHandoverMonitor
import com.poyka.ripdpi.service.testsupport.TestPermissionWatchdog
import com.poyka.ripdpi.service.testsupport.TestPolicyHandoverEventStore
import com.poyka.ripdpi.service.testsupport.TestProxyServiceHost
import com.poyka.ripdpi.service.testsupport.TestRelayProfileStore
import com.poyka.ripdpi.service.testsupport.TestRelayRuntime
import com.poyka.ripdpi.service.testsupport.TestRememberedNetworkPolicyStore
import com.poyka.ripdpi.service.testsupport.TestRipDpiProxyFactory
import com.poyka.ripdpi.service.testsupport.TestRipDpiRelayFactory
import com.poyka.ripdpi.service.testsupport.TestRipDpiWarpFactory
import com.poyka.ripdpi.service.testsupport.TestScreenStateObserver
import com.poyka.ripdpi.service.testsupport.TestServiceClock
import com.poyka.ripdpi.service.testsupport.TestServiceStateStore
import com.poyka.ripdpi.service.testsupport.TestTelemetryFingerprintHasher
import com.poyka.ripdpi.service.testsupport.TestUpstreamRelayRuntimeConfigResolver
import com.poyka.ripdpi.service.testsupport.TestWarpRuntimeConfigResolver
import com.poyka.ripdpi.service.testsupport.sampleFingerprint
import com.poyka.ripdpi.service.testsupport.sampleResolution
import com.poyka.ripdpi.service.testsupport.testAutolearnActivationReceiptPublisher
import com.poyka.ripdpi.service.testsupport.testRelayResolutionInputs
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.net.InetAddress
import java.net.ServerSocket

@OptIn(ExperimentalCoroutinesApi::class)
class ProxyServiceLocalNetworkRevocationTest {
    @Test
    fun localNetworkRevocationStopsOnlyDependentProxyRuntime() =
        runTest {
            val env = newEnv(localNetworkDependent = true)

            env.startCaptured()
            runCurrent()
            env.permissionWatchdog.emit(
                PermissionChangeEvent(PermissionChangeEvent.KIND_LOCAL_NETWORK, detectedAt = 2_000L),
            )
            repeat(3) { runCurrent() }

            assertEquals(AppStatus.Halted to Mode.Proxy, env.store.status.value)
            val failure = env.store.eventHistory.last() as ServiceEvent.Failed
            assertEquals(FailureReason.PermissionLost(LocalNetworkPermission), failure.reason)
            assertNull(env.runtimeRegistry.current(Mode.Proxy))
        }

    @Test
    fun localNetworkRevocationStopsRuntimeWithLocalRuleServer() =
        runTest {
            val servers = ruleServers(TestRelayRuntime(), localNetworkDependent = true)
            val env = newEnv(localNetworkDependent = false, ruleServers = servers)
            env.startCaptured()
            runCurrent()
            servers.start(setOf(ruleTargetId("lan")), testRelayResolutionInputs()) {}

            env.permissionWatchdog.emit(
                PermissionChangeEvent(PermissionChangeEvent.KIND_LOCAL_NETWORK, detectedAt = 2_000L),
            )
            repeat(3) { runCurrent() }

            val failure = env.store.eventHistory.last() as ServiceEvent.Failed
            assertEquals(FailureReason.PermissionLost(LocalNetworkPermission), failure.reason)
            assertNull(env.runtimeRegistry.current(Mode.Proxy))
        }

    @Test
    fun localNetworkRevocationLeavesPublicProxyRuntimeRunning() =
        runTest {
            val env = newEnv(localNetworkDependent = false)

            env.startCaptured()
            runCurrent()
            env.permissionWatchdog.emit(
                PermissionChangeEvent(PermissionChangeEvent.KIND_LOCAL_NETWORK, detectedAt = 2_000L),
            )
            repeat(3) { runCurrent() }

            assertEquals(AppStatus.Running to Mode.Proxy, env.store.status.value)
            assertTrue(env.store.eventHistory.none { it is ServiceEvent.Failed })
            assertNotNull(env.runtimeRegistry.current(Mode.Proxy))
        }

    private data class Env(
        val commands: TestRuntimeCommandSource,
        val coordinator: ProxyServiceRuntimeCoordinator,
        val store: TestServiceStateStore,
        val runtimeRegistry: ServiceRuntimeRegistry,
        val permissionWatchdog: TestPermissionWatchdog,
    ) {
        suspend fun startCaptured() =
            commands.start(runtimeRegistry.current(Mode.Proxy) != null) { coordinator.start() }
    }

    @Test
    fun sessionFailsWhenAnotherAppTakesThePortOfStoppedRuleServer() =
        runTest {
            ServerSocket(0, 1, InetAddress.getByName("127.0.0.1")).use { other ->
                val relay = TestRelayRuntime()
                relay.telemetry = relay.telemetry.copy(listenerAddress = "127.0.0.1:${other.localPort}")
                val rule =
                    RuleEntity(id = 1, ports = "443", outboundTag = OutboundTag.Profile(ruleTargetId("lan")))
                val policy =
                    DestinationRoutingPolicyCompiler.compile(listOf(rule)) as
                        DestinationRoutingPolicyCompileResult.Success
                val env =
                    newEnv(
                        localNetworkDependent = false,
                        ruleServers = ruleServers(relay, localNetworkDependent = false),
                        proxyPreferences = RipDpiProxyUIPreferences(destinationRouting = policy.policy),
                    )
                env.startCaptured()
                runCurrent()
                assertEquals(AppStatus.Running to Mode.Proxy, env.store.status.value)

                relay.complete(139)
                repeat(3) { runCurrent() }

                val failure = env.store.eventHistory.last() as ServiceEvent.Failed
                assertTrue(failure.reason is FailureReason.NativeError)
                assertNull(env.runtimeRegistry.current(Mode.Proxy))
            }
        }

    private suspend fun TestScope.ruleServers(
        relay: TestRelayRuntime,
        localNetworkDependent: Boolean,
    ): RuleServerRelays {
        val profiles = TestRelayProfileStore()
        profiles.save(RelayProfileRecord(id = "lan", kind = RelayKindTrojan))
        return RuleServerRelays(profiles) {
            UpstreamRelaySupervisor(
                scope = backgroundScope,
                dispatcher = StandardTestDispatcher(testScheduler),
                relayFactory = TestRipDpiRelayFactory { relay },
                naiveProxyRuntimeFactory = TestNaiveProxyRuntimeFactory(),
                runtimeConfigResolver =
                    TestUpstreamRelayRuntimeConfigResolver(localNetworkDependent = localNetworkDependent),
            )
        }
    }

    private fun TestScope.newEnv(
        localNetworkDependent: Boolean,
        ruleServers: RuleServerRelays? = null,
        proxyPreferences: RipDpiProxyPreferences = RipDpiProxyUIPreferences(),
    ): Env {
        val commands = TestRuntimeCommandSource(Mode.Proxy)
        val dispatcher = StandardTestDispatcher(testScheduler)
        val store = TestServiceStateStore()
        val runtimeRegistry = DefaultServiceRuntimeRegistry()
        val permissionWatchdog = TestPermissionWatchdog()
        val coordinator =
            ProxyServiceRuntimeCoordinator(
                configurationLifecycle =
                    RuntimeConfigurationLifecycle(
                        AppliedRuntimeConfigurationStore(
                            testRuntimeAppliedReceiptConsumer(
                                commands.authority,
                            ),
                        ),
                        RuntimeConfigurationIdentityFactory(),
                    ),
                host = TestProxyServiceHost(backgroundScope),
                supervisors = proxySupervisors(dispatcher, ruleServers),
                autolearnActivationReceiptPublisher =
                    testAutolearnActivationReceiptPublisher(AutolearnActivationRecorder { _ -> }),
                statusReporter =
                    ServiceStatusReporter(
                        mode = Mode.Proxy,
                        sender = com.poyka.ripdpi.data.status.Sender.Proxy,
                        serviceStateStore = store,
                        networkFingerprintProvider = TestNetworkFingerprintProvider(sampleFingerprint()),
                        telemetryFingerprintHasher = TestTelemetryFingerprintHasher(),
                        runtimeExperimentSelectionProvider =
                            object : RuntimeExperimentSelectionProvider {
                                override fun current(): RuntimeExperimentSelection = RuntimeExperimentSelection()
                            },
                        clock = TestServiceClock(now = 1_000L),
                    ),
                screenStateObserver = TestScreenStateObserver(),
                ioDispatcher = dispatcher,
                clock = TestServiceClock(now = 1_000L),
                environment =
                    ServiceRuntimeEnvironment(
                        connectionPolicyResolver =
                            TestConnectionPolicyResolver(
                                sampleResolution(
                                    mode = Mode.Proxy,
                                    proxyPreferences = proxyPreferences,
                                    localNetworkDependent = localNetworkDependent,
                                ),
                            ),
                        serviceRuntimeRegistry = runtimeRegistry,
                        rememberedNetworkPolicyStore = TestRememberedNetworkPolicyStore(),
                        networkHandoverMonitor = TestNetworkHandoverMonitor(),
                        policyHandoverEventStore = TestPolicyHandoverEventStore(),
                        permissionWatchdog = permissionWatchdog,
                    ),
            )
        return Env(commands, coordinator, store, runtimeRegistry, permissionWatchdog)
    }

    private fun TestScope.proxySupervisors(
        dispatcher: kotlinx.coroutines.CoroutineDispatcher,
        ruleServers: RuleServerRelays?,
    ) = ProxyRuntimeSupervisorBundle(
        upstreamRelaySupervisor =
            UpstreamRelaySupervisor(
                scope = backgroundScope,
                dispatcher = dispatcher,
                relayFactory = TestRipDpiRelayFactory(),
                naiveProxyRuntimeFactory = TestNaiveProxyRuntimeFactory(),
                runtimeConfigResolver = TestUpstreamRelayRuntimeConfigResolver(),
            ),
        warpRuntimeSupervisor =
            WarpRuntimeSupervisor(
                scope = backgroundScope,
                dispatcher = dispatcher,
                warpFactory = TestRipDpiWarpFactory(),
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
                ripDpiProxyFactory = TestRipDpiProxyFactory(),
                networkSnapshotProvider = TestNativeNetworkSnapshotProvider(),
            ),
        ruleServerRelays = ruleServers,
    )
}
