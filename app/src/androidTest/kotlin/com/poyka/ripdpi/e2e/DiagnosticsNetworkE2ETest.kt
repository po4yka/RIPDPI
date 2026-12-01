package com.poyka.ripdpi.e2e

import android.Manifest
import android.content.Context
import android.content.Intent
import androidx.datastore.core.DataStoreFactory
import androidx.test.core.app.ApplicationProvider
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.rule.GrantPermissionRule
import com.poyka.ripdpi.data.AppSettingsRepository
import com.poyka.ripdpi.data.AppSettingsSerializer
import com.poyka.ripdpi.data.ServiceStateStore
import com.poyka.ripdpi.data.diagnostics.schema.scan.DiagnosticProfileEntity
import com.poyka.ripdpi.data.diagnostics.store.DiagnosticsProfileCatalog
import com.poyka.ripdpi.data.diagnostics.store.DiagnosticsScanRecordStore
import com.poyka.ripdpi.data.dns.ResolverOverrideStore
import com.poyka.ripdpi.data.status.AppStatus
import com.poyka.ripdpi.data.status.Mode
import com.poyka.ripdpi.data.strategy.setRawStrategyChainDsl
import com.poyka.ripdpi.diagnostics.DiagnosticsBootstrapper
import com.poyka.ripdpi.diagnostics.DiagnosticsDetailLoader
import com.poyka.ripdpi.diagnostics.DiagnosticsResolverActions
import com.poyka.ripdpi.diagnostics.DiagnosticsScanController
import com.poyka.ripdpi.diagnostics.DiagnosticsScanTargetOverrides
import com.poyka.ripdpi.diagnostics.contract.engine.EngineScanReportWire
import com.poyka.ripdpi.diagnostics.contract.profile.ProbePersistencePolicyWire
import com.poyka.ripdpi.diagnostics.contract.profile.ProfileExecutionPolicyWire
import com.poyka.ripdpi.diagnostics.contract.profile.ProfileSpecWire
import com.poyka.ripdpi.diagnostics.evidence.transfer.Http3TransferComparisonProfileId
import com.poyka.ripdpi.diagnostics.evidence.transfer.TransferVolumeComparisonInput
import com.poyka.ripdpi.diagnostics.evidence.transfer.TransferVolumeComparisonProfileId
import com.poyka.ripdpi.diagnostics.evidence.transfer.VerifiedDownloadInput
import com.poyka.ripdpi.diagnostics.evidence.transfer.VerifiedTransferComparisonInput
import com.poyka.ripdpi.diagnostics.model.DiagnosticProfileFamily
import com.poyka.ripdpi.diagnostics.model.DnsTarget
import com.poyka.ripdpi.diagnostics.model.DomainTarget
import com.poyka.ripdpi.diagnostics.model.ProbeResult
import com.poyka.ripdpi.diagnostics.model.ScanKind
import com.poyka.ripdpi.diagnostics.model.ScanPathMode
import com.poyka.ripdpi.diagnostics.model.StrategyProbeRequest
import com.poyka.ripdpi.diagnostics.model.TcpTarget
import com.poyka.ripdpi.diagnostics.model.probe.parseTransferEvidence
import com.poyka.ripdpi.diagnostics.model.scan.DiagnosticsManualScanStartResult
import com.poyka.ripdpi.diagnostics.model.strategy.StrategyActivePathAuthority
import com.poyka.ripdpi.diagnostics.model.strategy.StrategyExecutionDisposition
import com.poyka.ripdpi.diagnostics.model.strategy.StrategyExecutionFamily
import com.poyka.ripdpi.diagnostics.model.strategy.StrategyExecutionTransport
import com.poyka.ripdpi.diagnostics.model.strategy.StrategyOffsetMarkerBase
import com.poyka.ripdpi.diagnostics.model.strategy.StrategyProbeObservationRole
import com.poyka.ripdpi.diagnostics.model.strategy.StrategyProbeResponseStage
import com.poyka.ripdpi.service.lifecycle.controller.ServiceController
import com.poyka.ripdpi.service.lifecycle.controller.ServiceStartResult
import com.poyka.ripdpi.services.RipDpiProxyService
import com.poyka.ripdpi.services.RipDpiVpnService
import dagger.hilt.android.testing.HiltAndroidRule
import dagger.hilt.android.testing.HiltAndroidTest
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import javax.inject.Inject

