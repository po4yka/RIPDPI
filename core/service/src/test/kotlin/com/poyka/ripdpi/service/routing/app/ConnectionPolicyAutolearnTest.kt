package com.poyka.ripdpi.service.routing.app

import com.poyka.ripdpi.core.RipDpiHostAutolearnConfig
import com.poyka.ripdpi.core.RipDpiProxyUIPreferences
import com.poyka.ripdpi.core.decodeRipDpiProxyUiPreferences
import com.poyka.ripdpi.data.AppSettingsSerializer
import com.poyka.ripdpi.data.runtime.evidence.InMemoryStrategyPackStateStore
import com.poyka.ripdpi.data.status.Mode
import com.poyka.ripdpi.data.strategy.AsnRoutingMapCatalog
import com.poyka.ripdpi.data.strategy.AsnRoutingMapEntry
import com.poyka.ripdpi.service.packetbackend.LocalPacketBackendRuntime
import com.poyka.ripdpi.service.platform.device.EnvironmentDetector
import com.poyka.ripdpi.service.protect.testActiveProtectSocketPathProvider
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
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class ConnectionPolicyAutolearnTest {
    @Test
    fun `remembered policy replay preserves current host autolearn controls`() =
        runTest {
            val rememberedStore =
                TestRememberedNetworkPolicyStore().apply {
                    validatedMatch =
                        sampleRememberedPolicyEntity(mode = Mode.VPN).copy(
                            proxyConfigJson =
                                RipDpiProxyUIPreferences(
                                    hostAutolearn =
                                        RipDpiHostAutolearnConfig(
                                            enabled = false,
                                            penaltyTtlHours = 6,
                                            maxHosts = 512,
                                            storePath = "/remembered/host-autolearn.json",
                                            networkScopeKey = "remembered-network",
                                        ),
                                ).toNativeConfigJson(),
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
                                .setHostAutolearnEnabled(true)
                                .setHostAutolearnPenaltyTtlHours(12)
                                .setHostAutolearnMaxHosts(2048)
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

            val hostAutolearn =
                decodeRipDpiProxyUiPreferences(resolver.resolve(mode = Mode.VPN).proxyPreferences.toNativeConfigJson())
                    ?.hostAutolearn

            assertEquals(
                Triple(true, 12, 2048),
                hostAutolearn?.let { Triple(it.enabled, it.penaltyTtlHours, it.maxHosts) },
            )
            assertTrue(hostAutolearn?.storePath?.endsWith("/host-autolearn-v2.json") == true)
            assertEquals(sampleFingerprint().scopeKey(), hostAutolearn?.networkScopeKey)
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
}
