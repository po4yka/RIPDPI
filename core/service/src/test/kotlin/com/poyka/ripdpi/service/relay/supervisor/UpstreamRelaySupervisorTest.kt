@file:Suppress("LargeClass")

package com.poyka.ripdpi.service.relay.supervisor

import com.poyka.ripdpi.core.LocalSocksCredentials
import com.poyka.ripdpi.core.OwnedRelayQuicMigrationConfig
import com.poyka.ripdpi.core.RelaySocketProtection
import com.poyka.ripdpi.core.RipDpiRelayConfig
import com.poyka.ripdpi.core.runtime.LocalSocksCredentialRegistry
import com.poyka.ripdpi.data.InitialTransportRaceCandidateSnapshot
import com.poyka.ripdpi.data.InitialTransportRaceSnapshot
import com.poyka.ripdpi.data.NativeRuntimeSnapshot
import com.poyka.ripdpi.data.RelayCloudflareTunnelModePublishLocalOrigin
import com.poyka.ripdpi.data.RelayCredentialRecord
import com.poyka.ripdpi.data.RelayFinalmaskTypeFragment
import com.poyka.ripdpi.data.RelayKindChainRelay
import com.poyka.ripdpi.data.RelayKindCloudflareTunnel
import com.poyka.ripdpi.data.RelayKindHysteria2
import com.poyka.ripdpi.data.RelayKindMasque
import com.poyka.ripdpi.data.RelayKindNaiveProxy
import com.poyka.ripdpi.data.RelayKindObfs4
import com.poyka.ripdpi.data.RelayKindSnowflake
import com.poyka.ripdpi.data.RelayKindTor
import com.poyka.ripdpi.data.RelayKindVlessReality
import com.poyka.ripdpi.data.RelayKindWebTunnel
import com.poyka.ripdpi.data.RelayMasqueAuthModeBearer
import com.poyka.ripdpi.data.RelayMasqueAuthModeCloudflareMtls
import com.poyka.ripdpi.data.RelayMasqueAuthModePrivacyPass
import com.poyka.ripdpi.data.RelayProfileRecord
import com.poyka.ripdpi.data.RelayVlessTransportXhttp
import com.poyka.ripdpi.data.StrategyFeatureCloudflarePublish
import com.poyka.ripdpi.data.status.FailureReason
import com.poyka.ripdpi.data.status.InitialTransportSelectionException
import com.poyka.ripdpi.data.status.RuntimeTelemetryOutcome
import com.poyka.ripdpi.data.status.ServiceStartupRejectedException
import com.poyka.ripdpi.data.strategy.TlsFingerprintProfileChromeStable
import com.poyka.ripdpi.service.platform.supervision.RuntimeCleanupPendingException
import com.poyka.ripdpi.service.platform.supervision.SupervisorExitCause
import com.poyka.ripdpi.service.platform.supervision.SupervisorStartupFailureException
import com.poyka.ripdpi.service.relay.config.MasquePrivacyPassBuildStatus
import com.poyka.ripdpi.service.relay.config.MasquePrivacyPassProvider
import com.poyka.ripdpi.service.relay.config.MasquePrivacyPassReadiness
import com.poyka.ripdpi.service.relay.config.MasquePrivacyPassRuntimeConfig
import com.poyka.ripdpi.service.relay.config.RelayResolutionInputs
import com.poyka.ripdpi.service.relay.config.RelayRuntimeNetworkMode
import com.poyka.ripdpi.service.relay.config.UpstreamRelayRuntimeConfigResolver
import com.poyka.ripdpi.service.relay.health.RelayHealthScope
import com.poyka.ripdpi.service.relay.health.RelayProbePlan
import com.poyka.ripdpi.service.relay.health.RelayTargetCategory
import com.poyka.ripdpi.service.relay.model.EgressRequirements
import com.poyka.ripdpi.service.relay.model.InitialRelayCandidate
import com.poyka.ripdpi.service.relay.model.InitialRelayTransportClass
import com.poyka.ripdpi.service.relay.model.RelayKindGoogleAppsScript
import com.poyka.ripdpi.service.session.LocalProxyEndpoint
import com.poyka.ripdpi.service.testsupport.ScriptedSupervisorExit
import com.poyka.ripdpi.service.testsupport.ScriptedSupervisorExitSequence
import com.poyka.ripdpi.service.testsupport.TestCloudflarePublishRuntimeFactory
import com.poyka.ripdpi.service.testsupport.TestGoogleAppsScriptRelayRuntimeFactory
import com.poyka.ripdpi.service.testsupport.TestNaiveProxyRuntimeFactory
import com.poyka.ripdpi.service.testsupport.TestPluggableTransportRuntimeFactory
import com.poyka.ripdpi.service.testsupport.TestRelayCredentialStore
import com.poyka.ripdpi.service.testsupport.TestRelayProfileStore
import com.poyka.ripdpi.service.testsupport.TestRelayRuntime
import com.poyka.ripdpi.service.testsupport.TestRipDpiRelayFactory
import com.poyka.ripdpi.service.testsupport.TestSelectorRelayRuntimeProfileResolver
import com.poyka.ripdpi.service.testsupport.TestUpstreamRelayRuntimeConfigResolver
import com.poyka.ripdpi.service.testsupport.TestVlessRealityEntryShortId
import com.poyka.ripdpi.service.testsupport.TestVlessRealityExitShortId
import com.poyka.ripdpi.service.testsupport.TestVlessRealityPublicKey
import com.poyka.ripdpi.service.testsupport.sampleResolvedRelayConfig
import com.poyka.ripdpi.service.testsupport.testRelayResolutionInputs
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.io.IOException

@OptIn(ExperimentalCoroutinesApi::class)
class UpstreamRelaySupervisorTest {
    @Test
    fun `normal start returns resolved identity and bound endpoint`() =
        runTest {
            val runtime = TestRelayRuntime().apply { telemetry = telemetry.copy(listenerAddress = "127.0.0.2:19005") }
            val resolver =
                TestUpstreamRelayRuntimeConfigResolver(
                    sampleResolvedRelayConfig(RelayKindHysteria2, "saved-hysteria").copy(udpEnabled = true),
                )
            val supervisor = endpointSupervisor(runtime, resolver)

            val started = supervisor.startEndpointFixture()

            assertEquals(RelayKindHysteria2, started.kind)
            assertEquals("saved-hysteria", started.profileId)
            assertEquals(true, started.udpEnabled)
            // Every installed app can reach loopback: the native listener gets fresh session credentials,
            // the in-app endpoint carries them, and probes that know only the address can look them up.
            val consumed = checkNotNull(runtime.lastConfig)
            val username = checkNotNull(consumed.localSocksUsername)
            val password = checkNotNull(consumed.localSocksPassword)
            assertEquals(LocalProxyEndpoint("127.0.0.2", 19_005, username, password), started.endpoint)
            assertEquals(
                LocalSocksCredentials(username, password),
                LocalSocksCredentialRegistry.lookup("127.0.0.2", 19_005),
            )
            supervisor.stop()
            assertNull(LocalSocksCredentialRegistry.lookup("127.0.0.2", 19_005))

            val restarted = supervisor.startEndpointFixture()
            assertFalse(
                "each runtime session must get its own credentials",
                restarted.endpoint.password == password,
            )
            supervisor.stop()
        }

    @Test
    fun `relay that exits on its own releases its listener credentials`() =
        runTest {
            val runtime = TestRelayRuntime().apply { telemetry = telemetry.copy(listenerAddress = "127.0.0.2:19006") }
            val supervisor = endpointSupervisor(runtime)
            supervisor.startEndpointFixture()
            assertTrue(LocalSocksCredentialRegistry.lookup("127.0.0.2", 19_006) != null)

            runtime.complete(1)
            runCurrent()
            advanceUntilIdle()

            // A later helper relay on the same port must not be probed with this stale pair.
            assertNull(LocalSocksCredentialRegistry.lookup("127.0.0.2", 19_006))
            supervisor.stop()
        }

    @Test
    fun `requested stop of a helper killed by signal is not reported as a crash`() =
        runTest {
            // 128 + SIGTERM: what Process.waitFor() returns after destroy().
            assertEquals(listOf(SupervisorExitCause.ExpectedStop), exitsAfterRequestedStop { complete(143) })
        }

    @Test
    fun `requested stop that interrupts a helper restart is not reported as a failure`() =
        runTest {
            assertEquals(
                listOf(SupervisorExitCause.ExpectedStop),
                exitsAfterRequestedStop { fail(IOException("helper launch interrupted")) },
            )
        }

    private suspend fun TestScope.exitsAfterRequestedStop(
        endRuntime: TestRelayRuntime.() -> Unit,
    ): List<SupervisorExitCause> {
        val runtime = TestRelayRuntime().apply { keepRunningOnStop = true }
        val supervisor = endpointSupervisor(runtime)
        val exits = mutableListOf<SupervisorExitCause>()
        supervisor.start(
            expectedSelection =
                com.poyka.ripdpi.data.runtime.state
                    .RuntimeConfigurationSelection("native"),
            inputs = testRelayResolutionInputs(),
            requirements = EgressRequirements(tcpConnect = true, udpAssociate = false),
            config = RipDpiRelayConfig(enabled = true, kind = RelayKindVlessReality, profileId = "requested"),
            onUnexpectedExit = { exits += it },
        )

        val stopping = async { supervisor.stop() }
        runCurrent()
        runtime.endRuntime()
        stopping.await()
        advanceUntilIdle()
        return exits
    }

    @Test
    fun `normal start rejects missing or invalid bound endpoint and stops relay`() =
        runTest {
            listOf(null, "", ":19005", "127.0.0.1", "127.0.0.1:0", "127.0.0.1:65536").forEach { listener ->
                val runtime = TestRelayRuntime().apply { telemetry = telemetry.copy(listenerAddress = listener) }
                val supervisor = endpointSupervisor(runtime)

                val failure = runCatching { supervisor.startEndpointFixture() }.exceptionOrNull()

                assertTrue("listener=$listener failure=$failure", failure is SupervisorStartupFailureException)
                assertEquals(1, runtime.stopCount)
                assertFalse(supervisor.hasOwnedRuntime)
            }
        }

    @Test
    fun `invalid bound endpoint retains relay when cleanup fails`() =
        runTest {
            val runtime =
                TestRelayRuntime().apply {
                    telemetry = telemetry.copy(listenerAddress = null)
                    stopFailure = IOException("stop failed")
                }
            val supervisor = endpointSupervisor(runtime)

            val failure = runCatching { supervisor.startEndpointFixture() }.exceptionOrNull()

            assertTrue(failure is RuntimeCleanupPendingException)
            assertEquals(1, runtime.stopCount)
            assertTrue(supervisor.hasOwnedRuntime)
            runtime.stopFailure = null
            supervisor.stop()
            assertEquals(2, runtime.stopCount)
            assertFalse(supervisor.hasOwnedRuntime)
        }