private const val FixtureDnsTimeoutFaultDelayMs = 2_500L
private const val VerifiedHttpsFixtureTrustArg = "ripdpi.verifiedHttpsFixtureTrust"
private const val ShortFixtureSha256 = "2689367b205c16ce32ed4200942b8b8b1e262dfc70d9bc9fbc77c49699a4f1df"
private const val LongFixtureSha256 = "73834addcec75fafd7d73717ca1614a1324652ffa70b4b6c44fa359ae5a69dab"

@HiltAndroidTest
class DiagnosticsNetworkE2ETest {
    @get:Rule(order = 0)
    val e2eFixtureRule = E2eFixtureRule()

    @get:Rule(order = 1)
    val hiltRule = HiltAndroidRule(this)

    @get:Rule(order = 2)
    val notificationPermissionRule: GrantPermissionRule =
        GrantPermissionRule.grant(Manifest.permission.POST_NOTIFICATIONS)

    @Inject
    lateinit var serviceController: ServiceController

    @Inject
    lateinit var appSettingsRepository: AppSettingsRepository

    @Inject
    lateinit var diagnosticsBootstrapper: DiagnosticsBootstrapper

    @Inject
    lateinit var diagnosticsScanController: DiagnosticsScanController

    @Inject
    lateinit var diagnosticsDetailLoader: DiagnosticsDetailLoader

    @Inject
    lateinit var diagnosticsResolverActions: DiagnosticsResolverActions

    @Inject
    lateinit var profileCatalog: DiagnosticsProfileCatalog

    @Inject
    lateinit var scanRecordStore: DiagnosticsScanRecordStore

    @Inject
    lateinit var serviceStateStore: ServiceStateStore

    @Inject
    lateinit var resolverOverrideStore: ResolverOverrideStore

    private val appContext: Context
        get() = ApplicationProvider.getApplicationContext()

    private val json = Json { ignoreUnknownKeys = true }
    private var hiltInjected = false
    private val startedServices = mutableSetOf<Class<*>>()
    private lateinit var fixtureClient: LocalFixtureClient
    private lateinit var fixture: FixtureManifestDto

    @Before
    fun setUp() {
        assumeE2eFixtureConfigured()
        hiltRule.inject()
        hiltInjected = true
        runBlocking {
            stopService(RipDpiProxyService::class.java)
            stopService(RipDpiVpnService::class.java)
        }
        val environment = prepareE2eEnvironment(appContext)
        fixtureClient = environment.fixtureClient
        fixture = environment.fixture
        runBlocking {
            diagnosticsBootstrapper.initialize()
            seedLocalProfile()
        }
    }

    @After
    fun tearDown() {
        if (hiltInjected) {
            runBlocking {
                stopService(RipDpiProxyService::class.java)
                stopService(RipDpiVpnService::class.java)
            }
        }
        if (this::fixtureClient.isInitialized) {
            fixtureClient.resetEvents()
            fixtureClient.resetFaults()
        }
    }

    @Test
    fun rawPathScanPersistsLocalOnlyResults() {
        val sessionId = runBlocking { startScanSessionId(ScanPathMode.RAW_PATH) }
        val detail = awaitCompletedSession(sessionId)

        assertEquals("completed", detail.session.status)
        assertTrue(detail.results.any { it.probeType == "domain_reachability" && it.outcome == "http_ok" })
        assertTrue(
            detail.results.any { result ->
                result.probeType == "dns_integrity" && result.outcome in rawPathDnsSuccessOutcomes()
            },
        )
        assertTrue(
            detail.results.any { result ->
                result.probeType == "tcp_fat_header" &&
                    result.outcome == "inconclusive" &&
                    result.details.any { it.key == "lastError" && it.value == "peer_closed_before_series_end" } &&
                    result.details.any { it.key == "responsesSeen" && it.value == "1" }
            },
        )
        assertTrue(detail.snapshots.isNotEmpty())
        assertTrue(detail.events.isNotEmpty())
    }

