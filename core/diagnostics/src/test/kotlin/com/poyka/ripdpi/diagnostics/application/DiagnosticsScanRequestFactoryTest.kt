package com.poyka.ripdpi.diagnostics.application

import com.poyka.ripdpi.core.LocalSocksCredentialRegistry
import com.poyka.ripdpi.core.LocalSocksCredentials
import com.poyka.ripdpi.core.RipDpiProxyUIPreferences
import com.poyka.ripdpi.core.RipDpiRelayConfig
import com.poyka.ripdpi.core.codec.RipDpiRuntimeContext
import com.poyka.ripdpi.core.codec.toRipDpiRuntimeContext
import com.poyka.ripdpi.core.decodeRipDpiProxyUiPreferences
import com.poyka.ripdpi.data.RelayKindHysteria2
import com.poyka.ripdpi.data.diagnostics.schema.scan.DiagnosticProfileEntity
import com.poyka.ripdpi.data.dns.DnsModeEncrypted
import com.poyka.ripdpi.data.dns.DnsModePlainUdp
import com.poyka.ripdpi.data.dns.DnsProviderCloudflare
import com.poyka.ripdpi.data.dns.DnsProviderCustom
import com.poyka.ripdpi.data.dns.DnsProviderGoogle
import com.poyka.ripdpi.data.dns.EncryptedDnsPathCandidate
import com.poyka.ripdpi.data.dns.EncryptedDnsProtocolDoh
import com.poyka.ripdpi.data.dns.EncryptedDnsProtocolDot
import com.poyka.ripdpi.data.dns.canonicalDefaultEncryptedDnsSettings
import com.poyka.ripdpi.data.network.toActiveDnsSettings
import com.poyka.ripdpi.data.runtime.evidence.PolicyHandoverEvent
import com.poyka.ripdpi.data.status.Mode
import com.poyka.ripdpi.data.toActiveDnsSettings
import com.poyka.ripdpi.diagnostics.application.DiagnosticsScanRequestFactory
import com.poyka.ripdpi.diagnostics.application.execution.decodeRuntimeDns
import com.poyka.ripdpi.diagnostics.application.planning.ActiveProbeSafetyPolicy
import com.poyka.ripdpi.diagnostics.application.planning.DefaultDiagnosticsPlanner
import com.poyka.ripdpi.diagnostics.application.planning.DefaultEngineRequestEncoder
import com.poyka.ripdpi.diagnostics.application.planning.DiagnosticsIntentResolver
import com.poyka.ripdpi.diagnostics.application.planning.DiagnosticsTargetOptimizer
import com.poyka.ripdpi.diagnostics.application.planning.ScanContextCollector
import com.poyka.ripdpi.diagnostics.application.planning.strategyProbeIntent
import com.poyka.ripdpi.diagnostics.application.toLaunchTrigger
import com.poyka.ripdpi.diagnostics.contract.engine.EngineScanRequestWire
import com.poyka.ripdpi.diagnostics.domain.DiagnosticsIntent
import com.poyka.ripdpi.diagnostics.domain.DiagnosticsScanOrigin
import com.poyka.ripdpi.diagnostics.domain.PreparedDiagnosticsScan
import com.poyka.ripdpi.diagnostics.domain.ScanContext
import com.poyka.ripdpi.diagnostics.domain.StrategyProbeTargetCohortSpec
import com.poyka.ripdpi.diagnostics.evidence.context.DiagnosticsProfileTargets
import com.poyka.ripdpi.diagnostics.evidence.context.FakeDiagnosticsNetworkEpochProvider
import com.poyka.ripdpi.diagnostics.evidence.context.FakeNetworkFingerprintProvider
import com.poyka.ripdpi.diagnostics.evidence.context.FakeNetworkMetadataProvider
import com.poyka.ripdpi.diagnostics.evidence.context.TestContext
import com.poyka.ripdpi.diagnostics.evidence.context.defaultDiagnosticsAppSettings
import com.poyka.ripdpi.diagnostics.evidence.context.diagnosticsProfileRequestJson
import com.poyka.ripdpi.diagnostics.evidence.context.diagnosticsTestJson
import com.poyka.ripdpi.diagnostics.export.assertSecretNeverPersistedOrExported
import com.poyka.ripdpi.diagnostics.model.DiagnosticProfileFamily
import com.poyka.ripdpi.diagnostics.model.DomainTarget
import com.poyka.ripdpi.diagnostics.model.QuicTarget
import com.poyka.ripdpi.diagnostics.model.ScanKind
import com.poyka.ripdpi.diagnostics.model.ScanPathMode
import com.poyka.ripdpi.diagnostics.model.StrategyProbeRequest
import com.poyka.ripdpi.diagnostics.model.scan.DiagnosticsScanLaunchOrigin
import com.poyka.ripdpi.diagnostics.model.scan.DiagnosticsScanTriggerType
import com.poyka.ripdpi.diagnostics.model.strategy.strategyProbeContext
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test
import java.io.File

