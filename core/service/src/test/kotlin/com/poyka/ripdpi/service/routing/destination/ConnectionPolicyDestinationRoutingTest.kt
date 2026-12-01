package com.poyka.ripdpi.service.routing.destination

import android.content.Context
import com.poyka.ripdpi.core.RipDpiProxyCmdPreferences
import com.poyka.ripdpi.core.RipDpiProxyPreferences
import com.poyka.ripdpi.core.decodeRipDpiProxyUiPreferences
import com.poyka.ripdpi.data.AppSettingsSerializer
import com.poyka.ripdpi.data.dns.DnsResolverPlane
import com.poyka.ripdpi.data.network.LocalNetworkPermission
import com.poyka.ripdpi.data.network.NetworkFingerprint
import com.poyka.ripdpi.data.network.PreferredEdgeCandidate
import com.poyka.ripdpi.data.rules.OutboundTag
import com.poyka.ripdpi.data.rules.RuleEntity
import com.poyka.ripdpi.data.runtime.evidence.InMemoryStrategyPackStateStore
import com.poyka.ripdpi.data.status.LocalNetworkAccessRequiredException
import com.poyka.ripdpi.data.status.Mode
import com.poyka.ripdpi.proto.AppSettings
import com.poyka.ripdpi.service.packetbackend.LocalPacketBackendRuntime
import com.poyka.ripdpi.service.packetbackend.PacketBackendRuntime
import com.poyka.ripdpi.service.platform.device.EnvironmentDetector
import com.poyka.ripdpi.service.protect.ActiveProtectSocketPathProvider
import com.poyka.ripdpi.service.protect.testActiveProtectSocketPathProvider
import com.poyka.ripdpi.service.routing.app.AntiCorrelationRoutingPolicy
import com.poyka.ripdpi.service.runtime.coordinator.DefaultServiceStartLocalNetworkPreflight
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
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class ConnectionPolicyDestinationRoutingTest {
    @Test
    fun `command-line mode preserves canonical destination routing overlay`() =
        runTest {
            val routingPolicy =
                (
                    DestinationRoutingPolicyCompiler.compile(
                        listOf(RuleEntity(id = 1, domains = "direct.example", outboundTag = OutboundTag.Bypass)),
                    ) as DestinationRoutingPolicyCompileResult.Success
                ).policy
            val source = DestinationRoutingPolicySource { DestinationRoutingPolicySnapshot.Available(routingPolicy) }
            val settings =
                AppSettingsSerializer.defaultValue
                    .toBuilder()
                    .setEnableCmdSettings(true)
                    .build()

            val resolved = resolver(sampleFingerprint(), source, settings).resolve(Mode.Proxy)

            assertEquals(
                routingPolicy.canonicalDigest,
                (resolved.proxyPreferences as RipDpiProxyCmdPreferences).destinationRouting.canonicalDigest,
            )
            val commandLine = resolved.proxyPreferences
            assertTrue(commandLine.geoipDbPath?.endsWith("geoip.db") == true)
            assertTrue(commandLine.geositeDbPath?.endsWith("geosite.db") == true)
        }

    @Test
    fun `resolver publishes canonical routing and only validated underlay dns candidates`() =
        runTest {
            val routingPolicy =
                (
                    DestinationRoutingPolicyCompiler.compile(
                        listOf(RuleEntity(id = 1, domains = "direct.example", outboundTag = OutboundTag.Bypass)),
                    ) as DestinationRoutingPolicyCompileResult.Success
                ).policy
            val source = DestinationRoutingPolicySource { DestinationRoutingPolicySnapshot.Available(routingPolicy) }

            val validated = resolver(sampleFingerprint(dnsServers = listOf("192.0.2.53")), source).resolve(Mode.VPN)
            val unvalidated =
                resolver(
                    sampleFingerprint(dnsServers = listOf("192.0.2.54")).copy(networkValidated = false),
                    source,
                ).resolve(Mode.VPN)
            val captive =
                resolver(
                    sampleFingerprint(dnsServers = listOf("192.0.2.55")).copy(captivePortalDetected = true),
                    source,
                ).resolve(Mode.VPN)
            // DNS-10 F5: strict Private DNS withholds plaintext DIRECT DNS on the underlay lease.
            val strictPrivateDns =
                resolver(
                    sampleFingerprint(dnsServers = listOf("192.0.2.56")).copy(privateDnsMode = "dns.example.net"),
                    source,
                ).resolve(Mode.VPN)

            assertEquals(
                routingPolicy.canonicalDigest,
                decodeRipDpiProxyUiPreferences(validated.proxyPreferences.toNativeConfigJson())
                    ?.destinationRouting
                    ?.canonicalDigest,
            )
            val ui = decodeRipDpiProxyUiPreferences(validated.proxyPreferences.toNativeConfigJson())
            assertTrue(ui?.geoipDbPath?.endsWith("geoip.db") == true)
            assertTrue(ui?.geositeDbPath?.endsWith("geosite.db") == true)
            assertEquals(DnsResolverPlane.DIRECT, validated.splitStrictDnsPolicy?.decide("direct.example")?.plane)
            assertEquals(listOf("192.0.2.53"), validated.splitStrictDnsPolicy?.directResolverCandidates)
            assertEquals(
                "direct_resolver_unavailable",
                unvalidated.splitStrictDnsPolicy?.decide("direct.example")?.coverageReason,
            )
            assertEquals(
                "direct_resolver_unavailable",
                captive.splitStrictDnsPolicy?.decide("direct.example")?.coverageReason,
            )
            assertEquals(emptyList<String>(), strictPrivateDns.splitStrictDnsPolicy?.directResolverCandidates)
            assertEquals(
                "direct_resolver_unavailable",
                strictPrivateDns.splitStrictDnsPolicy?.decide("direct.example")?.coverageReason,
            )
        }

    @Test
    fun `VPN uses the current owned endpoint and rejects a withdrawn endpoint`() =
        runTest {
            val provider = ActiveProtectSocketPathProvider()
            val lease = provider.set("/session-specific-protect") { true }
            val policy = resolver(sampleFingerprint(), EmptyDestinationRoutingPolicySource, protection = provider)
            val vpn = policy.resolve(Mode.VPN)
            assertEquals(
                "/session-specific-protect",
                decodeRipDpiProxyUiPreferences(vpn.proxyPreferences.toNativeConfigJson())?.runtimeContext?.protectPath,
            )
            val replacementLease = provider.set("/replacement-session-protect") { true }
            val replacement = policy.resolve(Mode.VPN)
            assertEquals(vpn.policySignature, replacement.policySignature)
            provider.clear(lease)
            assertEquals("/replacement-session-protect", provider.current())
            provider.clear(replacementLease)
            val failure = runCatching { policy.resolve(Mode.VPN) }.exceptionOrNull()
            assertTrue(failure is IllegalStateException)
            assertEquals("VPN protect endpoint is not active", failure?.message)
            val proxy = policy.resolve(Mode.Proxy)
            assertNull(
                decodeRipDpiProxyUiPreferences(
                    proxy.proxyPreferences.toNativeConfigJson(),
                )?.runtimeContext?.protectPath,
            )
        }

    @Test
    fun `default VPN permission preflight does not require or activate a live endpoint`() =
        runTest {
            val backendCalls = mutableListOf<Mode>()
            val backend =
                object : PacketBackendRuntime by LocalPacketBackendRuntime {
                    override suspend fun prepare(
                        context: Context,
                        mode: Mode,
                        settings: AppSettings,
                        preferences: RipDpiProxyPreferences,
                    ): RipDpiProxyPreferences {
                        backendCalls += mode
                        return preferences
                    }
                }
            val provider = ActiveProtectSocketPathProvider()
            val policy =
                resolver(
                    sampleFingerprint(),
                    EmptyDestinationRoutingPolicySource,
                    protection = provider,
                    backend = backend,
                )
            val preflight =
                DefaultServiceStartLocalNetworkPreflight(
                    resolvePolicy = policy::resolveForPreflight,
                    resolveRelay = { _, _, _ -> error("No relay is configured") },
                    planInitialRace = { _, _, _ -> error("No relay is configured") },
                )

            preflight.requireAccess(Mode.VPN)

            assertNull(provider.current())
            assertTrue(backendCalls.isEmpty())
            val activationFailure = runCatching { policy.resolve(Mode.VPN) }.exceptionOrNull()
            assertEquals("VPN protect endpoint is not active", activationFailure?.message)
        }

    @Test
    @Config(sdk = [37])
    fun `default VPN preflight reports LAN permission before service activation`() =
        runTest {
            shadowOf(RuntimeEnvironment.getApplication()).denyPermissions(LocalNetworkPermission)
            val provider = ActiveProtectSocketPathProvider()
            val policy =
                resolver(
                    sampleFingerprint(),
                    EmptyDestinationRoutingPolicySource,
                    settings =
                        AppSettingsSerializer.defaultValue
                            .toBuilder()
                            .setProxyIp("192.168.1.1")
                            .build(),
                    protection = provider,
                )
            val preflight =
                DefaultServiceStartLocalNetworkPreflight(
                    resolvePolicy = policy::resolveForPreflight,
                    resolveRelay = { _, _, _ -> error("No relay is configured") },
                    planInitialRace = { _, _, _ -> error("No relay is configured") },
                )
            val failure = runCatching { preflight.requireAccess(Mode.VPN) }.exceptionOrNull()
            assertTrue(
                "Actual permission denial must reach the preflight caller: $failure",
                failure is LocalNetworkAccessRequiredException,
            )
            assertNull(provider.current())
        }

    private fun resolver(
        fingerprint: NetworkFingerprint,
        source: DestinationRoutingPolicySource,
        settings: AppSettings = AppSettingsSerializer.defaultValue,
        protection: ActiveProtectSocketPathProvider = testActiveProtectSocketPathProvider(),
        backend: PacketBackendRuntime = LocalPacketBackendRuntime,
    ) = DefaultConnectionPolicyResolver(
        runtimeConfigurationCapture =
            testRequestedRuntimeConfigurationCapture(
                ProxySessionSecretResolver(EmptyWsTunnelWorkerCredentialStore),
                source,
            ),
        context = RuntimeEnvironment.getApplication(),
        appSettingsRepository = TestAppSettingsRepository(settings),
        networkFingerprintProvider = TestNetworkFingerprintProvider(fingerprint),
        networkDnsPathPreferenceStore = TestNetworkDnsPathPreferenceStore(),
        rememberedNetworkPolicyStore = TestRememberedNetworkPolicyStore(),
        awgEgressSelectionProvider = StaticAwgEgressSelectionProvider(null),
        destinationRoutingPolicySource = source,
        runtimeContextAssembler =
            ConnectionPolicyRuntimeContextAssembler(
                context = RuntimeEnvironment.getApplication(),
                networkEdgePreferenceStore = TestNetworkEdgePreferenceStore(),
                serverCapabilityStore = TestServerCapabilityStore(),
                antiCorrelationRoutingPolicy =
                    object : AntiCorrelationRoutingPolicy {
                        override fun apply(
                            settings: AppSettings,
                            preferredEdges: Map<String, List<PreferredEdgeCandidate>>,
                        ): Map<String, List<PreferredEdgeCandidate>> = preferredEdges
                    },
                packetBackendRuntime = backend,
                environmentDetector = EnvironmentDetector(),
                proxySessionSecretResolver = ProxySessionSecretResolver(EmptyWsTunnelWorkerCredentialStore),
                activeProtectSocketPathProvider = protection,
                strategyPackStateStore = InMemoryStrategyPackStateStore(),
            ),
    )
}