    @Test
    fun manualRawHttp3ComparisonPersistsBodyDivergence() {
        assumeTrue(
            "Requires the instrumented build with the fixture HTTPS certificate",
            InstrumentationRegistry.getArguments().getString(VerifiedHttpsFixtureTrustArg) == "true",
        )
        val port = requireNotNull(fixture.verifiedHttpsPort) { "Fixture did not publish its verified HTTPS port" }
        val input =
            VerifiedTransferComparisonInput(
                url = "https://${fixture.fixtureDomain}:$port/verified-short",
                connectIp = fixture.androidHost,
                expectedBodyBytes = "2",
                sha256 = ShortFixtureSha256,
            )
        val sessionId =
            runBlocking {
                startScanSessionId(
                    pathMode = ScanPathMode.RAW_PATH,
                    selectedProfileId = Http3TransferComparisonProfileId,
                    targetOverrides = DiagnosticsScanTargetOverrides(http3Comparison = input),
                )
            }

        val history = awaitCompletedSession(sessionId)
        assertEquals(Http3TransferComparisonProfileId, history.session.profileId)
        assertEquals(ScanPathMode.RAW_PATH.name, history.session.pathMode)
        val comparisons = history.results.filter { it.probeType == "throughput_window" }
        assertEquals(diagnosticOutcomes(history), 1, comparisons.size)
        val comparison = comparisons.single()
        assertEquals(diagnosticOutcomes(history), "http3_transfer_comparison_recorded", comparison.outcome)
        val expectedDetails =
            mapOf(
                "tcpOutcome" to "verified",
                "tcpStage" to "complete",
                "tcpBytes" to "2",
                "http3Outcome" to "body_timeout",
                "http3Stage" to "body",
                "http3Bytes" to "1",
                "differenceStage" to "body",
            )
        for ((key, expected) in expectedDetails) {
            val actual = comparison.details.singleOrNull { it.key == key }?.value
            assertEquals("Persisted HTTP/3 comparison detail $key", expected, actual)
        }
    }

    @Test
    fun manualRawVolumeComparisonPersistsVerifiedShortAndStalledLongTransfers() {
        assumeTrue(
            "Requires the instrumented build with the fixture HTTPS certificate",
            InstrumentationRegistry.getArguments().getString(VerifiedHttpsFixtureTrustArg) == "true",
        )
        val port = requireNotNull(fixture.verifiedHttpsPort) { "Fixture did not publish its verified HTTPS port" }
        val origin = "https://${fixture.fixtureDomain}:$port"
        val input =
            TransferVolumeComparisonInput(
                connectIp = fixture.androidHost,
                short = VerifiedDownloadInput("$origin/verified-short", "2", ShortFixtureSha256),
                long = VerifiedDownloadInput("$origin/verified-long", "6", LongFixtureSha256),
            )
        val sessionId =
            runBlocking {
                startScanSessionId(
                    pathMode = ScanPathMode.RAW_PATH,
                    selectedProfileId = TransferVolumeComparisonProfileId,
                    targetOverrides = DiagnosticsScanTargetOverrides(volumeComparison = input),
                )
            }

        val history = awaitCompletedSession(sessionId)
        assertEquals(TransferVolumeComparisonProfileId, history.session.profileId)
        assertEquals(ScanPathMode.RAW_PATH.name, history.session.pathMode)
        val transfers = history.results.filter { it.probeType == "throughput_window" }
        assertEquals(diagnosticOutcomes(history), 2, transfers.size)
        val byLeg = transfers.associateBy { result -> result.details.single { it.key == "transferVolumeLeg" }.value }
        val short = byLeg.getValue("short")
        val long = byLeg.getValue("long")
        assertEquals(diagnosticOutcomes(history), "verified_download_complete", short.outcome)
        assertEquals(diagnosticOutcomes(history), "verified_download_timeout", long.outcome)
        assertPersistedTransfer(short, expectedBytes = 2, receivedBytes = 2, reason = "content_length_complete")
        assertPersistedTransfer(long, expectedBytes = 6, receivedBytes = 3, reason = "idle_timeout")
    }