    @Test
    fun `readiness failure retains unpromoted relay after failed stop`() =
        runTest {
            val relayFactory =
                TestRipDpiRelayFactory {
                    TestRelayRuntime().apply {
                        awaitReadyFailure = IOException("readiness failed")
                        stopFailure = IOException("stop failed")
                    }
                }
            val supervisor =
                UpstreamRelaySupervisor(
                    scope = backgroundScope,
                    dispatcher = StandardTestDispatcher(testScheduler),
                    relayFactory = relayFactory,
                    naiveProxyRuntimeFactory = TestNaiveProxyRuntimeFactory(),
                    runtimeConfigResolver = TestUpstreamRelayRuntimeConfigResolver(),
                    stopTimeoutMillis = 100L,
                )

            assertTrue(
                runCatching {
                    supervisor.start(
                        expectedSelection =
                            com.poyka.ripdpi.data.runtime.state
                                .RuntimeConfigurationSelection("native"),
                        inputs = testRelayResolutionInputs(quic = OwnedRelayQuicMigrationConfig()),
                        requirements = EgressRequirements(tcpConnect = true, udpAssociate = false),
                        config = RipDpiRelayConfig(enabled = true, kind = RelayKindVlessReality, profileId = "edge"),
                        onUnexpectedExit = {},
                    )
                }.exceptionOrNull() is RuntimeCleanupPendingException,
            )
            assertTrue(supervisor.hasOwnedRuntime)
            relayFactory.lastRuntime.stopFailure = null
            supervisor.stop()
            assertFalse(supervisor.hasOwnedRuntime)
        }

    @Test
    fun `relay stop timeout retains slot for retry`() =
        runTest {
            val relayFactory = TestRipDpiRelayFactory()
            val supervisor =
                UpstreamRelaySupervisor(
                    scope = backgroundScope,
                    dispatcher = StandardTestDispatcher(testScheduler),
                    relayFactory = relayFactory,
                    naiveProxyRuntimeFactory = TestNaiveProxyRuntimeFactory(),
                    runtimeConfigResolver = TestUpstreamRelayRuntimeConfigResolver(),
                    stopTimeoutMillis = 100L,
                )
            supervisor.start(
                expectedSelection =
                    com.poyka.ripdpi.data.runtime.state
                        .RuntimeConfigurationSelection("native"),
                inputs = testRelayResolutionInputs(quic = OwnedRelayQuicMigrationConfig()),
                requirements = EgressRequirements(tcpConnect = true, udpAssociate = false),
                config = RipDpiRelayConfig(enabled = true, kind = RelayKindVlessReality, profileId = "edge"),
                onUnexpectedExit = {},
            )
            relayFactory.lastRuntime.keepRunningOnStop = true

            assertTrue(runCatching { supervisor.stop() }.exceptionOrNull() is RuntimeCleanupPendingException)
            assertTrue(supervisor.pollTelemetry() is RuntimeTelemetryOutcome.Snapshot)
            relayFactory.lastRuntime.keepRunningOnStop = false
            supervisor.stop()
            assertEquals(RuntimeTelemetryOutcome.NoData, supervisor.pollTelemetry())
        }

    @Test
    fun `failed stop keeps relay owned until retry succeeds`() =
        runTest {
            val relayFactory = TestRipDpiRelayFactory()
            val supervisor =
                UpstreamRelaySupervisor(
                    scope = backgroundScope,
                    dispatcher = StandardTestDispatcher(testScheduler),
                    relayFactory = relayFactory,
                    naiveProxyRuntimeFactory = TestNaiveProxyRuntimeFactory(),
                    runtimeConfigResolver = TestUpstreamRelayRuntimeConfigResolver(),
                )
            supervisor.start(
                expectedSelection =
                    com.poyka.ripdpi.data.runtime.state
                        .RuntimeConfigurationSelection("native"),
                inputs = testRelayResolutionInputs(quic = OwnedRelayQuicMigrationConfig()),
                requirements = EgressRequirements(tcpConnect = true, udpAssociate = false),
                config = RipDpiRelayConfig(enabled = true, kind = RelayKindVlessReality, profileId = "edge"),
                onUnexpectedExit = {},
            )
            relayFactory.lastRuntime.stopFailure = IOException("stop failed")

            assertTrue(runCatching { supervisor.stop() }.exceptionOrNull() is RuntimeCleanupPendingException)
            assertTrue(supervisor.pollTelemetry() is RuntimeTelemetryOutcome.Snapshot)
            relayFactory.lastRuntime.stopFailure = null
            supervisor.stop()
            assertEquals(2, relayFactory.lastRuntime.stopCount)
            assertEquals(RuntimeTelemetryOutcome.NoData, supervisor.pollTelemetry())
        }

    private companion object {
        const val SampleCloudflareValue = "sample-cloudflare-value"
        const val SampleMasqueValue = "sample-masque-value"
        const val RealityProfileId = "reality"
        const val HysteriaProfileId = "hysteria"
        const val RealityRacePort = 19_001
        const val HysteriaRacePort = 19_002
    }

    private fun providerAuthFixture(): String = listOf("provider", "auth").joinToString("-")

    @Test
    fun `application-stalled reality loses initial race to healthy hysteria2`() =
        runTest {
            val relayFactory = raceRelayFactory()
            val supervisor =
                raceSupervisor(relayFactory) { endpoint, _, _ ->
                    if (endpoint.port == RealityRacePort) {
                        delay(5_000L)
                        RelayActiveProbeResult(false, latencyMs = 5_000L, failure = "timeout")
                    } else {
                        delay(100L)
                        RelayActiveProbeResult(true, statusCode = 204, latencyMs = 100L)
                    }
                }

            val promoted =
                supervisor.startRace(
                    expectedSelection =
                        com.poyka.ripdpi.data.runtime.state
                            .RuntimeConfigurationSelection("native"),
                    inputs =
                        testRelayResolutionInputs(
                            quic = OwnedRelayQuicMigrationConfig(),
                        ),
                    plan = racePlan(),
                    onUnexpectedExit = {
                    },
                )

            assertEquals(InitialRelayTransportClass.UdpObfuscation, promoted.result.selectedCandidate.transportClass)
            assertEquals(HysteriaRacePort, promoted.endpoint.port)
            assertEquals(1, relayFactory.runtimes[0].stopCount)
            assertEquals(0, relayFactory.runtimes[1].stopCount)
            assertTrue(relayFactory.runtimes.all { it.lastConfig?.localSocksPort == 0 })
            supervisor.stop()
        }

    @Test
    fun `udp-stalled hysteria2 loses initial race to healthy reality`() =
        runTest {
            val relayFactory = raceRelayFactory()
            val supervisor =
                raceSupervisor(relayFactory) { endpoint, _, _ ->
                    if (endpoint.port == HysteriaRacePort) {
                        delay(5_000L)
                        RelayActiveProbeResult(false, latencyMs = 5_000L, failure = "timeout")
                    } else {
                        delay(100L)
                        RelayActiveProbeResult(true, statusCode = 200, latencyMs = 100L)
                    }
                }

            val promoted =
                supervisor.startRace(
                    expectedSelection =
                        com.poyka.ripdpi.data.runtime.state
                            .RuntimeConfigurationSelection("native"),
                    inputs =
                        testRelayResolutionInputs(
                            quic = OwnedRelayQuicMigrationConfig(),
                        ),
                    plan = racePlan(),
                    onUnexpectedExit = {
                    },
                )

            assertEquals(InitialRelayTransportClass.TlsMimicry, promoted.result.selectedCandidate.transportClass)
            assertEquals(RealityRacePort, promoted.endpoint.port)
            assertEquals(0, relayFactory.runtimes[0].stopCount)
            assertEquals(1, relayFactory.runtimes[1].stopCount)
            supervisor.stop()
        }

    @Test
    fun `first valid response wins when both candidates pass`() =
        runTest {
            val relayFactory = raceRelayFactory()
            val supervisor =
                raceSupervisor(relayFactory) { endpoint, _, _ ->
                    val latency = if (endpoint.port == HysteriaRacePort) 50L else 100L
                    delay(latency)
                    RelayActiveProbeResult(true, statusCode = 204, latencyMs = latency)
                }

            val promoted =
                supervisor.startRace(
                    expectedSelection =
                        com.poyka.ripdpi.data.runtime.state
                            .RuntimeConfigurationSelection("native"),
                    inputs =
                        testRelayResolutionInputs(
                            quic = OwnedRelayQuicMigrationConfig(),
                        ),
                    plan = racePlan(),
                    onUnexpectedExit = {
                    },
                )

            assertEquals(InitialRelayTransportClass.UdpObfuscation, promoted.result.selectedCandidate.transportClass)
            assertEquals(50L, promoted.result.latencyMs)
            supervisor.stop()
        }

    @Test
    fun `failed loser cleanup refuses selection and retains ownership for retry`() =
        runTest {
            val relayFactory = raceRelayFactory(firstStopFailure = IOException("stop failed"))
            val states = mutableListOf<String>()
            val supervisor =
                raceSupervisor(relayFactory) { endpoint, _, _ ->
                    val latency = if (endpoint.port == HysteriaRacePort) 50L else 100L
                    delay(latency)
                    RelayActiveProbeResult(true, statusCode = 204, latencyMs = latency)
                }

            val failure =
                runCatching {
                    supervisor.startRace(
                        expectedSelection =
                            com.poyka.ripdpi.data.runtime.state
                                .RuntimeConfigurationSelection("native"),
                        inputs = testRelayResolutionInputs(quic = OwnedRelayQuicMigrationConfig()),
                        plan = racePlan(),
                        onUnexpectedExit = {},
                        onState = { states += it.state },
                    )
                }.exceptionOrNull()

            assertTrue(failure is RuntimeCleanupPendingException)
            assertFalse(states.contains("selected"))
            assertTrue(supervisor.hasOwnedRuntime)
            assertEquals(RuntimeTelemetryOutcome.NoData, supervisor.pollTelemetry())
            assertNull(LocalSocksCredentialRegistry.lookup("127.0.0.1", HysteriaRacePort))
            assertTrue(runCatching { supervisor.stop() }.exceptionOrNull() is RuntimeCleanupPendingException)
            supervisor.detach()
            assertTrue(supervisor.hasOwnedRuntime)
            relayFactory.runtimes.first().stopFailure = null
            supervisor.stop()
            assertFalse(supervisor.hasOwnedRuntime)
            assertNull(LocalSocksCredentialRegistry.lookup("127.0.0.1", RealityRacePort))
        }