class DiagnosticsScanRequestFactoryTest {
    private val json = diagnosticsTestJson()

    @Test
    fun `strategy probe injects canonical default runtime context when active dns is plain and no preference exists`() =
        runTest {
            val settings =
                defaultDiagnosticsAppSettings()
                    .toBuilder()
                    .setDnsMode(DnsModePlainUdp)
                    .setDnsProviderId(DnsProviderCustom)
                    .setDnsIp("9.9.9.9")
                    .build()

            val request = prepareStrategyProbeRequest(settings = settings)
            val runtimeDns = decodeRuntimeDns(request)
            val defaultDns = canonicalDefaultEncryptedDnsSettings()

            assertEquals(defaultDns.providerId, runtimeDns.resolverId)
            assertEquals(defaultDns.encryptedDnsProtocol, runtimeDns.protocol)
            assertEquals(defaultDns.encryptedDnsHost, runtimeDns.host)
            assertEquals(defaultDns.encryptedDnsPort, runtimeDns.port)
            assertEquals(defaultDns.encryptedDnsTlsServerName, runtimeDns.tlsServerName)
            assertEquals(defaultDns.encryptedDnsBootstrapIps, runtimeDns.bootstrapIps)
            assertEquals(defaultDns.encryptedDnsDohUrl, runtimeDns.dohUrl)
        }

    @Test
    fun `strategy probe prefers remembered dns path over canonical default`() =
        runTest {
            val settings =
                defaultDiagnosticsAppSettings()
                    .toBuilder()
                    .setDnsMode(DnsModePlainUdp)
                    .setDnsProviderId(DnsProviderCustom)
                    .setDnsIp("9.9.9.9")
                    .build()
            val preferredPath =
                EncryptedDnsPathCandidate(
                    resolverId = DnsProviderGoogle,
                    resolverLabel = "Google Public DNS",
                    protocol = EncryptedDnsProtocolDot,
                    host = "dns.google",
                    port = 853,
                    tlsServerName = "dns.google",
                    bootstrapIps = listOf("8.8.8.8", "8.8.4.4"),
                )

            val request = prepareStrategyProbeRequest(settings = settings, preferredDnsPath = preferredPath)
            val runtimeDns = decodeRuntimeDns(request)

            assertEquals(preferredPath.resolverId, runtimeDns.resolverId)
            assertEquals(preferredPath.protocol, runtimeDns.protocol)
            assertEquals(preferredPath.host, runtimeDns.host)
            assertEquals(preferredPath.port, runtimeDns.port)
            assertEquals(preferredPath.tlsServerName, runtimeDns.tlsServerName)
            assertEquals(preferredPath.bootstrapIps, runtimeDns.bootstrapIps)
        }

    @Test
    fun `strategy probe keeps active encrypted dns ahead of remembered path`() =
        runTest {
            val settings =
                defaultDiagnosticsAppSettings()
                    .toBuilder()
                    .setDnsMode(DnsModeEncrypted)
                    .setDnsProviderId(DnsProviderGoogle)
                    .setDnsIp("8.8.8.8")
                    .setEncryptedDnsProtocol(EncryptedDnsProtocolDot)
                    .setEncryptedDnsHost("dns.google")
                    .setEncryptedDnsPort(853)
                    .setEncryptedDnsTlsServerName("dns.google")
                    .clearEncryptedDnsBootstrapIps()
                    .addAllEncryptedDnsBootstrapIps(listOf("8.8.8.8", "8.8.4.4"))
                    .setEncryptedDnsDohUrl("")
                    .build()
            val preferredPath =
                EncryptedDnsPathCandidate(
                    resolverId = DnsProviderCloudflare,
                    resolverLabel = "Cloudflare",
                    protocol = EncryptedDnsProtocolDoh,
                    host = "cloudflare-dns.com",
                    port = 443,
                    tlsServerName = "cloudflare-dns.com",
                    bootstrapIps = listOf("1.1.1.1", "1.0.0.1"),
                    dohUrl = "https://cloudflare-dns.com/dns-query",
                )

            val request = prepareStrategyProbeRequest(settings = settings, preferredDnsPath = preferredPath)
            val runtimeDns = decodeRuntimeDns(request)

            assertEquals(DnsProviderGoogle, runtimeDns.resolverId)
            assertEquals(EncryptedDnsProtocolDot, runtimeDns.protocol)
            assertEquals("dns.google", runtimeDns.host)
            assertEquals(853, runtimeDns.port)
            assertEquals("dns.google", runtimeDns.tlsServerName)
            assertEquals(listOf("8.8.8.8", "8.8.4.4"), runtimeDns.bootstrapIps)
        }