    private fun assertPersistedTransfer(
        result: ProbeResult,
        expectedBytes: Long,
        receivedBytes: Long,
        reason: String,
    ) {
        val run =
            requireNotNull(parseTransferEvidence(result.details)?.runs?.singleOrNull()) {
                "Missing persisted transfer measurement for ${result.target}"
            }
        assertEquals(expectedBytes, run.expectedBodyByteCount)
        assertEquals(receivedBytes, run.receivedBodyByteCount)
        assertEquals(reason, run.terminationReason)
        val first =
            requireNotNull(run.firstBodyByteMs) { "Missing persisted first body byte time for ${result.target}" }
        val last =
            requireNotNull(run.lastBodyProgressMs) { "Missing persisted last body progress time for ${result.target}" }
        assertTrue(
            "Invalid persisted body timings for ${result.target}: $first, $last, ${run.elapsedMs}",
            last in first..run.elapsedMs,
        )
    }

    @Test
    fun rawPathScanStopsAndResumesProxyService() {
        val listenPort = reserveLoopbackPort()
        runBlocking {
            appSettingsRepository.update {
                proxyIp = "127.0.0.1"
                proxyPort = listenPort
                diagnosticsAutoResumeAfterRawScan = true
            }
        }

        startService(RipDpiProxyService::class.java)
        awaitServiceStatus(serviceStateStore, AppStatus.Running, Mode.Proxy, fixtureClient)

        val sessionId = runBlocking { startScanSessionId(ScanPathMode.RAW_PATH) }
        awaitCompletedSession(sessionId)
        awaitServiceStatus(serviceStateStore, AppStatus.Running, Mode.Proxy, fixtureClient)
    }

    @Test
    fun inPathScanSucceedsWhileProxyServiceIsRunning() {
        val listenPort = reserveLoopbackPort()
        runBlocking {
            appSettingsRepository.update {
                proxyIp = "127.0.0.1"
                proxyPort = listenPort
            }
        }

        startService(RipDpiProxyService::class.java)
        awaitServiceStatus(serviceStateStore, AppStatus.Running, Mode.Proxy, fixtureClient)

        val sessionId = runBlocking { startScanSessionId(ScanPathMode.IN_PATH) }
        val detail = awaitCompletedSession(sessionId)

        assertTrue(
            detail.results.any { result ->
                result.probeType == "dns_integrity" && result.outcome in inPathDnsSuccessOutcomes()
            },
        )
        assertTrue(detail.results.any { it.outcome == "http_ok" })
        awaitServiceStatus(serviceStateStore, AppStatus.Running, Mode.Proxy, fixtureClient)
    }

    @Test
    fun inPathScanUsesAuthenticatedOwnedRouteWhileVpnServiceIsRunning() {
        ensureVpnConsentGranted(appContext)

        val listenPort = reserveLoopbackPort()
        runBlocking {
            appSettingsRepository.update {
                proxyIp = "127.0.0.1"
                proxyPort = listenPort
            }
        }

        startService(RipDpiVpnService::class.java)
        awaitServiceStatus(serviceStateStore, AppStatus.Running, Mode.VPN, fixtureClient)

        val sessionId = runBlocking { startScanSessionId(ScanPathMode.IN_PATH) }
        val detail = awaitCompletedSession(sessionId)

        assertEquals("completed", detail.session.status)
        assertTrue(
            diagnosticOutcomes(detail),
            detail.results.any { result -> result.probeType == "dns_integrity" },
        )
        assertTrue(detail.results.any { it.outcome == "http_ok" })
        awaitServiceStatus(serviceStateStore, AppStatus.Running, Mode.VPN, fixtureClient)
    }