    @Test
    fun `failed startup cleanup prevents healthy sibling selection`() =
        runTest {
            val states = mutableListOf<String>()
            // Readiness failure leaves its still-running runtime owned by pendingSlots only.
            val firstRuntime =
                TestRelayRuntime().apply {
                    awaitReadyFailure = IOException("readiness failed")
                    stopFailure = IOException("stop failed")
                }
            var first = true
            val pendingFactory =
                TestRipDpiRelayFactory {
                    if (first) firstRuntime.also { first = false } else TestRelayRuntime()
                }
            val pendingSupervisor =
                raceSupervisor(pendingFactory) { _, _, _ ->
                    RelayActiveProbeResult(true, statusCode = 204, latencyMs = 10L)
                }

            val failure =
                runCatching {
                    pendingSupervisor.startRace(
                        expectedSelection =
                            com.poyka.ripdpi.data.runtime.state
                                .RuntimeConfigurationSelection("native"),
                        inputs = testRelayResolutionInputs(quic = OwnedRelayQuicMigrationConfig()),
                        plan = racePlan(),
                        onUnexpectedExit = {},
                        onState = { states += it.state },
                    )
                }.exceptionOrNull()

            assertTrue(failure is RuntimeCleanupPendingException)
            assertFalse(states.contains("selected"))
            assertTrue(pendingSupervisor.hasOwnedRuntime)
            assertEquals(RuntimeTelemetryOutcome.NoData, pendingSupervisor.pollTelemetry())
            firstRuntime.stopFailure = null
            pendingSupervisor.stop()
            assertFalse(pendingSupervisor.hasOwnedRuntime)
        }

    @Test
    fun `losing listener is stopped before selected relay is published`() =
        runTest {
            val events = mutableListOf<String>()
            var port = RealityRacePort
            val relayFactory =
                TestRipDpiRelayFactory {
                    TestRelayRuntime(events).apply {
                        telemetry =
                            NativeRuntimeSnapshot(
                                source = "relay",
                                state = "running",
                                health = "healthy",
                                listenerAddress = "127.0.0.1:$port",
                            )
                        port = HysteriaRacePort
                    }
                }
            val supervisor =
                raceSupervisor(relayFactory) { endpoint, _, _ ->
                    val latency = if (endpoint.port == RealityRacePort) 10L else 100L
                    delay(latency)
                    RelayActiveProbeResult(true, statusCode = 204, latencyMs = latency)
                }

            supervisor.startRace(
                expectedSelection =
                    com.poyka.ripdpi.data.runtime.state
                        .RuntimeConfigurationSelection("native"),
                inputs = testRelayResolutionInputs(quic = OwnedRelayQuicMigrationConfig()),
                plan = racePlan(),
                onUnexpectedExit = {},
                onState = { state ->
                    if (state.state == "selected") events += "race:selected"
                },
            )

            assertTrue(events.indexOf("relay:stop") in 0 until events.indexOf("race:selected"))
            supervisor.stop()
        }

    @Test
    fun `runtime start failure is isolated while healthy contender wins`() =
        runTest {
            var first = true
            val relayFactory =
                TestRipDpiRelayFactory {
                    TestRelayRuntime().apply {
                        if (first) {
                            startFailure = IOException("fixture start failure")
                            first = false
                        } else {
                            telemetry =
                                NativeRuntimeSnapshot(
                                    source = "relay",
                                    state = "running",
                                    health = "healthy",
                                    listenerAddress = "127.0.0.1:$HysteriaRacePort",
                                )
                        }
                    }
                }
            val supervisor =
                raceSupervisor(relayFactory) { _, _, _ ->
                    RelayActiveProbeResult(true, statusCode = 200, latencyMs = 20L)
                }

            val promoted =
                supervisor.startRace(
                    expectedSelection =
                        com.poyka.ripdpi.data.runtime.state
                            .RuntimeConfigurationSelection("native"),
                    inputs =
                        testRelayResolutionInputs(
                            quic = OwnedRelayQuicMigrationConfig(),
                        ),
                    plan = racePlan(),
                    onUnexpectedExit = {
                    },
                )

            assertEquals(HysteriaProfileId, promoted.result.selectedCandidate.profileId)
            assertEquals(2, relayFactory.runtimes.size)
            supervisor.stop()
        }

    @Test
    fun `both failed probes promote still-ready cached winner without restarting runtime`() =
        runTest {
            val relayFactory = raceRelayFactory()
            val supervisor =
                raceSupervisor(relayFactory) { _, _, _ ->
                    RelayActiveProbeResult(false, statusCode = 503, latencyMs = 10L, failure = "http_status")
                }

            val promoted =
                supervisor.startRace(
                    expectedSelection =
                        com.poyka.ripdpi.data.runtime.state
                            .RuntimeConfigurationSelection("native"),
                    inputs = testRelayResolutionInputs(quic = OwnedRelayQuicMigrationConfig()),
                    plan = racePlan(cachedFallbackProfileId = RealityProfileId),
                    onUnexpectedExit = {},
                )

            assertTrue(promoted.result.usedCachedFallback)
            assertEquals(RealityProfileId, promoted.result.selectedCandidate.profileId)
            assertEquals(2, relayFactory.runtimes.size)
            assertEquals(0, relayFactory.runtimes[0].stopCount)
            assertEquals(1, relayFactory.runtimes[1].stopCount)
            supervisor.stop()
        }

    @Test
    fun `both target failures retain the configured contender without switching`() =
        runTest {
            val relayFactory = raceRelayFactory()
            val supervisor =
                raceSupervisor(relayFactory) { _, _, _ ->
                    RelayActiveProbeResult(false, latencyMs = 10L, failure = "io_error")
                }

            val promoted =
                supervisor.startRace(
                    expectedSelection =
                        com.poyka.ripdpi.data.runtime.state
                            .RuntimeConfigurationSelection("native"),
                    inputs =
                        testRelayResolutionInputs(
                            quic = OwnedRelayQuicMigrationConfig(),
                        ),
                    plan = racePlan(),
                    onUnexpectedExit = {
                    },
                )

            assertEquals(RealityProfileId, promoted.result.selectedCandidate.profileId)
            assertTrue(promoted.result.verificationInconclusive)
            assertEquals(listOf(0, 1), relayFactory.runtimes.map(TestRelayRuntime::stopCount))
            supervisor.stop()
        }

    @Test
    fun `target only startup failure keeps the ready relay for data plane verification`() =
        runTest {
            val relayFactory = raceRelayFactory()
            val states = mutableListOf<InitialTransportRaceSnapshot>()
            val supervisor =
                raceSupervisor(relayFactory) { _, _, _ ->
                    RelayActiveProbeResult(false, latencyMs = 10L, failure = "tcp_http_status")
                }

            val plan = racePlan().let { it.copy(candidates = it.candidates.take(1)) }
            val promoted =
                supervisor.startRace(
                    expectedSelection =
                        com.poyka.ripdpi.data.runtime.state
                            .RuntimeConfigurationSelection("native"),
                    inputs = testRelayResolutionInputs(quic = OwnedRelayQuicMigrationConfig()),
                    plan = plan,
                    onUnexpectedExit = {},
                    onState = states::add,
                )

            assertEquals(
                Triple(
                    RealityProfileId,
                    listOf("verification_inconclusive"),
                    listOf(0),
                ),
                Triple(
                    promoted.result.selectedCandidate.profileId,
                    states.last().candidates.map(InitialTransportRaceCandidateSnapshot::outcome),
                    relayFactory.runtimes.map(TestRelayRuntime::stopCount),
                ),
            )
            supervisor.stop()
        }

    @Test
    fun `cancelling initial race stops both ready contenders without exit callbacks`() =
        runTest {
            val relayFactory = raceRelayFactory()
            val exits = mutableListOf<SupervisorExitCause>()
            val supervisor =
                raceSupervisor(relayFactory) { _, _, _ ->
                    awaitCancellation()
                }
            val race =
                async {
                    supervisor.startRace(
                        expectedSelection =
                            com.poyka.ripdpi.data.runtime.state
                                .RuntimeConfigurationSelection("native"),
                        inputs = testRelayResolutionInputs(quic = OwnedRelayQuicMigrationConfig()),
                        plan = racePlan(),
                        onUnexpectedExit = exits::add,
                    )
                }
            runCurrent()

            race.cancelAndJoin()
            advanceUntilIdle()

            assertEquals(listOf(1, 1), relayFactory.runtimes.map(TestRelayRuntime::stopCount))
            assertTrue(exits.isEmpty())
        }

    private fun TestScope.raceSupervisor(
        relayFactory: TestRipDpiRelayFactory,
        probe: RelayActiveProbe,
    ): UpstreamRelaySupervisor =
        UpstreamRelaySupervisor(
            scope = backgroundScope,
            dispatcher = StandardTestDispatcher(testScheduler),
            relayFactory = relayFactory,
            naiveProxyRuntimeFactory = TestNaiveProxyRuntimeFactory(),
            runtimeConfigResolver =
                object : UpstreamRelayRuntimeConfigResolver {
                    override suspend fun resolve(
                        config: RipDpiRelayConfig,
                        inputs: RelayResolutionInputs,
                        expectedSelection: com.poyka.ripdpi.data.runtime.state.RuntimeConfigurationSelection?,
                    ) = sampleResolvedRelayConfig(kind = config.kind, profileId = config.profileId).copy(
                        udpEnabled = config.kind == RelayKindHysteria2,
                    )
                },
            initialRelayRaceRunnerFactory = InitialRelayRaceRunnerFactory(probe),
        )

    private fun raceRelayFactory(firstStopFailure: Throwable? = null): TestRipDpiRelayFactory {
        var port = RealityRacePort
        return TestRipDpiRelayFactory {
            TestRelayRuntime().apply {
                if (port == RealityRacePort) stopFailure = firstStopFailure
                telemetry =
                    NativeRuntimeSnapshot(
                        source = "relay",
                        state = "running",
                        health = "healthy",
                        listenerAddress = "127.0.0.1:$port",
                    )
                port = HysteriaRacePort
            }
        }
    }

    private fun racePlan(cachedFallbackProfileId: String? = null): InitialRelayRacePlan =
        InitialRelayRacePlan(
            probePlan =
                RelayProbePlan(
                    targetUrl = "https://probe.example/generate_204",
                    targetCategory = RelayTargetCategory.ApplicationHttp,
                    requirements = EgressRequirements(tcpConnect = true, udpAssociate = false),
                ),
            candidates =
                listOf(
                    InitialRelayCandidate(
                        InitialRelayTransportClass.TlsMimicry,
                        RealityProfileId,
                        RelayKindVlessReality,
                    ),
                    InitialRelayCandidate(
                        InitialRelayTransportClass.UdpObfuscation,
                        HysteriaProfileId,
                        RelayKindHysteria2,
                    ),
                ),
            requirements = EgressRequirements(tcpConnect = true, udpAssociate = false),
            healthScope = RelayHealthScope(persistentNetworkHash = "network-test", sessionGeneration = 1L),
            cachedFallbackProfileId = cachedFallbackProfileId,
        )