    @Test
    fun `strategy probe injects runtime context into decodable explicit base proxy config json`() =
        runTest {
            val settings =
                defaultDiagnosticsAppSettings()
                    .toBuilder()
                    .setDnsMode(DnsModePlainUdp)
                    .setDnsProviderId(DnsProviderCustom)
                    .setDnsIp("9.9.9.9")
                    .build()
            val explicitPreferences =
                RipDpiProxyUIPreferences(
                    runtimeContext =
                        RipDpiRuntimeContext(
                            encryptedDns =
                                EncryptedDnsPathCandidate(
                                    resolverId = DnsProviderCloudflare,
                                    resolverLabel = "Cloudflare",
                                    protocol = EncryptedDnsProtocolDoh,
                                    host = "cloudflare-dns.com",
                                    port = 443,
                                    tlsServerName = "cloudflare-dns.com",
                                    bootstrapIps = listOf("1.1.1.1", "1.0.0.1"),
                                    dohUrl = "https://cloudflare-dns.com/dns-query",
                                ).toActiveDnsSettings().toRipDpiRuntimeContext()?.encryptedDns,
                        ),
                )

            val request =
                prepareStrategyProbeRequest(
                    settings = settings,
                    baseProxyConfigJson = explicitPreferences.toNativeConfigJson(),
                )
            val decoded =
                requireNotNull(
                    decodeRipDpiProxyUiPreferences(requireNotNull(request.strategyProbe?.baseProxyConfigJson)),
                )
            val runtimeDns = requireNotNull(decoded.runtimeContext?.encryptedDns)
            val defaultDns = canonicalDefaultEncryptedDnsSettings()

            assertEquals(explicitPreferences.chains.tcpSteps, decoded.chains.tcpSteps)
            assertEquals(explicitPreferences.quic.fakeProfile, decoded.quic.fakeProfile)
            assertEquals(defaultDns.providerId, runtimeDns.resolverId)
            assertEquals(defaultDns.encryptedDnsProtocol, runtimeDns.protocol)
            assertEquals(defaultDns.encryptedDnsHost, runtimeDns.host)
        }

    @Test
    fun `strategy probe chaining through the live relay presents its session credentials`() =
        runTest {
            val relay =
                RipDpiRelayConfig(
                    enabled = true,
                    kind = RelayKindHysteria2,
                    profileId = "relay",
                    localSocksHost = "127.0.0.1",
                    localSocksPort = 41_980,
                )
            val base = RipDpiProxyUIPreferences(relay = relay).toNativeConfigJson()
            val credentials = LocalSocksCredentials.generate()

            suspend fun probedRelay() =
                requireNotNull(
                    decodeRipDpiProxyUiPreferences(
                        requireNotNull(
                            prepareStrategyProbeRequest(
                                settings = defaultDiagnosticsAppSettings(),
                                baseProxyConfigJson = base,
                            ).strategyProbe?.baseProxyConfigJson,
                        ),
                    ),
                ).relay

            assertNull("no live listener, no credentials", probedRelay().localSocksCredentials)
            LocalSocksCredentialRegistry.register("127.0.0.1", 41_980, credentials)
            try {
                val probed = probedRelay()
                assertEquals(credentials, probed.localSocksCredentials)
                assertSecretNeverPersistedOrExported(checkNotNull(lastPreparedScan), credentials.password, json)
            } finally {
                LocalSocksCredentialRegistry.unregister("127.0.0.1", 41_980, credentials)
            }
        }

