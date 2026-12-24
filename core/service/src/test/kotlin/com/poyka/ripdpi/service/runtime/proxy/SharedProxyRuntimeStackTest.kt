package com.poyka.ripdpi.service.runtime.proxy

import com.poyka.ripdpi.core.RipDpiProtocolConfig
import com.poyka.ripdpi.core.RipDpiProxyJsonPreferences
import com.poyka.ripdpi.core.RipDpiProxyPreferences
import com.poyka.ripdpi.core.RipDpiProxyUIPreferences
import com.poyka.ripdpi.core.RipDpiRelayConfig
import com.poyka.ripdpi.core.codec.LocalProxySessionOverrides
import com.poyka.ripdpi.core.decodeRipDpiProxyUiPreferences
import com.poyka.ripdpi.core.isUdpAssociateEnabled
import com.poyka.ripdpi.core.relayConfigOrNull
import com.poyka.ripdpi.core.withRelayRuntimeSelection
import com.poyka.ripdpi.data.NativeRuntimeSnapshot
import com.poyka.ripdpi.data.RelayKindHysteria2
import com.poyka.ripdpi.data.RelayKindVlessReality
import com.poyka.ripdpi.data.awg.AwgActivationRequest
import com.poyka.ripdpi.data.status.InitialTransportSelectionException
import com.poyka.ripdpi.service.platform.supervision.RuntimeCleanupPendingException
import com.poyka.ripdpi.service.provider.awg.ActiveAwgRuntimeRegistry
import com.poyka.ripdpi.service.provider.awg.AmneziaWgRuntimeSupervisor
import com.poyka.ripdpi.service.provider.awg.RecordingAmneziaWgRuntimeConfigResolver
import com.poyka.ripdpi.service.provider.awg.TestRipDpiAmneziaWgFactory
import com.poyka.ripdpi.service.provider.warp.WarpRuntimeSupervisor
import com.poyka.ripdpi.service.relay.config.RelayResolutionInputs
import com.poyka.ripdpi.service.relay.config.UpstreamRelayRuntimeConfigResolver
import com.poyka.ripdpi.service.relay.health.RelayHealthScope
import com.poyka.ripdpi.service.relay.health.RelayProbePlan
import com.poyka.ripdpi.service.relay.health.RelayTargetCategory
import com.poyka.ripdpi.service.relay.model.AmneziaWgEgressKind
import com.poyka.ripdpi.service.relay.model.EgressRequirements
import com.poyka.ripdpi.service.relay.model.InitialRelayCandidate
import com.poyka.ripdpi.service.relay.model.InitialRelayRaceResult
import com.poyka.ripdpi.service.relay.model.InitialRelayTransportClass
import com.poyka.ripdpi.service.relay.supervisor.InitialRelayRacePlan
import com.poyka.ripdpi.service.relay.supervisor.InitialRelayRaceRunnerFactory
import com.poyka.ripdpi.service.relay.supervisor.RelayActiveProbe
import com.poyka.ripdpi.service.relay.supervisor.RelayActiveProbeResult
import com.poyka.ripdpi.service.relay.supervisor.UpstreamRelaySupervisor
import com.poyka.ripdpi.service.runtime.activation.AwgEgressReadinessVerifier
import com.poyka.ripdpi.service.session.LocalProxyEndpoint
import com.poyka.ripdpi.service.testsupport.TestNaiveProxyRuntimeFactory
import com.poyka.ripdpi.service.testsupport.TestNativeNetworkSnapshotProvider
import com.poyka.ripdpi.service.testsupport.TestProxyRuntime
import com.poyka.ripdpi.service.testsupport.TestRelayRuntime
import com.poyka.ripdpi.service.testsupport.TestRipDpiProxyFactory
import com.poyka.ripdpi.service.testsupport.TestRipDpiRelayFactory
import com.poyka.ripdpi.service.testsupport.TestRipDpiWarpFactory
import com.poyka.ripdpi.service.testsupport.TestWarpRuntimeConfigResolver
import com.poyka.ripdpi.service.testsupport.sampleResolvedRelayConfig
import com.poyka.ripdpi.service.testsupport.testRelayResolutionInputs
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class SharedProxyRuntimeStackTest {
    @Test
    fun awgHandshakeWithoutEgressRejectsBeforeProxyStartup() =
        runTest {
            val fixture = createFixture()
            val states = mutableListOf<String>()

            val error =
                runCatching {
                    fixture.stack.start(
                        requestedSelection =
                            com.poyka.ripdpi.data.runtime.state
                                .RuntimeConfigurationSelection("native"),
                        relayInputs = testRelayResolutionInputs(),
                        requestedWarpReference =
                            com.poyka.ripdpi.service.provider.warp
                                .RequestedWarpRuntimeReference("warp-test", 0L),
                        proxyPreferences = awgPreferences(),
                        onRelayExit = {},
                        onWarpExit = {},
                        onAwgExit = {},
                        onProxyExit = {},
                        onRuleServerPortLost = {},
                        initialRelayRacePlan = awgPlan(),
                        onInitialRelayRaceState = { states += it.state },
                    )
                }.exceptionOrNull()

            assertTrue(error is InitialTransportSelectionException)
            assertTrue(fixture.proxyFactory.runtimes.isEmpty())
            assertEquals(1, fixture.awgFactory.lastRuntime.stopCount)
            assertEquals("exhausted", states.last())
        }

    @Test
    fun awgInternetEgressAllowsProxyStartup() =
        runTest {
            var probedEndpoint: LocalProxyEndpoint? = null
            var probedUrl: String? = null
            var probedRequirements: EgressRequirements? = null
            val fixture =
                createFixture(
                    awgActiveProbe =
                        RelayActiveProbe { endpoint, url, requirements ->
                            probedEndpoint = endpoint
                            probedUrl = url
                            probedRequirements = requirements
                            RelayActiveProbeResult(true, statusCode = 204, latencyMs = 12L)
                        },
                )
            val selected = mutableListOf<InitialRelayRaceResult>()
            val resolvers = mutableListOf("10.77.0.1", "fd77::1")

            fixture.stack.start(
                requestedSelection =
                    com.poyka.ripdpi.data.runtime.state
                        .RuntimeConfigurationSelection("native"),
                relayInputs = testRelayResolutionInputs(),
                requestedWarpReference =
                    com.poyka.ripdpi.service.provider.warp
                        .RequestedWarpRuntimeReference("warp-test", 0L),
                proxyPreferences = awgPreferences(resolvers),
                onRelayExit = {},
                onWarpExit = {},
                onAwgExit = {},
                onProxyExit = {},
                onRuleServerPortLost = {},
                initialRelayRacePlan = awgPlan(),
                onInitialRelaySelected = {
                    selected += it
                    resolvers.clear()
                },
            )

            val actual = requireNotNull(fixture.proxyFactory.lastRuntime.lastPreferences)
            assertEquals(
                listOf("10.77.0.1", "fd77::1"),
                requireNotNull(decodeRipDpiProxyUiPreferences(actual.toNativeConfigJson())).warp.awgDnsServers,
            )
            assertEquals(1, fixture.proxyFactory.runtimes.size)
            assertEquals(0, fixture.awgFactory.lastRuntime.stopCount)
            assertEquals(AwgProfileId, selected.single().selectedCandidate.profileId)
            assertEquals(LocalProxyEndpoint("127.0.0.1", 10_808), probedEndpoint)
            assertEquals("https://probe.example/generate_204", probedUrl)
            assertEquals(EgressRequirements(tcpConnect = true, udpAssociate = false), probedRequirements)
            fixture.stack.stop(skipRuntimeShutdown = false)
        }

    @Test
    fun `start preserves proxy ready snapshot in start result`() =
        runTest {
            val readySnapshot =
                NativeRuntimeSnapshot(
                    source = "proxy",
                    state = "running",
                    health = "healthy",
                    listenerAddress = "127.0.0.1:18081",
                    autolearnEnabled = true,
                    capturedAt = 1787231291789069L,
                )
            val fixture = createFixture(proxyReadySnapshot = readySnapshot)

            val result =
                fixture.stack.start(
                    requestedSelection =
                        com.poyka.ripdpi.data.runtime.state
                            .RuntimeConfigurationSelection("native"),
                    relayInputs = testRelayResolutionInputs(),
                    requestedWarpReference =
                        com.poyka.ripdpi.service.provider.warp
                            .RequestedWarpRuntimeReference("warp-test", 0L),
                    proxyPreferences = RipDpiProxyUIPreferences(),
                    onRelayExit = {},
                    onWarpExit = {},
                    onAwgExit = {},
                    onProxyExit = {},
                    onRuleServerPortLost = {},
                )

            assertEquals(LocalProxyEndpoint("127.0.0.1", 18_081), result.endpoint)
            assertSame(readySnapshot, result.readySnapshot)
            fixture.stack.stop(skipRuntimeShutdown = false)
        }

    @Test
    fun rememberedJsonUsesPromotedRelayEndpointBeforeProxyStartup() =
        runTest {
            val fixture = createFixture()
            val selected = mutableListOf<InitialRelayRaceResult>()

            fixture.stack.start(
                requestedSelection =
                    com.poyka.ripdpi.data.runtime.state
                        .RuntimeConfigurationSelection("native"),
                relayInputs = testRelayResolutionInputs(),
                requestedWarpReference =
                    com.poyka.ripdpi.service.provider.warp
                        .RequestedWarpRuntimeReference("warp-test", 0L),
                proxyPreferences = rememberedJsonPreferences(),
                onRelayExit = {},
                onWarpExit = {},
                onAwgExit = {},
                onProxyExit = {},
                onRuleServerPortLost = {},
                initialRelayRacePlan = racePlan(),
                onInitialRelaySelected = selected::add,
            )

            val renderedRelay =
                fixture.proxyFactory.lastRuntime.lastPreferences
                    ?.relayConfigOrNull()
            assertEquals(RelayKindHysteria2, renderedRelay?.kind)
            assertEquals(HysteriaProfileId, renderedRelay?.profileId)
            assertEquals(true, renderedRelay?.udpEnabled)
            assertEquals("127.0.0.1", renderedRelay?.localSocksHost)
            assertEquals(HysteriaRacePort, renderedRelay?.localSocksPort)
            // The proxy's upstream client presents the session credentials the winning listener requires.
            val winnerConfig =
                fixture.relayFactory.runtimes
                    .mapNotNull { it.lastConfig }
                    .single { it.localSocksPassword == renderedRelay?.localSocksCredentials?.password }
            assertEquals(winnerConfig.localSocksUsername, renderedRelay?.localSocksCredentials?.username)
            assertTrue(renderedRelay?.localSocksCredentials?.password?.isNotEmpty() == true)
            assertEquals(HysteriaProfileId, selected.single().selectedCandidate.profileId)
            fixture.stack.stop(skipRuntimeShutdown = false)
        }

    @Test
    fun udpPreflightPreservesHysteriaCapabilityInPromotedProxyConfig() =
        runTest {
            val fixture = createFixture()
            val preferences =
                RipDpiProxyUIPreferences(
                    protocols = RipDpiProtocolConfig(udpAssociateEnabled = true),
                    relay =
                        RipDpiRelayConfig(
                            enabled = true,
                            kind = RelayKindVlessReality,
                            profileId = RealityProfileId,
                        ),
                )
            val plan =
                InitialRelayRacePlan(
                    probePlan =
                        testProbePlan(
                            "https://probe.example/udp",
                            EgressRequirements(tcpConnect = true, udpAssociate = true),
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
                    healthScope = TestHealthScope,
                )

            fixture.stack.start(
                requestedSelection =
                    com.poyka.ripdpi.data.runtime.state
                        .RuntimeConfigurationSelection("native"),
                relayInputs = testRelayResolutionInputs(),
                requestedWarpReference =
                    com.poyka.ripdpi.service.provider.warp
                        .RequestedWarpRuntimeReference("warp-test", 0L),
                proxyPreferences = preferences,
                onRelayExit = {},
                onWarpExit = {},
                onAwgExit = {},
                onProxyExit = {},
                onRuleServerPortLost = {},
                initialRelayRacePlan = plan,
            )

            val renderedRelay =
                fixture.proxyFactory.lastRuntime.lastPreferences
                    ?.relayConfigOrNull()
            assertEquals(RelayKindHysteria2, renderedRelay?.kind)
            assertEquals(true, renderedRelay?.udpEnabled)
            fixture.stack.stop(skipRuntimeShutdown = false)
        }

    @Test
    fun `tcp-only race plan disables UDP associate for the relay session`() =
        runTest {
            var probedRequirements: EgressRequirements? = null
            val fixture =
                createFixture(
                    relayActiveProbe =
                        RelayActiveProbe { _, _, requirements ->
                            probedRequirements = requirements
                            RelayActiveProbeResult(true, statusCode = 204, latencyMs = 10L)
                        },
                )
            val preferences =
                RipDpiProxyJsonPreferences(
                    configJson =
                        RipDpiProxyUIPreferences(
                            protocols = RipDpiProtocolConfig(udpAssociateEnabled = true),
                            relay =
                                RipDpiRelayConfig(
                                    enabled = true,
                                    kind = RelayKindVlessReality,
                                    profileId = RealityProfileId,
                                ),
                        ).toNativeConfigJson(),
                )
            val effectiveRequirements = EgressRequirements(tcpConnect = true, udpAssociate = false)
            val plan =
                InitialRelayRacePlan(
                    probePlan = testProbePlan("https://probe.example/generate_204", effectiveRequirements),
                    candidates =
                        listOf(
                            InitialRelayCandidate(
                                InitialRelayTransportClass.TlsMimicry,
                                RealityProfileId,
                                RelayKindVlessReality,
                            ),
                        ),
                    requirements = effectiveRequirements,
                    healthScope = TestHealthScope,
                )

            fixture.stack.start(
                requestedSelection =
                    com.poyka.ripdpi.data.runtime.state
                        .RuntimeConfigurationSelection("native"),
                relayInputs = testRelayResolutionInputs(),
                requestedWarpReference =
                    com.poyka.ripdpi.service.provider.warp
                        .RequestedWarpRuntimeReference("warp-test", 0L),
                proxyPreferences = preferences,
                onRelayExit = {},
                onWarpExit = {},
                onAwgExit = {},
                onProxyExit = {},
                onRuleServerPortLost = {},
                initialRelayRacePlan = plan,
            )

            assertEquals(effectiveRequirements, probedRequirements)
            assertEquals(
                false,
                requireNotNull(fixture.proxyFactory.lastRuntime.lastPreferences).isUdpAssociateEnabled(),
            )
            fixture.stack.stop(skipRuntimeShutdown = false)
        }

    @Test
    fun mismatchedPromotedRelayEndpointRejectsBeforeSelectionOrProxyStartup() =
        runTest {
            val fixture = createFixture { preferences, _, _, _ -> preferences }
            val selected = mutableListOf<InitialRelayRaceResult>()

            val result =
                runCatching {
                    fixture.stack.start(
                        requestedSelection =
                            com.poyka.ripdpi.data.runtime.state
                                .RuntimeConfigurationSelection("native"),
                        relayInputs = testRelayResolutionInputs(),
                        requestedWarpReference =
                            com.poyka.ripdpi.service.provider.warp
                                .RequestedWarpRuntimeReference("warp-test", 0L),
                        proxyPreferences = rememberedJsonPreferences(),
                        onRelayExit = {},
                        onWarpExit = {},
                        onAwgExit = {},
                        onProxyExit = {},
                        onRuleServerPortLost = {},
                        initialRelayRacePlan = racePlan(),
                        onInitialRelaySelected = selected::add,
                    )
                }

            assertTrue(result.exceptionOrNull() is IllegalStateException)
            assertTrue(selected.isEmpty())
            assertTrue(fixture.proxyFactory.runtimes.isEmpty())
            fixture.stack.stop(skipRuntimeShutdown = false)
        }

    @Test
    fun singleTargetFailurePromotesInconclusiveRelayWithoutFailingStartup() =
        runTest {
            val fixture = createFixture()
            val selected = mutableListOf<InitialRelayRaceResult>()
            val plan =
                InitialRelayRacePlan(
                    probePlan =
                        testProbePlan(
                            "https://probe.example/generate_204",
                            EgressRequirements(tcpConnect = true, udpAssociate = false),
                        ),
                    candidates =
                        listOf(
                            InitialRelayCandidate(
                                InitialRelayTransportClass.TlsMimicry,
                                RealityProfileId,
                                RelayKindVlessReality,
                            ),
                        ),
                    requirements = EgressRequirements(tcpConnect = true, udpAssociate = false),
                    healthScope = TestHealthScope,
                )

            fixture.stack.start(
                requestedSelection =
                    com.poyka.ripdpi.data.runtime.state
                        .RuntimeConfigurationSelection("native"),
                relayInputs = testRelayResolutionInputs(),
                requestedWarpReference =
                    com.poyka.ripdpi.service.provider.warp
                        .RequestedWarpRuntimeReference("warp-test", 0L),
                proxyPreferences = rememberedJsonPreferences(),
                onRelayExit = {},
                onWarpExit = {},
                onAwgExit = {},
                onProxyExit = {},
                onRuleServerPortLost = {},
                initialRelayRacePlan = plan,
                onInitialRelaySelected = selected::add,
            )

            assertEquals(listOf(true), selected.map(InitialRelayRaceResult::verificationInconclusive))
            assertEquals(0, fixture.relayFactory.lastRuntime.stopCount)
            assertEquals(1, fixture.proxyFactory.runtimes.size)
            fixture.stack.stop(skipRuntimeShutdown = false)
            assertEquals(1, fixture.relayFactory.lastRuntime.stopCount)
        }

    @Test
    fun udpRequirementRejectsTcpOnlyRelayBeforeRelayAndProxyStartup() =
        runTest {
            val fixture = createFixture()
            val preferences =
                RipDpiProxyUIPreferences(
                    relay =
                        RipDpiRelayConfig(
                            enabled = true,
                            kind = RelayKindVlessReality,
                            profileId = RealityProfileId,
                        ),
                )

            val error =
                runCatching {
                    fixture.stack.start(
                        requestedSelection =
                            com.poyka.ripdpi.data.runtime.state
                                .RuntimeConfigurationSelection("native"),
                        relayInputs = testRelayResolutionInputs(),
                        requestedWarpReference =
                            com.poyka.ripdpi.service.provider.warp
                                .RequestedWarpRuntimeReference("warp-test", 0L),
                        proxyPreferences = preferences,
                        onRelayExit = {},
                        onWarpExit = {},
                        onAwgExit = {},
                        onProxyExit = {},
                        onRuleServerPortLost = {},
                    )
                }.exceptionOrNull()

            assertTrue(error is InitialTransportSelectionException)
            assertTrue(fixture.relayFactory.runtimes.isEmpty())
            assertTrue(fixture.proxyFactory.runtimes.isEmpty())
        }

    @Test
    fun stopAttemptsRelayCleanupAfterProxyStopFailure() =
        runTest {
            val fixture = createFixture()
            fixture.stack.start(
                requestedSelection =
                    com.poyka.ripdpi.data.runtime.state
                        .RuntimeConfigurationSelection("native"),
                relayInputs = testRelayResolutionInputs(),
                requestedWarpReference =
                    com.poyka.ripdpi.service.provider.warp
                        .RequestedWarpRuntimeReference("warp-test", 0L),
                proxyPreferences = rememberedJsonPreferences(),
                onRelayExit = {},
                onWarpExit = {},
                onAwgExit = {},
                onProxyExit = {},
                onRuleServerPortLost = {},
                initialRelayRacePlan = racePlan(),
            )
            fixture.proxyFactory.lastRuntime.stopFailure = IllegalStateException("proxy stop failed")

            val failure = runCatching { fixture.stack.stop(skipRuntimeShutdown = false) }.exceptionOrNull()

            assertTrue(failure is IllegalStateException)
            assertEquals(1, fixture.proxyFactory.lastRuntime.stopCount)
            assertEquals(1, fixture.relayFactory.lastRuntime.stopCount)
        }

    @Test
    fun retainedRelayCleanupTakesPriorityOverProxyStopFailure() =
        runTest {
            val fixture = createFixture()
            fixture.stack.start(
                requestedSelection =
                    com.poyka.ripdpi.data.runtime.state
                        .RuntimeConfigurationSelection("native"),
                relayInputs = testRelayResolutionInputs(),
                requestedWarpReference =
                    com.poyka.ripdpi.service.provider.warp
                        .RequestedWarpRuntimeReference("warp-test", 0L),
                proxyPreferences = rememberedJsonPreferences(),
                onRelayExit = {},
                onWarpExit = {},
                onAwgExit = {},
                onProxyExit = {},
                onRuleServerPortLost = {},
                initialRelayRacePlan = racePlan(),
            )
            fixture.proxyFactory.lastRuntime.stopFailure = IllegalStateException("proxy stop failed")
            fixture.relayFactory.lastRuntime.stopFailure = RuntimeCleanupPendingException()

            val failure = runCatching { fixture.stack.stop(skipRuntimeShutdown = false) }.exceptionOrNull()

            assertTrue(failure is RuntimeCleanupPendingException)
            assertEquals(1, failure?.suppressed?.size)
            fixture.proxyFactory.lastRuntime.stopFailure = null
            fixture.relayFactory.lastRuntime.stopFailure = null
            fixture.stack.stop(skipRuntimeShutdown = false)
        }

    private fun TestScope.createFixture(
        awgActiveProbe: RelayActiveProbe =
            RelayActiveProbe { _, _, _ ->
                RelayActiveProbeResult(false, latencyMs = 10L, failure = "io_error")
            },
        relayActiveProbe: RelayActiveProbe =
            RelayActiveProbe { endpoint, probeUrl, _ ->
                if (probeUrl.endsWith("/udp") || endpoint.port == HysteriaRacePort) {
                    RelayActiveProbeResult(true, statusCode = 204, latencyMs = 10L)
                } else {
                    RelayActiveProbeResult(false, latencyMs = 10L, failure = "io_error")
                }
            },
        proxyReadySnapshot: NativeRuntimeSnapshot? = null,
        renderer: (RipDpiProxyPreferences, RipDpiRelayConfig, String, Int) -> RipDpiProxyPreferences =
            { preferences, selection, host, port ->
                preferences.withRelayRuntimeSelection(selection, host, port)
            },
    ): Fixture {
        val dispatcher = StandardTestDispatcher(testScheduler)
        var port = RealityRacePort
        val relayFactory =
            TestRipDpiRelayFactory {
                TestRelayRuntime().apply {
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
        val upstreamRelaySupervisor =
            UpstreamRelaySupervisor(
                scope = backgroundScope,
                dispatcher = dispatcher,
                relayFactory = relayFactory,
                naiveProxyRuntimeFactory = TestNaiveProxyRuntimeFactory(),
                runtimeConfigResolver =
                    object : UpstreamRelayRuntimeConfigResolver {
                        override suspend fun resolve(
                            config: RipDpiRelayConfig,
                            inputs: RelayResolutionInputs,
                            expectedSelection: com.poyka.ripdpi.data.runtime.state.RuntimeConfigurationSelection?,
                        ) = sampleResolvedRelayConfig(config.kind, config.profileId).copy(
                            udpEnabled = config.kind == RelayKindHysteria2,
                        )
                    },
                initialRelayRaceRunnerFactory = InitialRelayRaceRunnerFactory(relayActiveProbe),
            )
        val proxyFactory =
            TestRipDpiProxyFactory {
                TestProxyRuntime().apply {
                    proxyReadySnapshot?.let { telemetry = it }
                }
            }
        val awgFactory = TestRipDpiAmneziaWgFactory()
        val awgSupervisor =
            AmneziaWgRuntimeSupervisor(
                scope = backgroundScope,
                dispatcher = dispatcher,
                amneziaWgFactory = awgFactory,
                runtimeConfigResolver = RecordingAmneziaWgRuntimeConfigResolver(),
                activeRegistry = ActiveAwgRuntimeRegistry(),
            )
        val stack =
            SharedProxyRuntimeStack(
                upstreamRelaySupervisor = upstreamRelaySupervisor,
                warpRuntimeSupervisor =
                    WarpRuntimeSupervisor(
                        scope = backgroundScope,
                        dispatcher = dispatcher,
                        warpFactory = TestRipDpiWarpFactory(),
                        runtimeConfigResolver = TestWarpRuntimeConfigResolver(),
                    ),
                amneziaWgRuntimeSupervisor = awgSupervisor,
                proxyRuntimeSupervisor =
                    ProxyRuntimeSupervisor(
                        scope = backgroundScope,
                        dispatcher = dispatcher,
                        ripDpiProxyFactory = proxyFactory,
                        networkSnapshotProvider = TestNativeNetworkSnapshotProvider(),
                    ),
                awgEgressReadinessVerifier = AwgEgressReadinessVerifier(awgSupervisor, awgActiveProbe),
                relayRuntimeSelectionRenderer = renderer,
            )
        return Fixture(stack, proxyFactory, relayFactory, awgFactory)
    }

    private fun rememberedJsonPreferences(): RipDpiProxyJsonPreferences =
        RipDpiProxyJsonPreferences(
            configJson =
                RipDpiProxyUIPreferences(
                    protocols = RipDpiProtocolConfig(udpAssociateEnabled = false),
                    relay =
                        RipDpiRelayConfig(
                            enabled = true,
                            kind = RelayKindVlessReality,
                            profileId = RealityProfileId,
                            localSocksHost = "127.0.0.1",
                            localSocksPort = RememberedRelayPort,
                        ),
                ).toNativeConfigJson(),
            localProxyOverrides =
                LocalProxySessionOverrides(listenPortOverride = 0, authToken = TestLocalProxyAuth),
        )

    private fun awgPreferences(dnsServers: List<String> = emptyList()): RipDpiProxyUIPreferences =
        RipDpiProxyUIPreferences(
            protocols = RipDpiProtocolConfig(udpAssociateEnabled = false),
            awg =
                AwgActivationRequest(
                    profileId = AwgProfileId,
                    dnsServers = dnsServers,
                    privateKey = "privkey==",
                    peerPublicKey = "peerpub==",
                    endpointHost = "vpn.example.org",
                    endpointPort = 51820,
                    interfaceAddressV4 = "10.8.0.2/32",
                ),
        )

    private fun awgPlan(): InitialRelayRacePlan =
        InitialRelayRacePlan(
            probePlan =
                testProbePlan(
                    "https://probe.example/generate_204",
                    EgressRequirements(tcpConnect = true, udpAssociate = false),
                ),
            candidates =
                listOf(
                    InitialRelayCandidate(
                        InitialRelayTransportClass.UdpObfuscation,
                        AwgProfileId,
                        AmneziaWgEgressKind,
                    ),
                ),
            requirements = EgressRequirements(tcpConnect = true, udpAssociate = false),
            healthScope = TestHealthScope,
        )

    private fun racePlan(): InitialRelayRacePlan =
        InitialRelayRacePlan(
            probePlan =
                testProbePlan(
                    "https://probe.example/generate_204",
                    EgressRequirements(tcpConnect = true, udpAssociate = false),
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
            healthScope = TestHealthScope,
        )

    private companion object {
        const val RealityProfileId = "remembered-reality"
        const val HysteriaProfileId = "race-hysteria"
        const val RememberedRelayPort = 11_980
        const val RealityRacePort = 19_001
        const val HysteriaRacePort = 19_002
        val TestHealthScope = RelayHealthScope(persistentNetworkHash = "network-test", sessionGeneration = 1L)
        const val TestLocalProxyAuth = "alpha-123"
        const val AwgProfileId = "simple-seed-awg"
    }
}

private data class Fixture(
    val stack: SharedProxyRuntimeStack,
    val proxyFactory: TestRipDpiProxyFactory,
    val relayFactory: TestRipDpiRelayFactory,
    val awgFactory: TestRipDpiAmneziaWgFactory,
)

private fun testProbePlan(
    targetUrl: String,
    requirements: EgressRequirements,
): RelayProbePlan =
    RelayProbePlan(
        targetUrl = targetUrl,
        targetCategory = RelayTargetCategory.ApplicationHttp,
        requirements = requirements,
    )