    @Test
    fun `single compatible hysteria candidate passes initial preflight`() =
        runTest {
            val relayFactory = raceRelayFactory()
            var observedRequirements: EgressRequirements? = null
            val supervisor =
                raceSupervisor(relayFactory) { _, _, requirements ->
                    observedRequirements = requirements
                    RelayActiveProbeResult(true, statusCode = 204, latencyMs = 30L)
                }
            val plan =
                InitialRelayRacePlan(
                    probePlan =
                        RelayProbePlan(
                            targetUrl = "https://probe.example/generate_204",
                            targetCategory = RelayTargetCategory.ApplicationHttp,
                            requirements = EgressRequirements(tcpConnect = true, udpAssociate = false),
                        ),
                    candidates =
                        listOf(
                            InitialRelayCandidate(
                                InitialRelayTransportClass.UdpObfuscation,
                                HysteriaProfileId,
                                RelayKindHysteria2,
                            ),
                        ),
                    requirements = EgressRequirements(tcpConnect = true, udpAssociate = true),
                    healthScope = RelayHealthScope(persistentNetworkHash = "network-test", sessionGeneration = 1L),
                )

            val promoted =
                supervisor.startRace(
                    expectedSelection =
                        com.poyka.ripdpi.data.runtime.state
                            .RuntimeConfigurationSelection("native"),
                    inputs =
                        testRelayResolutionInputs(
                            quic = OwnedRelayQuicMigrationConfig(),
                        ),
                    plan = plan,
                    onUnexpectedExit = {
                    },
                )

            assertEquals(RelayKindHysteria2, promoted.result.selectedCandidate.relayKind)
            assertEquals(EgressRequirements(tcpConnect = true, udpAssociate = false), observedRequirements)
            assertEquals(1, relayFactory.runtimes.size)
            supervisor.stop()
        }

    @Test
    fun `UDP requirement rejects resolved tcp-only relay before runtime start`() =
        runTest {
            val relayFactory = TestRipDpiRelayFactory()
            val supervisor =
                UpstreamRelaySupervisor(
                    scope = backgroundScope,
                    dispatcher = StandardTestDispatcher(testScheduler),
                    relayFactory = relayFactory,
                    naiveProxyRuntimeFactory = TestNaiveProxyRuntimeFactory(),
                    runtimeConfigResolver = TestUpstreamRelayRuntimeConfigResolver(),
                )

            val error =
                runCatching {
                    supervisor.start(
                        expectedSelection =
                            com.poyka.ripdpi.data.runtime.state
                                .RuntimeConfigurationSelection("native"),
                        inputs = testRelayResolutionInputs(quic = OwnedRelayQuicMigrationConfig()),
                        config = RipDpiRelayConfig(enabled = true, kind = RelayKindVlessReality),
                        requirements = EgressRequirements(tcpConnect = true, udpAssociate = true),
                        onUnexpectedExit = {},
                    )
                }.exceptionOrNull()

            assertTrue(error is InitialTransportSelectionException)
            assertTrue(relayFactory.runtimes.isEmpty())
        }

    @Test
    fun `runtime-owned socket protection policy is applied after profile resolution`() =
        runTest {
            val dispatcher = StandardTestDispatcher(testScheduler)
            val relayFactory = TestRipDpiRelayFactory()
            val supervisor =
                UpstreamRelaySupervisor(
                    scope = backgroundScope,
                    dispatcher = dispatcher,
                    relayFactory = relayFactory,
                    naiveProxyRuntimeFactory = TestNaiveProxyRuntimeFactory(),
                    runtimeConfigResolver = TestUpstreamRelayRuntimeConfigResolver(),
                    networkMode = RelayRuntimeNetworkMode.Vpn,
                )

            supervisor.start(
                expectedSelection =
                    com.poyka.ripdpi.data.runtime.state
                        .RuntimeConfigurationSelection("native"),
                inputs = testRelayResolutionInputs(quic = OwnedRelayQuicMigrationConfig()),
                requirements = EgressRequirements(tcpConnect = true, udpAssociate = false),
                config = RipDpiRelayConfig(enabled = true, kind = RelayKindVlessReality, profileId = "edge"),
                onUnexpectedExit = {},
            )

            assertEquals(RelaySocketProtection.VpnRequired, relayFactory.lastRuntime.lastConfig?.socketProtection)
            supervisor.stop()
        }

    @Test
    fun `active relay exposes its local network dependency until stopped`() =
        runTest {
            val dispatcher = StandardTestDispatcher(testScheduler)
            val resolver = TestUpstreamRelayRuntimeConfigResolver(localNetworkDependent = true)
            val supervisor =
                UpstreamRelaySupervisor(
                    scope = backgroundScope,
                    dispatcher = dispatcher,
                    relayFactory = TestRipDpiRelayFactory(),
                    naiveProxyRuntimeFactory = TestNaiveProxyRuntimeFactory(),
                    runtimeConfigResolver = resolver,
                )

            supervisor.start(
                expectedSelection =
                    com.poyka.ripdpi.data.runtime.state
                        .RuntimeConfigurationSelection("native"),
                inputs = testRelayResolutionInputs(quic = OwnedRelayQuicMigrationConfig()),
                requirements = EgressRequirements(tcpConnect = true, udpAssociate = false),
                config = RipDpiRelayConfig(enabled = true, kind = RelayKindVlessReality, profileId = "edge"),
                onUnexpectedExit = {},
            )
            assertTrue(supervisor.localNetworkDependent)

            supervisor.stop()
            assertFalse(supervisor.localNetworkDependent)
        }

    @Test
    fun `vpn incompatibility is rejected before any relay runtime is created`() =
        runTest {
            val unsupported =
                listOf(
                    sampleResolvedRelayConfig(kind = RelayKindGoogleAppsScript),
                    sampleResolvedRelayConfig(kind = RelayKindTor),
                    sampleResolvedRelayConfig(kind = RelayKindMasque).copy(
                        masqueAuthMode = RelayMasqueAuthModePrivacyPass,
                    ),
                    sampleResolvedRelayConfig(kind = RelayKindSnowflake),
                    sampleResolvedRelayConfig(kind = RelayKindObfs4),
                    sampleResolvedRelayConfig(kind = RelayKindCloudflareTunnel).copy(
                        cloudflareTunnelMode = RelayCloudflareTunnelModePublishLocalOrigin,
                    ),
                )

            unsupported.forEach { resolvedConfig ->
                val relayFactory = TestRipDpiRelayFactory()
                val appsScriptFactory = TestGoogleAppsScriptRelayRuntimeFactory()
                val cloudflareFactory = TestCloudflarePublishRuntimeFactory()
                val pluggableTransportFactory = TestPluggableTransportRuntimeFactory()
                val supervisor =
                    UpstreamRelaySupervisor(
                        scope = backgroundScope,
                        dispatcher = StandardTestDispatcher(testScheduler),
                        relayFactory = relayFactory,
                        naiveProxyRuntimeFactory = TestNaiveProxyRuntimeFactory(),
                        googleAppsScriptRelayRuntimeFactory = appsScriptFactory,
                        cloudflarePublishRuntimeFactory = cloudflareFactory,
                        pluggableTransportRuntimeFactory = pluggableTransportFactory,
                        runtimeConfigResolver = TestUpstreamRelayRuntimeConfigResolver(resolvedConfig),
                        networkMode = RelayRuntimeNetworkMode.Vpn,
                    )

                val error =
                    runCatching {
                        supervisor.start(
                            expectedSelection =
                                com.poyka.ripdpi.data.runtime.state
                                    .RuntimeConfigurationSelection("native"),
                            inputs = testRelayResolutionInputs(quic = OwnedRelayQuicMigrationConfig()),
                            requirements = EgressRequirements(tcpConnect = true, udpAssociate = false),
                            config = RipDpiRelayConfig(enabled = true, kind = resolvedConfig.kind),
                            onUnexpectedExit = {},
                        )
                    }.exceptionOrNull()

                assertTrue(error is ServiceStartupRejectedException)
                assertEquals(0, relayFactory.runtimes.size)
                assertEquals(0, appsScriptFactory.runtimes.size)
                assertEquals(0, cloudflareFactory.runtimes.size)
                assertEquals(0, pluggableTransportFactory.runtimes.size)
            }
        }

    @Test
    fun `explicit stop reports expected relay exit cause`() =
        runTest {
            val dispatcher = StandardTestDispatcher(testScheduler)
            val relayFactory = TestRipDpiRelayFactory()
            val supervisor =
                UpstreamRelaySupervisor(
                    scope = backgroundScope,
                    dispatcher = dispatcher,
                    relayFactory = relayFactory,
                    naiveProxyRuntimeFactory = TestNaiveProxyRuntimeFactory(),
                    runtimeConfigResolver = TestUpstreamRelayRuntimeConfigResolver(),
                )
            val exits = mutableListOf<SupervisorExitCause>()

            supervisor.start(
                expectedSelection =
                    com.poyka.ripdpi.data.runtime.state
                        .RuntimeConfigurationSelection("native"),
                inputs = testRelayResolutionInputs(quic = OwnedRelayQuicMigrationConfig()),
                requirements = EgressRequirements(tcpConnect = true, udpAssociate = false),
                config = RipDpiRelayConfig(enabled = true, kind = RelayKindVlessReality, profileId = "edge"),
                onUnexpectedExit = { exits += it },
            )
            supervisor.stop()
            advanceUntilIdle()

            assertEquals(listOf(SupervisorExitCause.ExpectedStop), exits)
        }

    @Test
    fun `non zero relay exit reports crash cause`() =
        runTest {
            val dispatcher = StandardTestDispatcher(testScheduler)
            val relayFactory = TestRipDpiRelayFactory()
            val supervisor =
                UpstreamRelaySupervisor(
                    scope = backgroundScope,
                    dispatcher = dispatcher,
                    relayFactory = relayFactory,
                    naiveProxyRuntimeFactory = TestNaiveProxyRuntimeFactory(),
                    runtimeConfigResolver = TestUpstreamRelayRuntimeConfigResolver(),
                )
            val exits = mutableListOf<SupervisorExitCause>()

            supervisor.start(
                expectedSelection =
                    com.poyka.ripdpi.data.runtime.state
                        .RuntimeConfigurationSelection("native"),
                inputs = testRelayResolutionInputs(quic = OwnedRelayQuicMigrationConfig()),
                requirements = EgressRequirements(tcpConnect = true, udpAssociate = false),
                config = RipDpiRelayConfig(enabled = true, kind = RelayKindVlessReality, profileId = "edge"),
                onUnexpectedExit = { exits += it },
            )
            relayFactory.lastRuntime.complete(23)
            runCurrent()
            advanceUntilIdle()

            assertEquals(listOf(SupervisorExitCause.Crash(23)), exits)
        }