    @Test
    fun `strategy probe leaves undecodable explicit base proxy config json unchanged`() =
        runTest {
            val explicitBaseConfigJson = "already-set"

            val request =
                prepareStrategyProbeRequest(
                    settings = defaultDiagnosticsAppSettings(),
                    baseProxyConfigJson = explicitBaseConfigJson,
                )

            assertEquals(explicitBaseConfigJson, request.strategyProbe?.baseProxyConfigJson)
        }

    @Test
    fun `raw path strategy probe omits vpn protect backend`() =
        runTest {
            val request = prepareStrategyProbeRequest(settings = defaultDiagnosticsAppSettings())
            val preferences =
                requireNotNull(
                    decodeRipDpiProxyUiPreferences(requireNotNull(request.strategyProbe?.baseProxyConfigJson)),
                )

            assertNull(preferences.runtimeContext?.protectPath)
            assertNotNull(preferences.runtimeContext?.encryptedDns)
        }

    @Test
    fun `prepare scan preserves explicit scan origin`() =
        runTest {
            val settings = defaultDiagnosticsAppSettings()
            val intent = strategyProbeIntent(settings = settings, baseProxyConfigJson = null)
            val context = strategyProbeContext(settings = settings, preferredDnsPath = null)
            val networkMetadataProvider = FakeNetworkMetadataProvider()
            val factory =
                DiagnosticsScanRequestFactory(
                    networkEpochProvider = FakeDiagnosticsNetworkEpochProvider(),
                    networkFingerprintProvider = FakeNetworkFingerprintProvider(),
                    context = TestContext(),
                    networkMetadataProvider = networkMetadataProvider,
                    intentResolver =
                        object : DiagnosticsIntentResolver {
                            override suspend fun resolve(
                                profileId: String,
                                pathMode: ScanPathMode,
                            ): DiagnosticsIntent = intent
                        },
                    scanContextCollector =
                        object : ScanContextCollector {
                            override suspend fun collect(intent: DiagnosticsIntent): ScanContext = context
                        },
                    diagnosticsPlanner = DefaultDiagnosticsPlanner(),
                    engineRequestEncoder = DefaultEngineRequestEncoder(),
                    activeProbeSafetyPolicy = ActiveProbeSafetyPolicy(),
                    targetOptimizer = DiagnosticsTargetOptimizer(),
                    json = json,
                )

            val prepared =
                factory.prepareScan(
                    profile =
                        DiagnosticProfileEntity(
                            id = "strategy-probe",
                            name = "Strategy probe",
                            source = "test",
                            version = 1,
                            requestJson =
                                diagnosticsProfileRequestJson(
                                    json = json,
                                    profileId = "strategy-probe",
                                    displayName = "Strategy probe",
                                    kind = ScanKind.STRATEGY_PROBE,
                                    family = DiagnosticProfileFamily.AUTOMATIC_PROBING,
                                    targets =
                                        DiagnosticsProfileTargets(
                                            strategyProbe = StrategyProbeRequest(suiteId = "quick_v1"),
                                        ),
                                    allowBackground = true,
                                ),
                            updatedAt = 1L,
                        ),
                    settings = settings,
                    pathMode = ScanPathMode.RAW_PATH,
                    scanOrigin = DiagnosticsScanOrigin.AUTOMATIC_BACKGROUND,
                    launchTrigger =
                        PolicyHandoverEvent(
                            deliveryId = "delivery-request-factory",
                            mode = Mode.VPN,
                            previousFingerprintHash = "fingerprint-a",
                            currentFingerprintHash = "fingerprint-b",
                            classification = "transport_switch",
                            currentNetworkValidated = true,
                            currentCaptivePortalDetected = false,
                            usedRememberedPolicy = false,
                            occurredAt = 42L,
                        ).toLaunchTrigger(),
                    exposeProgress = false,
                    registerActiveBridge = false,
                )

            assertEquals(DiagnosticsScanOrigin.AUTOMATIC_BACKGROUND, prepared.scanOrigin)
            assertEquals(
                DiagnosticsScanLaunchOrigin.AUTOMATIC_BACKGROUND.storageValue,
                prepared.initialSession.launchOrigin,
            )
            assertEquals(DiagnosticsScanTriggerType.POLICY_HANDOVER.storageValue, prepared.initialSession.triggerType)
            assertEquals("transport_switch", prepared.initialSession.triggerClassification)
            assertEquals(42L, prepared.initialSession.triggerOccurredAt)
            assertEquals("fingerprint-a", prepared.initialSession.triggerPreviousFingerprintHash)
            assertEquals("fingerprint-b", prepared.initialSession.triggerCurrentFingerprintHash)
            assertEquals(listOf(false), networkMetadataProvider.publicIpRequests)
        }

