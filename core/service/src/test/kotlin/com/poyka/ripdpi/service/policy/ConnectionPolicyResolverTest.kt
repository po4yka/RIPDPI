package com.poyka.ripdpi.service.policy

import android.content.Context
import com.poyka.ripdpi.core.RipDpiChainConfig
import com.poyka.ripdpi.core.RipDpiProtocolConfig
import com.poyka.ripdpi.core.RipDpiProxyPreferences
import com.poyka.ripdpi.core.RipDpiProxyUIPreferences
import com.poyka.ripdpi.core.RipDpiRelayConfig
import com.poyka.ripdpi.core.RipDpiWsTunnelConfig
import com.poyka.ripdpi.core.awgConfigOrNull
import com.poyka.ripdpi.core.decodeRipDpiProxyUiPreferences
import com.poyka.ripdpi.core.service.BuildConfig
import com.poyka.ripdpi.data.AppSettingsSerializer
import com.poyka.ripdpi.data.RelayKindVlessReality
import com.poyka.ripdpi.data.dns.DnsModeEncrypted
import com.poyka.ripdpi.data.dns.DnsModePlainUdp
import com.poyka.ripdpi.data.dns.DnsProviderAdGuard
import com.poyka.ripdpi.data.dns.DnsProviderCloudflare
import com.poyka.ripdpi.data.dns.DnsProviderDnsSb
import com.poyka.ripdpi.data.dns.DnsProviderGoogle
import com.poyka.ripdpi.data.dns.DnsProviderQuad9
import com.poyka.ripdpi.data.dns.EncryptedDnsPathCandidate
import com.poyka.ripdpi.data.dns.EncryptedDnsProtocolDoh
import com.poyka.ripdpi.data.dns.EncryptedDnsProtocolDoq
import com.poyka.ripdpi.data.dns.EncryptedDnsProtocolDot
import com.poyka.ripdpi.data.dns.builtInEncryptedDnsPathCandidates
import com.poyka.ripdpi.data.dns.toTemporaryResolverOverride
import com.poyka.ripdpi.data.network.DirectDnsClassification
import com.poyka.ripdpi.data.network.DirectModeOutcome
import com.poyka.ripdpi.data.network.DirectModeReasonCode
import com.poyka.ripdpi.data.network.DirectTransportClass
import com.poyka.ripdpi.data.network.DnsMode
import com.poyka.ripdpi.data.network.PreferredEdgeCandidate
import com.poyka.ripdpi.data.network.PreferredEdgeIpVersionV4
import com.poyka.ripdpi.data.network.PreferredEdgeTransportTcp
import com.poyka.ripdpi.data.network.PreferredStack
import com.poyka.ripdpi.data.network.QuicMode
import com.poyka.ripdpi.data.network.RememberedConnectionConcurrencyPolicyJson
import com.poyka.ripdpi.data.network.TcpFamily
import com.poyka.ripdpi.data.network.TransportPolicy
import com.poyka.ripdpi.data.network.VpnDnsPolicyJson
import com.poyka.ripdpi.data.profile.wireguard.AwgActivationRequest
import com.poyka.ripdpi.data.relay.wstunnel.WsTunnelWorkerCredentialStore
import com.poyka.ripdpi.data.runtime.evidence.InMemoryStrategyPackStateStore
import com.poyka.ripdpi.data.runtime.evidence.ServerCapabilityObservation
import com.poyka.ripdpi.data.status.Mode
import com.poyka.ripdpi.data.status.ServiceStartupRejectedException
import com.poyka.ripdpi.data.strategy.AsnRoutingMapCatalog
import com.poyka.ripdpi.data.strategy.AsnRoutingMapEntry
import com.poyka.ripdpi.proto.AppSettings
import com.poyka.ripdpi.service.dns.ResolverMappingCache
import com.poyka.ripdpi.service.dns.ResolverMappingPolicy
import com.poyka.ripdpi.service.packetbackend.LocalPacketBackendRuntime
import com.poyka.ripdpi.service.packetbackend.PacketBackendRuntime
import com.poyka.ripdpi.service.platform.device.EnvironmentDetector
import com.poyka.ripdpi.service.policy.requested.buildConnectionPolicySignature
import com.poyka.ripdpi.service.protect.testActiveProtectSocketPathProvider
import com.poyka.ripdpi.service.routing.app.AntiCorrelationRoutingPolicy
import com.poyka.ripdpi.service.routing.app.AsnRoutingCatalogProvider
import com.poyka.ripdpi.service.routing.app.DefaultAntiCorrelationRoutingPolicy
import com.poyka.ripdpi.service.routing.destination.DestinationRoutingPolicySnapshot
import com.poyka.ripdpi.service.routing.destination.DestinationRoutingPolicySource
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
import com.poyka.ripdpi.service.testsupport.sampleRememberedPolicyEntity
import com.poyka.ripdpi.service.testsupport.testRequestedRuntimeConfigurationCapture
import com.poyka.ripdpi.service.vpn.dns.resolveEffectiveDns
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class ConnectionPolicyResolverTest {
    @Test
    fun `temporary override beats remembered vpn dns policy`() =
        runTest {
            val override =
                quad9DotPath().toTemporaryResolverOverride(
                    reason = "vpn_encrypted_dns_auto_failover: resolver timeout",
                    appliedAt = 10L,
                )
            val dnsResolution = resolveEffectiveDns(encryptedGoogleSettings(), override)

            val selection =
                resolveVpnDnsSelection(
                    mode = Mode.VPN,
                    baseDns = dnsResolution.activeDns,
                    preferredPath = quad9DotPath(),
                    rememberedVpnDnsPolicy = cloudflareRememberedPolicy(),
                    resolverOverride = dnsResolution.override,
                )

            assertEquals(override.toActiveDnsSettings(), selection.activeDns)
            assertNull(selection.rememberedVpnDnsPolicy)
        }

    @Test
    fun `preferred encrypted path beats remembered vpn dns policy`() =
        runTest {
            val selection =
                resolveVpnDnsSelection(
                    mode = Mode.VPN,
                    baseDns = resolveEffectiveDns(encryptedGoogleSettings(), override = null).activeDns,
                    preferredPath = quad9DotPath(),
                    rememberedVpnDnsPolicy = cloudflareRememberedPolicy(),
                )

            assertEquals(quad9DotPath().toActiveDnsSettings(), selection.activeDns)
            assertEquals(quad9DotPath().pathKey(), selection.preferredPath?.pathKey())
            assertNull(selection.rememberedVpnDnsPolicy)
        }

    @Test
    fun `configured encrypted resolver is not replaced by a learned or remembered path`() =
        runTest {
            val configured = quad9DotPath().toActiveDnsSettings()

            val baseline =
                resolveVpnDnsSelection(
                    mode = Mode.VPN,
                    baseDns = configured,
                    preferredPath =
                        com.poyka.ripdpi.data.dns
                            .canonicalDefaultEncryptedDnsPathCandidate(),
                    userChoseEncryptedDns = true,
                )

            assertEquals(configured, baseline.activeDns)
            assertNull(baseline.preferredPath)
            assertNull(baseline.rememberedVpnDnsPolicy)
        }

    @Test
    fun `plain udp vpn dns selection applies preferred path when available`() =
        runTest {
            val selection =
                resolveVpnDnsSelection(
                    mode = Mode.VPN,
                    baseDns = resolveEffectiveDns(plainUdpSettings(), override = null).activeDns,
                    preferredPath = quad9DotPath(),
                )

            assertEquals(quad9DotPath().toActiveDnsSettings(), selection.activeDns)
            assertEquals(quad9DotPath().pathKey(), selection.preferredPath?.pathKey())
            assertNull(selection.rememberedVpnDnsPolicy)
        }

    @Test
    fun `plain udp vpn dns selection remains unchanged without preferred path`() =
        runTest {
            val selection =
                resolveVpnDnsSelection(
                    mode = Mode.VPN,
                    baseDns = resolveEffectiveDns(plainUdpSettings(), override = null).activeDns,
                )

            assertTrue(selection.activeDns.isPlainUdp)
            assertEquals("9.9.9.9", selection.activeDns.dnsIp)
            assertNull(selection.rememberedVpnDnsPolicy)
        }

    @Test
    fun `vpn startup and handover apply a scoped DNS override only on its network`() =
        runTest {
            val resolver =
                DefaultConnectionPolicyResolver(
                    runtimeConfigurationCapture =
                        testRequestedRuntimeConfigurationCapture(
                            ProxySessionSecretResolver(EmptyWsTunnelWorkerCredentialStore),
                            EmptyDestinationRoutingPolicySource,
                        ),
                    context = RuntimeEnvironment.getApplication(),
                    appSettingsRepository = TestAppSettingsRepository(plainUdpSettings()),
                    networkFingerprintProvider = TestNetworkFingerprintProvider(null),
                    networkDnsPathPreferenceStore = TestNetworkDnsPathPreferenceStore(),
                    rememberedNetworkPolicyStore = TestRememberedNetworkPolicyStore(),
                    awgEgressSelectionProvider = StaticAwgEgressSelectionProvider(null),
                    destinationRoutingPolicySource = EmptyDestinationRoutingPolicySource,
                    runtimeContextAssembler =
                        ConnectionPolicyRuntimeContextAssembler(
                            context = RuntimeEnvironment.getApplication(),
                            networkEdgePreferenceStore = TestNetworkEdgePreferenceStore(),
                            serverCapabilityStore = TestServerCapabilityStore(),
                            antiCorrelationRoutingPolicy = antiCorrelationRoutingPolicy(),
                            packetBackendRuntime = LocalPacketBackendRuntime,
                            environmentDetector = EnvironmentDetector(),
                            proxySessionSecretResolver = ProxySessionSecretResolver(EmptyWsTunnelWorkerCredentialStore),
                            activeProtectSocketPathProvider = testActiveProtectSocketPathProvider(),
                            strategyPackStateStore = InMemoryStrategyPackStateStore(),
                        ),
                )

            val origin = sampleFingerprint()
            val otherNetwork = sampleFingerprint(dnsServers = listOf("8.8.8.8"))
            val override =
                quad9DotPath().toTemporaryResolverOverride(
                    reason = "diagnostic recovery",
                    networkScopeKey = origin.scopeKey(),
                )
            val resolution = resolver.resolve(mode = Mode.VPN, resolverOverride = override)

            val onOrigin = resolver.resolve(mode = Mode.VPN, resolverOverride = override, fingerprint = origin)
            val onOtherNetwork =
                resolver.resolve(
                    mode = Mode.VPN,
                    resolverOverride = override,
                    fingerprint = otherNetwork,
                )
            assertEquals(override.toActiveDnsSettings(), onOrigin.activeDns)
            assertNull(onOtherNetwork.resolverFallbackReason)
            assertEquals(resolution.activeDns, onOtherNetwork.activeDns)

            assertEquals(DnsProviderAdGuard, resolution.activeDns.providerId)
            assertEquals(EncryptedDnsProtocolDoh, resolution.activeDns.encryptedDnsProtocol)
            assertEquals("dns.adguard-dns.com", resolution.activeDns.encryptedDnsHost)
            assertEquals("", resolution.destinationRoutingDigest)
            assertEquals("", resolution.splitStrictDnsPolicy?.canonicalDigest)
            assertEquals(
                buildConnectionPolicySignature(
                    mode = Mode.VPN,
                    proxyPreferences = resolution.proxyPreferences,
                    activeDns = resolution.activeDns,
                    resolverFallbackReason = resolution.resolverFallbackReason,
                    matchedPolicy = null,
                ),
                resolution.policySignature,
            )
        }

    @Test
    fun `learned Cloudflare preference cannot suppress encrypted cold start fallback`() =
        runTest {
            val fingerprint = sampleFingerprint()
            val preferences = TestNetworkDnsPathPreferenceStore()
            preferences.rememberPreferredPath(
                fingerprint,
                builtInEncryptedDnsPathCandidates().first { it.resolverId == DnsProviderCloudflare },
            )
            val selector = ConnectionPolicyDnsSelector(preferences, ResolverMappingPolicy(), ResolverMappingCache())

            val selection =
                selector.baselineSelection(
                    mode = Mode.VPN,
                    dnsResolution = resolveEffectiveDns(plainUdpSettings(), override = null),
                    networkScopeKey = fingerprint.scopeKey(),
                    directPathCapabilities = emptyList(),
                )

            assertEquals(DnsProviderAdGuard, selection.activeDns.providerId)
            assertEquals(EncryptedDnsProtocolDoh, selection.activeDns.encryptedDnsProtocol)
            assertNull(selection.preferredPath)
        }

    @Test
    fun `remembered Cloudflare policy cannot replace independent cold start DNS`() =
        runTest {
            listOf(DnsProviderCloudflare, "cloudflare-malware").forEach { providerId ->
                val rememberedStore =
                    TestRememberedNetworkPolicyStore().apply {
                        validatedMatch =
                            sampleRememberedPolicyEntity(mode = Mode.VPN).copy(
                                proxyConfigJson = RipDpiProxyUIPreferences().toNativeConfigJson(),
                                vpnDnsPolicyJson =
                                    Json.encodeToString(
                                        cloudflareRememberedPolicy().copy(providerId = providerId),
                                    ),
                            )
                    }
                val resolver =
                    DefaultConnectionPolicyResolver(
                        runtimeConfigurationCapture =
                            testRequestedRuntimeConfigurationCapture(
                                ProxySessionSecretResolver(EmptyWsTunnelWorkerCredentialStore),
                                EmptyDestinationRoutingPolicySource,
                            ),
                        context = RuntimeEnvironment.getApplication(),
                        appSettingsRepository =
                            TestAppSettingsRepository(
                                plainUdpSettings()
                                    .toBuilder()
                                    .setNetworkStrategyMemoryEnabled(true)
                                    .build(),
                            ),
                        networkFingerprintProvider = TestNetworkFingerprintProvider(sampleFingerprint()),
                        networkDnsPathPreferenceStore = TestNetworkDnsPathPreferenceStore(),
                        rememberedNetworkPolicyStore = rememberedStore,
                        awgEgressSelectionProvider = StaticAwgEgressSelectionProvider(null),
                        destinationRoutingPolicySource = EmptyDestinationRoutingPolicySource,
                        runtimeContextAssembler =
                            ConnectionPolicyRuntimeContextAssembler(
                                context = RuntimeEnvironment.getApplication(),
                                networkEdgePreferenceStore = TestNetworkEdgePreferenceStore(),
                                serverCapabilityStore = TestServerCapabilityStore(),
                                antiCorrelationRoutingPolicy = antiCorrelationRoutingPolicy(),
                                packetBackendRuntime = LocalPacketBackendRuntime,
                                environmentDetector = EnvironmentDetector(),
                                proxySessionSecretResolver =
                                    ProxySessionSecretResolver(
                                        EmptyWsTunnelWorkerCredentialStore,
                                    ),
                                activeProtectSocketPathProvider = testActiveProtectSocketPathProvider(),
                                strategyPackStateStore = InMemoryStrategyPackStateStore(),
                            ),
                    )

                val resolution = resolver.resolve(mode = Mode.VPN)

                assertEquals(true, resolution.rememberedPolicyAppliedByExactMatch)
                assertEquals(DnsProviderAdGuard, resolution.activeDns.providerId)
                assertEquals("dns.adguard-dns.com", resolution.activeDns.encryptedDnsHost)
            }
        }

    @Test
    fun `remembered Worker route uses the current configured endpoint and credential`() =
        runTest {
            val oldUrl = "https://old-worker.example/ws"
            val oldRef = "old-worker"
            val oldBearer = "old-secret"
            val newRef = "new-worker"
            val store =
                object : WsTunnelWorkerCredentialStore {
                    private val credentials = mapOf(oldRef to oldBearer, newRef to "new-secret")

                    override suspend fun load(credentialRef: String): String? = credentials[credentialRef]

                    override suspend fun save(
                        credentialRef: String,
                        bearer: String,
                    ) = Unit

                    override suspend fun clear(credentialRef: String) = Unit

                    override suspend fun clearAll() = Unit
                }
            val rememberedStore =
                TestRememberedNetworkPolicyStore().apply {
                    validatedMatch =
                        sampleRememberedPolicyEntity(mode = Mode.VPN).copy(
                            proxyConfigJson =
                                RipDpiProxyUIPreferences(
                                    wsTunnel =
                                        RipDpiWsTunnelConfig(
                                            enabled = true,
                                            mode = "always",
                                            cloudflareWorkerUrl = oldUrl,
                                            cloudflareWorkerCredentialRef = oldRef,
                                        ),
                                ).toNativeConfigJson(),
                        )
                }
            val newUrl = "https://new-worker.example/ws"
            val currentSettings =
                AppSettingsSerializer.defaultValue
                    .toBuilder()
                    .setWsTunnelEnabled(true)
                    .setWsTunnelMode("always")
                    .setWsTunnelWorkerUrl(newUrl)
                    .setWsTunnelWorkerCredentialRef(newRef)
                    .setNetworkStrategyMemoryEnabled(true)
                    .build()
            val resolver =
                DefaultConnectionPolicyResolver(
                    runtimeConfigurationCapture =
                        testRequestedRuntimeConfigurationCapture(
                            ProxySessionSecretResolver(store),
                            EmptyDestinationRoutingPolicySource,
                        ),
                    context = RuntimeEnvironment.getApplication(),
                    appSettingsRepository = TestAppSettingsRepository(currentSettings),
                    networkFingerprintProvider = TestNetworkFingerprintProvider(sampleFingerprint()),
                    networkDnsPathPreferenceStore = TestNetworkDnsPathPreferenceStore(),
                    rememberedNetworkPolicyStore = rememberedStore,
                    awgEgressSelectionProvider = StaticAwgEgressSelectionProvider(null),
                    destinationRoutingPolicySource = EmptyDestinationRoutingPolicySource,
                    runtimeContextAssembler =
                        ConnectionPolicyRuntimeContextAssembler(
                            context = RuntimeEnvironment.getApplication(),
                            networkEdgePreferenceStore = TestNetworkEdgePreferenceStore(),
                            serverCapabilityStore = TestServerCapabilityStore(),
                            antiCorrelationRoutingPolicy = antiCorrelationRoutingPolicy(),
                            packetBackendRuntime = LocalPacketBackendRuntime,
                            environmentDetector = EnvironmentDetector(),
                            proxySessionSecretResolver = ProxySessionSecretResolver(store),
                            activeProtectSocketPathProvider = testActiveProtectSocketPathProvider(),
                            strategyPackStateStore = InMemoryStrategyPackStateStore(),
                        ),
                )

            val uiPreferences =
                decodeRipDpiProxyUiPreferences(
                    resolver.resolve(mode = Mode.VPN).proxyPreferences.toNativeConfigJson(),
                )

            assertEquals(newUrl, uiPreferences?.wsTunnel?.cloudflareWorkerUrl)
            assertEquals(newRef, uiPreferences?.wsTunnel?.cloudflareWorkerCredentialRef)
            assertEquals("new-secret", uiPreferences?.wsTunnel?.cloudflareWorkerBearer?.value)
        }

    @Test
    fun `remembered policy replays only its measured lane over the current settings`() =
        runTest {
            val rememberedStore =
                TestRememberedNetworkPolicyStore().apply {
                    validatedMatch =
                        sampleRememberedPolicyEntity(mode = Mode.VPN).copy(
                            proxyConfigJson =
                                RipDpiProxyUIPreferences(
                                    protocols = RipDpiProtocolConfig(desyncHttp = false),
                                    wsTunnel = RipDpiWsTunnelConfig(enabled = true, mode = "always"),
                                ).toNativeConfigJson(),
                            winningTcpStrategyFamily = "split",
                        )
                }
            val currentSettings =
                AppSettingsSerializer.defaultValue
                    .toBuilder()
                    .setDesyncHttp(true)
                    .setWsTunnelEnabled(false)
                    .setNetworkStrategyMemoryEnabled(true)
                    .build()
            val secrets = ProxySessionSecretResolver(EmptyWsTunnelWorkerCredentialStore)
            val resolver =
                DefaultConnectionPolicyResolver(
                    runtimeConfigurationCapture =
                        testRequestedRuntimeConfigurationCapture(secrets, EmptyDestinationRoutingPolicySource),
                    context = RuntimeEnvironment.getApplication(),
                    appSettingsRepository = TestAppSettingsRepository(currentSettings),
                    networkFingerprintProvider = TestNetworkFingerprintProvider(sampleFingerprint()),
                    networkDnsPathPreferenceStore = TestNetworkDnsPathPreferenceStore(),
                    rememberedNetworkPolicyStore = rememberedStore,
                    awgEgressSelectionProvider = StaticAwgEgressSelectionProvider(null),
                    destinationRoutingPolicySource = EmptyDestinationRoutingPolicySource,
                    runtimeContextAssembler =
                        ConnectionPolicyRuntimeContextAssembler(
                            context = RuntimeEnvironment.getApplication(),
                            networkEdgePreferenceStore = TestNetworkEdgePreferenceStore(),
                            serverCapabilityStore = TestServerCapabilityStore(),
                            antiCorrelationRoutingPolicy = antiCorrelationRoutingPolicy(),
                            packetBackendRuntime = LocalPacketBackendRuntime,
                            environmentDetector = EnvironmentDetector(),
                            proxySessionSecretResolver = secrets,
                            activeProtectSocketPathProvider = testActiveProtectSocketPathProvider(),
                            strategyPackStateStore = InMemoryStrategyPackStateStore(),
                        ),
                )

            val resolution = resolver.resolve(mode = Mode.VPN)
            val uiPreferences = decodeRipDpiProxyUiPreferences(resolution.proxyPreferences.toNativeConfigJson())

            assertEquals(true, resolution.rememberedPolicyAppliedByExactMatch)
            assertEquals(false, uiPreferences?.protocols?.desyncHttp)
            assertEquals(false, uiPreferences?.wsTunnel?.enabled)
        }

    @Test
    fun `proxy mode ignores vpn-only preferred and remembered dns state`() =
        runTest {
            val baseDns = resolveEffectiveDns(encryptedGoogleSettings(), override = null).activeDns

            val selection =
                resolveVpnDnsSelection(
                    mode = Mode.Proxy,
                    baseDns = baseDns,
                    preferredPath = quad9DotPath(),
                    rememberedVpnDnsPolicy = cloudflareRememberedPolicy(),
                )

            assertEquals(baseDns, selection.activeDns)
            assertNull(selection.preferredPath)
            assertNull(selection.rememberedVpnDnsPolicy)
        }

    @Test
    fun `resolver injects preferred edges into runtime context for startup policy`() =
        runTest {
            val fingerprint = sampleFingerprint()
            val edgeStore = TestNetworkEdgePreferenceStore()
            edgeStore.rememberPreferredEdges(
                fingerprint = fingerprint,
                host = "example.org",
                transportKind = PreferredEdgeTransportTcp,
                edges =
                    listOf(
                        PreferredEdgeCandidate(
                            ip = "203.0.113.10",
                            transportKind = PreferredEdgeTransportTcp,
                            ipVersion = PreferredEdgeIpVersionV4,
                            successCount = 2,
                        ),
                    ),
                recordedAt = 100L,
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
                listOf("203.0.113.10"),
                uiPreferences
                    ?.runtimeContext
                    ?.preferredEdges
                    ?.get("example.org")
                    ?.map { it.ip },
            )
        }

    @Test
    fun `resolver applies only the packet backend available in this runtime`() =
        runTest {
            val socketPath = "/tmp/packet-backend.sock"
            val backendSockets =
                listOf(
                    LocalPacketBackendRuntime to null,
                    FakePacketBackendRuntime(socketPath) to socketPath,
                )
            for ((backend, expectedPath) in backendSockets) {
                val resolver =
                    DefaultConnectionPolicyResolver(
                        runtimeConfigurationCapture =
                            testRequestedRuntimeConfigurationCapture(
                                ProxySessionSecretResolver(EmptyWsTunnelWorkerCredentialStore),
                                EmptyDestinationRoutingPolicySource,
                            ),
                        context = RuntimeEnvironment.getApplication(),
                        appSettingsRepository =
                            TestAppSettingsRepository(
                                AppSettingsSerializer.defaultValue
                                    .toBuilder()
                                    .setUiPersona("advanced")
                                    .build(),
                            ),
                        networkFingerprintProvider = TestNetworkFingerprintProvider(sampleFingerprint()),
                        networkDnsPathPreferenceStore = TestNetworkDnsPathPreferenceStore(),
                        rememberedNetworkPolicyStore = TestRememberedNetworkPolicyStore(),
                        awgEgressSelectionProvider = StaticAwgEgressSelectionProvider(null),
                        destinationRoutingPolicySource = EmptyDestinationRoutingPolicySource,
                        runtimeContextAssembler =
                            ConnectionPolicyRuntimeContextAssembler(
                                context = RuntimeEnvironment.getApplication(),
                                networkEdgePreferenceStore = TestNetworkEdgePreferenceStore(),
                                serverCapabilityStore = TestServerCapabilityStore(),
                                antiCorrelationRoutingPolicy = antiCorrelationRoutingPolicy(),
                                packetBackendRuntime = backend,
                                environmentDetector = EnvironmentDetector(),
                                proxySessionSecretResolver =
                                    ProxySessionSecretResolver(
                                        EmptyWsTunnelWorkerCredentialStore,
                                    ),
                                activeProtectSocketPathProvider = testActiveProtectSocketPathProvider(),
                                strategyPackStateStore = InMemoryStrategyPackStateStore(),
                            ),
                    )

                val resolution = resolver.resolve(mode = Mode.Proxy)
                val uiPreferences = decodeRipDpiProxyUiPreferences(resolution.proxyPreferences.toNativeConfigJson())

                val decodedPath = expectedPath.takeIf { BuildConfig.FLAVOR == "extended" }
                assertEquals(decodedPath, uiPreferences?.packetBackendSocketPath)
                assertEquals(decodedPath != null, uiPreferences?.packetBackendRequested)
            }
        }

    @Test
    fun `retired remembered config schema records failure and falls back to baseline`() =
        runTest {
            val retiredConfig =
                RipDpiProxyUIPreferences()
                    .toNativeConfigJson()
                    .replace("\"schemaVersion\":2", "\"schemaVersion\":1")
            val rememberedStore =
                TestRememberedNetworkPolicyStore().apply {
                    validatedMatch =
                        sampleRememberedPolicyEntity(mode = Mode.VPN).copy(
                            proxyConfigJson = retiredConfig,
                        )
                }
            val resolver =
                DefaultConnectionPolicyResolver(
                    runtimeConfigurationCapture =
                        testRequestedRuntimeConfigurationCapture(
                            ProxySessionSecretResolver(EmptyWsTunnelWorkerCredentialStore),
                            EmptyDestinationRoutingPolicySource,
                        ),
                    context = RuntimeEnvironment.getApplication(),
                    appSettingsRepository =
                        TestAppSettingsRepository(
                            AppSettingsSerializer.defaultValue
                                .toBuilder()
                                .setNetworkStrategyMemoryEnabled(true)
                                .build(),
                        ),
                    networkFingerprintProvider = TestNetworkFingerprintProvider(sampleFingerprint()),
                    networkDnsPathPreferenceStore = TestNetworkDnsPathPreferenceStore(),
                    rememberedNetworkPolicyStore = rememberedStore,
                    awgEgressSelectionProvider = StaticAwgEgressSelectionProvider(null),
                    destinationRoutingPolicySource = EmptyDestinationRoutingPolicySource,
                    runtimeContextAssembler =
                        ConnectionPolicyRuntimeContextAssembler(
                            context = RuntimeEnvironment.getApplication(),
                            networkEdgePreferenceStore = TestNetworkEdgePreferenceStore(),
                            serverCapabilityStore = TestServerCapabilityStore(),
                            antiCorrelationRoutingPolicy = antiCorrelationRoutingPolicy(),
                            packetBackendRuntime = LocalPacketBackendRuntime,
                            environmentDetector = EnvironmentDetector(),
                            proxySessionSecretResolver = ProxySessionSecretResolver(EmptyWsTunnelWorkerCredentialStore),
                            activeProtectSocketPathProvider = testActiveProtectSocketPathProvider(),
                            strategyPackStateStore = InMemoryStrategyPackStateStore(),
                        ),
                )

            val resolution = resolver.resolve(mode = Mode.VPN)

            assertNull(resolution.matchedNetworkPolicy)
            assertNull(resolution.rememberedPolicyAppliedByExactMatch)
            assertEquals(1, rememberedStore.failures.size)
        }

    @Test
    fun `a remembered policy with no replayable lane resolves the baseline without a failure`() =
        runTest {
            val withoutLane =
                sampleRememberedPolicyEntity(mode = Mode.VPN).copy(
                    proxyConfigJson =
                        RipDpiProxyUIPreferences(protocols = RipDpiProtocolConfig(desyncHttp = false))
                            .toNativeConfigJson(),
                    winningTcpStrategyFamily = null,
                    winningQuicStrategyFamily = null,
                )
            // applyStrategyToSettings cannot carry payload disable into the settings.
            val withPayloadDisable =
                sampleRememberedPolicyEntity(mode = Mode.VPN).copy(
                    proxyConfigJson =
                        RipDpiProxyUIPreferences(chains = RipDpiChainConfig(payloadDisable = listOf("tls")))
                            .toNativeConfigJson(),
                    winningTcpStrategyFamily = "split",
                )
            for (policy in listOf(withoutLane, withPayloadDisable)) {
                val rememberedStore = TestRememberedNetworkPolicyStore().apply { validatedMatch = policy }
                val settings =
                    AppSettingsSerializer.defaultValue
                        .toBuilder()
                        .setNetworkStrategyMemoryEnabled(true)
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
                        networkFingerprintProvider = TestNetworkFingerprintProvider(sampleFingerprint()),
                        networkDnsPathPreferenceStore = TestNetworkDnsPathPreferenceStore(),
                        rememberedNetworkPolicyStore = rememberedStore,
                        awgEgressSelectionProvider = StaticAwgEgressSelectionProvider(null),
                        destinationRoutingPolicySource = EmptyDestinationRoutingPolicySource,
                        runtimeContextAssembler =
                            ConnectionPolicyRuntimeContextAssembler(
                                context = RuntimeEnvironment.getApplication(),
                                networkEdgePreferenceStore = TestNetworkEdgePreferenceStore(),
                                serverCapabilityStore = TestServerCapabilityStore(),
                                antiCorrelationRoutingPolicy = antiCorrelationRoutingPolicy(),
                                packetBackendRuntime = LocalPacketBackendRuntime,
                                environmentDetector = EnvironmentDetector(),
                                proxySessionSecretResolver =
                                    ProxySessionSecretResolver(EmptyWsTunnelWorkerCredentialStore),
                                activeProtectSocketPathProvider = testActiveProtectSocketPathProvider(),
                                strategyPackStateStore = InMemoryStrategyPackStateStore(),
                            ),
                    )

                val resolution = resolver.resolve(mode = Mode.VPN)
                val uiPreferences = decodeRipDpiProxyUiPreferences(resolution.proxyPreferences.toNativeConfigJson())

                assertNull(resolution.matchedNetworkPolicy)
                assertNull(resolution.rememberedPolicyAppliedByExactMatch)
                assertEquals(settings.desyncHttp, uiPreferences?.protocols?.desyncHttp)
                assertTrue(
                    uiPreferences
                        ?.chains
                        ?.payloadDisable
                        .orEmpty()
                        .isEmpty(),
                )
                assertTrue(rememberedStore.failures.isEmpty())
            }
        }
}

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class ConnectionPolicyDnsHintsTest {
    @Test
    fun `resolver derives vpn doh primary path from converged direct path dns hints`() =
        runTest {
            val fingerprint = sampleFingerprint()
            val capabilityStore = TestServerCapabilityStore()
            val now = System.currentTimeMillis()
            listOf("Example.org:443", "Video.example.org:443").forEach { authority ->
                capabilityStore.rememberDirectPathObservation(
                    fingerprint = fingerprint,
                    authority = authority,
                    observation =
                        ServerCapabilityObservation(
                            quicUsable = false,
                            udpUsable = false,
                            fallbackRequired = true,
                            transportPolicy =
                                TransportPolicy(
                                    quicMode = QuicMode.SOFT_DISABLE,
                                    preferredStack = PreferredStack.H2,
                                    dnsMode = DnsMode.DOH_PRIMARY,
                                    tcpFamily = TcpFamily.NONE,
                                    outcome = DirectModeOutcome.TRANSPARENT_OK,
                                ),
                            policyConfirmedAt = now,
                            dnsClassification = DirectDnsClassification.POISONED,
                            transportClass = DirectTransportClass.QUIC_BLOCK_SUSPECT,
                            reasonCode = DirectModeReasonCode.QUIC_BLOCKED,
                        ),
                    recordedAt = now,
                )
            }
            val resolver =
                DefaultConnectionPolicyResolver(
                    runtimeConfigurationCapture =
                        testRequestedRuntimeConfigurationCapture(
                            ProxySessionSecretResolver(EmptyWsTunnelWorkerCredentialStore),
                            EmptyDestinationRoutingPolicySource,
                        ),
                    context = RuntimeEnvironment.getApplication(),
                    appSettingsRepository = TestAppSettingsRepository(plainUdpSettings()),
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

            val resolution = resolver.resolve(mode = Mode.VPN)

            assertEquals(DnsProviderAdGuard, resolution.activeDns.providerId)
            assertEquals(EncryptedDnsProtocolDoh, resolution.activeDns.encryptedDnsProtocol)
            assertEquals("dns.adguard-dns.com", resolution.activeDns.encryptedDnsHost)
        }

    @Test
    fun `resolver promotes divergent correlated mapping into vpn dns selection`() =
        runTest {
            val fingerprint = sampleFingerprint()
            val capabilityStore = TestServerCapabilityStore()
            val now = System.currentTimeMillis()
            listOf("Example.org:443", "Video.example.org:443").forEach { authority ->
                capabilityStore.rememberDirectPathObservation(
                    fingerprint = fingerprint,
                    authority = authority,
                    observation =
                        ServerCapabilityObservation(
                            transportPolicy =
                                TransportPolicy(
                                    dnsMode = DnsMode.DOH_SECONDARY,
                                ),
                            policyConfirmedAt = now,
                            ipSetDigest = "198.18.0.10",
                            dnsClassification = DirectDnsClassification.DIVERGENT,
                            transportClass = DirectTransportClass.IP_BLOCK_SUSPECT,
                            reasonCode = DirectModeReasonCode.IP_BLOCKED,
                        ),
                    recordedAt = now,
                )
            }
            val resolver =
                DefaultConnectionPolicyResolver(
                    runtimeConfigurationCapture =
                        testRequestedRuntimeConfigurationCapture(
                            ProxySessionSecretResolver(EmptyWsTunnelWorkerCredentialStore),
                            EmptyDestinationRoutingPolicySource,
                        ),
                    context = RuntimeEnvironment.getApplication(),
                    appSettingsRepository = TestAppSettingsRepository(plainUdpSettings()),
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

            val resolution = resolver.resolve(mode = Mode.VPN)

            assertEquals(DnsProviderDnsSb, resolution.activeDns.providerId)
            assertEquals(EncryptedDnsProtocolDoh, resolution.activeDns.encryptedDnsProtocol)
            assertEquals("dns.sb", resolution.activeDns.encryptedDnsHost)
        }

    @Test
    fun `resolver ignores ip-only direct path dns hints when deriving vpn path`() =
        runTest {
            val fingerprint = sampleFingerprint()
            val capabilityStore = TestServerCapabilityStore()
            val now = System.currentTimeMillis()
            capabilityStore.rememberDirectPathObservation(
                fingerprint = fingerprint,
                authority = "203.0.113.10:443",
                observation =
                    ServerCapabilityObservation(
                        transportPolicy =
                            TransportPolicy(
                                dnsMode = DnsMode.DOH_PRIMARY,
                            ),
                        policyConfirmedAt = now,
                    ),
                recordedAt = now,
            )
            val resolver =
                DefaultConnectionPolicyResolver(
                    runtimeConfigurationCapture =
                        testRequestedRuntimeConfigurationCapture(
                            ProxySessionSecretResolver(EmptyWsTunnelWorkerCredentialStore),
                            EmptyDestinationRoutingPolicySource,
                        ),
                    context = RuntimeEnvironment.getApplication(),
                    appSettingsRepository = TestAppSettingsRepository(encryptedGoogleSettings()),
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

            val resolution = resolver.resolve(mode = Mode.VPN)

            assertEquals(DnsProviderGoogle, resolution.activeDns.providerId)
            assertEquals("dns.google", resolution.activeDns.encryptedDnsHost)
        }
}

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class LuaConnectionPolicyResolverTest {
    @Test
    fun `Lua settings reach non-root executor when root is unavailable`() =
        runTest {
            val yaml = "version: 1\nstrategies:\n  - id: lua\n"
            for (mode in listOf(Mode.Proxy, Mode.VPN)) {
                for ((root, available) in listOf(false to false, true to false, true to true)) {
                    for (commandLine in listOf(false, true)) {
                        val effectiveRoot = root && available && !commandLine
                        val settings =
                            plainUdpSettings()
                                .toBuilder()
                                .setStrategyChainYaml(yaml)
                                .setUiPersona(if (root) "advanced" else "simple")
                                .setEnableCmdSettings(commandLine)
                                .setCmdArgs("--port 1081")
                                .build()
                        val context = RuntimeEnvironment.getApplication()
                        val luaDir = context.filesDir.resolve("lua")
                        luaDir.deleteRecursively()
                        val resolver =
                            DefaultConnectionPolicyResolver(
                                runtimeConfigurationCapture =
                                    testRequestedRuntimeConfigurationCapture(
                                        ProxySessionSecretResolver(
                                            EmptyWsTunnelWorkerCredentialStore,
                                        ),
                                        EmptyDestinationRoutingPolicySource,
                                    ),
                                context = context,
                                appSettingsRepository = TestAppSettingsRepository(settings),
                                networkFingerprintProvider = TestNetworkFingerprintProvider(null),
                                networkDnsPathPreferenceStore = TestNetworkDnsPathPreferenceStore(),
                                rememberedNetworkPolicyStore = TestRememberedNetworkPolicyStore(),
                                awgEgressSelectionProvider = StaticAwgEgressSelectionProvider(null),
                                destinationRoutingPolicySource = EmptyDestinationRoutingPolicySource,
                                runtimeContextAssembler =
                                    ConnectionPolicyRuntimeContextAssembler(
                                        context = context,
                                        networkEdgePreferenceStore = TestNetworkEdgePreferenceStore(),
                                        serverCapabilityStore = TestServerCapabilityStore(),
                                        antiCorrelationRoutingPolicy = antiCorrelationRoutingPolicy(),
                                        packetBackendRuntime =
                                            FakePacketBackendRuntime(
                                                "/tmp/root-helper.sock".takeIf { available },
                                            ),
                                        environmentDetector = EnvironmentDetector(),
                                        proxySessionSecretResolver =
                                            ProxySessionSecretResolver(
                                                EmptyWsTunnelWorkerCredentialStore,
                                            ),
                                        activeProtectSocketPathProvider = testActiveProtectSocketPathProvider(),
                                        strategyPackStateStore = InMemoryStrategyPackStateStore(),
                                    ),
                            )
                        val resolution = resolver.resolve(mode = mode)
                        val encoded =
                            Json
                                .parseToJsonElement(
                                    resolution.proxyPreferences.toNativeConfigJson(),
                                ).jsonObject
                        val runtime =
                            encoded["runtimeContext"]
                                ?.takeIf { it !is JsonNull }
                                ?.jsonObject
                        assertEquals(
                            if (effectiveRoot) null else yaml,
                            runtime?.get("strategyChainYaml")?.jsonPrimitive?.contentOrNull,
                        )
                        assertEquals(
                            if (effectiveRoot) null else luaDir.absolutePath,
                            runtime?.get("luaScriptBaseDir")?.jsonPrimitive?.contentOrNull,
                        )
                        assertEquals(true, luaDir.resolve("zapret-lib.lua").isFile)
                        assertEquals(true, luaDir.resolve("zapret-antidpi.lua").isFile)
                        assertEquals(true, luaDir.resolve("lua-manifest.json").isFile)
                        assertEquals(true, luaDir.resolve("LICENSE.zapret2.txt").isFile)
                    }
                }
            }
        }

    private fun plainUdpSettings() =
        AppSettingsSerializer.defaultValue
            .toBuilder()
            .setDnsMode(DnsModePlainUdp)
            .setDnsIp("9.9.9.9")
            .build()
}

private class FakePacketBackendRuntime(
    private val startedSocketPath: String?,
) : PacketBackendRuntime by LocalPacketBackendRuntime {
    override var socketPath: String? = null
        private set

    override fun allowsExternalOperations(settings: AppSettings): Boolean = (settings.uiPersona == "advanced")

    override suspend fun prepare(
        context: Context,
        mode: Mode,
        settings: AppSettings,
        preferences: RipDpiProxyPreferences,
    ): RipDpiProxyPreferences {
        val ui = preferences as? RipDpiProxyUIPreferences ?: return preferences
        socketPath = startedSocketPath?.takeIf { settings.uiPersona == "advanced" }
        return ui.withSessionOverrides(
            runtimeContext =
                ui.runtimeContext?.takeIf { socketPath == null } ?: ui.runtimeContext?.copy(
                    strategyChainYaml = null,
                    luaScriptBaseDir = null,
                ),
            packetBackendRequested = allowsExternalOperations(settings),
            packetBackendSocketPath = socketPath,
        )
    }
}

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

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class ConnectionPolicyAwgResolverTest {
    @Test
    fun `resolver injects selected standalone awg egress into vpn preferences`() =
        runTest {
            val selectedAwg =
                AwgActivationRequest(
                    profileId = "awg-selected",
                    privateKey = "private",
                    peerPublicKey = "peer",
                    endpointHost = "198.51.100.10",
                    endpointPort = 51820,
                    interfaceAddressV4 = "10.8.0.2/32",
                    dnsServers = listOf("10.8.0.1", "10.8.0.3"),
                )
            val resolver =
                DefaultConnectionPolicyResolver(
                    runtimeConfigurationCapture =
                        testRequestedRuntimeConfigurationCapture(
                            ProxySessionSecretResolver(EmptyWsTunnelWorkerCredentialStore),
                            EmptyDestinationRoutingPolicySource,
                        ),
                    context = RuntimeEnvironment.getApplication(),
                    appSettingsRepository =
                        TestAppSettingsRepository(
                            AppSettingsSerializer.defaultValue
                                .toBuilder()
                                .setEnableCmdSettings(true)
                                .build(),
                        ),
                    networkFingerprintProvider = TestNetworkFingerprintProvider(sampleFingerprint()),
                    networkDnsPathPreferenceStore = TestNetworkDnsPathPreferenceStore(),
                    rememberedNetworkPolicyStore = TestRememberedNetworkPolicyStore(),
                    awgEgressSelectionProvider = StaticAwgEgressSelectionProvider(selectedAwg),
                    destinationRoutingPolicySource = EmptyDestinationRoutingPolicySource,
                    runtimeContextAssembler =
                        ConnectionPolicyRuntimeContextAssembler(
                            context = RuntimeEnvironment.getApplication(),
                            networkEdgePreferenceStore = TestNetworkEdgePreferenceStore(),
                            serverCapabilityStore = TestServerCapabilityStore(),
                            antiCorrelationRoutingPolicy = antiCorrelationRoutingPolicy(),
                            packetBackendRuntime = LocalPacketBackendRuntime,
                            environmentDetector = EnvironmentDetector(),
                            proxySessionSecretResolver = ProxySessionSecretResolver(EmptyWsTunnelWorkerCredentialStore),
                            activeProtectSocketPathProvider = testActiveProtectSocketPathProvider(),
                            strategyPackStateStore = InMemoryStrategyPackStateStore(),
                        ),
                )

            val resolution = resolver.resolve(mode = Mode.VPN)

            assertEquals(false, resolution.settings.enableCmdSettings)
            assertEquals("10.8.0.1", resolution.activeDns.dnsIp)
            assertEquals(com.poyka.ripdpi.data.dns.DnsModePlainUdp, resolution.activeDns.mode)
            assertEquals(true, resolution.activeDns.routeThroughProxy)
            assertEquals("awg-selected", resolution.proxyPreferences.awgConfigOrNull()?.profileId)
            assertEquals("198.51.100.10", resolution.proxyPreferences.awgConfigOrNull()?.endpointHost)
        }

    @Test
    fun `remembered vpn policy replay preserves selected awg egress`() =
        runTest {
            val selectedAwg =
                AwgActivationRequest(
                    profileId = "awg-selected",
                    privateKey = "private",
                    peerPublicKey = "peer",
                    endpointHost = "198.51.100.10",
                    endpointPort = 51820,
                    interfaceAddressV4 = "10.8.0.2/32",
                )
            val rememberedStore =
                TestRememberedNetworkPolicyStore().apply {
                    validatedMatch =
                        sampleRememberedPolicyEntity(mode = Mode.VPN).copy(
                            proxyConfigJson =
                                RipDpiProxyUIPreferences(
                                    relay =
                                        RipDpiRelayConfig(
                                            enabled = true,
                                            kind = RelayKindVlessReality,
                                            profileId = "remembered-relay",
                                        ),
                                ).toNativeConfigJson(),
                            connectionConcurrencyPolicyJson =
                                Json.encodeToString(
                                    RememberedConnectionConcurrencyPolicyJson(
                                        selectedProfileId = "firefox_stable",
                                        perProfileCaps = mapOf("firefox_stable" to 4),
                                    ),
                                ),
                        )
                }
            val resolver =
                DefaultConnectionPolicyResolver(
                    runtimeConfigurationCapture =
                        testRequestedRuntimeConfigurationCapture(
                            ProxySessionSecretResolver(EmptyWsTunnelWorkerCredentialStore),
                            EmptyDestinationRoutingPolicySource,
                        ),
                    context = RuntimeEnvironment.getApplication(),
                    appSettingsRepository =
                        TestAppSettingsRepository(
                            AppSettingsSerializer.defaultValue
                                .toBuilder()
                                .setNetworkStrategyMemoryEnabled(true)
                                .build(),
                        ),
                    networkFingerprintProvider = TestNetworkFingerprintProvider(sampleFingerprint()),
                    networkDnsPathPreferenceStore = TestNetworkDnsPathPreferenceStore(),
                    rememberedNetworkPolicyStore = rememberedStore,
                    awgEgressSelectionProvider = StaticAwgEgressSelectionProvider(selectedAwg),
                    destinationRoutingPolicySource = EmptyDestinationRoutingPolicySource,
                    runtimeContextAssembler =
                        ConnectionPolicyRuntimeContextAssembler(
                            context = RuntimeEnvironment.getApplication(),
                            networkEdgePreferenceStore = TestNetworkEdgePreferenceStore(),
                            serverCapabilityStore = TestServerCapabilityStore(),
                            antiCorrelationRoutingPolicy = antiCorrelationRoutingPolicy(),
                            packetBackendRuntime = LocalPacketBackendRuntime,
                            environmentDetector = EnvironmentDetector(),
                            proxySessionSecretResolver = ProxySessionSecretResolver(EmptyWsTunnelWorkerCredentialStore),
                            activeProtectSocketPathProvider = testActiveProtectSocketPathProvider(),
                            strategyPackStateStore = InMemoryStrategyPackStateStore(),
                        ),
                )

            val resolution = resolver.resolve(mode = Mode.VPN)

            assertEquals(true, resolution.rememberedPolicyAppliedByExactMatch)
            assertEquals("awg-selected", resolution.proxyPreferences.awgConfigOrNull()?.profileId)
            assertEquals("198.51.100.10", resolution.proxyPreferences.awgConfigOrNull()?.endpointHost)
            val concurrencyPolicy =
                decodeRipDpiProxyUiPreferences(resolution.proxyPreferences.toNativeConfigJson())
                    ?.runtimeContext
                    ?.connectionConcurrency
            assertEquals("firefox_stable", concurrencyPolicy?.selectedProfileId)
            assertEquals(4, concurrencyPolicy?.perProfileCaps?.get("firefox_stable"))
        }
}

private fun encryptedGoogleSettings() =
    AppSettingsSerializer.defaultValue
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

private fun plainUdpSettings() =
    AppSettingsSerializer.defaultValue
        .toBuilder()
        .setDnsMode(DnsModePlainUdp)
        .setDnsIp("9.9.9.9")
        .build()

private fun cloudflareRememberedPolicy(): VpnDnsPolicyJson =
    VpnDnsPolicyJson(
        mode = DnsModeEncrypted,
        providerId = DnsProviderCloudflare,
        dnsIp = "1.1.1.1",
        encryptedDnsProtocol = EncryptedDnsProtocolDoh,
        encryptedDnsHost = "cloudflare-dns.com",
        encryptedDnsPort = 443,
        encryptedDnsTlsServerName = "cloudflare-dns.com",
        encryptedDnsBootstrapIps = listOf("1.1.1.1", "1.0.0.1"),
        encryptedDnsDohUrl = "https://cloudflare-dns.com/dns-query",
    )

private fun quad9DotPath(): EncryptedDnsPathCandidate =
    EncryptedDnsPathCandidate(
        resolverId = DnsProviderQuad9,
        resolverLabel = "Quad9",
        protocol = EncryptedDnsProtocolDot,
        host = "dns.quad9.net",
        port = 853,
        tlsServerName = "dns.quad9.net",
        bootstrapIps = listOf("9.9.9.9", "149.112.112.112"),
    )

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class ConnectionPolicyStartAdmissionTest {
    @Test
    fun `saved doq resolves for proxy but rejects vpn before runtime composition`() =
        runTest {
            val settings =
                AppSettingsSerializer.defaultValue
                    .toBuilder()
                    .setDnsMode(DnsModeEncrypted)
                    .setEncryptedDnsProtocol(EncryptedDnsProtocolDoq)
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
                    networkFingerprintProvider = TestNetworkFingerprintProvider(null),
                    networkDnsPathPreferenceStore = TestNetworkDnsPathPreferenceStore(),
                    rememberedNetworkPolicyStore = TestRememberedNetworkPolicyStore(),
                    awgEgressSelectionProvider = StaticAwgEgressSelectionProvider(null),
                    destinationRoutingPolicySource = EmptyDestinationRoutingPolicySource,
                    runtimeContextAssembler =
                        ConnectionPolicyRuntimeContextAssembler(
                            context = RuntimeEnvironment.getApplication(),
                            networkEdgePreferenceStore = TestNetworkEdgePreferenceStore(),
                            serverCapabilityStore = TestServerCapabilityStore(),
                            antiCorrelationRoutingPolicy = antiCorrelationRoutingPolicy(),
                            packetBackendRuntime = LocalPacketBackendRuntime,
                            environmentDetector = EnvironmentDetector(),
                            proxySessionSecretResolver = ProxySessionSecretResolver(EmptyWsTunnelWorkerCredentialStore),
                            activeProtectSocketPathProvider = testActiveProtectSocketPathProvider(),
                            strategyPackStateStore = InMemoryStrategyPackStateStore(),
                        ),
                )

            assertEquals(EncryptedDnsProtocolDoq, resolver.resolve(mode = Mode.Proxy).activeDns.encryptedDnsProtocol)
            assertTrue(
                runCatching { resolver.resolve(mode = Mode.VPN) }.exceptionOrNull() is ServiceStartupRejectedException,
            )
        }

    @Test
    fun `initial resolution fails when destination routing source is unavailable`() =
        runTest {
            val resolver =
                DefaultConnectionPolicyResolver(
                    runtimeConfigurationCapture =
                        testRequestedRuntimeConfigurationCapture(
                            ProxySessionSecretResolver(EmptyWsTunnelWorkerCredentialStore),
                            DestinationRoutingPolicySource {
                                DestinationRoutingPolicySnapshot.Unavailable("rule_source_unavailable")
                            },
                        ),
                    context = RuntimeEnvironment.getApplication(),
                    appSettingsRepository = TestAppSettingsRepository(AppSettingsSerializer.defaultValue),
                    networkFingerprintProvider = TestNetworkFingerprintProvider(sampleFingerprint()),
                    networkDnsPathPreferenceStore = TestNetworkDnsPathPreferenceStore(),
                    rememberedNetworkPolicyStore = TestRememberedNetworkPolicyStore(),
                    awgEgressSelectionProvider = StaticAwgEgressSelectionProvider(null),
                    destinationRoutingPolicySource =
                        DestinationRoutingPolicySource {
                            DestinationRoutingPolicySnapshot.Unavailable("rule_source_unavailable")
                        },
                    runtimeContextAssembler =
                        ConnectionPolicyRuntimeContextAssembler(
                            context = RuntimeEnvironment.getApplication(),
                            networkEdgePreferenceStore = TestNetworkEdgePreferenceStore(),
                            serverCapabilityStore = TestServerCapabilityStore(),
                            antiCorrelationRoutingPolicy = antiCorrelationRoutingPolicy(),
                            packetBackendRuntime = LocalPacketBackendRuntime,
                            environmentDetector = EnvironmentDetector(),
                            proxySessionSecretResolver = ProxySessionSecretResolver(EmptyWsTunnelWorkerCredentialStore),
                            activeProtectSocketPathProvider = testActiveProtectSocketPathProvider(),
                            strategyPackStateStore = InMemoryStrategyPackStateStore(),
                        ),
                )

            val failure = runCatching { resolver.resolve(mode = Mode.VPN) }.exceptionOrNull()

            assertTrue(failure is IllegalStateException)
            assertTrue(failure?.message?.contains("rule_source_unavailable") == true)
        }
}