    @Test
    fun `repeated start stop recovers after scripted relay crash`() =
        runTest {
            val dispatcher = StandardTestDispatcher(testScheduler)
            val relayFactory = TestRipDpiRelayFactory()
            val supervisor =
                UpstreamRelaySupervisor(
                    scope = backgroundScope,
                    dispatcher = dispatcher,
                    relayFactory = relayFactory,
                    naiveProxyRuntimeFactory = TestNaiveProxyRuntimeFactory(),
                    runtimeConfigResolver = TestUpstreamRelayRuntimeConfigResolver(),
                )
            val exits = mutableListOf<SupervisorExitCause>()
            val scriptedExits = ScriptedSupervisorExitSequence(ScriptedSupervisorExit.Crash(23))

            supervisor.start(
                expectedSelection =
                    com.poyka.ripdpi.data.runtime.state
                        .RuntimeConfigurationSelection("native"),
                inputs = testRelayResolutionInputs(quic = OwnedRelayQuicMigrationConfig()),
                requirements = EgressRequirements(tcpConnect = true, udpAssociate = false),
                config = RipDpiRelayConfig(enabled = true, kind = RelayKindVlessReality, profileId = "edge"),
                onUnexpectedExit = { cause ->
                    exits += cause
                    supervisor.detach()
                },
            )
            scriptedExits.applyTo(relayFactory.lastRuntime)
            runCurrent()
            advanceUntilIdle()

            supervisor.start(
                expectedSelection =
                    com.poyka.ripdpi.data.runtime.state
                        .RuntimeConfigurationSelection("native"),
                inputs = testRelayResolutionInputs(quic = OwnedRelayQuicMigrationConfig()),
                requirements = EgressRequirements(tcpConnect = true, udpAssociate = false),
                config = RipDpiRelayConfig(enabled = true, kind = RelayKindVlessReality, profileId = "edge"),
                onUnexpectedExit = { exits += it },
            )
            supervisor.stop()
            advanceUntilIdle()

            assertEquals(2, relayFactory.runtimes.size)
            assertEquals(0, relayFactory.runtimes[0].stopCount)
            assertEquals(1, relayFactory.runtimes[1].stopCount)
            assertEquals(
                listOf(
                    SupervisorExitCause.Crash(23),
                    SupervisorExitCause.ExpectedStop,
                ),
                exits,
            )
        }

    @Test
    fun `pollTelemetry returns engine error when relay runtime throws`() =
        runTest {
            val dispatcher = StandardTestDispatcher(testScheduler)
            val relayFactory = TestRipDpiRelayFactory()
            val supervisor =
                UpstreamRelaySupervisor(
                    scope = backgroundScope,
                    dispatcher = dispatcher,
                    relayFactory = relayFactory,
                    naiveProxyRuntimeFactory = TestNaiveProxyRuntimeFactory(),
                    runtimeConfigResolver = TestUpstreamRelayRuntimeConfigResolver(),
                )

            supervisor.start(
                expectedSelection =
                    com.poyka.ripdpi.data.runtime.state
                        .RuntimeConfigurationSelection("native"),
                inputs = testRelayResolutionInputs(quic = OwnedRelayQuicMigrationConfig()),
                requirements = EgressRequirements(tcpConnect = true, udpAssociate = false),
                config = RipDpiRelayConfig(enabled = true, kind = RelayKindVlessReality, profileId = "edge"),
                onUnexpectedExit = {},
            )
            relayFactory.lastRuntime.telemetryFailure = IOException("relay telemetry crash")

            val telemetry = supervisor.pollTelemetry()

            assertTrue(telemetry is RuntimeTelemetryOutcome.EngineError)
            assertEquals("relay telemetry crash", (telemetry as RuntimeTelemetryOutcome.EngineError).message)
        }

    @Test
    fun `pollTelemetry returns no data when relay runtime is missing`() =
        runTest {
            val dispatcher = StandardTestDispatcher(testScheduler)
            val supervisor =
                UpstreamRelaySupervisor(
                    scope = backgroundScope,
                    dispatcher = dispatcher,
                    relayFactory = TestRipDpiRelayFactory(),
                    naiveProxyRuntimeFactory = TestNaiveProxyRuntimeFactory(),
                    runtimeConfigResolver = TestUpstreamRelayRuntimeConfigResolver(),
                )

            assertEquals(RuntimeTelemetryOutcome.NoData, supervisor.pollTelemetry())
        }

    @Test
    fun `start resolves stored profile and credentials before native runtime launch`() =
        runTest {
            val relayFactory = TestRipDpiRelayFactory()
            val profileStore =
                TestRelayProfileStore().apply {
                    save(
                        RelayProfileRecord(
                            id = "edge",
                            kind = RelayKindVlessReality,
                            server = "relay.example",
                            serverPort = 8443,
                            serverName = "relay-sni.example",
                            realityPublicKey = TestVlessRealityPublicKey,
                            realityShortId = "abcd1234",
                            localSocksPort = 1091,
                        ),
                    )
                }
            val credentialStore =
                TestRelayCredentialStore().apply {
                    save(
                        RelayCredentialRecord(
                            profileId = "edge",
                            vlessUuid = "00000000-0000-0000-0000-000000000000",
                        ),
                    )
                }
            val supervisor =
                UpstreamRelaySupervisor(
                    scope = backgroundScope,
                    dispatcher = StandardTestDispatcher(testScheduler),
                    relayFactory = relayFactory,
                    naiveProxyRuntimeFactory = TestNaiveProxyRuntimeFactory(),
                    relayProfileStore = profileStore,
                    selectorRelayRuntimeProfileResolver = TestSelectorRelayRuntimeProfileResolver(),
                    relayCredentialStore = credentialStore,
                )

            supervisor.start(
                expectedSelection =
                    com.poyka.ripdpi.data.runtime.state
                        .RuntimeConfigurationSelection("native"),
                inputs = testRelayResolutionInputs(quic = OwnedRelayQuicMigrationConfig()),
                requirements = EgressRequirements(tcpConnect = true, udpAssociate = false),
                config =
                    RipDpiRelayConfig(
                        enabled = true,
                        kind = RelayKindVlessReality,
                        profileId = "edge",
                    ),
                onUnexpectedExit = {},
            )

            val resolved = relayFactory.lastRuntime.lastConfig
            assertEquals("edge", resolved?.profileId)
            assertEquals("relay.example", resolved?.server)
            assertEquals("00000000-0000-0000-0000-000000000000", resolved?.vlessUuid)

            supervisor.stop()
        }

    @Test
    fun `helper endpoints publish session credentials and release them on stop`() =
        runTest {
            val configurations =
                listOf(
                    sampleResolvedRelayConfig(kind = RelayKindNaiveProxy),
                    sampleResolvedRelayConfig(kind = RelayKindGoogleAppsScript),
                    sampleResolvedRelayConfig(kind = RelayKindWebTunnel),
                    sampleResolvedRelayConfig(kind = RelayKindCloudflareTunnel).copy(
                        cloudflareTunnelMode = RelayCloudflareTunnelModePublishLocalOrigin,
                    ),
                )
            configurations.forEach { resolved ->
                val supervisor =
                    UpstreamRelaySupervisor(
                        scope = backgroundScope,
                        dispatcher = StandardTestDispatcher(testScheduler),
                        relayFactory = TestRipDpiRelayFactory(),
                        naiveProxyRuntimeFactory = TestNaiveProxyRuntimeFactory(),
                        googleAppsScriptRelayRuntimeFactory = TestGoogleAppsScriptRelayRuntimeFactory(),
                        cloudflarePublishRuntimeFactory = TestCloudflarePublishRuntimeFactory(),
                        pluggableTransportRuntimeFactory = TestPluggableTransportRuntimeFactory(),
                        runtimeConfigResolver = TestUpstreamRelayRuntimeConfigResolver(resolved),
                    )
                val endpoint = supervisor.startEndpointFixture().endpoint
                val credentials = LocalSocksCredentialRegistry.lookup(endpoint.host, endpoint.port)
                assertNotNull("helper kind=${resolved.kind}", credentials)
                assertEquals(credentials?.username, endpoint.username)
                assertEquals(credentials?.password, endpoint.password)
                supervisor.stop()
                assertNull(LocalSocksCredentialRegistry.lookup(endpoint.host, endpoint.port))
            }
        }

    @Test
    fun `start delegates runtime config resolution before selecting runtime`() =
        runTest {
            val relayFactory = TestRipDpiRelayFactory()
            val naiveFactory = TestNaiveProxyRuntimeFactory()
            val runtimeConfigResolver =
                TestUpstreamRelayRuntimeConfigResolver(
                    resolvedConfig = sampleResolvedRelayConfig(kind = RelayKindNaiveProxy),
                )
            val supervisor =
                UpstreamRelaySupervisor(
                    scope = backgroundScope,
                    dispatcher = StandardTestDispatcher(testScheduler),
                    relayFactory = relayFactory,
                    naiveProxyRuntimeFactory = naiveFactory,
                    runtimeConfigResolver = runtimeConfigResolver,
                )
            val requestedConfig =
                RipDpiRelayConfig(
                    enabled = true,
                    kind = RelayKindNaiveProxy,
                    profileId = "edge",
                )
            val quicMigrationConfig = OwnedRelayQuicMigrationConfig(bindLowPort = true)

            supervisor.start(
                expectedSelection =
                    com.poyka.ripdpi.data.runtime.state
                        .RuntimeConfigurationSelection("native"),
                requirements = EgressRequirements(tcpConnect = true, udpAssociate = false),
                config = requestedConfig,
                inputs = testRelayResolutionInputs(quic = quicMigrationConfig),
                onUnexpectedExit = {},
            )

            assertEquals(listOf(requestedConfig to quicMigrationConfig), runtimeConfigResolver.requests)
            assertEquals(1, naiveFactory.runtimes.size)
            assertEquals(0, relayFactory.runtimes.size)
            // Helper listeners require the same per-session authentication as native listeners.
            assertNotNull(
                naiveFactory.runtimes
                    .single()
                    .lastConfig
                    ?.localSocksPassword,
            )

            supervisor.stop()
        }