    @Test
    fun `manual scan persists user initiated origin without trigger metadata`() =
        runTest {
            val settings = defaultDiagnosticsAppSettings()
            val intent = strategyProbeIntent(settings = settings, baseProxyConfigJson = null)
            val context = strategyProbeContext(settings = settings, preferredDnsPath = null)
            val networkMetadataProvider = FakeNetworkMetadataProvider()
            val factory =
                DiagnosticsScanRequestFactory(
                    networkEpochProvider = FakeDiagnosticsNetworkEpochProvider(),
                    networkFingerprintProvider = FakeNetworkFingerprintProvider(),
                    context = TestContext(),
                    networkMetadataProvider = networkMetadataProvider,
                    intentResolver =
                        object : DiagnosticsIntentResolver {
                            override suspend fun resolve(
                                profileId: String,
                                pathMode: ScanPathMode,
                            ): DiagnosticsIntent = intent
                        },
                    scanContextCollector =
                        object : ScanContextCollector {
                            override suspend fun collect(intent: DiagnosticsIntent): ScanContext = context
                        },
                    diagnosticsPlanner = DefaultDiagnosticsPlanner(),
                    engineRequestEncoder = DefaultEngineRequestEncoder(),
                    activeProbeSafetyPolicy = ActiveProbeSafetyPolicy(),
                    targetOptimizer = DiagnosticsTargetOptimizer(),
                    json = json,
                )

            val prepared =
                factory.prepareScan(
                    profile =
                        DiagnosticProfileEntity(
                            id = "strategy-probe",
                            name = "Strategy probe",
                            source = "test",
                            version = 1,
                            requestJson =
                                diagnosticsProfileRequestJson(
                                    json = json,
                                    profileId = "strategy-probe",
                                    displayName = "Strategy probe",
                                    kind = ScanKind.STRATEGY_PROBE,
                                    family = DiagnosticProfileFamily.AUTOMATIC_PROBING,
                                    targets =
                                        DiagnosticsProfileTargets(
                                            strategyProbe = StrategyProbeRequest(suiteId = "quick_v1"),
                                        ),
                                    allowBackground = true,
                                ),
                            updatedAt = 1L,
                        ),
                    settings = settings,
                    pathMode = ScanPathMode.RAW_PATH,
                    scanOrigin = DiagnosticsScanOrigin.USER_INITIATED,
                    exposeProgress = false,
                    registerActiveBridge = false,
                )

            assertEquals(DiagnosticsScanLaunchOrigin.USER_INITIATED.storageValue, prepared.initialSession.launchOrigin)
            assertNull(prepared.initialSession.triggerType)
            assertNull(prepared.initialSession.triggerClassification)
            assertNull(prepared.initialSession.triggerOccurredAt)
            assertEquals(listOf(true), networkMetadataProvider.publicIpRequests)
            assertNull(prepared.initialSession.triggerPreviousFingerprintHash)
            assertNull(prepared.initialSession.triggerCurrentFingerprintHash)
        }

    @Test
    fun `prepare scan includes validated diagnostics tls keylog path when debug export is enabled`() =
        runTest {
            val context = TestContext()
            val keylogPath = File(context.filesDir, "keylogs/tls.keys")
            val settings =
                defaultDiagnosticsAppSettings()
                    .toBuilder()
                    .setDetectionCheckDebugModeEnabled(true)
                    .setDetectionCheckPrivacyModeEnabled(false)
                    .setDetectionDiagnosticTlsKeylogPath(keylogPath.path)
                    .build()

            val request = prepareStrategyProbeRequest(settings = settings, testContext = context)

            assertEquals(keylogPath.canonicalPath, request.diagnosticTlsKeylogPath)
        }