    @Test
    fun inPathStrategyScanDeliversExactSplitReceiptAndOwnedRouteAuthority() {
        ensureVpnConsentGranted(appContext)
        runBlocking {
            seedStrategyEvidenceProfile()
            appSettingsRepository.update {
                diagnosticsActiveProfileId = "local-strategy-evidence"
                proxyIp = "127.0.0.1"
                proxyPort = reserveLoopbackPort()
                desyncHttp = true
                desyncHttps = true
                setRawStrategyChainDsl("[tcp]\nsplit host+1")
            }
        }

        startService(RipDpiVpnService::class.java)
        awaitServiceStatus(serviceStateStore, AppStatus.Running, Mode.VPN, fixtureClient)

        val sessionId = runBlocking { startScanSessionId(ScanPathMode.IN_PATH) }
        awaitCompletedSession(sessionId)
        val persisted =
            json.decodeFromString(
                EngineScanReportWire.serializer(),
                runBlocking { scanRecordStore.getScanSession(sessionId)?.reportJson }.orEmpty(),
            )
        val strategy = requireNotNull(persisted.strategyProbeReport)
        val baseline = strategy.tcpCandidates.single { it.id == "baseline_current" }
        val receipts = baseline.executionAttempts.flatMap { it.receipts }

        assertEquals(9, persisted.schemaVersion)
        val activePath = requireNotNull(strategy.activePathObservation)
        assertEquals(StrategyProbeObservationRole.ACTIVE_SERVICE_IN_PATH, activePath.role)
        assertEquals(StrategyActivePathAuthority.OWNED_ROUTE_LEASE_AT_SCAN, activePath.activePathAuthority)
        assertTrue(activePath.attemptedTargets > 0)
        assertTrue(activePath.responseStage != StrategyProbeResponseStage.UNAVAILABLE)
        assertTrue(baseline.executionEvidenceComplete)
        assertTrue(baseline.executionAttempts.isNotEmpty())
        assertTrue(
            baseline.executionAttempts.any { it.responseStage == StrategyProbeResponseStage.RESPONSE_OBSERVED },
        )
        assertTrue(receipts.isNotEmpty())
        assertTrue(
            receipts.all { receipt ->
                receipt.transport == StrategyExecutionTransport.TCP &&
                    receipt.disposition == StrategyExecutionDisposition.APPLIED &&
                    receipt.configuredFamily == StrategyExecutionFamily.SPLIT &&
                    receipt.effectiveFamily == StrategyExecutionFamily.SPLIT &&
                    receipt.markerBase == StrategyOffsetMarkerBase.HOST &&
                    receipt.markerDelta == 1 &&
                    receipt.realWritesCommitted >= 2 &&
                    receipt.completedAwaits >= 1
            },
        )
        awaitServiceStatus(serviceStateStore, AppStatus.Running, Mode.VPN, fixtureClient)
    }

    @Test
    fun rawPathScanCapturesLocalDnsTimeoutFault() {
        fixtureClient.setFault(
            FixtureFaultSpecDto(
                target = FixtureFaultTargetDto.DNS_HTTP,
                outcome = FixtureFaultOutcomeDto.DNS_TIMEOUT,
                scope = FixtureFaultScopeDto.PERSISTENT,
                delayMs = FixtureDnsTimeoutFaultDelayMs,
            ),
        )

        val sessionId = runBlocking { startScanSessionId(ScanPathMode.RAW_PATH) }
        val detail = awaitCompletedSession(sessionId)

        assertTrue(
            diagnosticOutcomes(detail),
            detail.results.any { result ->
                result.probeType == "dns_integrity" && result.outcome in rawPathDnsFaultOutcomes()
            },
        )
        assertTrue(detail.events.isNotEmpty())
    }

    @Test
    fun inPathScanCapturesFaultedTargetsWhileProxyServiceStaysRunning() {
        val listenPort = reserveLoopbackPort()
        runBlocking {
            appSettingsRepository.update {
                proxyIp = "127.0.0.1"
                proxyPort = listenPort
            }
        }

        startService(RipDpiProxyService::class.java)
        awaitServiceStatus(AppStatus.Running, Mode.Proxy)
        fixtureClient.setFault(
            FixtureFaultSpecDto(
                target = FixtureFaultTargetDto.DNS_HTTP,
                outcome = FixtureFaultOutcomeDto.DNS_TIMEOUT,
                scope = FixtureFaultScopeDto.PERSISTENT,
                delayMs = FixtureDnsTimeoutFaultDelayMs,
            ),
        )

        val sessionId = runBlocking { startScanSessionId(ScanPathMode.IN_PATH) }
        val detail = awaitCompletedSession(sessionId)

        assertTrue(
            diagnosticOutcomes(detail),
            detail.results.any { result ->
                result.probeType == "dns_integrity" && result.outcome in inPathDnsFaultOutcomes()
            },
        )
        awaitServiceStatus(AppStatus.Running, Mode.Proxy)
    }