    @Test
    fun `start selects Google Apps Script runtime for Google Apps Script kind`() =
        runTest {
            val relayFactory = TestRipDpiRelayFactory()
            val googleAppsScriptFactory = TestGoogleAppsScriptRelayRuntimeFactory()
            val supervisor =
                UpstreamRelaySupervisor(
                    scope = backgroundScope,
                    dispatcher = StandardTestDispatcher(testScheduler),
                    relayFactory = relayFactory,
                    naiveProxyRuntimeFactory = TestNaiveProxyRuntimeFactory(),
                    googleAppsScriptRelayRuntimeFactory = googleAppsScriptFactory,
                    runtimeConfigResolver =
                        TestUpstreamRelayRuntimeConfigResolver(
                            resolvedConfig = sampleResolvedRelayConfig(kind = RelayKindGoogleAppsScript),
                        ),
                )

            supervisor.start(
                expectedSelection =
                    com.poyka.ripdpi.data.runtime.state
                        .RuntimeConfigurationSelection("native"),
                inputs = testRelayResolutionInputs(quic = OwnedRelayQuicMigrationConfig()),
                requirements = EgressRequirements(tcpConnect = true, udpAssociate = false),
                config =
                    RipDpiRelayConfig(
                        enabled = true,
                        kind = RelayKindGoogleAppsScript,
                        profileId = "edge",
                    ),
                onUnexpectedExit = {},
            )

            assertEquals(1, googleAppsScriptFactory.runtimes.size)
            assertEquals(0, relayFactory.runtimes.size)

            supervisor.stop()
        }

    @Test
    fun `start passes owned quic migration policy to native runtime`() =
        runTest {
            val relayFactory = TestRipDpiRelayFactory()
            val supervisor =
                UpstreamRelaySupervisor(
                    scope = backgroundScope,
                    dispatcher = StandardTestDispatcher(testScheduler),
                    relayFactory = relayFactory,
                    naiveProxyRuntimeFactory = TestNaiveProxyRuntimeFactory(),
                    relayProfileStore = TestRelayProfileStore(),
                    selectorRelayRuntimeProfileResolver = TestSelectorRelayRuntimeProfileResolver(),
                    relayCredentialStore =
                        TestRelayCredentialStore().apply {
                            save(
                                RelayCredentialRecord(
                                    profileId = "tuic",
                                    tuicUuid = "00000000-0000-0000-0000-000000000000",
                                    tuicPassword = "secret",
                                ),
                            )
                        },
                )

            supervisor.start(
                expectedSelection =
                    com.poyka.ripdpi.data.runtime.state
                        .RuntimeConfigurationSelection("native"),
                requirements = EgressRequirements(tcpConnect = true, udpAssociate = false),
                config =
                    RipDpiRelayConfig(
                        enabled = true,
                        kind = "tuic_v5",
                        profileId = "tuic",
                        server = "relay.example",
                        serverPort = 443,
                        serverName = "relay.example",
                        udpEnabled = true,
                    ),
                inputs =
                    testRelayResolutionInputs(
                        quic =
                            OwnedRelayQuicMigrationConfig(
                                bindLowPort = true,
                                migrateAfterHandshake = true,
                            ),
                    ),
                onUnexpectedExit = {},
            )

            val resolved = relayFactory.lastRuntime.lastConfig
            assertEquals(true, resolved?.quicBindLowPort)
            assertEquals(true, resolved?.quicMigrateAfterHandshake)

            supervisor.stop()
        }

    @Test
    fun `start resolves masque client identity without a location hint`() =
        runTest {
            val relayFactory = TestRipDpiRelayFactory()
            val supervisor =
                UpstreamRelaySupervisor(
                    scope = backgroundScope,
                    dispatcher = StandardTestDispatcher(testScheduler),
                    relayFactory = relayFactory,
                    naiveProxyRuntimeFactory = TestNaiveProxyRuntimeFactory(),
                    relayProfileStore =
                        TestRelayProfileStore().apply {
                            save(
                                RelayProfileRecord(
                                    id = "cf-masque",
                                    kind = RelayKindMasque,
                                    masqueUrl = "https://masque.example/",
                                    masqueCloudflareGeohashEnabled = true,
                                ),
                            )
                        },
                    selectorRelayRuntimeProfileResolver = TestSelectorRelayRuntimeProfileResolver(),
                    relayCredentialStore =
                        TestRelayCredentialStore().apply {
                            save(
                                RelayCredentialRecord(
                                    profileId = "cf-masque",
                                    masqueAuthMode = RelayMasqueAuthModeCloudflareMtls,
                                    masqueClientCertificateChainPem = "cert-chain",
                                    masqueClientPrivateKeyPem = "private-key",
                                ),
                            )
                        },
                    resolverDependencies = UpstreamRelayResolverDependencies(),
                )

            supervisor.start(
                expectedSelection =
                    com.poyka.ripdpi.data.runtime.state
                        .RuntimeConfigurationSelection("native"),
                inputs =
                    testRelayResolutionInputs(
                        quic = OwnedRelayQuicMigrationConfig(),
                        featureFlags =
                            mapOf(com.poyka.ripdpi.data.StrategyFeatureMasqueCloudflareDirect to true),
                    ),
                requirements = EgressRequirements(tcpConnect = true, udpAssociate = false),
                config =
                    RipDpiRelayConfig(
                        enabled = true,
                        kind = RelayKindMasque,
                        profileId = "cf-masque",
                    ),
                onUnexpectedExit = {},
            )

            val resolved = relayFactory.lastRuntime.lastConfig
            assertEquals(RelayMasqueAuthModeCloudflareMtls, resolved?.masqueAuthMode)
            assertEquals("cert-chain", resolved?.masqueClientCertificateChainPem)
            assertEquals("private-key", resolved?.masqueClientPrivateKeyPem)
            assertNull(resolved?.masqueCloudflareGeohashHeader)

            supervisor.stop()
        }

    @Test
    fun `start rejects invalid masque url before native runtime launch`() =
        runTest {
            val supervisor =
                UpstreamRelaySupervisor(
                    scope = backgroundScope,
                    dispatcher = StandardTestDispatcher(testScheduler),
                    relayFactory = TestRipDpiRelayFactory(),
                    naiveProxyRuntimeFactory = TestNaiveProxyRuntimeFactory(),
                    relayProfileStore =
                        TestRelayProfileStore().apply {
                            save(
                                RelayProfileRecord(
                                    id = "edge",
                                    kind = RelayKindMasque,
                                    masqueUrl = "http://masque.example/.well-known/masque/ip",
                                ),
                            )
                        },
                    selectorRelayRuntimeProfileResolver = TestSelectorRelayRuntimeProfileResolver(),
                    relayCredentialStore =
                        TestRelayCredentialStore().apply {
                            save(
                                RelayCredentialRecord(
                                    profileId = "edge",
                                    masqueAuthMode = RelayMasqueAuthModeBearer,
                                    masqueAuthToken = SampleMasqueValue,
                                ),
                            )
                        },
                )

            try {
                supervisor.start(
                    expectedSelection =
                        com.poyka.ripdpi.data.runtime.state
                            .RuntimeConfigurationSelection("native"),
                    inputs = testRelayResolutionInputs(quic = OwnedRelayQuicMigrationConfig()),
                    requirements = EgressRequirements(tcpConnect = true, udpAssociate = false),
                    config =
                        RipDpiRelayConfig(
                            enabled = true,
                            kind = RelayKindMasque,
                            profileId = "edge",
                        ),
                    onUnexpectedExit = {},
                )
                fail("Expected invalid MASQUE URL to be rejected")
            } catch (error: ServiceStartupRejectedException) {
                val reason = error.reason as? FailureReason.RelayConfigRejected
                assertTrue(reason != null)
                assertTrue(reason?.message?.contains("HTTPS URL") == true)
            }
        }

    @Test
    fun `start fails fast when relay credentials are missing`() =
        runTest {
            val supervisor =
                UpstreamRelaySupervisor(
                    scope = backgroundScope,
                    dispatcher = StandardTestDispatcher(testScheduler),
                    relayFactory = TestRipDpiRelayFactory(),
                    naiveProxyRuntimeFactory = TestNaiveProxyRuntimeFactory(),
                    relayProfileStore = TestRelayProfileStore(),
                    selectorRelayRuntimeProfileResolver = TestSelectorRelayRuntimeProfileResolver(),
                    relayCredentialStore = TestRelayCredentialStore(),
                )

            try {
                supervisor.start(
                    expectedSelection =
                        com.poyka.ripdpi.data.runtime.state
                            .RuntimeConfigurationSelection("native"),
                    inputs = testRelayResolutionInputs(quic = OwnedRelayQuicMigrationConfig()),
                    requirements = EgressRequirements(tcpConnect = true, udpAssociate = false),
                    config =
                        RipDpiRelayConfig(
                            enabled = true,
                            kind = RelayKindHysteria2,
                            profileId = "missing",
                            server = "relay.example",
                            serverPort = 8443,
                            serverName = "relay-sni.example",
                        ),
                    onUnexpectedExit = {},
                )
                fail("Expected relay startup to fail without credentials")
            } catch (_: IllegalArgumentException) {
            }
        }

    @Test
    fun `start passes VLESS xhttp settings through to native runtime`() =
        runTest {
            val relayFactory = TestRipDpiRelayFactory()
            val supervisor =
                UpstreamRelaySupervisor(
                    scope = backgroundScope,
                    dispatcher = StandardTestDispatcher(testScheduler),
                    relayFactory = relayFactory,
                    naiveProxyRuntimeFactory = TestNaiveProxyRuntimeFactory(),
                    relayProfileStore =
                        TestRelayProfileStore().apply {
                            save(
                                RelayProfileRecord(
                                    id = "edge",
                                    kind = RelayKindVlessReality,
                                    server = "relay.example",
                                    serverPort = 8443,
                                    serverName = "relay-sni.example",
                                    realityPublicKey = TestVlessRealityPublicKey,
                                    realityShortId = "abcd1234",
                                    vlessTransport = RelayVlessTransportXhttp,
                                    vlessFlow = "",
                                    xhttpPath = "/xhttp",
                                    xhttpHost = "origin.example",
                                ),
                            )
                        },
                    selectorRelayRuntimeProfileResolver = TestSelectorRelayRuntimeProfileResolver(),
                    relayCredentialStore =
                        TestRelayCredentialStore().apply {
                            save(
                                RelayCredentialRecord(
                                    profileId = "edge",
                                    vlessUuid = "00000000-0000-0000-0000-000000000000",
                                ),
                            )
                        },
                )

            supervisor.start(
                expectedSelection =
                    com.poyka.ripdpi.data.runtime.state
                        .RuntimeConfigurationSelection("native"),
                inputs = testRelayResolutionInputs(quic = OwnedRelayQuicMigrationConfig()),
                requirements = EgressRequirements(tcpConnect = true, udpAssociate = false),
                config =
                    RipDpiRelayConfig(
                        enabled = true,
                        kind = RelayKindVlessReality,
                        profileId = "edge",
                    ),
                onUnexpectedExit = {},
            )

            val resolved = relayFactory.lastRuntime.lastConfig
            assertEquals(RelayVlessTransportXhttp, resolved?.vlessTransport)
            assertEquals("/xhttp", resolved?.xhttpPath)
            assertEquals("origin.example", resolved?.xhttpHost)

            supervisor.stop()
        }