    @Test
    fun `prepare scan omits diagnostics tls keylog path while privacy mode is enabled`() =
        runTest {
            val context = TestContext()
            val keylogPath = File(context.filesDir, "keylogs/tls.keys")
            val settings =
                defaultDiagnosticsAppSettings()
                    .toBuilder()
                    .setDetectionCheckDebugModeEnabled(true)
                    .setDetectionCheckPrivacyModeEnabled(true)
                    .setDetectionDiagnosticTlsKeylogPath(keylogPath.path)
                    .build()

            val request = prepareStrategyProbeRequest(settings = settings, testContext = context)

            assertNull(request.diagnosticTlsKeylogPath)
        }

    @Suppress("LongMethod")
    @Test
    fun `prepare reprobe prefers explicit dns path override over collected preference`() =
        runTest {
            val settings =
                defaultDiagnosticsAppSettings()
                    .toBuilder()
                    .setDnsMode(DnsModePlainUdp)
                    .setDnsProviderId(DnsProviderCustom)
                    .setDnsIp("9.9.9.9")
                    .build()
            val collectedPreference =
                EncryptedDnsPathCandidate(
                    resolverId = DnsProviderCloudflare,
                    resolverLabel = "Cloudflare",
                    protocol = EncryptedDnsProtocolDoh,
                    host = "cloudflare-dns.com",
                    port = 443,
                    tlsServerName = "cloudflare-dns.com",
                    bootstrapIps = listOf("1.1.1.1", "1.0.0.1"),
                    dohUrl = "https://cloudflare-dns.com/dns-query",
                )
            val overridePath =
                EncryptedDnsPathCandidate(
                    resolverId = DnsProviderGoogle,
                    resolverLabel = "Google Public DNS",
                    protocol = EncryptedDnsProtocolDot,
                    host = "dns.google",
                    port = 853,
                    tlsServerName = "dns.google",
                    bootstrapIps = listOf("8.8.8.8", "8.8.4.4"),
                )
            val intent = strategyProbeIntent(settings = settings, baseProxyConfigJson = null)
            val context = strategyProbeContext(settings = settings, preferredDnsPath = collectedPreference)
            val testContext = TestContext()
            val factory =
                DiagnosticsScanRequestFactory(
                    networkEpochProvider = FakeDiagnosticsNetworkEpochProvider(),
                    networkFingerprintProvider = FakeNetworkFingerprintProvider(),
                    context = testContext,
                    networkMetadataProvider = FakeNetworkMetadataProvider(),
                    intentResolver =
                        object : DiagnosticsIntentResolver {
                            override suspend fun resolve(
                                profileId: String,
                                pathMode: ScanPathMode,
                            ): DiagnosticsIntent = intent
                        },
                    scanContextCollector =
                        object : ScanContextCollector {
                            override suspend fun collect(intent: DiagnosticsIntent): ScanContext = context
                        },
                    diagnosticsPlanner = DefaultDiagnosticsPlanner(),
                    engineRequestEncoder = DefaultEngineRequestEncoder(),
                    activeProbeSafetyPolicy = ActiveProbeSafetyPolicy(),
                    targetOptimizer = DiagnosticsTargetOptimizer(),
                    json = json,
                )
            val original =
                factory.prepareScan(
                    profile =
                        DiagnosticProfileEntity(
                            id = "strategy-probe",
                            name = "Strategy probe",
                            source = "test",
                            version = 1,
                            requestJson =
                                diagnosticsProfileRequestJson(
                                    json = json,
                                    profileId = "strategy-probe",
                                    displayName = "Strategy probe",
                                    kind = ScanKind.STRATEGY_PROBE,
                                    family = DiagnosticProfileFamily.AUTOMATIC_PROBING,
                                    targets =
                                        DiagnosticsProfileTargets(
                                            strategyProbe = StrategyProbeRequest(suiteId = "quick_v1"),
                                        ),
                                    allowBackground = true,
                                ),
                            updatedAt = 1L,
                        ),
                    settings = settings,
                    pathMode = ScanPathMode.RAW_PATH,
                    scanOrigin = DiagnosticsScanOrigin.USER_INITIATED,
                    exposeProgress = false,
                    registerActiveBridge = false,
                )

            val reprobe = factory.prepareReprobe(original, preferredDnsPathOverride = overridePath)
            val request = json.decodeFromString(EngineScanRequestWire.serializer(), reprobe.requestJson)
            val runtimeDns = decodeRuntimeDns(request)

            assertEquals(overridePath, reprobe.preferredDnsPath)
            assertEquals(overridePath.resolverId, runtimeDns.resolverId)
            assertEquals(overridePath.protocol, runtimeDns.protocol)
            assertEquals(overridePath.host, runtimeDns.host)
            assertEquals(overridePath.port, runtimeDns.port)
            val reprobePreferences =
                requireNotNull(
                    decodeRipDpiProxyUiPreferences(requireNotNull(request.strategyProbe?.baseProxyConfigJson)),
                )
            assertEquals(
                File(testContext.filesDir, "protect_path").absolutePath,
                reprobePreferences.runtimeContext?.protectPath,
            )
        }