    @Test
    fun rawPathVpnScanAppliesTemporaryResolverOverrideFromConnectivityRecommendation() {
        ensureVpnConsentGranted(appContext)
        runBlocking {
            appSettingsRepository.update {
                diagnosticsActiveProfileId = "resolver-recommendation"
                diagnosticsAutoResumeAfterRawScan = true
                proxyIp = "127.0.0.1"
                proxyPort = reserveLoopbackPort()
                dnsMode = "plain_udp"
                dnsIp = "9.9.9.9"
            }
            seedResolverRecommendationProfile()
        }
        fixtureClient.setFault(
            FixtureFaultSpecDto(
                target = FixtureFaultTargetDto.DNS_UDP,
                outcome = FixtureFaultOutcomeDto.DNS_TIMEOUT,
                scope = FixtureFaultScopeDto.PERSISTENT,
            ),
        )

        startService(RipDpiVpnService::class.java)
        awaitServiceStatus(AppStatus.Running, Mode.VPN)

        val sessionId = runBlocking { startScanSessionId(ScanPathMode.RAW_PATH) }
        val detail = awaitCompletedSession(sessionId)
        val persisted =
            json.decodeFromString(
                EngineScanReportWire.serializer(),
                runBlocking { scanRecordStore.getScanSession(sessionId)?.reportJson }.orEmpty(),
            )

        assertTrue(
            diagnosticOutcomes(detail),
            detail.results.any { it.probeType == "dns_integrity" && it.outcome in resolverRecommendationDnsOutcomes() },
        )
        assertEquals("cloudflare", persisted.resolverRecommendation?.selectedResolverId)
        assertTrue(persisted.resolverRecommendation?.appliedTemporarily == true)
        assertEquals("cloudflare", resolverOverrideStore.override.value?.resolverId)

        awaitUntil(timeoutMs = 20_000, pollMs = 250) {
            val tunnelTelemetry = serviceStateStore.telemetry.value.tunnelTelemetry
            tunnelTelemetry.resolverFallbackActive &&
                tunnelTelemetry.resolverId == "cloudflare" &&
                tunnelTelemetry.resolverProtocol == "doh"
        }
    }

    @Test
    fun saveResolverRecommendationPersistsEncryptedDnsToFreshDatastoreRead() {
        runBlocking {
            appSettingsRepository.update {
                diagnosticsActiveProfileId = "resolver-recommendation"
                dnsMode = "plain_udp"
                dnsIp = "9.9.9.9"
            }
            seedResolverRecommendationProfile()
        }
        fixtureClient.setFault(
            FixtureFaultSpecDto(
                target = FixtureFaultTargetDto.DNS_UDP,
                outcome = FixtureFaultOutcomeDto.DNS_TIMEOUT,
                scope = FixtureFaultScopeDto.PERSISTENT,
            ),
        )

        val sessionId = runBlocking { startScanSessionId(ScanPathMode.RAW_PATH) }
        awaitCompletedSession(sessionId)
        runBlocking {
            diagnosticsResolverActions.saveResolverRecommendation(sessionId)
        }

        val persisted = runBlocking { appSettingsRepository.snapshot() }
        assertEquals("encrypted", persisted.dnsMode)
        assertEquals("cloudflare", persisted.dnsProviderId)

        val scope = CoroutineScope(Dispatchers.IO)
        try {
            val freshStore =
                DataStoreFactory.create(
                    serializer = AppSettingsSerializer,
                    scope = scope,
                    produceFile = { appContext.filesDir.resolve("datastore/app_settings.pb") },
                )
            val reread = runBlocking { freshStore.data.first() }
            assertEquals("encrypted", reread.dnsMode)
            assertEquals("cloudflare", reread.dnsProviderId)
            assertEquals(fixture.androidHost, reread.encryptedDnsHost)
        } finally {
            scope.cancel()
        }
    }