    private fun assertResolvedChain(resolved: com.poyka.ripdpi.core.ResolvedRipDpiRelayConfig?) {
        assertEquals("entry-hop", resolved?.chainEntryProfileId)
        assertEquals("entry.example", resolved?.chainEntryServer)
        assertEquals("11111111-1111-1111-1111-111111111111", resolved?.chainEntryUuid)
        assertEquals("exit-hop", resolved?.chainExitProfileId)
        assertEquals("exit.example", resolved?.chainExitServer)
        assertEquals("22222222-2222-2222-2222-222222222222", resolved?.chainExitUuid)
    }

    @Test
    fun `chain relay resolves referenced hop profiles before native runtime launch`() =
        runTest {
            val relayFactory = TestRipDpiRelayFactory()
            val supervisor =
                UpstreamRelaySupervisor(
                    scope = backgroundScope,
                    dispatcher = StandardTestDispatcher(testScheduler),
                    relayFactory = relayFactory,
                    naiveProxyRuntimeFactory = TestNaiveProxyRuntimeFactory(),
                    relayProfileStore =
                        TestRelayProfileStore().apply {
                            save(
                                RelayProfileRecord(
                                    id = "chain",
                                    kind = RelayKindChainRelay,
                                    chainEntryProfileId = "entry-hop",
                                    chainExitProfileId = "exit-hop",
                                ),
                            )
                            save(
                                RelayProfileRecord(
                                    id = "entry-hop",
                                    kind = RelayKindVlessReality,
                                    server = "entry.example",
                                    serverPort = 443,
                                    serverName = "entry-sni.example",
                                    realityPublicKey = TestVlessRealityPublicKey,
                                    realityShortId = TestVlessRealityEntryShortId,
                                ),
                            )
                            save(
                                RelayProfileRecord(
                                    id = "exit-hop",
                                    kind = RelayKindVlessReality,
                                    server = "exit.example",
                                    serverPort = 8443,
                                    serverName = "exit-sni.example",
                                    realityPublicKey = TestVlessRealityPublicKey,
                                    realityShortId = TestVlessRealityExitShortId,
                                ),
                            )
                        },
                    selectorRelayRuntimeProfileResolver = TestSelectorRelayRuntimeProfileResolver(),
                    relayCredentialStore =
                        TestRelayCredentialStore().apply {
                            save(
                                RelayCredentialRecord(
                                    profileId = "entry-hop",
                                    vlessUuid = "11111111-1111-1111-1111-111111111111",
                                ),
                            )
                            save(
                                RelayCredentialRecord(
                                    profileId = "exit-hop",
                                    vlessUuid = "22222222-2222-2222-2222-222222222222",
                                ),
                            )
                        },
                )

            supervisor.start(
                expectedSelection =
                    com.poyka.ripdpi.data.runtime.state
                        .RuntimeConfigurationSelection("native"),
                inputs = testRelayResolutionInputs(quic = OwnedRelayQuicMigrationConfig()),
                requirements = EgressRequirements(tcpConnect = true, udpAssociate = false),
                config =
                    RipDpiRelayConfig(
                        enabled = true,
                        kind = RelayKindChainRelay,
                        profileId = "chain",
                    ),
                onUnexpectedExit = {},
            )

            val resolved = relayFactory.lastRuntime.lastConfig
            assertResolvedChain(resolved)

            supervisor.stop()
        }

    @Test
    fun `start resolves masque privacy pass provider before native runtime launch`() =
        runTest {
            val relayFactory = TestRipDpiRelayFactory()
            val providerAuthToken = providerAuthFixture()
            val provider =
                object : MasquePrivacyPassProvider {
                    override fun isAvailable(): Boolean = true

                    override fun buildStatus(): MasquePrivacyPassBuildStatus = MasquePrivacyPassBuildStatus.Available

                    override fun readinessFor(
                        config: RipDpiRelayConfig,
                        credentials: RelayCredentialRecord?,
                    ): MasquePrivacyPassReadiness = MasquePrivacyPassReadiness.Ready

                    override suspend fun resolve(
                        profileId: String,
                        config: RipDpiRelayConfig,
                        credentials: RelayCredentialRecord?,
                    ): MasquePrivacyPassRuntimeConfig? =
                        MasquePrivacyPassRuntimeConfig(
                            providerUrl = "https://provider.example/token",
                            providerAuthToken = providerAuthToken,
                        )
                }
            val supervisor =
                UpstreamRelaySupervisor(
                    scope = backgroundScope,
                    dispatcher = StandardTestDispatcher(testScheduler),
                    relayFactory = relayFactory,
                    naiveProxyRuntimeFactory = TestNaiveProxyRuntimeFactory(),
                    relayProfileStore =
                        TestRelayProfileStore().apply {
                            save(
                                RelayProfileRecord(
                                    id = "edge",
                                    kind = RelayKindMasque,
                                    masqueUrl = "https://masque.example/",
                                ),
                            )
                        },
                    selectorRelayRuntimeProfileResolver = TestSelectorRelayRuntimeProfileResolver(),
                    relayCredentialStore =
                        TestRelayCredentialStore().apply {
                            save(
                                RelayCredentialRecord(
                                    profileId = "edge",
                                    masqueAuthMode = RelayMasqueAuthModePrivacyPass,
                                ),
                            )
                        },
                    resolverDependencies = UpstreamRelayResolverDependencies(masquePrivacyPassProvider = provider),
                )

            supervisor.start(
                expectedSelection =
                    com.poyka.ripdpi.data.runtime.state
                        .RuntimeConfigurationSelection("native"),
                inputs = testRelayResolutionInputs(quic = OwnedRelayQuicMigrationConfig()),
                requirements = EgressRequirements(tcpConnect = true, udpAssociate = false),
                config =
                    RipDpiRelayConfig(
                        enabled = true,
                        kind = RelayKindMasque,
                        profileId = "edge",
                        udpEnabled = true,
                    ),
                onUnexpectedExit = {},
            )

            val resolved = relayFactory.lastRuntime.lastConfig
            assertEquals(RelayMasqueAuthModePrivacyPass, resolved?.masqueAuthMode)
            assertEquals("https://provider.example/token", resolved?.masquePrivacyPassProviderUrl)
            assertEquals(providerAuthToken, resolved?.masquePrivacyPassProviderAuthToken)
            assertNull(resolved?.masqueAuthToken)

            supervisor.stop()
        }

    @Test
    fun `start fails fast when masque privacy pass provider is unavailable`() =
        runTest {
            val supervisor =
                UpstreamRelaySupervisor(
                    scope = backgroundScope,
                    dispatcher = StandardTestDispatcher(testScheduler),
                    relayFactory = TestRipDpiRelayFactory(),
                    naiveProxyRuntimeFactory = TestNaiveProxyRuntimeFactory(),
                    relayProfileStore =
                        TestRelayProfileStore().apply {
                            save(
                                RelayProfileRecord(
                                    id = "edge",
                                    kind = RelayKindMasque,
                                    masqueUrl = "https://masque.example/",
                                ),
                            )
                        },
                    selectorRelayRuntimeProfileResolver = TestSelectorRelayRuntimeProfileResolver(),
                    relayCredentialStore =
                        TestRelayCredentialStore().apply {
                            save(
                                RelayCredentialRecord(
                                    profileId = "edge",
                                    masqueAuthMode = RelayMasqueAuthModePrivacyPass,
                                ),
                            )
                        },
                )

            try {
                supervisor.start(
                    expectedSelection =
                        com.poyka.ripdpi.data.runtime.state
                            .RuntimeConfigurationSelection("native"),
                    inputs = testRelayResolutionInputs(quic = OwnedRelayQuicMigrationConfig()),
                    requirements = EgressRequirements(tcpConnect = true, udpAssociate = false),
                    config =
                        RipDpiRelayConfig(
                            enabled = true,
                            kind = RelayKindMasque,
                            profileId = "edge",
                            udpEnabled = true,
                        ),
                    onUnexpectedExit = {},
                )
                fail("Expected MASQUE privacy_pass startup to fail without a provider")
            } catch (error: IllegalArgumentException) {
                assertTrue(error.message?.contains("provider URL") == true)
            }
        }

    @Test
    fun `cloudflare tunnel resolves to xhttp transport and disables udp`() =
        runTest {
            val relayFactory = TestRipDpiRelayFactory()
            val supervisor =
                UpstreamRelaySupervisor(
                    scope = backgroundScope,
                    dispatcher = StandardTestDispatcher(testScheduler),
                    relayFactory = relayFactory,
                    naiveProxyRuntimeFactory = TestNaiveProxyRuntimeFactory(),
                    relayProfileStore =
                        TestRelayProfileStore().apply {
                            save(
                                RelayProfileRecord(
                                    id = "cf",
                                    kind = RelayKindCloudflareTunnel,
                                    server = "edge.example.com",
                                    serverName = "edge.example.com",
                                    vlessTransport = RelayVlessTransportXhttp,
                                    xhttpPath = "/xhttp",
                                    xhttpHost = "origin.example.com",
                                    udpEnabled = true,
                                ),
                            )
                        },
                    selectorRelayRuntimeProfileResolver = TestSelectorRelayRuntimeProfileResolver(),
                    relayCredentialStore =
                        TestRelayCredentialStore().apply {
                            save(
                                RelayCredentialRecord(
                                    profileId = "cf",
                                    vlessUuid = "00000000-0000-0000-0000-000000000000",
                                ),
                            )
                        },
                )

            supervisor.start(
                expectedSelection =
                    com.poyka.ripdpi.data.runtime.state
                        .RuntimeConfigurationSelection("native"),
                inputs = testRelayResolutionInputs(quic = OwnedRelayQuicMigrationConfig()),
                requirements = EgressRequirements(tcpConnect = true, udpAssociate = false),
                config =
                    RipDpiRelayConfig(
                        enabled = true,
                        kind = RelayKindCloudflareTunnel,
                        profileId = "cf",
                        udpEnabled = true,
                    ),
                onUnexpectedExit = {},
            )

            val resolved = relayFactory.lastRuntime.lastConfig
            assertEquals(RelayKindCloudflareTunnel, resolved?.kind)
            assertEquals(RelayVlessTransportXhttp, resolved?.vlessTransport)
            assertEquals(false, resolved?.udpEnabled)
            assertEquals(TlsFingerprintProfileChromeStable, resolved?.tlsFingerprintProfile)
            supervisor.stop()
        }

