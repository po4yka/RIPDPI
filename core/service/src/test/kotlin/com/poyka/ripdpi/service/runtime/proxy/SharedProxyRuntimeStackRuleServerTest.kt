package com.poyka.ripdpi.service.runtime.proxy

import com.poyka.ripdpi.core.RipDpiProxyUIPreferences
import com.poyka.ripdpi.core.RipDpiRelayFactory
import com.poyka.ripdpi.data.RelayKindNaiveProxy
import com.poyka.ripdpi.data.RelayKindTrojan
import com.poyka.ripdpi.data.RelayProfileRecord
import com.poyka.ripdpi.data.RelayProfileStore
import com.poyka.ripdpi.data.rules.OutboundTag
import com.poyka.ripdpi.data.rules.RuleEntity
import com.poyka.ripdpi.data.rules.ruleTargetId
import com.poyka.ripdpi.data.runtime.state.RuntimeConfigurationSelection
import com.poyka.ripdpi.service.provider.awg.ActiveAwgRuntimeRegistry
import com.poyka.ripdpi.service.provider.awg.AmneziaWgRuntimeSupervisor
import com.poyka.ripdpi.service.provider.awg.RecordingAmneziaWgRuntimeConfigResolver
import com.poyka.ripdpi.service.provider.awg.TestRipDpiAmneziaWgFactory
import com.poyka.ripdpi.service.provider.warp.WarpRuntimeSupervisor
import com.poyka.ripdpi.service.relay.supervisor.RuleServerRelays
import com.poyka.ripdpi.service.relay.supervisor.UpstreamRelaySupervisor
import com.poyka.ripdpi.service.routing.destination.DestinationRoutingPolicyCompileResult
import com.poyka.ripdpi.service.routing.destination.DestinationRoutingPolicyCompiler
import com.poyka.ripdpi.service.testsupport.TestNaiveProxyRuntimeFactory
import com.poyka.ripdpi.service.testsupport.TestNativeNetworkSnapshotProvider
import com.poyka.ripdpi.service.testsupport.TestRelayProfileStore
import com.poyka.ripdpi.service.testsupport.TestRelayRuntime
import com.poyka.ripdpi.service.testsupport.TestRipDpiProxyFactory
import com.poyka.ripdpi.service.testsupport.TestRipDpiRelayFactory
import com.poyka.ripdpi.service.testsupport.TestRipDpiWarpFactory
import com.poyka.ripdpi.service.testsupport.TestUpstreamRelayRuntimeConfigResolver
import com.poyka.ripdpi.service.testsupport.TestWarpRuntimeConfigResolver
import com.poyka.ripdpi.service.testsupport.testRelayResolutionInputs
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.IOException

@OptIn(ExperimentalCoroutinesApi::class)
internal class SharedProxyRuntimeStackRuleServerTest {
    @Test
    fun `rule servers run beside the main one and a failed server leaves its rule blocked`() =
        runTest {
            val profiles = TestRelayProfileStore()
            profiles.save(RelayProfileRecord(id = "good", kind = RelayKindTrojan))
            profiles.save(RelayProfileRecord(id = "broken", kind = RelayKindTrojan))
            profiles.save(RelayProfileRecord(id = "unused", kind = RelayKindTrojan))
            profiles.save(RelayProfileRecord(id = "naive", kind = RelayKindNaiveProxy))
            val relays = TestRipDpiRelayFactory()
            val factory =
                object : RipDpiRelayFactory {
                    override fun create() =
                        TestRelayRuntime().also { runtime ->
                            relays.runtimes += runtime
                            if (relays.runtimes.size == 2) runtime.awaitReadyFailure = IOException("unreachable")
                        }
                }
            val dispatcher = StandardTestDispatcher(testScheduler)
            val servers =
                RuleServerRelays(profiles) {
                    UpstreamRelaySupervisor(
                        scope = backgroundScope,
                        dispatcher = dispatcher,
                        relayFactory = factory,
                        naiveProxyRuntimeFactory = TestNaiveProxyRuntimeFactory(),
                        runtimeConfigResolver = TestUpstreamRelayRuntimeConfigResolver(),
                    )
                }
            val proxyFactory = TestRipDpiProxyFactory()
            val stack = createStack(proxyFactory, servers)
            val rules =
                listOf("good", "broken", "naive", "deleted").mapIndexed { index, id ->
                    RuleEntity(
                        id = index + 1L,
                        userOrder = index,
                        ports = "443",
                        outboundTag = OutboundTag.Profile(ruleTargetId(id)),
                    )
                }
            val policy =
                (
                    DestinationRoutingPolicyCompiler.compile(rules) as
                        DestinationRoutingPolicyCompileResult.Success
                ).policy

            stack.start(
                requestedSelection =
                    RuntimeConfigurationSelection("native"),
                relayInputs = testRelayResolutionInputs(),
                requestedWarpReference = null,
                proxyPreferences = RipDpiProxyUIPreferences(destinationRouting = policy),
                onRelayExit = {},
                onWarpExit = {},
                onAwgExit = {},
                onProxyExit = {},
            )

            val started = proxyFactory.lastRuntime.lastPreferences as RipDpiProxyUIPreferences
            val upstream = started.destinationRouting.upstreams.single()
            val config = checkNotNull(relays.runtimes.first().lastConfig)
            assertEquals(ruleTargetId("good"), upstream.id)
            assertEquals(config.localSocksUsername, upstream.credentials.username)
            assertEquals(config.localSocksPassword, upstream.credentials.password)
            assertEquals(0, config.localSocksPort)
            assertEquals(2, relays.runtimes.size)
            assertTrue(stack.hasOwnedRuntime)

            stack.stop(skipRuntimeShutdown = false)
            assertTrue(relays.runtimes.all { it.stopCount == 1 })
            assertFalse(stack.hasOwnedRuntime)
        }

    @Test
    fun `unreadable server profiles block their rules and do not stop the session`() =
        runTest {
            val profiles =
                object : RelayProfileStore by TestRelayProfileStore() {
                    override suspend fun list(): List<RelayProfileRecord> = throw IOException("corrupt profile")
                }
            val servers = RuleServerRelays(profiles) { error("No server can start") }

            assertTrue(servers.start(setOf(ruleTargetId("good")), testRelayResolutionInputs()).isEmpty())
            assertFalse(servers.hasOwnedRuntime)
        }

    private fun TestScope.createStack(
        proxyFactory: TestRipDpiProxyFactory,
        ruleServerRelays: RuleServerRelays,
    ): SharedProxyRuntimeStack {
        val dispatcher = StandardTestDispatcher(testScheduler)
        return SharedProxyRuntimeStack(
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
                    amneziaWgFactory = TestRipDpiAmneziaWgFactory(),
                    runtimeConfigResolver = RecordingAmneziaWgRuntimeConfigResolver(),
                    activeRegistry = ActiveAwgRuntimeRegistry(),
                ),
            proxyRuntimeSupervisor =
                ProxyRuntimeSupervisor(
                    scope = backgroundScope,
                    dispatcher = dispatcher,
                    ripDpiProxyFactory = proxyFactory,
                    networkSnapshotProvider = TestNativeNetworkSnapshotProvider(),
                ),
            ruleServerRelays = ruleServerRelays,
        )
    }
}
