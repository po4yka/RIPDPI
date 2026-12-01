package com.poyka.ripdpi.service.policy

import com.poyka.ripdpi.core.decodeRipDpiProxyUiPreferences
import com.poyka.ripdpi.data.AppSettingsSerializer
import com.poyka.ripdpi.data.StrategyPackMorphPolicy
import com.poyka.ripdpi.data.network.DirectDnsClassification
import com.poyka.ripdpi.data.network.DirectModeOutcome
import com.poyka.ripdpi.data.network.DirectModeReasonCode
import com.poyka.ripdpi.data.network.DirectTransportClass
import com.poyka.ripdpi.data.network.DnsMode
import com.poyka.ripdpi.data.network.NetworkFingerprint
import com.poyka.ripdpi.data.network.PreferredEdgeCandidate
import com.poyka.ripdpi.data.network.PreferredEdgeIpVersionV4
import com.poyka.ripdpi.data.network.PreferredEdgeTransportTcp
import com.poyka.ripdpi.data.network.PreferredStack
import com.poyka.ripdpi.data.network.QuicMode
import com.poyka.ripdpi.data.network.TcpFamily
import com.poyka.ripdpi.data.network.TransportPolicy
import com.poyka.ripdpi.data.runtime.evidence.InMemoryStrategyPackStateStore
import com.poyka.ripdpi.data.runtime.evidence.ServerCapabilityObservation
import com.poyka.ripdpi.data.runtime.evidence.StrategyPackRuntimeState
import com.poyka.ripdpi.data.runtime.evidence.StrategyPackStateStore
import com.poyka.ripdpi.data.status.Mode
import com.poyka.ripdpi.data.strategy.AsnRoutingMapCatalog
import com.poyka.ripdpi.data.strategy.AsnRoutingMapEntry
import com.poyka.ripdpi.service.packetbackend.LocalPacketBackendRuntime
import com.poyka.ripdpi.service.platform.device.EnvironmentDetector
import com.poyka.ripdpi.service.protect.testActiveProtectSocketPathProvider
import com.poyka.ripdpi.service.routing.app.AntiCorrelationRoutingPolicy
import com.poyka.ripdpi.service.routing.app.AsnRoutingCatalogProvider
import com.poyka.ripdpi.service.routing.app.DefaultAntiCorrelationRoutingPolicy
import com.poyka.ripdpi.service.routing.destination.EmptyDestinationRoutingPolicySource
import com.poyka.ripdpi.service.runtime.policy.ConnectionPolicyRuntimeContextAssembler
import com.poyka.ripdpi.service.runtime.policy.DefaultConnectionPolicyResolver
import com.poyka.ripdpi.service.session.ProxySessionSecretResolver
import com.poyka.ripdpi.service.testsupport.EmptyWsTunnelWorkerCredentialStore
import com.poyka.ripdpi.service.testsupport.StaticAwgEgressSelectionProvider
import com.poyka.ripdpi.service.testsupport.TestAppSettingsRepository
import com.poyka.ripdpi.service.testsupport.TestNetworkDnsPathPreferenceStore
import com.poyka.ripdpi.service.testsupport.TestNetworkEdgePreferenceStore
import com.poyka.ripdpi.service.testsupport.TestNetworkFingerprintProvider
import com.poyka.ripdpi.service.testsupport.TestRememberedNetworkPolicyStore
import com.poyka.ripdpi.service.testsupport.TestServerCapabilityStore
import com.poyka.ripdpi.service.testsupport.sampleFingerprint
import com.poyka.ripdpi.service.testsupport.testRequestedRuntimeConfigurationCapture
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class ConnectionPolicyResolverDirectPathTest {
    @Test
    fun `resolver passes the selected strategy pack morph policy to the native config`() =
        runTest {
            val stateStore = InMemoryStrategyPackStateStore()
            stateStore.update(
                StrategyPackRuntimeState(
                    morphPolicyId = "balanced",
                    morphPolicy =
                        StrategyPackMorphPolicy(
                            id = "balanced",
                            firstFlightSizeMin = 320,
                            firstFlightSizeMax = 768,
                            paddingEnvelopeMin = 16,
                            paddingEnvelopeMax = 96,
                            tcpBurstCadenceMs = listOf(0, 12, 24),
                        ),
                ),
            )
            val resolver = buildResolver(sampleFingerprint(), TestServerCapabilityStore(), stateStore)

            val resolution = resolver.resolve(mode = Mode.Proxy)
            val morphPolicy =
                decodeRipDpiProxyUiPreferences(resolution.proxyPreferences.toNativeConfigJson())
                    ?.runtimeContext
                    ?.morphPolicy

            assertEquals("balanced", morphPolicy?.id)
            assertEquals(320, morphPolicy?.firstFlightSizeMin)
            assertEquals(768, morphPolicy?.firstFlightSizeMax)
            assertEquals(96, morphPolicy?.paddingEnvelopeMax)
            assertEquals(listOf(0, 12, 24), morphPolicy?.tcpBurstCadenceMs)
        }

    @Test
    fun `resolver injects direct path capabilities into runtime context for startup policy`() =
        runTest {
            val fingerprint = sampleFingerprint()
            val capabilityStore = TestServerCapabilityStore()
            val now = System.currentTimeMillis()
            seedTwoDirectPathObservations(capabilityStore, fingerprint, now)
            val resolver = buildResolver(fingerprint, capabilityStore)

            val resolution = resolver.resolve(mode = Mode.Proxy)
            val uiPreferences = decodeRipDpiProxyUiPreferences(resolution.proxyPreferences.toNativeConfigJson())
            val capabilities = uiPreferences?.runtimeContext?.directPathCapabilities.orEmpty()
            val softDisable = capabilities.firstOrNull { it.ipSetDigest == "deadbeef" }
            val noDirect = capabilities.firstOrNull { it.ipSetDigest == "feedface" }

            assertEquals(2, capabilities.size)
            assertNotNull(softDisable)
            assertEquals("example.org:443", softDisable?.authority)
            assertEquals(false, softDisable?.quicUsable)
            assertEquals(false, softDisable?.udpUsable)
            assertEquals(true, softDisable?.fallbackRequired)
            assertEquals("tcp_reset", softDisable?.repeatedHandshakeFailureClass)
            assertEquals(QuicMode.HARD_DISABLE, softDisable?.quicMode)
            assertEquals(DirectDnsClassification.POISONED, softDisable?.dnsClassification)
            assertEquals(PreferredStack.H2, softDisable?.preferredStack)
            assertEquals(DnsMode.SYSTEM, softDisable?.dnsMode)
            assertEquals(TcpFamily.NONE, softDisable?.tcpFamily)
            assertEquals(DirectModeOutcome.TRANSPARENT_OK, softDisable?.outcome)
            assertEquals(DirectTransportClass.QUIC_BLOCK_SUSPECT, softDisable?.transportClass)
            assertEquals(DirectModeReasonCode.QUIC_BLOCKED, softDisable?.reasonCode)
            assertEquals(now, softDisable?.updatedAt)

            assertNotNull(noDirect)
            assertEquals("example.org:443", noDirect?.authority)
            assertEquals("feedface", noDirect?.ipSetDigest)
            assertEquals(QuicMode.HARD_DISABLE, noDirect?.quicMode)
            assertEquals(TcpFamily.REC_PRE_SNI, noDirect?.tcpFamily)
            assertEquals(DirectModeOutcome.NO_DIRECT_SOLUTION, noDirect?.outcome)
            assertEquals(DirectTransportClass.IP_BLOCK_SUSPECT, noDirect?.transportClass)
            assertEquals(DirectModeReasonCode.IP_BLOCKED, noDirect?.reasonCode)
            assertEquals(now + 60_000L, noDirect?.cooldownUntil)
            assertEquals(now, noDirect?.updatedAt)
        }

    @Test
    fun `resolver excludes unconfirmed direct path capabilities from runtime context`() =
        runTest {
            val fingerprint = sampleFingerprint()
            val capabilityStore = TestServerCapabilityStore()
            capabilityStore.rememberDirectPathObservation(
                fingerprint = fingerprint,
                authority = "Example.org:443",
                observation =
                    ServerCapabilityObservation(
                        transportPolicy =
                            TransportPolicy(
                                quicMode = QuicMode.SOFT_DISABLE,
                                preferredStack = PreferredStack.H2,
                                dnsMode = DnsMode.SYSTEM,
                                tcpFamily = TcpFamily.NONE,
                                outcome = DirectModeOutcome.TRANSPARENT_OK,
                            ),
                        ipSetDigest = "deadbeef",
                        transportClass = DirectTransportClass.QUIC_BLOCK_SUSPECT,
                        reasonCode = DirectModeReasonCode.QUIC_BLOCKED,
                    ),
                recordedAt = 123L,
            )
            val resolver =
                DefaultConnectionPolicyResolver(
                    runtimeConfigurationCapture =
                        testRequestedRuntimeConfigurationCapture(
                            ProxySessionSecretResolver(EmptyWsTunnelWorkerCredentialStore),
                            EmptyDestinationRoutingPolicySource,
                        ),
                    context = RuntimeEnvironment.getApplication(),
                    appSettingsRepository = TestAppSettingsRepository(AppSettingsSerializer.defaultValue),
                    networkFingerprintProvider = TestNetworkFingerprintProvider(fingerprint),
                    networkDnsPathPreferenceStore = TestNetworkDnsPathPreferenceStore(),
                    rememberedNetworkPolicyStore = TestRememberedNetworkPolicyStore(),
                    awgEgressSelectionProvider = StaticAwgEgressSelectionProvider(null),
                    destinationRoutingPolicySource = EmptyDestinationRoutingPolicySource,
                    runtimeContextAssembler =
                        ConnectionPolicyRuntimeContextAssembler(
                            context = RuntimeEnvironment.getApplication(),
                            networkEdgePreferenceStore = TestNetworkEdgePreferenceStore(),
                            serverCapabilityStore = capabilityStore,
                            antiCorrelationRoutingPolicy = antiCorrelationRoutingPolicy(),
                            packetBackendRuntime = LocalPacketBackendRuntime,
                            environmentDetector = EnvironmentDetector(),
                            proxySessionSecretResolver = ProxySessionSecretResolver(EmptyWsTunnelWorkerCredentialStore),
                            activeProtectSocketPathProvider = testActiveProtectSocketPathProvider(),
                            strategyPackStateStore = InMemoryStrategyPackStateStore(),
                        ),
                )

            val resolution = resolver.resolve(mode = Mode.Proxy)
            val uiPreferences = decodeRipDpiProxyUiPreferences(resolution.proxyPreferences.toNativeConfigJson())

            assertTrue(
                uiPreferences
                    ?.runtimeContext
                    ?.directPathCapabilities
                    .orEmpty()
                    .isEmpty(),
            )
        }

    @Test
    fun `resolver excludes stale or over-failed direct path capabilities from runtime context`() =
        runTest {
            val fingerprint = sampleFingerprint()
            val capabilityStore = TestServerCapabilityStore()
            capabilityStore.rememberDirectPathObservation(
                fingerprint = fingerprint,
                authority = "stale.example:443",
                observation =
                    ServerCapabilityObservation(
                        transportPolicy =
                            TransportPolicy(
                                quicMode = QuicMode.SOFT_DISABLE,
                                preferredStack = PreferredStack.H2,
                                dnsMode = DnsMode.SYSTEM,
                                tcpFamily = TcpFamily.NONE,
                                outcome = DirectModeOutcome.TRANSPARENT_OK,
                            ),
                        ipSetDigest = "stale",
                        policyConfirmedAt = 1L,
                    ),
                recordedAt = 1L,
            )
            capabilityStore.rememberDirectPathObservation(
                fingerprint = fingerprint,
                authority = "failed.example:443",
                observation =
                    ServerCapabilityObservation(
                        transportPolicy =
                            TransportPolicy(
                                quicMode = QuicMode.SOFT_DISABLE,
                                preferredStack = PreferredStack.H2,
                                dnsMode = DnsMode.SYSTEM,
                                tcpFamily = TcpFamily.NONE,
                                outcome = DirectModeOutcome.TRANSPARENT_OK,
                            ),
                        ipSetDigest = "failed",
                        policyConfirmedAt = System.currentTimeMillis(),
                        policyFailureCount = 3,
                    ),
                recordedAt = System.currentTimeMillis(),
            )
            val resolver =
                DefaultConnectionPolicyResolver(
                    runtimeConfigurationCapture =
                        testRequestedRuntimeConfigurationCapture(
                            ProxySessionSecretResolver(EmptyWsTunnelWorkerCredentialStore),
                            EmptyDestinationRoutingPolicySource,
                        ),
                    context = RuntimeEnvironment.getApplication(),
                    appSettingsRepository = TestAppSettingsRepository(AppSettingsSerializer.defaultValue),
                    networkFingerprintProvider = TestNetworkFingerprintProvider(fingerprint),
                    networkDnsPathPreferenceStore = TestNetworkDnsPathPreferenceStore(),
                    rememberedNetworkPolicyStore = TestRememberedNetworkPolicyStore(),
                    awgEgressSelectionProvider = StaticAwgEgressSelectionProvider(null),
                    destinationRoutingPolicySource = EmptyDestinationRoutingPolicySource,
                    runtimeContextAssembler =
                        ConnectionPolicyRuntimeContextAssembler(
                            context = RuntimeEnvironment.getApplication(),
                            networkEdgePreferenceStore = TestNetworkEdgePreferenceStore(),
                            serverCapabilityStore = capabilityStore,
                            antiCorrelationRoutingPolicy = antiCorrelationRoutingPolicy(),
                            packetBackendRuntime = LocalPacketBackendRuntime,
                            environmentDetector = EnvironmentDetector(),
                            proxySessionSecretResolver = ProxySessionSecretResolver(EmptyWsTunnelWorkerCredentialStore),
                            activeProtectSocketPathProvider = testActiveProtectSocketPathProvider(),
                            strategyPackStateStore = InMemoryStrategyPackStateStore(),
                        ),
                )

            val resolution = resolver.resolve(mode = Mode.Proxy)
            val uiPreferences = decodeRipDpiProxyUiPreferences(resolution.proxyPreferences.toNativeConfigJson())

            assertTrue(
                uiPreferences
                    ?.runtimeContext
                    ?.directPathCapabilities
                    .orEmpty()
                    .isEmpty(),
            )
        }

    @Test
    fun `resolver boosts global CDN preferred edges when anti correlation is enabled`() =
        runTest {
            val fingerprint = sampleFingerprint()
            val edgeStore = TestNetworkEdgePreferenceStore()
            edgeStore.rememberPreferredEdges(
                fingerprint = fingerprint,
                host = "video.example.org",
                transportKind = PreferredEdgeTransportTcp,
                edges =
                    listOf(
                        PreferredEdgeCandidate(
                            ip = "203.0.113.10",
                            transportKind = PreferredEdgeTransportTcp,
                            ipVersion = PreferredEdgeIpVersionV4,
                            successCount = 1,
                            cdnProvider = "Yandex",
                        ),
                        PreferredEdgeCandidate(
                            ip = "203.0.113.11",
                            transportKind = PreferredEdgeTransportTcp,
                            ipVersion = PreferredEdgeIpVersionV4,
                            successCount = 1,
                            cdnProvider = "Cloudflare",
                        ),
                    ),
                recordedAt = 100L,
            )
            val settings =
                AppSettingsSerializer.defaultValue
                    .toBuilder()
                    .setAntiCorrelationEnabled(true)
                    .build()
            val resolver =
                DefaultConnectionPolicyResolver(
                    runtimeConfigurationCapture =
                        testRequestedRuntimeConfigurationCapture(
                            ProxySessionSecretResolver(EmptyWsTunnelWorkerCredentialStore),
                            EmptyDestinationRoutingPolicySource,
                        ),
                    context = RuntimeEnvironment.getApplication(),
                    appSettingsRepository = TestAppSettingsRepository(settings),
                    networkFingerprintProvider = TestNetworkFingerprintProvider(fingerprint),
                    networkDnsPathPreferenceStore = TestNetworkDnsPathPreferenceStore(),
                    rememberedNetworkPolicyStore = TestRememberedNetworkPolicyStore(),
                    awgEgressSelectionProvider = StaticAwgEgressSelectionProvider(null),
                    destinationRoutingPolicySource = EmptyDestinationRoutingPolicySource,
                    runtimeContextAssembler =
                        ConnectionPolicyRuntimeContextAssembler(
                            context = RuntimeEnvironment.getApplication(),
                            networkEdgePreferenceStore = edgeStore,
                            serverCapabilityStore = TestServerCapabilityStore(),
                            antiCorrelationRoutingPolicy = antiCorrelationRoutingPolicy(),
                            packetBackendRuntime = LocalPacketBackendRuntime,
                            environmentDetector = EnvironmentDetector(),
                            proxySessionSecretResolver = ProxySessionSecretResolver(EmptyWsTunnelWorkerCredentialStore),
                            activeProtectSocketPathProvider = testActiveProtectSocketPathProvider(),
                            strategyPackStateStore = InMemoryStrategyPackStateStore(),
                        ),
                )

            val resolution = resolver.resolve(mode = Mode.Proxy)
            val uiPreferences = decodeRipDpiProxyUiPreferences(resolution.proxyPreferences.toNativeConfigJson())

            assertNotNull(uiPreferences)
            assertEquals(
                listOf("203.0.113.11"),
                uiPreferences
                    ?.runtimeContext
                    ?.preferredEdges
                    ?.get("video.example.org")
                    ?.map { it.ip },
            )
        }

    @Test
    fun `resolver drops domestic CDN edge pinning when no foreign CDN edge exists`() =
        runTest {
            val fingerprint = sampleFingerprint()
            val edgeStore = TestNetworkEdgePreferenceStore()
            edgeStore.rememberPreferredEdges(
                fingerprint = fingerprint,
                host = "cdn.example.org",
                transportKind = PreferredEdgeTransportTcp,
                edges =
                    listOf(
                        PreferredEdgeCandidate(
                            ip = "203.0.113.10",
                            transportKind = PreferredEdgeTransportTcp,
                            ipVersion = PreferredEdgeIpVersionV4,
                            successCount = 3,
                            cdnProvider = "Yandex",
                        ),
                    ),
                recordedAt = 100L,
            )
            val settings =
                AppSettingsSerializer.defaultValue
                    .toBuilder()
                    .setAntiCorrelationEnabled(true)
                    .build()
            val resolver =
                DefaultConnectionPolicyResolver(
                    runtimeConfigurationCapture =
                        testRequestedRuntimeConfigurationCapture(
                            ProxySessionSecretResolver(EmptyWsTunnelWorkerCredentialStore),
                            EmptyDestinationRoutingPolicySource,
                        ),
                    context = RuntimeEnvironment.getApplication(),
                    appSettingsRepository = TestAppSettingsRepository(settings),
                    networkFingerprintProvider = TestNetworkFingerprintProvider(fingerprint),
                    networkDnsPathPreferenceStore = TestNetworkDnsPathPreferenceStore(),
                    rememberedNetworkPolicyStore = TestRememberedNetworkPolicyStore(),
                    awgEgressSelectionProvider = StaticAwgEgressSelectionProvider(null),
                    destinationRoutingPolicySource = EmptyDestinationRoutingPolicySource,
                    runtimeContextAssembler =
                        ConnectionPolicyRuntimeContextAssembler(
                            context = RuntimeEnvironment.getApplication(),
                            networkEdgePreferenceStore = edgeStore,
                            serverCapabilityStore = TestServerCapabilityStore(),
                            antiCorrelationRoutingPolicy = antiCorrelationRoutingPolicy(),
                            packetBackendRuntime = LocalPacketBackendRuntime,
                            environmentDetector = EnvironmentDetector(),
                            proxySessionSecretResolver = ProxySessionSecretResolver(EmptyWsTunnelWorkerCredentialStore),
                            activeProtectSocketPathProvider = testActiveProtectSocketPathProvider(),
                            strategyPackStateStore = InMemoryStrategyPackStateStore(),
                        ),
                )

            val resolution = resolver.resolve(mode = Mode.Proxy)
            val uiPreferences = decodeRipDpiProxyUiPreferences(resolution.proxyPreferences.toNativeConfigJson())

            assertTrue(
                uiPreferences
                    ?.runtimeContext
                    ?.preferredEdges
                    ?.containsKey("cdn.example.org") != true,
            )
        }

    @Test
    fun `resolver drops domestic edge when no foreign cdn candidate exists`() =
        runTest {
            val fingerprint = sampleFingerprint()
            val edgeStore = TestNetworkEdgePreferenceStore()
            edgeStore.rememberPreferredEdges(
                fingerprint = fingerprint,
                host = "music.example.org",
                transportKind = PreferredEdgeTransportTcp,
                edges =
                    listOf(
                        PreferredEdgeCandidate(
                            ip = "203.0.113.10",
                            transportKind = PreferredEdgeTransportTcp,
                            ipVersion = PreferredEdgeIpVersionV4,
                            successCount = 1,
                            cdnProvider = "Yandex",
                        ),
                    ),
                recordedAt = 100L,
            )
            val settings =
                AppSettingsSerializer.defaultValue
                    .toBuilder()
                    .setAntiCorrelationEnabled(true)
                    .build()
            val resolver =
                DefaultConnectionPolicyResolver(
                    runtimeConfigurationCapture =
                        testRequestedRuntimeConfigurationCapture(
                            ProxySessionSecretResolver(EmptyWsTunnelWorkerCredentialStore),
                            EmptyDestinationRoutingPolicySource,
                        ),
                    context = RuntimeEnvironment.getApplication(),
                    appSettingsRepository = TestAppSettingsRepository(settings),
                    networkFingerprintProvider = TestNetworkFingerprintProvider(fingerprint),
                    networkDnsPathPreferenceStore = TestNetworkDnsPathPreferenceStore(),
                    rememberedNetworkPolicyStore = TestRememberedNetworkPolicyStore(),
                    awgEgressSelectionProvider = StaticAwgEgressSelectionProvider(null),
                    destinationRoutingPolicySource = EmptyDestinationRoutingPolicySource,
                    runtimeContextAssembler =
                        ConnectionPolicyRuntimeContextAssembler(
                            context = RuntimeEnvironment.getApplication(),
                            networkEdgePreferenceStore = edgeStore,
                            serverCapabilityStore = TestServerCapabilityStore(),
                            antiCorrelationRoutingPolicy = antiCorrelationRoutingPolicy(),
                            packetBackendRuntime = LocalPacketBackendRuntime,
                            environmentDetector = EnvironmentDetector(),
                            proxySessionSecretResolver = ProxySessionSecretResolver(EmptyWsTunnelWorkerCredentialStore),
                            activeProtectSocketPathProvider = testActiveProtectSocketPathProvider(),
                            strategyPackStateStore = InMemoryStrategyPackStateStore(),
                        ),
                )

            val resolution = resolver.resolve(mode = Mode.Proxy)
            val uiPreferences = decodeRipDpiProxyUiPreferences(resolution.proxyPreferences.toNativeConfigJson())

            assertTrue(
                uiPreferences
                    ?.runtimeContext
                    ?.preferredEdges
                    ?.containsKey("music.example.org") != true,
            )
        }

    private suspend fun seedTwoDirectPathObservations(
        store: TestServerCapabilityStore,
        fingerprint: NetworkFingerprint,
        now: Long,
    ) {
        store.rememberDirectPathObservation(
            fingerprint = fingerprint,
            authority = "Example.org:443",
            observation =
                ServerCapabilityObservation(
                    quicUsable = false,
                    udpUsable = false,
                    fallbackRequired = true,
                    repeatedHandshakeFailureClass = "tcp_reset",
                    transportPolicy =
                        TransportPolicy(
                            quicMode = QuicMode.SOFT_DISABLE,
                            preferredStack = PreferredStack.H2,
                            dnsMode = DnsMode.SYSTEM,
                            tcpFamily = TcpFamily.NONE,
                            outcome = DirectModeOutcome.TRANSPARENT_OK,
                        ),
                    policyConfirmedAt = now,
                    ipSetDigest = "deadbeef",
                    dnsClassification = DirectDnsClassification.POISONED,
                    transportClass = DirectTransportClass.QUIC_BLOCK_SUSPECT,
                    reasonCode = DirectModeReasonCode.QUIC_BLOCKED,
                ),
            recordedAt = now,
        )
        store.rememberDirectPathObservation(
            fingerprint = fingerprint,
            authority = "Example.org:443",
            observation =
                ServerCapabilityObservation(
                    quicUsable = false,
                    udpUsable = false,
                    fallbackRequired = true,
                    repeatedHandshakeFailureClass = "tls_alert",
                    transportPolicy =
                        TransportPolicy(
                            quicMode = QuicMode.HARD_DISABLE,
                            preferredStack = PreferredStack.H2,
                            dnsMode = DnsMode.SYSTEM,
                            tcpFamily = TcpFamily.REC_PRE_SNI,
                            outcome = DirectModeOutcome.NO_DIRECT_SOLUTION,
                        ),
                    policyConfirmedAt = now,
                    ipSetDigest = "feedface",
                    transportClass = DirectTransportClass.IP_BLOCK_SUSPECT,
                    reasonCode = DirectModeReasonCode.IP_BLOCKED,
                    cooldownUntil = now + 60_000L,
                ),
            recordedAt = now,
        )
    }

    private fun buildResolver(
        fingerprint: NetworkFingerprint,
        capabilityStore: TestServerCapabilityStore,
        strategyPackStateStore: StrategyPackStateStore = InMemoryStrategyPackStateStore(),
    ): DefaultConnectionPolicyResolver =
        DefaultConnectionPolicyResolver(
            runtimeConfigurationCapture =
                testRequestedRuntimeConfigurationCapture(
                    ProxySessionSecretResolver(EmptyWsTunnelWorkerCredentialStore),
                    EmptyDestinationRoutingPolicySource,
                ),
            context = RuntimeEnvironment.getApplication(),
            appSettingsRepository = TestAppSettingsRepository(AppSettingsSerializer.defaultValue),
            networkFingerprintProvider = TestNetworkFingerprintProvider(fingerprint),
            networkDnsPathPreferenceStore = TestNetworkDnsPathPreferenceStore(),
            rememberedNetworkPolicyStore = TestRememberedNetworkPolicyStore(),
            awgEgressSelectionProvider = StaticAwgEgressSelectionProvider(null),
            destinationRoutingPolicySource = EmptyDestinationRoutingPolicySource,
            runtimeContextAssembler =
                ConnectionPolicyRuntimeContextAssembler(
                    context = RuntimeEnvironment.getApplication(),
                    networkEdgePreferenceStore = TestNetworkEdgePreferenceStore(),
                    serverCapabilityStore = capabilityStore,
                    antiCorrelationRoutingPolicy = antiCorrelationRoutingPolicy(),
                    packetBackendRuntime = LocalPacketBackendRuntime,
                    environmentDetector = EnvironmentDetector(),
                    proxySessionSecretResolver = ProxySessionSecretResolver(EmptyWsTunnelWorkerCredentialStore),
                    activeProtectSocketPathProvider = testActiveProtectSocketPathProvider(),
                    strategyPackStateStore = strategyPackStateStore,
                ),
        )

    private fun antiCorrelationRoutingPolicy(): AntiCorrelationRoutingPolicy =
        DefaultAntiCorrelationRoutingPolicy(
            asnRoutingCatalogProvider =
                object : AsnRoutingCatalogProvider {
                    override fun load(): AsnRoutingMapCatalog =
                        AsnRoutingMapCatalog(
                            entries =
                                listOf(
                                    AsnRoutingMapEntry(
                                        asn = 13238,
                                        label = "Yandex",
                                        country = "RU",
                                        cdn = true,
                                    ),
                                ),
                        )
                },
        )
}