    private suspend fun seedLocalProfile() {
        val listenPort = reserveLoopbackPort()
        val request =
            ProfileSpecWire(
                profileId = "local-e2e",
                displayName = "Local E2E",
                kind = ScanKind.CONNECTIVITY,
                family = DiagnosticProfileFamily.GENERAL,
                executionPolicy =
                    ProfileExecutionPolicyWire(
                        requiresRawPath = false,
                        probePersistencePolicy = ProbePersistencePolicyWire.MANUAL_ONLY,
                    ),
                domainTargets =
                    listOf(
                        DomainTarget(
                            host = fixture.fixtureDomain,
                            connectIp = fixture.androidHost,
                            httpsPort = 9,
                            httpPort = fixture.dnsHttpPort,
                            httpPath = "/",
                        ),
                    ),
                dnsTargets =
                    listOf(
                        DnsTarget(
                            domain = fixture.fixtureDomain,
                            udpServer = "${fixture.androidHost}:${fixture.dnsUdpPort}",
                            encryptedDohUrl = "http://${fixture.androidHost}:${fixture.dnsHttpPort}/dns-query",
                            encryptedBootstrapIps = listOf(fixture.androidHost),
                            expectedIps = listOf(fixture.dnsAnswerIpv4),
                        ),
                    ),
                tcpTargets =
                    listOf(
                        TcpTarget(
                            id = "fixture-fat",
                            provider = "fixture-http",
                            ip = fixture.androidHost,
                            port = fixture.dnsHttpPort,
                            hostHeader = fixture.fixtureDomain,
                            fatHeaderRequests = 2,
                        ),
                    ),
                whitelistSni = listOf(fixture.fixtureDomain),
            )

        profileCatalog.upsertProfile(
            DiagnosticProfileEntity(
                id = "local-e2e",
                name = "Local-only E2E profile",
                source = "androidTest",
                version = 1,
                requestJson = json.encodeToString(ProfileSpecWire.serializer(), request),
                updatedAt = System.currentTimeMillis(),
            ),
        )
        appSettingsRepository.update {
            diagnosticsActiveProfileId = "local-e2e"
            diagnosticsAutoResumeAfterRawScan = true
            proxyIp = "127.0.0.1"
            proxyPort = listenPort
        }
    }

    private suspend fun seedResolverRecommendationProfile() {
        val request =
            ProfileSpecWire(
                profileId = "resolver-recommendation",
                displayName = "Resolver Recommendation",
                kind = ScanKind.CONNECTIVITY,
                family = DiagnosticProfileFamily.GENERAL,
                executionPolicy =
                    ProfileExecutionPolicyWire(
                        requiresRawPath = false,
                        probePersistencePolicy = ProbePersistencePolicyWire.MANUAL_ONLY,
                    ),
                domainTargets =
                    listOf(
                        DomainTarget(
                            host = fixture.fixtureDomain,
                            connectIp = fixture.androidHost,
                            httpsPort = 9,
                            httpPort = fixture.dnsHttpPort,
                            httpPath = "/",
                        ),
                    ),
                dnsTargets =
                    listOf(
                        DnsTarget(
                            domain = fixture.fixtureDomain,
                            udpServer = "${fixture.androidHost}:${fixture.dnsUdpPort}",
                            encryptedResolverId = "cloudflare",
                            encryptedProtocol = "doh",
                            encryptedDohUrl = "http://${fixture.androidHost}:${fixture.dnsHttpPort}/dns-query",
                            encryptedBootstrapIps = listOf(fixture.androidHost),
                            expectedIps = listOf(fixture.dnsAnswerIpv4),
                        ),
                    ),
                tcpTargets =
                    listOf(
                        TcpTarget(
                            id = "fixture-fat",
                            provider = "fixture-http",
                            ip = fixture.androidHost,
                            port = fixture.dnsHttpPort,
                            hostHeader = fixture.fixtureDomain,
                            fatHeaderRequests = 2,
                        ),
                    ),
                whitelistSni = listOf(fixture.fixtureDomain),
            )

        profileCatalog.upsertProfile(
            DiagnosticProfileEntity(
                id = "resolver-recommendation",
                name = "Resolver recommendation profile",
                source = "androidTest",
                version = 1,
                requestJson = json.encodeToString(ProfileSpecWire.serializer(), request),
                updatedAt = System.currentTimeMillis(),
            ),
        )
    }