    private suspend fun prepareStrategyProbeRequest(
        settings: com.poyka.ripdpi.proto.AppSettings,
        preferredDnsPath: EncryptedDnsPathCandidate? = null,
        baseProxyConfigJson: String? = null,
        profileId: String = "strategy-probe",
        family: DiagnosticProfileFamily = DiagnosticProfileFamily.AUTOMATIC_PROBING,
        suiteId: String = "quick_v1",
        domainTargets: List<DomainTarget> = listOf(DomainTarget(host = "example.org")),
        quicTargets: List<QuicTarget> = listOf(QuicTarget(host = "example.org")),
        strategyProbeTargetCohorts: List<StrategyProbeTargetCohortSpec> = emptyList(),
        scanOrigin: DiagnosticsScanOrigin = DiagnosticsScanOrigin.USER_INITIATED,
        testContext: TestContext = TestContext(),
    ): EngineScanRequestWire {
        val intent =
            strategyProbeIntent(
                settings = settings,
                baseProxyConfigJson = baseProxyConfigJson,
                profileId = profileId,
                family = family,
                suiteId = suiteId,
                domainTargets = domainTargets,
                quicTargets = quicTargets,
                strategyProbeTargetCohorts = strategyProbeTargetCohorts,
            )
        val context = strategyProbeContext(settings = settings, preferredDnsPath = preferredDnsPath)
        val factory =
            DiagnosticsScanRequestFactory(
                networkEpochProvider = FakeDiagnosticsNetworkEpochProvider(),
                networkFingerprintProvider = FakeNetworkFingerprintProvider(),
                context = testContext,
                networkMetadataProvider = FakeNetworkMetadataProvider(),
                intentResolver =
                    object : DiagnosticsIntentResolver {
                        override suspend fun resolve(
                            profileId: String,
                            pathMode: ScanPathMode,
                        ): DiagnosticsIntent = intent
                    },
                scanContextCollector =
                    object : ScanContextCollector {
                        override suspend fun collect(intent: DiagnosticsIntent): ScanContext = context
                    },
                diagnosticsPlanner = DefaultDiagnosticsPlanner(),
                engineRequestEncoder = DefaultEngineRequestEncoder(),
                activeProbeSafetyPolicy = ActiveProbeSafetyPolicy(),
                targetOptimizer = DiagnosticsTargetOptimizer(),
                json = json,
            )

        val prepared =
            factory.prepareScan(
                profile =
                    DiagnosticProfileEntity(
                        id = "strategy-probe",
                        name = "Strategy probe",
                        source = "test",
                        version = 1,
                        requestJson =
                            diagnosticsProfileRequestJson(
                                json = json,
                                profileId = "strategy-probe",
                                displayName = "Strategy probe",
                                kind = ScanKind.STRATEGY_PROBE,
                                family = DiagnosticProfileFamily.AUTOMATIC_PROBING,
                                targets =
                                    DiagnosticsProfileTargets(
                                        strategyProbe = StrategyProbeRequest(suiteId = suiteId),
                                    ),
                                allowBackground = true,
                            ),
                        updatedAt = 1L,
                    ),
                settings = settings,
                pathMode = ScanPathMode.RAW_PATH,
                scanOrigin = scanOrigin,
                exposeProgress = false,
                registerActiveBridge = false,
            )

        lastPreparedScan = prepared
        return json.decodeFromString(EngineScanRequestWire.serializer(), prepared.requestJson)
    }

    private var lastPreparedScan: PreparedDiagnosticsScan? = null

    private fun decodeRuntimeDns(request: EngineScanRequestWire) =
        requireNotNull(
            requireNotNull(
                decodeRipDpiProxyUiPreferences(requireNotNull(request.strategyProbe?.baseProxyConfigJson)),
            ).runtimeContext?.encryptedDns,
        )
}