    @Test
    fun `cloudflare publish mode is rejected when feature flag is disabled`() =
        runTest {
            val supervisor =
                UpstreamRelaySupervisor(
                    scope = backgroundScope,
                    dispatcher = StandardTestDispatcher(testScheduler),
                    relayFactory = TestRipDpiRelayFactory(),
                    naiveProxyRuntimeFactory = TestNaiveProxyRuntimeFactory(),
                    relayProfileStore =
                        TestRelayProfileStore().apply {
                            save(
                                RelayProfileRecord(
                                    id = "cf",
                                    kind = RelayKindCloudflareTunnel,
                                    server = "edge.example.com",
                                    serverName = "edge.example.com",
                                    vlessTransport = RelayVlessTransportXhttp,
                                    cloudflareTunnelMode = RelayCloudflareTunnelModePublishLocalOrigin,
                                    cloudflarePublishLocalOriginUrl = "http://127.0.0.1:8080",
                                    cloudflareCredentialsRef = "cf-credentials",
                                ),
                            )
                        },
                    selectorRelayRuntimeProfileResolver = TestSelectorRelayRuntimeProfileResolver(),
                    relayCredentialStore =
                        TestRelayCredentialStore().apply {
                            save(
                                RelayCredentialRecord(
                                    profileId = "cf",
                                    vlessUuid = "00000000-0000-0000-0000-000000000000",
                                    cloudflareTunnelToken = SampleCloudflareValue,
                                ),
                            )
                        },
                )

            try {
                supervisor.start(
                    expectedSelection =
                        com.poyka.ripdpi.data.runtime.state
                            .RuntimeConfigurationSelection("native"),
                    inputs = testRelayResolutionInputs(quic = OwnedRelayQuicMigrationConfig()),
                    requirements = EgressRequirements(tcpConnect = true, udpAssociate = false),
                    config =
                        RipDpiRelayConfig(
                            enabled = true,
                            kind = RelayKindCloudflareTunnel,
                            profileId = "cf",
                        ),
                    onUnexpectedExit = {},
                )
                fail("Expected Cloudflare publish mode to be feature-gated")
            } catch (error: ServiceStartupRejectedException) {
                assertTrue(error.reason is FailureReason.RelayConfigRejected)
            }
        }

    @Test
    fun `cloudflare publish mode uses the dedicated publish runtime when feature flag is enabled`() =
        runTest {
            val relayFactory = TestRipDpiRelayFactory()
            val cloudflarePublishFactory = TestCloudflarePublishRuntimeFactory()
            val supervisor =
                UpstreamRelaySupervisor(
                    scope = backgroundScope,
                    dispatcher = StandardTestDispatcher(testScheduler),
                    relayFactory = relayFactory,
                    naiveProxyRuntimeFactory = TestNaiveProxyRuntimeFactory(),
                    cloudflarePublishRuntimeFactory = cloudflarePublishFactory,
                    relayProfileStore =
                        TestRelayProfileStore().apply {
                            save(
                                RelayProfileRecord(
                                    id = "cf",
                                    kind = RelayKindCloudflareTunnel,
                                    server = "edge.example.com",
                                    serverName = "edge.example.com",
                                    vlessTransport = RelayVlessTransportXhttp,
                                    cloudflareTunnelMode = RelayCloudflareTunnelModePublishLocalOrigin,
                                    cloudflarePublishLocalOriginUrl = "http://127.0.0.1:43128",
                                ),
                            )
                        },
                    selectorRelayRuntimeProfileResolver = TestSelectorRelayRuntimeProfileResolver(),
                    relayCredentialStore =
                        TestRelayCredentialStore().apply {
                            save(
                                RelayCredentialRecord(
                                    profileId = "cf",
                                    vlessUuid = "00000000-0000-0000-0000-000000000000",
                                    cloudflareTunnelCredentialsJson =
                                        """
                                        {"TunnelID":"550e8400-e29b-41d4-a716-446655440000"}
                                        """.trimIndent(),
                                ),
                            )
                        },
                    resolverDependencies =
                        UpstreamRelayResolverDependencies(),
                )

            supervisor.start(
                expectedSelection =
                    com.poyka.ripdpi.data.runtime.state
                        .RuntimeConfigurationSelection("native"),
                inputs =
                    testRelayResolutionInputs(
                        quic = OwnedRelayQuicMigrationConfig(),
                        featureFlags =
                            mapOf(com.poyka.ripdpi.data.StrategyFeatureCloudflarePublish to true),
                    ),
                requirements = EgressRequirements(tcpConnect = true, udpAssociate = false),
                config =
                    RipDpiRelayConfig(
                        enabled = true,
                        kind = RelayKindCloudflareTunnel,
                        profileId = "cf",
                    ),
                onUnexpectedExit = {},
            )

            assertEquals(0, relayFactory.runtimes.size)
            assertEquals(1, cloudflarePublishFactory.runtimes.size)

            supervisor.stop()
        }

    @Test
    fun `finalmask config reaches runtime when feature flag is enabled`() =
        runTest {
            val relayFactory = TestRipDpiRelayFactory()
            val supervisor =
                UpstreamRelaySupervisor(
                    scope = backgroundScope,
                    dispatcher = StandardTestDispatcher(testScheduler),
                    relayFactory = relayFactory,
                    naiveProxyRuntimeFactory = TestNaiveProxyRuntimeFactory(),
                    relayProfileStore =
                        TestRelayProfileStore().apply {
                            save(
                                RelayProfileRecord(
                                    id = "edge",
                                    kind = RelayKindMasque,
                                    masqueUrl = "https://masque.example/",
                                    finalmaskType = RelayFinalmaskTypeFragment,
                                    finalmaskFragmentPackets = 3,
                                    finalmaskFragmentMinBytes = 32,
                                    finalmaskFragmentMaxBytes = 96,
                                ),
                            )
                        },
                    selectorRelayRuntimeProfileResolver = TestSelectorRelayRuntimeProfileResolver(),
                    relayCredentialStore =
                        TestRelayCredentialStore().apply {
                            save(
                                RelayCredentialRecord(
                                    profileId = "edge",
                                    masqueAuthMode = RelayMasqueAuthModeBearer,
                                    masqueAuthToken = SampleMasqueValue,
                                ),
                            )
                        },
                    resolverDependencies =
                        UpstreamRelayResolverDependencies(),
                )

            supervisor.start(
                expectedSelection =
                    com.poyka.ripdpi.data.runtime.state
                        .RuntimeConfigurationSelection("native"),
                inputs =
                    testRelayResolutionInputs(
                        quic = OwnedRelayQuicMigrationConfig(),
                        featureFlags =
                            mapOf(com.poyka.ripdpi.data.StrategyFeatureFinalmask to true),
                    ),
                requirements = EgressRequirements(tcpConnect = true, udpAssociate = false),
                config =
                    RipDpiRelayConfig(
                        enabled = true,
                        kind = RelayKindMasque,
                        profileId = "edge",
                    ),
                onUnexpectedExit = {},
            )

            val resolved = relayFactory.lastRuntime.lastConfig
            assertEquals(RelayFinalmaskTypeFragment, resolved?.finalmask?.type)
            assertEquals(3, resolved?.finalmask?.fragmentPackets)
            assertEquals(32, resolved?.finalmask?.fragmentMinBytes)
            assertEquals(96, resolved?.finalmask?.fragmentMaxBytes)

            supervisor.stop()
        }

    @Test
    fun `chrome stable fingerprint allows hysteria2 startup`() =
        runTest {
            val relayFactory = TestRipDpiRelayFactory()
            val supervisor =
                UpstreamRelaySupervisor(
                    scope = backgroundScope,
                    dispatcher = StandardTestDispatcher(testScheduler),
                    relayFactory = relayFactory,
                    naiveProxyRuntimeFactory = TestNaiveProxyRuntimeFactory(),
                    relayProfileStore =
                        TestRelayProfileStore().apply {
                            save(
                                RelayProfileRecord(
                                    id = "edge",
                                    kind = RelayKindHysteria2,
                                    server = "relay.example",
                                    serverPort = 8443,
                                    serverName = "relay-sni.example",
                                ),
                            )
                        },
                    selectorRelayRuntimeProfileResolver = TestSelectorRelayRuntimeProfileResolver(),
                    relayCredentialStore =
                        TestRelayCredentialStore().apply {
                            save(
                                RelayCredentialRecord(
                                    profileId = "edge",
                                    hysteriaPassword = "fixture-pass",
                                ),
                            )
                        },
                    resolverDependencies =
                        UpstreamRelayResolverDependencies(),
                )

            supervisor.start(
                expectedSelection =
                    com.poyka.ripdpi.data.runtime.state
                        .RuntimeConfigurationSelection("native"),
                inputs =
                    testRelayResolutionInputs(
                        quic = OwnedRelayQuicMigrationConfig(),
                        tlsProfile = TlsFingerprintProfileChromeStable,
                    ),
                requirements = EgressRequirements(tcpConnect = true, udpAssociate = false),
                config =
                    RipDpiRelayConfig(
                        enabled = true,
                        kind = RelayKindHysteria2,
                        profileId = "edge",
                    ),
                onUnexpectedExit = {},
            )

            val started = relayFactory.lastRuntime.lastConfig
            assertEquals(RelayKindHysteria2, started?.kind)
            assertEquals(TlsFingerprintProfileChromeStable, started?.tlsFingerprintProfile)

            supervisor.stop()
        }

    private fun TestScope.endpointSupervisor(
        runtime: TestRelayRuntime,
        resolver: UpstreamRelayRuntimeConfigResolver = TestUpstreamRelayRuntimeConfigResolver(),
    ): UpstreamRelaySupervisor =
        UpstreamRelaySupervisor(
            scope = backgroundScope,
            dispatcher = StandardTestDispatcher(testScheduler),
            relayFactory = TestRipDpiRelayFactory { runtime },
            naiveProxyRuntimeFactory = TestNaiveProxyRuntimeFactory(),
            runtimeConfigResolver = resolver,
            stopTimeoutMillis = 100L,
        )

    private suspend fun UpstreamRelaySupervisor.startEndpointFixture(): StartedRelayRuntime =
        start(
            expectedSelection =
                com.poyka.ripdpi.data.runtime.state
                    .RuntimeConfigurationSelection("native"),
            inputs = testRelayResolutionInputs(),
            requirements = EgressRequirements(tcpConnect = true, udpAssociate = false),
            config = RipDpiRelayConfig(enabled = true, kind = RelayKindVlessReality, profileId = "requested"),
            onUnexpectedExit = {},
        )
}