    private suspend fun seedStrategyEvidenceProfile() {
        val request =
            ProfileSpecWire(
                profileId = "local-strategy-evidence",
                displayName = "Local strategy evidence",
                kind = ScanKind.STRATEGY_PROBE,
                family = DiagnosticProfileFamily.GENERAL,
                executionPolicy =
                    ProfileExecutionPolicyWire(
                        requiresRawPath = false,
                        probePersistencePolicy = ProbePersistencePolicyWire.MANUAL_ONLY,
                    ),
                domainTargets =
                    listOf(
                        DomainTarget(
                            host = fixture.androidHost,
                            connectIp = fixture.androidHost,
                            httpsPort = 9,
                            httpPort = fixture.dnsHttpPort,
                            httpPath = "/",
                        ),
                    ),
                strategyProbe = StrategyProbeRequest(suiteId = "quick_v1", maxCandidates = 1),
            )
        profileCatalog.upsertProfile(
            DiagnosticProfileEntity(
                id = "local-strategy-evidence",
                name = "Local strategy evidence",
                source = "androidTest",
                version = 1,
                requestJson = json.encodeToString(ProfileSpecWire.serializer(), request),
                updatedAt = System.currentTimeMillis(),
            ),
        )
    }

    private fun awaitCompletedSession(sessionId: String): com.poyka.ripdpi.diagnostics.queries.DiagnosticSessionDetail {
        awaitUntil(
            timeoutMs = 45_000,
            pollMs = 100,
            failureMessage = {
                "Diagnostics session $sessionId did not complete in time.\n" +
                    serviceStateDebugSummary(serviceStateStore, fixtureClient)
            },
        ) {
            runBlocking {
                when (val session = scanRecordStore.getScanSession(sessionId)) {
                    null -> {
                        false
                    }

                    else -> {
                        when (session.status) {
                            "completed" -> {
                                true
                            }

                            "failed" -> {
                                throw AssertionError(
                                    "Diagnostics session failed before completion: ${session.summary}",
                                )
                            }

                            else -> {
                                false
                            }
                        }
                    }
                }
            }
        }
        return runBlocking { diagnosticsDetailLoader.loadSessionDetail(sessionId) }
    }

    private suspend fun startScanSessionId(
        pathMode: ScanPathMode,
        selectedProfileId: String? = null,
        targetOverrides: DiagnosticsScanTargetOverrides? = null,
    ): String =
        when (
            val result =
                diagnosticsScanController.startScan(
                    pathMode,
                    selectedProfileId,
                    targetOverrides = targetOverrides,
                )
        ) {
            is DiagnosticsManualScanStartResult.Started -> {
                result.sessionId
            }

            is DiagnosticsManualScanStartResult.RequiresHiddenProbeResolution -> {
                throw AssertionError("Unexpected hidden automatic probe conflict in test: $result")
            }
        }

    private fun rawPathDnsSuccessOutcomes(): Set<String> = setOf("dns_match", "udp_blocked")

    private fun inPathDnsSuccessOutcomes(): Set<String> = setOf("dns_match", "udp_skipped_or_blocked")

    private fun rawPathDnsFaultOutcomes(): Set<String> =
        setOf("encrypted_dns_blocked", "dns_unavailable", "dns_oracle_unavailable", "udp_blocked")

    private fun resolverRecommendationDnsOutcomes(): Set<String> = rawPathDnsFaultOutcomes() + "udp_timeout_transient"

    private fun inPathDnsFaultOutcomes(): Set<String> =
        setOf("encrypted_dns_blocked", "dns_unavailable", "dns_oracle_unavailable", "udp_skipped_or_blocked")

    private fun diagnosticOutcomes(detail: com.poyka.ripdpi.diagnostics.queries.DiagnosticSessionDetail): String =
        detail.results.joinToString(prefix = "Diagnostic outcomes: ") { result ->
            "${result.probeType}:${result.target}=${result.outcome}"
        }

    private fun startService(serviceClass: Class<*>) {
        startedServices += serviceClass
        val mode = if (serviceClass == RipDpiVpnService::class.java) Mode.VPN else Mode.Proxy
        assertTrue(runBlocking { serviceController.start(mode) } is ServiceStartResult.Accepted)
    }

    private fun stopService(serviceClass: Class<*>) {
        if (startedServices.remove(serviceClass)) {
            runBlocking { serviceController.stop() }
        } else {
            appContext.stopService(Intent(appContext, serviceClass))
        }
    }

    private fun awaitServiceStatus(
        status: AppStatus,
        mode: Mode,
    ) {
        awaitServiceStatus(serviceStateStore, status, mode, fixtureClient)
    }
}
