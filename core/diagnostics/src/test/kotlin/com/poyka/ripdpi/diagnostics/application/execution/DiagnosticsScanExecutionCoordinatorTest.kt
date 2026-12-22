package com.poyka.ripdpi.diagnostics.application.execution

import com.poyka.ripdpi.core.decodeRipDpiProxyUiPreferences
import com.poyka.ripdpi.data.DiagnosticsInPathRouteLease
import com.poyka.ripdpi.data.DiagnosticsProxyCredentials
import com.poyka.ripdpi.data.diagnostics.store.DefaultNetworkDnsPathPreferenceStore
import com.poyka.ripdpi.data.diagnostics.store.DefaultNetworkEdgePreferenceStore
import com.poyka.ripdpi.data.diagnostics.store.DefaultRememberedNetworkPolicyStore
import com.poyka.ripdpi.data.diagnostics.store.RawPathSettlementDurableStatePrefix
import com.poyka.ripdpi.data.dns.DnsModePlainUdp
import com.poyka.ripdpi.data.dns.DnsProviderCustom
import com.poyka.ripdpi.data.status.AppStatus
import com.poyka.ripdpi.data.status.Mode
import com.poyka.ripdpi.data.status.RawPathExecutionCancelledException
import com.poyka.ripdpi.data.status.RawPathExecutionOutcome
import com.poyka.ripdpi.data.status.RawPathExecutionResult
import com.poyka.ripdpi.diagnostics.application.DefaultDiagnosticsScanController
import com.poyka.ripdpi.diagnostics.application.DiagnosticsScanRequestFactory
import com.poyka.ripdpi.diagnostics.application.planning.ActiveProbeSafetyPolicy
import com.poyka.ripdpi.diagnostics.application.planning.DefaultDiagnosticsIntentResolver
import com.poyka.ripdpi.diagnostics.application.planning.DefaultDiagnosticsPlanner
import com.poyka.ripdpi.diagnostics.application.planning.DefaultEngineRequestEncoder
import com.poyka.ripdpi.diagnostics.application.planning.DefaultScanContextCollector
import com.poyka.ripdpi.diagnostics.application.planning.DiagnosticsTargetOptimizer
import com.poyka.ripdpi.diagnostics.contract.engine.EngineInPathRouteWire
import com.poyka.ripdpi.diagnostics.contract.engine.EngineProxyCredentialsWire
import com.poyka.ripdpi.diagnostics.contract.engine.EngineScanRequestWire
import com.poyka.ripdpi.diagnostics.contract.profile.seedStrategyProbeProfile
import com.poyka.ripdpi.diagnostics.domain.DiagnosticsIntent
import com.poyka.ripdpi.diagnostics.domain.DiagnosticsNetworkScope
import com.poyka.ripdpi.diagnostics.domain.DiagnosticsScanOrigin
import com.poyka.ripdpi.diagnostics.domain.ExecutionPolicy
import com.poyka.ripdpi.diagnostics.domain.PreparedDiagnosticsScan
import com.poyka.ripdpi.diagnostics.domain.ScanContext
import com.poyka.ripdpi.diagnostics.domain.ScanPlan
import com.poyka.ripdpi.diagnostics.domain.decodeEngineScanReportWire
import com.poyka.ripdpi.diagnostics.domain.toEngineScanReportWire
import com.poyka.ripdpi.diagnostics.domain.toScanReport
import com.poyka.ripdpi.diagnostics.evidence.context.FakeAppSettingsRepository
import com.poyka.ripdpi.diagnostics.evidence.context.FakeDiagnosticsContextProvider
import com.poyka.ripdpi.diagnostics.evidence.context.FakeDiagnosticsHistoryStores
import com.poyka.ripdpi.diagnostics.evidence.context.FakeDiagnosticsNetworkEpochProvider
import com.poyka.ripdpi.diagnostics.evidence.context.FakeDiagnosticsRuntimeCoordinator
import com.poyka.ripdpi.diagnostics.evidence.context.FakeNetworkDiagnosticsBridge
import com.poyka.ripdpi.diagnostics.evidence.context.FakeNetworkDiagnosticsBridgeFactory
import com.poyka.ripdpi.diagnostics.evidence.context.FakeNetworkFingerprintProvider
import com.poyka.ripdpi.diagnostics.evidence.context.FakeNetworkMetadataProvider
import com.poyka.ripdpi.diagnostics.evidence.context.FakeResolverOverrideStore
import com.poyka.ripdpi.diagnostics.evidence.context.FakeServerCapabilityStore
import com.poyka.ripdpi.diagnostics.evidence.context.FakeServiceStateStore
import com.poyka.ripdpi.diagnostics.evidence.context.MutableNetworkFingerprintProvider
import com.poyka.ripdpi.diagnostics.evidence.context.TestContext
import com.poyka.ripdpi.diagnostics.evidence.context.TestDiagnosticsHistoryClock
import com.poyka.ripdpi.diagnostics.evidence.context.completedRawPathExecutionResult
import com.poyka.ripdpi.diagnostics.evidence.context.defaultDiagnosticsAppSettings
import com.poyka.ripdpi.diagnostics.evidence.context.diagnosticsSession
import com.poyka.ripdpi.diagnostics.evidence.context.diagnosticsTestJson
import com.poyka.ripdpi.diagnostics.evidence.context.networkSnapshotModelForTest
import com.poyka.ripdpi.diagnostics.evidence.context.runSettledRawPathBlock
import com.poyka.ripdpi.diagnostics.export.testBridgeRetirementQueue
import com.poyka.ripdpi.diagnostics.finalization.DiagnosticsPostScanRecorder
import com.poyka.ripdpi.diagnostics.finalization.RawPathSettlementBarrier
import com.poyka.ripdpi.diagnostics.finalization.ScanEvidenceAuthority
import com.poyka.ripdpi.diagnostics.finalization.ScanFinalizationService
import com.poyka.ripdpi.diagnostics.finalization.ownedActiveObservationFixture
import com.poyka.ripdpi.diagnostics.finalization.productionEmitterForTests
import com.poyka.ripdpi.diagnostics.finalization.validRecommendedProxyConfigJson
import com.poyka.ripdpi.diagnostics.model.DiagnosticContextModel
import com.poyka.ripdpi.diagnostics.model.DiagnosticProfileFamily
import com.poyka.ripdpi.diagnostics.model.NativeSessionEvent
import com.poyka.ripdpi.diagnostics.model.NetworkSnapshotModel
import com.poyka.ripdpi.diagnostics.model.ProbeDetail
import com.poyka.ripdpi.diagnostics.model.ProbePersistencePolicy
import com.poyka.ripdpi.diagnostics.model.ProbeResult
import com.poyka.ripdpi.diagnostics.model.RawPathSettlementContextKind
import com.poyka.ripdpi.diagnostics.model.ResolverRecommendation
import com.poyka.ripdpi.diagnostics.model.ScanCompletionKind
import com.poyka.ripdpi.diagnostics.model.ScanKind
import com.poyka.ripdpi.diagnostics.model.ScanPathMode
import com.poyka.ripdpi.diagnostics.model.ScanProgress
import com.poyka.ripdpi.diagnostics.model.ScanReport
import com.poyka.ripdpi.diagnostics.model.StrategyProbeAuditAssessment
import com.poyka.ripdpi.diagnostics.model.StrategyProbeAuditConfidence
import com.poyka.ripdpi.diagnostics.model.StrategyProbeAuditConfidenceLevel
import com.poyka.ripdpi.diagnostics.model.StrategyProbeAuditCoverage
import com.poyka.ripdpi.diagnostics.model.StrategyProbeCompletionKind
import com.poyka.ripdpi.diagnostics.model.StrategyProbeRecommendation
import com.poyka.ripdpi.diagnostics.model.StrategyProbeReport
import com.poyka.ripdpi.diagnostics.model.StrategyProbeRequest
import com.poyka.ripdpi.diagnostics.model.scan.BackgroundAutomaticProbeCanceledToStartManualDiagnosticsSummary
import com.poyka.ripdpi.diagnostics.model.strategy.StrategyActivePathAuthority
import com.poyka.ripdpi.diagnostics.model.strategy.StrategyProbeCandidateSummary
import com.poyka.ripdpi.diagnostics.model.strategy.StrategyProbeDomainOutcome
import com.poyka.ripdpi.diagnostics.model.strategy.StrategyProbeRuntimeTerminalStatus
import com.poyka.ripdpi.diagnostics.model.strategy.createStoredApproachSnapshot
import com.poyka.ripdpi.diagnostics.presentation.DiagnosticsBoundaryMapper
import com.poyka.ripdpi.diagnostics.queries.DefaultDiagnosticsTimelineSource
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.builtins.ListSerializer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.UUID

@OptIn(ExperimentalCoroutinesApi::class)
class DiagnosticsScanPolicyFinalizationTest {
    private val json = diagnosticsTestJson()

    @Test
    fun `completed execution applies temporary override and remembers preferred path`() =
        runTest {
            val stores = FakeDiagnosticsHistoryStores()
            val clock = TestDiagnosticsHistoryClock()
            val timelineSource = timelineSource(stores, backgroundScope)
            val resolverOverrideStore = FakeResolverOverrideStore()
            val serviceStateStore = FakeServiceStateStore(initialStatus = AppStatus.Running to Mode.VPN)
            val networkFingerprintProvider = FakeNetworkFingerprintProvider()
            val preferredPathStore = DefaultNetworkDnsPathPreferenceStore(stores, clock)
            val fixtures =
                executionCoordinatorFixtures(
                    stores = stores,
                    timelineSource = timelineSource,
                    serviceStateStore = serviceStateStore,
                    resolverOverrideStore = resolverOverrideStore,
                    networkFingerprintProvider = networkFingerprintProvider,
                    preferredPathStore = preferredPathStore,
                    rememberedNetworkPolicyStore = DefaultRememberedNetworkPolicyStore(stores, clock),
                    json = json,
                )
            val prepared =
                preparedDiagnosticsScan(
                    sessionId = "session-1",
                    settings =
                        defaultDiagnosticsAppSettings()
                            .toBuilder()
                            .setDnsMode(DnsModePlainUdp)
                            .setDnsIp("8.8.8.8")
                            .build(),
                    exposeProgress = true,
                    networkFingerprint = networkFingerprintProvider.capture(),
                )
            seedPreparedScan(stores, prepared)
            fixtures.activeScanRegistry.rememberPreparedScan(prepared)
            val bridge = buildResolverRecommendationBridge(prepared.sessionId)
            fixtures.activeScanRegistry.registerBridge(bridge, prepared.sessionId, prepared.registerActiveBridge)
            val handle = BridgeSessionHandle(bridge, prepared.sessionId, prepared.registerActiveBridge)

            fixtures.coordinator.execute(prepared, handle, rawPathRunner = ::runSettledRawPathBlock)

            val session = requireNotNull(stores.getScanSession(prepared.sessionId))
            val preferredPath =
                stores.getNetworkDnsPathPreference(networkFingerprintProvider.capture().scopeKey())
            val persistedReport =
                diagnosticsTestJson()
                    .decodeEngineScanReportWire(requireNotNull(session.reportJson))
                    .toScanReport()

            assertEquals("completed", session.status)
            assertTrue(requireNotNull(persistedReport.resolverRecommendation).appliedTemporarily)
            assertEquals("cloudflare", resolverOverrideStore.override.value?.resolverId)
            assertNotNull(preferredPath)
            assertEquals(1, stores.storedProbeResults(prepared.sessionId).size)
            assertEquals(2, stores.snapshotsState.value.count { it.sessionId == prepared.sessionId })
            assertEquals(listOf(true), fixtures.networkMetadataProvider.publicIpRequests)
            assertEquals(3, stores.contextsState.value.count { it.sessionId == prepared.sessionId })
            assertTrue(stores.nativeEventsState.value.any { it.sessionId == prepared.sessionId })
            assertNull(timelineSource.activeScanProgress.value)
        }

    @Test
    fun `partial execution neither applies override nor remembers preferred path`() =
        runTest {
            val stores = FakeDiagnosticsHistoryStores()
            val clock = TestDiagnosticsHistoryClock()
            val timelineSource = timelineSource(stores, backgroundScope)
            val resolverOverrideStore = FakeResolverOverrideStore()
            val serviceStateStore = FakeServiceStateStore(initialStatus = AppStatus.Running to Mode.VPN)
            val networkFingerprintProvider = FakeNetworkFingerprintProvider()
            val fixtures =
                executionCoordinatorFixtures(
                    stores = stores,
                    timelineSource = timelineSource,
                    serviceStateStore = serviceStateStore,
                    resolverOverrideStore = resolverOverrideStore,
                    networkFingerprintProvider = networkFingerprintProvider,
                    preferredPathStore = DefaultNetworkDnsPathPreferenceStore(stores, clock),
                    rememberedNetworkPolicyStore = DefaultRememberedNetworkPolicyStore(stores, clock),
                    json = json,
                )
            val prepared =
                preparedDiagnosticsScan(
                    sessionId = "session-1",
                    settings =
                        defaultDiagnosticsAppSettings()
                            .toBuilder()
                            .setDnsMode(DnsModePlainUdp)
                            .setDnsIp("8.8.8.8")
                            .build(),
                    exposeProgress = true,
                    networkFingerprint = networkFingerprintProvider.capture(),
                )
            seedPreparedScan(stores, prepared)
            fixtures.activeScanRegistry.rememberPreparedScan(prepared)
            val bridge =
                buildResolverRecommendationBridge(
                    prepared.sessionId,
                    scanReportWithResolverRecommendation(prepared.sessionId)
                        .copy(completionKind = ScanCompletionKind.PARTIAL_RESULTS),
                )
            fixtures.activeScanRegistry.registerBridge(bridge, prepared.sessionId, prepared.registerActiveBridge)
            val handle = BridgeSessionHandle(bridge, prepared.sessionId, prepared.registerActiveBridge)

            fixtures.coordinator.execute(prepared, handle, rawPathRunner = ::runSettledRawPathBlock)

            assertNull(resolverOverrideStore.override.value)
            assertNull(stores.getNetworkDnsPathPreference(networkFingerprintProvider.capture().scopeKey()))
        }

    @Test
    fun `background probe does not change DNS of a runtime that started meanwhile`() =
        runTest {
            val stores = FakeDiagnosticsHistoryStores()
            val clock = TestDiagnosticsHistoryClock()
            val timelineSource = timelineSource(stores, backgroundScope)
            val resolverOverrideStore = FakeResolverOverrideStore()
            val serviceStateStore = FakeServiceStateStore(initialStatus = AppStatus.Running to Mode.VPN)
            val networkFingerprintProvider = FakeNetworkFingerprintProvider()
            val fixtures =
                executionCoordinatorFixtures(
                    stores = stores,
                    timelineSource = timelineSource,
                    serviceStateStore = serviceStateStore,
                    resolverOverrideStore = resolverOverrideStore,
                    networkFingerprintProvider = networkFingerprintProvider,
                    preferredPathStore = DefaultNetworkDnsPathPreferenceStore(stores, clock),
                    rememberedNetworkPolicyStore = DefaultRememberedNetworkPolicyStore(stores, clock),
                    json = json,
                )
            val prepared =
                preparedDiagnosticsScan(
                    sessionId = "session-1",
                    settings =
                        defaultDiagnosticsAppSettings()
                            .toBuilder()
                            .setDnsMode(DnsModePlainUdp)
                            .setDnsIp("8.8.8.8")
                            .build(),
                    exposeProgress = false,
                    scanOrigin = DiagnosticsScanOrigin.AUTOMATIC_BACKGROUND,
                    networkFingerprint = networkFingerprintProvider.capture(),
                )
            seedPreparedScan(stores, prepared)
            fixtures.activeScanRegistry.rememberPreparedScan(prepared)
            val bridge = buildResolverRecommendationBridge(prepared.sessionId)
            fixtures.activeScanRegistry.registerBridge(bridge, prepared.sessionId, prepared.registerActiveBridge)
            val handle = BridgeSessionHandle(bridge, prepared.sessionId, prepared.registerActiveBridge)

            fixtures.coordinator.execute(prepared, handle, rawPathRunner = ::runSettledRawPathBlock)

            assertNull(resolverOverrideStore.override.value)
            assertEquals("completed", requireNotNull(stores.getScanSession(prepared.sessionId)).status)
        }

    @Test
    fun `only a raw path scan records direct edge preferences`() =
        runTest {
            val stores = FakeDiagnosticsHistoryStores()
            val networkFingerprintProvider = FakeNetworkFingerprintProvider()
            val fingerprint = networkFingerprintProvider.capture()
            val edgeStore = DefaultNetworkEdgePreferenceStore(stores, TestDiagnosticsHistoryClock())
            val fixtures =
                executionCoordinatorFixtures(
                    stores = stores,
                    timelineSource = timelineSource(stores, backgroundScope),
                    serviceStateStore = FakeServiceStateStore(initialStatus = AppStatus.Running to Mode.VPN),
                    networkFingerprintProvider = networkFingerprintProvider,
                    networkEdgePreferenceStore = edgeStore,
                    json = json,
                )

            suspend fun finalizeEdgeScan(
                sessionId: String,
                pathMode: ScanPathMode,
            ) {
                val base =
                    preparedDiagnosticsScan(
                        sessionId,
                        defaultDiagnosticsAppSettings(),
                        networkFingerprint = fingerprint,
                    )
                val prepared =
                    base.copy(
                        pathMode = pathMode,
                        context = base.context.copy(pathMode = pathMode),
                        initialSession = base.initialSession.copy(pathMode = pathMode.name),
                    )
                seedPreparedScan(stores, prepared)
                val report =
                    ScanReport(
                        sessionId = sessionId,
                        profileId = prepared.initialSession.profileId,
                        pathMode = pathMode,
                        startedAt = 10L,
                        finishedAt = 20L,
                        summary = "edge probe",
                        results =
                            listOf(
                                ProbeResult(
                                    probeType = "strategy_https",
                                    target = "example.org",
                                    outcome = "tls_ok",
                                    details =
                                        listOf(
                                            ProbeDetail("connectedIp", "203.0.113.7"),
                                            ProbeDetail("targetHost", "example.org"),
                                        ),
                                ),
                            ),
                    )
                fixtures.finalizationService.finalize(prepared, json.encodeToString(report.toEngineScanReportWire()))
            }

            finalizeEdgeScan("in-path-edge", ScanPathMode.IN_PATH)
            assertTrue(edgeStore.getPreferredEdgesForRuntime(fingerprint.scopeKey()).isEmpty())

            finalizeEdgeScan("raw-path-edge", ScanPathMode.RAW_PATH)
            assertFalse(edgeStore.getPreferredEdgesForRuntime(fingerprint.scopeKey()).isEmpty())
        }

    @Test
    fun `post persistence failure keeps report but fails only after settlement receipt`() =
        runTest {
            val stores = FakeDiagnosticsHistoryStores()
            val clock = TestDiagnosticsHistoryClock()
            val timelineSource = timelineSource(stores, backgroundScope)
            val fixtures =
                executionCoordinatorFixtures(
                    stores = stores,
                    timelineSource = timelineSource,
                    serviceStateStore = FakeServiceStateStore(initialStatus = AppStatus.Running to Mode.VPN),
                    preferredPathStore = DefaultNetworkDnsPathPreferenceStore(stores, clock),
                    rememberedNetworkPolicyStore = DefaultRememberedNetworkPolicyStore(stores, clock),
                    json = json,
                )
            val prepared =
                preparedDiagnosticsScan(
                    sessionId = "session-post-persist-failure",
                    settings = defaultDiagnosticsAppSettings(),
                )
            seedPreparedScan(stores, prepared)
            stores.beforeUpsertSnapshot = { error("injected post-persistence failure") }
            fixtures.activeScanRegistry.rememberPreparedScan(prepared)
            val bridge = buildResolverRecommendationBridge(prepared.sessionId)
            fixtures.activeScanRegistry.registerBridge(bridge, prepared.sessionId, prepared.registerActiveBridge)
            val handle = BridgeSessionHandle(bridge, prepared.sessionId, prepared.registerActiveBridge)

            fixtures.coordinator.execute(prepared, handle, rawPathRunner = ::runSettledRawPathBlock)

            val session = requireNotNull(stores.getScanSession(prepared.sessionId))
            assertEquals("failed", session.status)
            assertEquals("injected post-persistence failure", session.summary)
            assertNotNull(session.reportJson)
            assertEquals(1, stores.storedProbeResults(prepared.sessionId).size)
            assertTrue(
                stores.contextsState.value.any { context ->
                    context.sessionId == prepared.sessionId &&
                        context.contextKind == RawPathSettlementContextKind
                },
            )
        }

    @Test
    fun `in path post scan failure does not publish completed session`() =
        runTest {
            val stores = FakeDiagnosticsHistoryStores()
            val fixtures =
                executionCoordinatorFixtures(
                    stores = stores,
                    timelineSource = timelineSource(stores, backgroundScope),
                    serviceStateStore = FakeServiceStateStore(initialStatus = AppStatus.Running to Mode.VPN),
                    json = json,
                )
            val base = preparedDiagnosticsScan("in-path-post-scan-failure", defaultDiagnosticsAppSettings())
            val prepared =
                base.copy(
                    pathMode = ScanPathMode.IN_PATH,
                    context = base.context.copy(pathMode = ScanPathMode.IN_PATH),
                    requestJson =
                        json.encodeToString(
                            EngineScanRequestWire.serializer(),
                            EngineScanRequestWire(
                                profileId = base.intent.profileId,
                                displayName = base.intent.displayName,
                                pathMode = ScanPathMode.IN_PATH,
                            ),
                        ),
                    initialSession = base.initialSession.copy(pathMode = ScanPathMode.IN_PATH.name),
                )
            seedPreparedScan(stores, prepared)
            stores.beforeUpsertSnapshot = { snapshot ->
                if (snapshot.snapshotKind == "post_scan") error("injected post-scan artifact failure")
            }
            val publishedStatuses = mutableListOf<String>()
            stores.afterUpsertScanSession = { session -> publishedStatuses += session.status }
            fixtures.activeScanRegistry.rememberPreparedScan(prepared)
            val bridge = fixtures.bridgeFactory.bridge
            bridge.startScan(prepared.requestJson, prepared.sessionId)
            fixtures.activeScanRegistry.registerBridge(bridge, prepared.sessionId, prepared.registerActiveBridge)

            fixtures.coordinator.execute(
                prepared,
                BridgeSessionHandle(bridge, prepared.sessionId, prepared.registerActiveBridge),
                rawPathRunner = ::runSettledRawPathBlock,
            )

            val session = requireNotNull(stores.getScanSession(prepared.sessionId))
            assertEquals("failed", session.status)
            assertNotNull(session.reportJson)
            assertTrue("published statuses: $publishedStatuses", "completed" !in publishedStatuses)
        }

    @Test
    fun `late in path report preserves manual conflict cancellation`() =
        runTest {
            val stores = FakeDiagnosticsHistoryStores()
            val fixtures =
                executionCoordinatorFixtures(
                    stores = stores,
                    timelineSource = timelineSource(stores, backgroundScope),
                    serviceStateStore = FakeServiceStateStore(initialStatus = AppStatus.Running to Mode.VPN),
                    json = json,
                )
            val base = preparedDiagnosticsScan("in-path-manual-conflict", defaultDiagnosticsAppSettings())
            val prepared =
                base.copy(
                    pathMode = ScanPathMode.IN_PATH,
                    context = base.context.copy(pathMode = ScanPathMode.IN_PATH),
                    initialSession = base.initialSession.copy(pathMode = ScanPathMode.IN_PATH.name),
                )
            seedPreparedScan(stores, prepared)
            stores.upsertScanSession(
                prepared.initialSession.copy(
                    status = "failed",
                    summary = BackgroundAutomaticProbeCanceledToStartManualDiagnosticsSummary,
                ),
            )
            val report =
                ScanReport(
                    sessionId = prepared.sessionId,
                    profileId = prepared.initialSession.profileId,
                    pathMode = ScanPathMode.IN_PATH,
                    startedAt = 10L,
                    finishedAt = 20L,
                    summary = "Late native report",
                )

            fixtures.finalizationService.finalize(prepared, json.encodeToString(report.toEngineScanReportWire()))

            val session = requireNotNull(stores.getScanSession(prepared.sessionId))
            assertEquals("failed", session.status)
            assertEquals(BackgroundAutomaticProbeCanceledToStartManualDiagnosticsSummary, session.summary)
            assertNotNull(session.reportJson)
        }

    @Test
    fun `raw path settlement retries the whole atomic publication after terminal write fault`() =
        runTest {
            val stores = FakeDiagnosticsHistoryStores()
            val timelineSource = timelineSource(stores, backgroundScope)
            val fixtures =
                executionCoordinatorFixtures(
                    stores = stores,
                    timelineSource = timelineSource,
                    serviceStateStore = FakeServiceStateStore(initialStatus = AppStatus.Running to Mode.VPN),
                    json = json,
                )
            val prepared =
                preparedDiagnosticsScan(
                    sessionId = "session-settlement-retry",
                    settings = defaultDiagnosticsAppSettings(),
                )
            seedPreparedScan(stores, prepared)
            fixtures.activeScanRegistry.rememberPreparedScan(prepared)
            val bridge = buildResolverRecommendationBridge(prepared.sessionId)
            fixtures.activeScanRegistry.registerBridge(bridge, prepared.sessionId, prepared.registerActiveBridge)
            val handle = BridgeSessionHandle(bridge, prepared.sessionId, prepared.registerActiveBridge)
            var terminalWriteAttempts = 0
            var receiptVisibleWithTerminal = false
            stores.beforeRawPathSettlementTerminalWrite = {
                terminalWriteAttempts += 1
                if (terminalWriteAttempts == 1) error("one-shot terminal write fault")
            }
            stores.afterUpsertScanSession = { session ->
                if (session.id == prepared.sessionId && session.status == "completed") {
                    receiptVisibleWithTerminal =
                        stores.contextsState.value.any { context ->
                            context.sessionId == prepared.sessionId &&
                                context.contextKind == RawPathSettlementContextKind
                        }
                }
            }

            fixtures.coordinator.execute(prepared, handle, rawPathRunner = ::runSettledRawPathBlock)

            assertEquals(2, stores.rawPathSettlementCommitCount.get())
            assertTrue(receiptVisibleWithTerminal)
            assertEquals("completed", stores.getScanSession(prepared.sessionId)?.status)
            assertEquals(
                1,
                stores.contextsState.value.count { context ->
                    context.sessionId == prepared.sessionId && context.contextKind == RawPathSettlementContextKind
                },
            )
            assertTrue(
                stores.terminalOutboxState.value.none { marker ->
                    marker.key.startsWith(RawPathSettlementDurableStatePrefix)
                },
            )
        }

    @Test
    fun `permanent atomic publication fault leaves recoverable marker without partial receipt`() =
        runTest {
            val stores = FakeDiagnosticsHistoryStores()
            val timelineSource = timelineSource(stores, backgroundScope)
            val fixtures =
                executionCoordinatorFixtures(
                    stores = stores,
                    timelineSource = timelineSource,
                    serviceStateStore = FakeServiceStateStore(initialStatus = AppStatus.Running to Mode.VPN),
                    json = json,
                )
            val prepared =
                preparedDiagnosticsScan(
                    sessionId = "session-settlement-recovery",
                    settings = defaultDiagnosticsAppSettings(),
                )
            seedPreparedScan(stores, prepared)
            fixtures.activeScanRegistry.rememberPreparedScan(prepared)
            val bridge = buildResolverRecommendationBridge(prepared.sessionId)
            fixtures.activeScanRegistry.registerBridge(bridge, prepared.sessionId, prepared.registerActiveBridge)
            val handle = BridgeSessionHandle(bridge, prepared.sessionId, prepared.registerActiveBridge)
            stores.beforeRawPathSettlementTerminalWrite = { error("persistent terminal write fault") }

            fixtures.coordinator.execute(prepared, handle, rawPathRunner = ::runSettledRawPathBlock)

            assertEquals(2, stores.rawPathSettlementCommitCount.get())
            assertEquals("running", stores.getScanSession(prepared.sessionId)?.status)
            assertTrue(
                stores.contextsState.value.none { context ->
                    context.sessionId == prepared.sessionId && context.contextKind == RawPathSettlementContextKind
                },
            )
            assertEquals(
                1,
                stores.terminalOutboxState.value.count { marker ->
                    marker.key.startsWith(RawPathSettlementDurableStatePrefix)
                },
            )

            stores.beforeRawPathSettlementTerminalWrite = {}
            fixtures.rawPathSettlementBarrier.recoverPending()

            assertEquals("completed", stores.getScanSession(prepared.sessionId)?.status)
            assertEquals(
                1,
                stores.contextsState.value.count { context ->
                    context.sessionId == prepared.sessionId && context.contextKind == RawPathSettlementContextKind
                },
            )
            assertTrue(
                stores.terminalOutboxState.value.none { marker ->
                    marker.key.startsWith(RawPathSettlementDurableStatePrefix)
                },
            )
        }

    @Test
    fun `raw path failure after report persistence publishes failed terminal after receipt`() =
        runTest {
            val stores = FakeDiagnosticsHistoryStores()
            val timelineSource = timelineSource(stores, backgroundScope)
            val fixtures =
                executionCoordinatorFixtures(
                    stores = stores,
                    timelineSource = timelineSource,
                    serviceStateStore = FakeServiceStateStore(initialStatus = AppStatus.Running to Mode.VPN),
                    json = json,
                )
            val prepared =
                preparedDiagnosticsScan(
                    sessionId = "session-post-report-block-failure",
                    settings = defaultDiagnosticsAppSettings(),
                )
            seedPreparedScan(stores, prepared)
            fixtures.activeScanRegistry.rememberPreparedScan(prepared)
            val bridge = buildResolverRecommendationBridge(prepared.sessionId)
            fixtures.activeScanRegistry.registerBridge(bridge, prepared.sessionId, prepared.registerActiveBridge)
            val handle = BridgeSessionHandle(bridge, prepared.sessionId, prepared.registerActiveBridge)
            var receiptExistedBeforeTerminal = false
            stores.afterUpsertScanSession = { session ->
                if (session.id == prepared.sessionId && session.status == "failed") {
                    receiptExistedBeforeTerminal =
                        stores.contextsState.value.any { context ->
                            context.sessionId == prepared.sessionId &&
                                context.contextKind == RawPathSettlementContextKind
                        }
                }
            }

            fixtures.coordinator.execute(
                prepared = prepared,
                handle = handle,
                rawPathRunner = { block ->
                    block()
                    completedRawPathExecutionResult(
                        executionOutcome = RawPathExecutionOutcome.BlockFailed,
                        executionFailure = "passive event persistence failed",
                    )
                },
            )

            val session = requireNotNull(stores.getScanSession(prepared.sessionId))
            assertTrue(receiptExistedBeforeTerminal)
            assertEquals("failed", session.status)
            assertEquals("passive event persistence failed", session.summary)
            assertNotNull(session.reportJson)
        }

    @Test
    fun `in-path route generation change before report does not discard scan results`() =
        runTest {
            val stores = FakeDiagnosticsHistoryStores()
            val timelineSource = timelineSource(stores, backgroundScope)
            val serviceStateStore = FakeServiceStateStore(initialStatus = AppStatus.Running to Mode.VPN)
            val fixtures =
                executionCoordinatorFixtures(
                    stores = stores,
                    timelineSource = timelineSource,
                    serviceStateStore = serviceStateStore,
                    json = json,
                )
            val initialLease =
                DiagnosticsInPathRouteLease(
                    runtimeId = "vpn-runtime",
                    routeGeneration = 1,
                    issuedRevision = 1L,
                    host = "127.0.0.1",
                    port = 19080,
                    credentials = DiagnosticsProxyCredentials("scan-user", "scan-secret"),
                )
            fixtures.runtimeCoordinator.updateInPathRouteLease(initialLease)
            val base =
                preparedDiagnosticsScan(
                    sessionId = "session-route-generation-change",
                    settings = defaultDiagnosticsAppSettings(),
                )
            val request =
                EngineScanRequestWire(
                    profileId = base.intent.profileId,
                    displayName = base.intent.displayName,
                    pathMode = ScanPathMode.RAW_PATH,
                )
            val prepared =
                base.copy(
                    pathMode = ScanPathMode.IN_PATH,
                    context = base.context.copy(pathMode = ScanPathMode.IN_PATH),
                    requestJson =
                        json.encodeToString(
                            EngineScanRequestWire.serializer(),
                            request.copy(
                                pathMode = ScanPathMode.IN_PATH,
                                inPathRoute =
                                    EngineInPathRouteWire(
                                        host = initialLease.host,
                                        port = initialLease.port,
                                        credentials =
                                            EngineProxyCredentialsWire(
                                                username = initialLease.credentials.username,
                                                password = initialLease.credentials.password,
                                            ),
                                    ),
                            ),
                        ),
                    initialSession = base.initialSession.copy(pathMode = ScanPathMode.IN_PATH.name),
                    inPathRouteLease = initialLease,
                )
            seedPreparedScan(stores, prepared)
            fixtures.activeScanRegistry.rememberPreparedScan(prepared)
            val bridge = fixtures.bridgeFactory.bridge
            bridge.afterStartScan = {
                fixtures.runtimeCoordinator.updateInPathRouteLease(
                    initialLease.copy(routeGeneration = 2, credentials = DiagnosticsProxyCredentials("new", "secret")),
                )
            }
            bridge.startScan(prepared.requestJson, prepared.sessionId)
            fixtures.activeScanRegistry.registerBridge(bridge, prepared.sessionId, prepared.registerActiveBridge)
            val handle = BridgeSessionHandle(bridge, prepared.sessionId, prepared.registerActiveBridge)

            fixtures.coordinator.execute(
                prepared,
                handle,
                rawPathRunner = { block -> runSettledRawPathBlock(block) },
            )

            val session = requireNotNull(stores.getScanSession(prepared.sessionId))
            assertEquals("completed", session.status)
            assertNotNull(session.reportJson)
        }

    @Test
    fun `finalization applies raw path dns fallback override while service is halted and returns corrected dns path`() =
        runTest {
            val stores = FakeDiagnosticsHistoryStores()
            val clock = TestDiagnosticsHistoryClock()
            val timelineSource = timelineSource(stores, backgroundScope)
            val resolverOverrideStore = FakeResolverOverrideStore()
            val serviceStateStore = FakeServiceStateStore(initialStatus = AppStatus.Halted to Mode.VPN)
            val fixtures =
                executionCoordinatorFixtures(
                    stores = stores,
                    timelineSource = timelineSource,
                    serviceStateStore = serviceStateStore,
                    resolverOverrideStore = resolverOverrideStore,
                    preferredPathStore = DefaultNetworkDnsPathPreferenceStore(stores, clock),
                    rememberedNetworkPolicyStore = DefaultRememberedNetworkPolicyStore(stores, clock),
                    json = json,
                )
            val settings =
                defaultDiagnosticsAppSettings()
                    .toBuilder()
                    .setDnsMode(DnsModePlainUdp)
                    .setDnsProviderId(DnsProviderCustom)
                    .setDnsIp("8.8.8.8")
                    .build()
            val prepared =
                preparedDiagnosticsScan(
                    sessionId = "session-dns-fallback",
                    settings = settings,
                    exposeProgress = false,
                    registerActiveBridge = false,
                    kind = ScanKind.STRATEGY_PROBE,
                    profileId = "automatic-probing",
                    family = DiagnosticProfileFamily.AUTOMATIC_PROBING,
                    strategyProbeRequest = StrategyProbeRequest(suiteId = "quick_v1"),
                )
            seedPreparedScan(stores, prepared)
            val report =
                scanReportWithDnsFallbackResolverRecommendation(
                    sessionId = prepared.sessionId,
                    settings = settings,
                )

            val finalization =
                fixtures.finalizationService.finalize(
                    prepared = prepared,
                    reportJson =
                        json.encodeToString(
                            com.poyka.ripdpi.diagnostics.contract.engine.EngineScanReportWire
                                .serializer(),
                            report.toEngineScanReportWire(),
                        ),
                )
            val persisted =
                diagnosticsTestJson()
                    .decodeEngineScanReportWire(requireNotNull(stores.getScanSession(prepared.sessionId)?.reportJson))
                    .toScanReport()

            assertTrue(finalization.shouldReprobeWithCorrectedDns)
            assertEquals("cloudflare", finalization.correctedDnsPath?.resolverId)
            assertEquals("cloudflare", resolverOverrideStore.override.value?.resolverId)
            assertEquals(
                requireNotNull(prepared.networkFingerprint).scopeKey(),
                resolverOverrideStore.override.value?.networkScopeKey,
            )
            assertTrue(requireNotNull(persisted.resolverRecommendation).appliedTemporarily)
        }
}

@OptIn(ExperimentalCoroutinesApi::class)
class DiagnosticsScanDnsCorrectedReprobeTest {
    private val json = diagnosticsTestJson()

    @Test
    fun `dns re-probe keeps admission reserved during handoff`() =
        runTest {
            val stores = FakeDiagnosticsHistoryStores().apply { seedStrategyProbeProfile(json) }
            val serviceStateStore = FakeServiceStateStore(initialStatus = AppStatus.Halted to Mode.VPN)
            val fixtures =
                executionCoordinatorFixtures(
                    stores = stores,
                    timelineSource = timelineSource(stores, backgroundScope),
                    serviceStateStore = serviceStateStore,
                    json = json,
                )
            val settings =
                defaultDiagnosticsAppSettings()
                    .toBuilder()
                    .setDnsMode(DnsModePlainUdp)
                    .setDnsProviderId(DnsProviderCustom)
                    .setDnsIp("8.8.8.8")
                    .build()
            val prepared =
                preparedDiagnosticsScan(
                    sessionId = "session-handoff",
                    settings = settings,
                    exposeProgress = false,
                    registerActiveBridge = false,
                    kind = ScanKind.STRATEGY_PROBE,
                    profileId = "automatic-probing",
                    family = DiagnosticProfileFamily.AUTOMATIC_PROBING,
                    strategyProbeRequest = StrategyProbeRequest(suiteId = "quick_v1"),
                )
            seedPreparedScan(stores, prepared)
            fixtures.activeScanRegistry.rememberPreparedScan(prepared)
            val originalBridge = buildDnsFallbackBridge(prepared.sessionId, settings)
            fixtures.activeScanRegistry.registerBridge(originalBridge, prepared.sessionId, false)
            val handoffEntered = CompletableDeferred<Unit>()
            val releaseHandoff = CompletableDeferred<Unit>()
            stores.afterUpsertScanSession = { session ->
                if (session.summary.startsWith("DNS-corrected re-probe")) {
                    handoffEntered.complete(Unit)
                    releaseHandoff.await()
                }
            }

            val execution =
                backgroundScope.async {
                    fixtures.coordinator.execute(
                        prepared,
                        BridgeSessionHandle(originalBridge, prepared.sessionId, false),
                        rawPathRunner = ::runSettledRawPathBlock,
                    )
                }
            handoffEntered.await()
            val admissionService =
                ScanAdmissionService(
                    FakeAppSettingsRepository(),
                    stores,
                    fixtures.activeScanRegistry,
                    json,
                    homeRunLease = DiagnosticsHomeRunLease(),
                )
            val admission =
                admissionService.admitManualStart(selectedProfileId = "automatic-probing")
            assertTrue(admission is ManualStartAdmission.HiddenAutomaticProbeConflict)
            assertNull(admissionService.admitAutomaticProbe())

            releaseHandoff.complete(Unit)
            runCurrent()
            assertTrue(fixtures.activeScanRegistry.hasHiddenActiveScan)
            execution.cancelAndJoin()
            assertEquals(false, fixtures.activeScanRegistry.hasHiddenActiveScan)
        }

    @Test
    fun `dns re-probe registration failure cleans primary admission`() =
        runTest {
            val stores = FakeDiagnosticsHistoryStores().apply { seedStrategyProbeProfile(json) }
            val fixtures =
                executionCoordinatorFixtures(
                    stores = stores,
                    timelineSource = timelineSource(stores, backgroundScope),
                    serviceStateStore = FakeServiceStateStore(initialStatus = AppStatus.Halted to Mode.VPN),
                    json = json,
                )
            val settings =
                defaultDiagnosticsAppSettings()
                    .toBuilder()
                    .setDnsMode(DnsModePlainUdp)
                    .setDnsProviderId(DnsProviderCustom)
                    .setDnsIp("8.8.8.8")
                    .build()
            val prepared =
                preparedDiagnosticsScan(
                    sessionId = "session-handoff-failure",
                    settings = settings,
                    exposeProgress = false,
                    registerActiveBridge = false,
                    kind = ScanKind.STRATEGY_PROBE,
                    profileId = "automatic-probing",
                    family = DiagnosticProfileFamily.AUTOMATIC_PROBING,
                    strategyProbeRequest = StrategyProbeRequest(suiteId = "quick_v1"),
                )
            seedPreparedScan(stores, prepared)
            fixtures.activeScanRegistry.rememberPreparedScan(prepared)
            val originalBridge = buildDnsFallbackBridge(prepared.sessionId, settings)
            fixtures.activeScanRegistry.registerBridge(originalBridge, prepared.sessionId, false)
            stores.afterUpsertScanSession = { session ->
                if (session.summary.startsWith("DNS-corrected re-probe")) {
                    error("re-probe session persistence failed")
                }
            }

            fixtures.coordinator.execute(
                prepared,
                BridgeSessionHandle(originalBridge, prepared.sessionId, false),
                rawPathRunner = ::runSettledRawPathBlock,
            )

            assertEquals(1, originalBridge.destroyCount)
            assertEquals(false, fixtures.activeScanRegistry.hasHiddenActiveScan)
            assertEquals(
                "failed",
                stores.sessionsState.value
                    .first { it.pathMode == ScanPathMode.IN_PATH.name }
                    .status,
            )
        }

    @Test
    fun `owner cancellation after DNS recommendation does not start re-probe`() =
        runTest {
            val stores = FakeDiagnosticsHistoryStores().apply { seedStrategyProbeProfile(json) }
            val fixtures =
                executionCoordinatorFixtures(
                    stores = stores,
                    timelineSource = timelineSource(stores, backgroundScope),
                    serviceStateStore = FakeServiceStateStore(initialStatus = AppStatus.Halted to Mode.VPN),
                    json = json,
                )
            val settings =
                defaultDiagnosticsAppSettings()
                    .toBuilder()
                    .setDnsMode(DnsModePlainUdp)
                    .setDnsProviderId(DnsProviderCustom)
                    .setDnsIp("8.8.8.8")
                    .build()
            val prepared =
                preparedDiagnosticsScan(
                    sessionId = "session-handoff-cancelled",
                    settings = settings,
                    exposeProgress = false,
                    registerActiveBridge = false,
                    kind = ScanKind.STRATEGY_PROBE,
                    profileId = "automatic-probing",
                    family = DiagnosticProfileFamily.AUTOMATIC_PROBING,
                    strategyProbeRequest = StrategyProbeRequest(suiteId = "quick_v1"),
                )
            seedPreparedScan(stores, prepared)
            fixtures.activeScanRegistry.rememberPreparedScan(prepared)
            val originalBridge = buildDnsFallbackBridge(prepared.sessionId, settings)
            fixtures.activeScanRegistry.registerBridge(originalBridge, prepared.sessionId, false)

            val cancellation =
                runCatching {
                    fixtures.coordinator.execute(
                        prepared,
                        BridgeSessionHandle(originalBridge, prepared.sessionId, false),
                        rawPathRunner = { block ->
                            block()
                            throw RawPathExecutionCancelledException(
                                completedRawPathExecutionResult(
                                    executionOutcome = RawPathExecutionOutcome.BlockCancelled,
                                ),
                                CancellationException("owner stopped after report"),
                            )
                        },
                    )
                }.exceptionOrNull()

            assertTrue(cancellation is CancellationException)
            assertEquals(1, originalBridge.destroyCount)
            assertEquals(false, fixtures.activeScanRegistry.hasHiddenActiveScan)
            assertTrue(stores.sessionsState.value.none { it.pathMode == ScanPathMode.IN_PATH.name })
        }

    @Test
    fun `dns corrected reprobe waits for vpn auto resume before starting`() =
        runTest {
            val stores = FakeDiagnosticsHistoryStores().apply { seedStrategyProbeProfile(json) }
            val clock = TestDiagnosticsHistoryClock()
            val timelineSource = timelineSource(stores, backgroundScope)
            val serviceStateStore = FakeServiceStateStore(initialStatus = AppStatus.Halted to Mode.VPN)
            val fixtures =
                executionCoordinatorFixtures(
                    stores = stores,
                    timelineSource = timelineSource,
                    serviceStateStore = serviceStateStore,
                    preferredPathStore = DefaultNetworkDnsPathPreferenceStore(stores, clock),
                    rememberedNetworkPolicyStore = DefaultRememberedNetworkPolicyStore(stores, clock),
                    json = json,
                )
            val settings =
                defaultDiagnosticsAppSettings()
                    .toBuilder()
                    .setDnsMode(DnsModePlainUdp)
                    .setDnsProviderId(DnsProviderCustom)
                    .setDnsIp("8.8.8.8")
                    .build()
            val prepared =
                preparedDiagnosticsScan(
                    sessionId = "session-reprobe",
                    settings = settings,
                    scanOrigin = DiagnosticsScanOrigin.AUTOMATIC_BACKGROUND,
                    exposeProgress = false,
                    registerActiveBridge = false,
                    kind = ScanKind.STRATEGY_PROBE,
                    profileId = "automatic-probing",
                    family = DiagnosticProfileFamily.AUTOMATIC_PROBING,
                    strategyProbeRequest = StrategyProbeRequest(suiteId = "quick_v1"),
                )
            seedPreparedScan(stores, prepared)
            fixtures.activeScanRegistry.rememberPreparedScan(prepared)
            val originalBridge = buildDnsFallbackBridge(prepared.sessionId, settings)
            fixtures.activeScanRegistry.registerBridge(
                originalBridge,
                prepared.sessionId,
                prepared.registerActiveBridge,
            )
            val handle = BridgeSessionHandle(originalBridge, prepared.sessionId, prepared.registerActiveBridge)

            backgroundScope.launch {
                delay(50)
                fixtures.runtimeCoordinator.updateInPathRouteLease(
                    DiagnosticsInPathRouteLease(
                        runtimeId = "vpn-runtime",
                        routeGeneration = 1,
                        issuedRevision = 1L,
                        host = "127.0.0.1",
                        port = 19080,
                        credentials = DiagnosticsProxyCredentials("reprobe-user", "reprobe-secret"),
                    ),
                )
                serviceStateStore.setStatus(AppStatus.Running, Mode.VPN)
            }

            fixtures.coordinator.execute(prepared, handle, rawPathRunner = ::runSettledRawPathBlock)

            val reprobeRequestJson = requireNotNull(fixtures.bridgeFactory.bridge.startedRequestJson)
            val reprobeRequest = json.decodeFromString(EngineScanRequestWire.serializer(), reprobeRequestJson)
            val reprobeRuntimeDns = decodeRuntimeDns(reprobeRequest)

            assertEquals("cloudflare", reprobeRuntimeDns.resolverId)
            assertEquals("127.0.0.1", reprobeRequest.inPathRoute?.host)
            assertEquals(19080, reprobeRequest.inPathRoute?.port)
            assertEquals("reprobe-user", reprobeRequest.inPathRoute?.credentials?.username)
            assertEquals("reprobe-secret", reprobeRequest.inPathRoute?.credentials?.password)
            assertTrue(
                stores.sessionsState.value.any { session ->
                    session.pathMode == ScanPathMode.IN_PATH.name && session.status == "completed"
                },
            )
            assertEquals(listOf(false, false, false), fixtures.networkMetadataProvider.publicIpRequests)
        }

    @Test
    fun `dns corrected reprobe records failure when vpn service never resumes`() =
        runTest {
            val stores = FakeDiagnosticsHistoryStores().apply { seedStrategyProbeProfile(json) }
            val clock = TestDiagnosticsHistoryClock()
            val timelineSource = timelineSource(stores, backgroundScope)
            val serviceStateStore = FakeServiceStateStore(initialStatus = AppStatus.Halted to Mode.VPN)
            val fixtures =
                executionCoordinatorFixtures(
                    stores = stores,
                    timelineSource = timelineSource,
                    serviceStateStore = serviceStateStore,
                    preferredPathStore = DefaultNetworkDnsPathPreferenceStore(stores, clock),
                    rememberedNetworkPolicyStore = DefaultRememberedNetworkPolicyStore(stores, clock),
                    json = json,
                )
            val settings =
                defaultDiagnosticsAppSettings()
                    .toBuilder()
                    .setDnsMode(DnsModePlainUdp)
                    .setDnsProviderId(DnsProviderCustom)
                    .setDnsIp("8.8.8.8")
                    .build()
            val prepared =
                preparedDiagnosticsScan(
                    sessionId = "session-reprobe-timeout",
                    settings = settings,
                    exposeProgress = false,
                    registerActiveBridge = false,
                    kind = ScanKind.STRATEGY_PROBE,
                    profileId = "automatic-probing",
                    family = DiagnosticProfileFamily.AUTOMATIC_PROBING,
                    strategyProbeRequest = StrategyProbeRequest(suiteId = "quick_v1"),
                )
            seedPreparedScan(stores, prepared)
            fixtures.activeScanRegistry.rememberPreparedScan(prepared)
            val originalBridge = buildDnsFallbackBridge(prepared.sessionId, settings)
            fixtures.activeScanRegistry.registerBridge(
                originalBridge,
                prepared.sessionId,
                prepared.registerActiveBridge,
            )
            val handle = BridgeSessionHandle(originalBridge, prepared.sessionId, prepared.registerActiveBridge)

            fixtures.coordinator.execute(prepared, handle, rawPathRunner = ::runSettledRawPathBlock)

            val reprobeSession =
                stores.sessionsState.value.first { session ->
                    session.pathMode == ScanPathMode.IN_PATH.name
                }

            assertNull(fixtures.bridgeFactory.bridge.startedRequestJson)
            assertEquals("failed", reprobeSession.status)
            assertTrue(reprobeSession.summary.contains("Timed out waiting for VPN service to resume"))
        }
}

private fun buildResolverRecommendationBridge(
    sessionId: String,
    report: ScanReport = scanReportWithResolverRecommendation(sessionId),
): FakeNetworkDiagnosticsBridge {
    val json = diagnosticsTestJson()
    return FakeNetworkDiagnosticsBridge(json).apply {
        autoCompleteOnStart = false
        enqueuePassiveEvents(
            json.encodeToString(
                ListSerializer(NativeSessionEvent.serializer()),
                listOf(
                    NativeSessionEvent(
                        source = "native",
                        level = "warn",
                        message = "probe warn",
                        createdAt = 15L,
                    ),
                ),
            ),
        )
        enqueueProgress(
            ScanProgress(
                sessionId = sessionId,
                phase = "running",
                completedSteps = 1,
                totalSteps = 2,
                message = "running",
            ),
        )
        enqueueProgress(
            ScanProgress(
                sessionId = sessionId,
                phase = "complete",
                completedSteps = 2,
                totalSteps = 2,
                message = "complete",
                isFinished = true,
            ),
        )
        enqueueReport(report)
    }
}

internal fun buildDnsFallbackBridge(
    sessionId: String,
    settings: com.poyka.ripdpi.proto.AppSettings,
): FakeNetworkDiagnosticsBridge {
    val json = diagnosticsTestJson()
    return FakeNetworkDiagnosticsBridge(json).apply {
        autoCompleteOnStart = false
        enqueueProgress(
            ScanProgress(
                sessionId = sessionId,
                phase = "complete",
                completedSteps = 1,
                totalSteps = 1,
                message = "complete",
                isFinished = true,
            ),
        )
        enqueueReport(
            scanReportWithDnsFallbackResolverRecommendation(
                sessionId = sessionId,
                settings = settings,
            ),
        )
    }
}

@OptIn(ExperimentalCoroutinesApi::class)
class DiagnosticsScanExecutionLifecycleTest {
    private val json = diagnosticsTestJson()

    @Test
    fun `hidden execution never surfaces active progress`() =
        runTest {
            val stores = FakeDiagnosticsHistoryStores()
            val clock = TestDiagnosticsHistoryClock()
            val timelineSource = timelineSource(stores, backgroundScope)
            val fixtures =
                executionCoordinatorFixtures(
                    stores = stores,
                    timelineSource = timelineSource,
                    serviceStateStore = FakeServiceStateStore(initialStatus = AppStatus.Running to Mode.VPN),
                    preferredPathStore = DefaultNetworkDnsPathPreferenceStore(stores, clock),
                    rememberedNetworkPolicyStore = DefaultRememberedNetworkPolicyStore(stores, clock),
                    json = json,
                )
            val prepared =
                preparedDiagnosticsScan(
                    sessionId = "session-hidden",
                    settings = defaultDiagnosticsAppSettings(),
                    exposeProgress = false,
                    registerActiveBridge = false,
                )
            seedPreparedScan(stores, prepared)
            fixtures.activeScanRegistry.rememberPreparedScan(prepared)
            val bridge =
                FakeNetworkDiagnosticsBridge(json).apply {
                    autoCompleteOnStart = false
                    enqueueProgress(
                        ScanProgress(
                            sessionId = prepared.sessionId,
                            phase = "complete",
                            completedSteps = 1,
                            totalSteps = 1,
                            message = "complete",
                            isFinished = true,
                        ),
                    )
                    enqueueReport(scanReportWithResolverRecommendation(prepared.sessionId))
                }
            fixtures.activeScanRegistry.registerBridge(bridge, prepared.sessionId, prepared.registerActiveBridge)
            val handle = BridgeSessionHandle(bridge, prepared.sessionId, prepared.registerActiveBridge)
            val progressHistory = mutableListOf<ScanProgress?>()
            val collectionJob =
                backgroundScope.launch {
                    timelineSource.activeScanProgress.collect {
                        progressHistory +=
                            it
                    }
                }

            fixtures.coordinator.execute(prepared, handle, rawPathRunner = ::runSettledRawPathBlock)
            advanceUntilIdle()
            collectionJob.cancel()

            assertTrue(progressHistory.all { it == null })
        }

    @Test
    fun `external cancellation destroys bridge before it is rethrown`() =
        runTest {
            val stores = FakeDiagnosticsHistoryStores()
            val timelineSource = timelineSource(stores, backgroundScope)
            val fixtures =
                executionCoordinatorFixtures(
                    stores = stores,
                    timelineSource = timelineSource,
                    serviceStateStore = FakeServiceStateStore(initialStatus = AppStatus.Running to Mode.VPN),
                    json = json,
                )
            val prepared =
                preparedDiagnosticsScan(
                    sessionId = "session-owner-cancelled",
                    settings = defaultDiagnosticsAppSettings(),
                )
            seedPreparedScan(stores, prepared)
            fixtures.activeScanRegistry.rememberPreparedScan(prepared)
            val bridge = FakeNetworkDiagnosticsBridge(json)
            fixtures.activeScanRegistry.registerBridge(bridge, prepared.sessionId, prepared.registerActiveBridge)
            val handle = BridgeSessionHandle(bridge, prepared.sessionId, prepared.registerActiveBridge)
            var thrown: CancellationException? = null

            try {
                fixtures.coordinator.execute(
                    prepared = prepared,
                    handle = handle,
                    rawPathRunner = {
                        val cancellation = CancellationException("owner stopped")
                        throw RawPathExecutionCancelledException(
                            result =
                                completedRawPathExecutionResult(
                                    executionOutcome = RawPathExecutionOutcome.BlockCancelled,
                                ),
                            cause = cancellation,
                        )
                    },
                )
            } catch (error: CancellationException) {
                thrown = error
            }

            assertEquals("owner stopped", thrown?.message)
            assertEquals(1, bridge.destroyCount)
            assertTrue(!fixtures.activeScanRegistry.hasVisibleActiveScan())
            assertEquals("failed", stores.getScanSession(prepared.sessionId)?.status)
            val settlementContext =
                stores.contextsState.value.single { context ->
                    context.sessionId == prepared.sessionId &&
                        context.contextKind == RawPathSettlementContextKind
                }
            assertEquals(
                RawPathExecutionOutcome.BlockCancelled,
                json
                    .decodeFromString(RawPathExecutionResult.serializer(), settlementContext.payloadJson)
                    .executionOutcome,
            )
        }

    @Test
    fun `raw path entry failure persists receipt before failed terminal session`() =
        runTest {
            val stores = FakeDiagnosticsHistoryStores()
            val timelineSource = timelineSource(stores, backgroundScope)
            val fixtures =
                executionCoordinatorFixtures(
                    stores = stores,
                    timelineSource = timelineSource,
                    serviceStateStore = FakeServiceStateStore(initialStatus = AppStatus.Halted to Mode.VPN),
                    json = json,
                )
            val prepared =
                preparedDiagnosticsScan(
                    sessionId = "session-entry-failed",
                    settings = defaultDiagnosticsAppSettings(),
                )
            seedPreparedScan(stores, prepared)
            fixtures.activeScanRegistry.rememberPreparedScan(prepared)
            val bridge = FakeNetworkDiagnosticsBridge(json)
            fixtures.activeScanRegistry.registerBridge(bridge, prepared.sessionId, prepared.registerActiveBridge)
            val handle = BridgeSessionHandle(bridge, prepared.sessionId, prepared.registerActiveBridge)
            var receiptExistedBeforeTerminal = false
            stores.afterUpsertScanSession = { session ->
                if (session.id == prepared.sessionId && session.status == "failed") {
                    receiptExistedBeforeTerminal =
                        stores.contextsState.value.any { context ->
                            context.sessionId == prepared.sessionId &&
                                context.contextKind == RawPathSettlementContextKind
                        }
                }
            }

            fixtures.coordinator.execute(
                prepared = prepared,
                handle = handle,
                rawPathRunner = {
                    completedRawPathExecutionResult(
                        executionOutcome = RawPathExecutionOutcome.EntryFailed,
                        executionFailure = "runtime stop failed",
                    )
                },
            )

            assertTrue(receiptExistedBeforeTerminal)
            assertEquals("failed", stores.getScanSession(prepared.sessionId)?.status)
            assertEquals("runtime stop failed", stores.getScanSession(prepared.sessionId)?.summary)
        }

    @Test
    fun `missing finished report marks session failed`() =
        runTest {
            val stores = FakeDiagnosticsHistoryStores()
            val clock = TestDiagnosticsHistoryClock()
            val timelineSource = timelineSource(stores, backgroundScope)
            val fixtures =
                executionCoordinatorFixtures(
                    stores = stores,
                    timelineSource = timelineSource,
                    serviceStateStore = FakeServiceStateStore(initialStatus = AppStatus.Running to Mode.VPN),
                    preferredPathStore = DefaultNetworkDnsPathPreferenceStore(stores, clock),
                    rememberedNetworkPolicyStore = DefaultRememberedNetworkPolicyStore(stores, clock),
                    json = json,
                )
            val prepared =
                preparedDiagnosticsScan(sessionId = "session-failed", settings = defaultDiagnosticsAppSettings())
            seedPreparedScan(stores, prepared)
            fixtures.activeScanRegistry.rememberPreparedScan(prepared)
            val bridge =
                FakeNetworkDiagnosticsBridge(json).apply {
                    autoCompleteOnStart = false
                    enqueueProgress(
                        ScanProgress(
                            sessionId = prepared.sessionId,
                            phase = "complete",
                            completedSteps = 1,
                            totalSteps = 1,
                            message = "complete",
                            isFinished = true,
                        ),
                    )
                }
            fixtures.activeScanRegistry.registerBridge(bridge, prepared.sessionId, prepared.registerActiveBridge)
            val handle = BridgeSessionHandle(bridge, prepared.sessionId, prepared.registerActiveBridge)

            fixtures.coordinator.execute(prepared, handle, rawPathRunner = ::runSettledRawPathBlock)

            val failedSession = stores.getScanSession(prepared.sessionId)
            assertEquals("failed", failedSession?.status)
            assertTrue(requireNotNull(failedSession?.summary).contains("without a report"))
            assertEquals(1, bridge.destroyCount)
            assertNull(timelineSource.activeScanProgress.value)
        }

    @Test
    fun `delayed finished report is tolerated after finished progress`() =
        runTest {
            val stores = FakeDiagnosticsHistoryStores()
            val clock = TestDiagnosticsHistoryClock()
            val timelineSource = timelineSource(stores, backgroundScope)
            val fixtures =
                executionCoordinatorFixtures(
                    stores = stores,
                    timelineSource = timelineSource,
                    serviceStateStore = FakeServiceStateStore(initialStatus = AppStatus.Running to Mode.VPN),
                    preferredPathStore = DefaultNetworkDnsPathPreferenceStore(stores, clock),
                    rememberedNetworkPolicyStore = DefaultRememberedNetworkPolicyStore(stores, clock),
                    json = json,
                )
            val prepared =
                preparedDiagnosticsScan(
                    sessionId = "session-delayed-report",
                    settings = defaultDiagnosticsAppSettings(),
                )
            seedPreparedScan(stores, prepared)
            fixtures.activeScanRegistry.rememberPreparedScan(prepared)
            val bridge =
                FakeNetworkDiagnosticsBridge(json).apply {
                    autoCompleteOnStart = false
                    enqueueProgress(
                        ScanProgress(
                            sessionId = prepared.sessionId,
                            phase = "complete",
                            completedSteps = 1,
                            totalSteps = 1,
                            message = "complete",
                            isFinished = true,
                        ),
                    )
                    repeat(8) {
                        enqueueReport(null)
                    }
                    enqueueReport(scanReportWithResolverRecommendation(prepared.sessionId))
                }
            fixtures.activeScanRegistry.registerBridge(bridge, prepared.sessionId, prepared.registerActiveBridge)
            val handle = BridgeSessionHandle(bridge, prepared.sessionId, prepared.registerActiveBridge)

            fixtures.coordinator.execute(prepared, handle, rawPathRunner = ::runSettledRawPathBlock)

            val session = requireNotNull(stores.getScanSession(prepared.sessionId))
            assertEquals("completed", session.status)
            assertNotNull(session.reportJson)
        }

    @Test
    fun `available report finalizes scan when final progress is missed`() =
        runTest {
            val stores = FakeDiagnosticsHistoryStores()
            val clock = TestDiagnosticsHistoryClock()
            val timelineSource = timelineSource(stores, backgroundScope)
            val fixtures =
                executionCoordinatorFixtures(
                    stores = stores,
                    timelineSource = timelineSource,
                    serviceStateStore = FakeServiceStateStore(initialStatus = AppStatus.Running to Mode.VPN),
                    preferredPathStore = DefaultNetworkDnsPathPreferenceStore(stores, clock),
                    rememberedNetworkPolicyStore = DefaultRememberedNetworkPolicyStore(stores, clock),
                    json = json,
                )
            val prepared =
                preparedDiagnosticsScan(
                    sessionId = "session-report-before-progress",
                    settings = defaultDiagnosticsAppSettings(),
                )
            seedPreparedScan(stores, prepared)
            fixtures.activeScanRegistry.rememberPreparedScan(prepared)
            val bridge =
                FakeNetworkDiagnosticsBridge(json).apply {
                    autoCompleteOnStart = false
                    enqueueProgress(
                        ScanProgress(
                            sessionId = prepared.sessionId,
                            phase = "tcp",
                            completedSteps = 52,
                            totalSteps = 57,
                            message = "TCP Quad9",
                            isFinished = false,
                        ),
                    )
                    enqueueReport(scanReportWithResolverRecommendation(prepared.sessionId))
                }
            fixtures.activeScanRegistry.registerBridge(bridge, prepared.sessionId, prepared.registerActiveBridge)
            val handle = BridgeSessionHandle(bridge, prepared.sessionId, prepared.registerActiveBridge)

            fixtures.coordinator.execute(prepared, handle, rawPathRunner = ::runSettledRawPathBlock)

            val session = requireNotNull(stores.getScanSession(prepared.sessionId))
            assertEquals("completed", session.status)
            assertNotNull(session.reportJson)
            assertEquals(1, stores.storedProbeResults(prepared.sessionId).size)
            assertNull(timelineSource.activeScanProgress.value)
        }

    @Test
    fun `polling timeout marks session failed and clears active progress`() =
        runTest {
            val stores = FakeDiagnosticsHistoryStores()
            val clock = TestDiagnosticsHistoryClock()
            val timelineSource = timelineSource(stores, backgroundScope)
            val fixtures =
                executionCoordinatorFixtures(
                    stores = stores,
                    timelineSource = timelineSource,
                    serviceStateStore = FakeServiceStateStore(initialStatus = AppStatus.Running to Mode.VPN),
                    preferredPathStore = DefaultNetworkDnsPathPreferenceStore(stores, clock),
                    rememberedNetworkPolicyStore = DefaultRememberedNetworkPolicyStore(stores, clock),
                    json = json,
                )
            val prepared =
                preparedDiagnosticsScan(
                    sessionId = "session-poll-timeout",
                    settings = defaultDiagnosticsAppSettings(),
                )
            seedPreparedScan(stores, prepared)
            fixtures.activeScanRegistry.rememberPreparedScan(prepared)
            val bridge =
                FakeNetworkDiagnosticsBridge(json).apply {
                    autoCompleteOnStart = false
                }
            fixtures.activeScanRegistry.registerBridge(bridge, prepared.sessionId, prepared.registerActiveBridge)
            val handle = BridgeSessionHandle(bridge, prepared.sessionId, prepared.registerActiveBridge)

            fixtures.coordinator.execute(prepared, handle, rawPathRunner = ::runSettledRawPathBlock)

            val session = requireNotNull(stores.getScanSession(prepared.sessionId))
            assertEquals("failed", session.status)
            assertTrue(session.summary.contains("timed out", ignoreCase = true))
            assertEquals(0, stores.storedProbeResults(prepared.sessionId).size)
            assertNull(timelineSource.activeScanProgress.value)
        }
}

@OptIn(ExperimentalCoroutinesApi::class)
class DiagnosticsScanRememberedPolicyTest {
    private val json = diagnosticsTestJson()

    @Test
    fun `background automatic probing skips remembered policy when prepared fingerprint is missing`() =
        runTest {
            val stores = FakeDiagnosticsHistoryStores()
            val clock = TestDiagnosticsHistoryClock()
            val timelineSource = timelineSource(stores, backgroundScope)
            val serviceStateStore = FakeServiceStateStore(initialStatus = AppStatus.Running to Mode.VPN)
            val settings =
                defaultDiagnosticsAppSettings()
                    .toBuilder()
                    .setNetworkStrategyMemoryEnabled(true)
                    .build()
            val fixtures =
                executionCoordinatorFixtures(
                    stores = stores,
                    timelineSource = timelineSource,
                    serviceStateStore = serviceStateStore,
                    preferredPathStore = DefaultNetworkDnsPathPreferenceStore(stores, clock),
                    rememberedNetworkPolicyStore = DefaultRememberedNetworkPolicyStore(stores, clock),
                    json = json,
                )
            val prepared =
                preparedDiagnosticsScan(
                    sessionId = "session-strategy-no-fingerprint",
                    settings = settings,
                    scanOrigin = DiagnosticsScanOrigin.AUTOMATIC_BACKGROUND,
                    exposeProgress = false,
                    registerActiveBridge = false,
                    networkFingerprint = null,
                    profileId = "automatic-probing",
                    family = DiagnosticProfileFamily.AUTOMATIC_PROBING,
                    kind = ScanKind.STRATEGY_PROBE,
                    strategyProbeRequest = StrategyProbeRequest(suiteId = "quick_v1"),
                )
            seedPreparedScan(stores, prepared)
            fixtures.activeScanRegistry.rememberPreparedScan(prepared)
            val bridge =
                FakeNetworkDiagnosticsBridge(json).apply {
                    autoCompleteOnStart = false
                    enqueueProgress(
                        ScanProgress(
                            sessionId = prepared.sessionId,
                            phase = "complete",
                            completedSteps = 1,
                            totalSteps = 1,
                            message = "complete",
                            isFinished = true,
                        ),
                    )
                    enqueueReport(scanReportWithStrategyProbe(prepared.sessionId, settings))
                }
            fixtures.activeScanRegistry.registerBridge(bridge, prepared.sessionId, prepared.registerActiveBridge)
            val handle = BridgeSessionHandle(bridge, prepared.sessionId, prepared.registerActiveBridge)

            fixtures.coordinator.execute(prepared, handle, rawPathRunner = ::runSettledRawPathBlock)

            assertTrue(stores.rememberedPoliciesState.value.isEmpty())
            assertEquals(listOf(false), fixtures.networkMetadataProvider.publicIpRequests)
        }
}

private fun timelineSource(
    stores: FakeDiagnosticsHistoryStores,
    scope: CoroutineScope,
): DefaultDiagnosticsTimelineSource = coordinatorTimelineSource(stores, scope)

internal fun coordinatorTimelineSource(
    stores: FakeDiagnosticsHistoryStores,
    scope: CoroutineScope,
): DefaultDiagnosticsTimelineSource =
    DefaultDiagnosticsTimelineSource(
        profileCatalog = stores,
        scanRecordStore = stores,
        artifactReadStore = stores,
        bypassUsageHistoryStore = stores,
        mapper = DiagnosticsBoundaryMapper(diagnosticsTestJson()),
        scope = scope,
        json = diagnosticsTestJson(),
    )

internal data class ExecutionCoordinatorFixtures(
    val coordinator: DiagnosticsScanExecutionCoordinator,
    val scanController: DefaultDiagnosticsScanController,
    val activeScanRegistry: ActiveScanRegistry,
    val bridgeFactory: FakeNetworkDiagnosticsBridgeFactory,
    val finalizationService: ScanFinalizationService,
    val runtimeCoordinator: FakeDiagnosticsRuntimeCoordinator,
    val rawPathSettlementBarrier: RawPathSettlementBarrier,
    val networkMetadataProvider: FakeNetworkMetadataProvider,
)

class DiagnosticsInPathRouteAuthorityTest {
    private val json = diagnosticsTestJson()

    @Test
    fun `owned route through terminal response grants active observation authority`() =
        runTest { verifyAuthority(RouteChange.None, StrategyActivePathAuthority.OWNED_ROUTE_LEASE_AT_SCAN) }

    @Test
    fun `route change before terminal response keeps measurements but revokes advice`() =
        runTest { verifyAuthority(RouteChange.BeforeTerminal, StrategyActivePathAuthority.UNVERIFIED) }

    @Test
    fun `route change during persistence revokes current advice but keeps measurements`() =
        runTest { verifyAuthority(RouteChange.DuringPersistence, StrategyActivePathAuthority.UNVERIFIED) }

    @Test
    fun `route change during terminal write revokes the saved conclusion`() =
        runTest { verifyAuthority(RouteChange.DuringTerminalWrite, StrategyActivePathAuthority.UNVERIFIED) }

    @Test
    fun `generic in-path scan cannot diagnose a replaced route`() =
        runTest { verifyAuthority(RouteChange.BeforeTerminal, null, strategy = false) }

    @Test
    fun `observed route loss cannot be healed before terminal receipt`() {
        var current = true
        val state = BridgeReportPollingState { current }
        current = false
        state.observeRoute()
        current = true
        val (_, report) = ownedActiveObservationFixture("session-sticky-route-loss")
        state.observe(json.encodeToString(report.toEngineScanReportWire()))
        assertEquals(false, state.ownedInPathRouteAtCompletion)
    }

    private suspend fun kotlinx.coroutines.test.TestScope.verifyAuthority(
        change: RouteChange,
        expected: StrategyActivePathAuthority?,
        strategy: Boolean = true,
    ) {
        val (prepared, strategyReport) = ownedActiveObservationFixture("session-route-authority-$change")
        val measuredResult = ProbeResult("domain_reachability", "example.org", "tls_ok", emptyList())
        val report =
            strategyReport.copy(
                strategyProbeReport = strategyReport.strategyProbeReport.takeIf { strategy },
                results = listOf(measuredResult),
            )
        val stores = FakeDiagnosticsHistoryStores()
        val fixtures =
            executionCoordinatorFixtures(
                stores = stores,
                networkFingerprintProvider = MutableNetworkFingerprintProvider(prepared.networkFingerprint),
                timelineSource = timelineSource(stores, backgroundScope),
                serviceStateStore = FakeServiceStateStore(initialStatus = AppStatus.Running to Mode.VPN),
            )
        val lease = requireNotNull(prepared.inPathRouteLease)
        fixtures.runtimeCoordinator.updateInPathRouteLease(lease)
        seedPreparedScan(stores, prepared)
        fixtures.activeScanRegistry.rememberPreparedScan(prepared)
        val bridge = fixtures.bridgeFactory.bridge
        bridge.autoCompleteOnStart = false
        bridge.enqueueReport(report)
        bridge.startScan(prepared.requestJson, prepared.sessionId)
        fixtures.activeScanRegistry.registerBridge(bridge, prepared.sessionId, prepared.registerActiveBridge)
        if (change == RouteChange.BeforeTerminal) {
            fixtures.runtimeCoordinator.updateInPathRouteLease(lease.copy(routeGeneration = lease.routeGeneration + 1))
        }
        if (change == RouteChange.DuringPersistence) {
            stores.beforeUpsertSnapshot = {
                fixtures.runtimeCoordinator.updateInPathRouteLease(null)
            }
        }
        if (change == RouteChange.DuringTerminalWrite) {
            stores.beforeUpsertScanSession = { session ->
                if (session.status == "completed") fixtures.runtimeCoordinator.updateInPathRouteLease(null)
            }
        }
        fixtures.coordinator.execute(
            prepared,
            BridgeSessionHandle(bridge, prepared.sessionId, prepared.registerActiveBridge),
            rawPathRunner = { block -> runSettledRawPathBlock(block) },
        )
        val session = requireNotNull(stores.getScanSession(prepared.sessionId))
        assertEquals("completed", session.status)
        val persisted = json.decodeEngineScanReportWire(requireNotNull(session.reportJson))
        assertEquals(expected, persisted.strategyProbeReport?.activePathObservation?.activePathAuthority)
        assertEquals(listOf(measuredResult), persisted.toScanReport().results)
        if (change != RouteChange.None) {
            assertEquals("PARTIAL_RESULTS", persisted.completionKind.name)
            assertEquals(listOf("in_path_route_unverified"), persisted.diagnoses.map { it.code })
            assertNull(persisted.resolverRecommendation)
        }
        assertEquals(change == RouteChange.None, (fixtures.runtimeCoordinator.validateInPathRouteLease(lease) == null))
    }

    private enum class RouteChange { None, BeforeTerminal, DuringPersistence, DuringTerminalWrite }
}

@Suppress("LongMethod")
internal fun executionCoordinatorFixtures(
    stores: FakeDiagnosticsHistoryStores,
    timelineSource: DefaultDiagnosticsTimelineSource,
    serviceStateStore: FakeServiceStateStore,
    resolverOverrideStore: FakeResolverOverrideStore = FakeResolverOverrideStore(),
    networkFingerprintProvider: com.poyka.ripdpi.data.network.NetworkFingerprintProvider =
        FakeNetworkFingerprintProvider(),
    networkEdgePreferenceStore: DefaultNetworkEdgePreferenceStore =
        DefaultNetworkEdgePreferenceStore(stores, TestDiagnosticsHistoryClock()),
    preferredPathStore: DefaultNetworkDnsPathPreferenceStore =
        DefaultNetworkDnsPathPreferenceStore(stores, TestDiagnosticsHistoryClock()),
    rememberedNetworkPolicyStore: DefaultRememberedNetworkPolicyStore =
        DefaultRememberedNetworkPolicyStore(stores, TestDiagnosticsHistoryClock()),
    json: kotlinx.serialization.json.Json = diagnosticsTestJson(),
    bridgeFactory: FakeNetworkDiagnosticsBridgeFactory = FakeNetworkDiagnosticsBridgeFactory(json),
    controllerScope: CoroutineScope = CoroutineScope(kotlinx.coroutines.Dispatchers.Unconfined),
): ExecutionCoordinatorFixtures {
    val activeScanRegistry = ActiveScanRegistry(timelineSource)
    val bridgeExecutionService =
        BridgeExecutionService(
            networkDiagnosticsBridgeFactory = bridgeFactory,
            activeScanRegistry = activeScanRegistry,
            retirementQueue = testBridgeRetirementQueue(controllerScope),
        )
    val passiveEventPersistenceService = PassiveEventPersistenceService(stores, json)
    val networkMetadataProvider = FakeNetworkMetadataProvider()
    val diagnosticsContextProvider = FakeDiagnosticsContextProvider()
    val rawPathSettlementBarrier = RawPathSettlementBarrier(stores, stores.rawPathSettlementStore, json)
    val targetOptimizer = DiagnosticsTargetOptimizer()
    val runtimeCoordinator = FakeDiagnosticsRuntimeCoordinator()
    val scanFinalizationService =
        ScanFinalizationService(
            context = TestContext(),
            scanRecordStore = stores,
            artifactWriteStore = stores,
            evidenceAuthority = ScanEvidenceAuthority(networkFingerprintProvider, runtimeCoordinator),
            serviceStateStore = serviceStateStore,
            resolverOverrideStore = resolverOverrideStore,
            rememberedNetworkPolicyStore = rememberedNetworkPolicyStore,
            networkEdgePreferenceStore = networkEdgePreferenceStore,
            networkDnsPathPreferenceStore = preferredPathStore,
            serverCapabilityStore = FakeServerCapabilityStore(),
            rawPathSettlementBarrier = rawPathSettlementBarrier,
            postScanRecorder =
                DiagnosticsPostScanRecorder(
                    stores,
                    networkMetadataProvider,
                    diagnosticsContextProvider,
                    json,
                ),
            targetOptimizer = targetOptimizer,
            json = json,
        )
    val appSettingsRepository = FakeAppSettingsRepository()
    val scanRequestFactory =
        DiagnosticsScanRequestFactory(
            networkEpochProvider = FakeDiagnosticsNetworkEpochProvider(),
            networkFingerprintProvider = networkFingerprintProvider,
            context = TestContext(),
            networkMetadataProvider = networkMetadataProvider,
            intentResolver = DefaultDiagnosticsIntentResolver(stores, appSettingsRepository, json),
            scanContextCollector =
                DefaultScanContextCollector(
                    profileCatalog = stores,
                    networkFingerprintProvider = networkFingerprintProvider,
                    nativeNetworkSnapshotProvider =
                        object : com.poyka.ripdpi.data.network.NativeNetworkSnapshotProvider {
                            override fun capture() =
                                com.poyka.ripdpi.data.network
                                    .NativeNetworkSnapshot()
                        },
                    diagnosticsContextProvider = diagnosticsContextProvider,
                    networkDnsPathPreferenceStore = preferredPathStore,
                    networkEdgePreferenceStore = networkEdgePreferenceStore,
                    serviceStateStore = serviceStateStore,
                    json = json,
                ),
            diagnosticsPlanner = DefaultDiagnosticsPlanner(),
            engineRequestEncoder = DefaultEngineRequestEncoder(),
            activeProbeSafetyPolicy = ActiveProbeSafetyPolicy(),
            targetOptimizer = targetOptimizer,
            json = json,
        )
    val coordinator =
        DiagnosticsScanExecutionCoordinator(
            scanRecordStore = stores,
            activeScanRegistry = activeScanRegistry,
            bridgeExecutionService = bridgeExecutionService,
            bridgePollingService = BridgePollingService(passiveEventPersistenceService, json),
            scanFinalizationService = scanFinalizationService,
            scanRequestFactory = scanRequestFactory,
            serviceStateStore = serviceStateStore,
            runtimeCoordinator = runtimeCoordinator,
            json = json,
        )
    val scanController =
        DefaultDiagnosticsScanController(
            rawPathSettlementBarrier = rawPathSettlementBarrier,
            appSettingsRepository = appSettingsRepository,
            scanRecordStore = stores,
            artifactWriteStore = stores,
            runtimeCoordinator = runtimeCoordinator,
            backgroundRawPathScanRunner = runtimeCoordinator,
            serviceStateStore = serviceStateStore,
            scanRequestFactory = scanRequestFactory,
            scanAdmissionService =
                ScanAdmissionService(
                    appSettingsRepository,
                    stores,
                    activeScanRegistry,
                    json,
                    homeRunLease = DiagnosticsHomeRunLease(),
                ),
            activeScanRegistry = activeScanRegistry,
            bridgeExecutionService = bridgeExecutionService,
            executionCoordinator = coordinator,
            hiddenProbeConflictRequestFactory = HiddenProbeConflictRequestFactory(json),
            scope = controllerScope,
            json = json,
        )
    return ExecutionCoordinatorFixtures(
        coordinator = coordinator,
        scanController = scanController,
        activeScanRegistry = activeScanRegistry,
        bridgeFactory = bridgeFactory,
        finalizationService = scanFinalizationService,
        runtimeCoordinator = runtimeCoordinator,
        rawPathSettlementBarrier = rawPathSettlementBarrier,
        networkMetadataProvider = networkMetadataProvider,
    )
}

@Suppress("LongMethod")
internal suspend fun preparedDiagnosticsScan(
    sessionId: String,
    settings: com.poyka.ripdpi.proto.AppSettings,
    scanOrigin: DiagnosticsScanOrigin = DiagnosticsScanOrigin.USER_INITIATED,
    exposeProgress: Boolean = true,
    registerActiveBridge: Boolean = true,
    networkFingerprint: com.poyka.ripdpi.data.network.NetworkFingerprint? = FakeNetworkFingerprintProvider().capture(),
    networkEpochProvider: com.poyka.ripdpi.data.network.DiagnosticsNetworkEpochProvider =
        FakeDiagnosticsNetworkEpochProvider(),
    profileId: String = "default",
    family: DiagnosticProfileFamily = DiagnosticProfileFamily.GENERAL,
    kind: ScanKind = ScanKind.CONNECTIVITY,
    strategyProbeRequest: StrategyProbeRequest? = null,
    probePersistencePolicy: ProbePersistencePolicy? = null,
) = PreparedDiagnosticsScan(
    networkScope =
        DiagnosticsNetworkScope(
            networkEpochProvider,
            MutableNetworkFingerprintProvider(networkFingerprint),
        ),
    sessionId = sessionId,
    settings = settings,
    pathMode = ScanPathMode.RAW_PATH,
    intent =
        DiagnosticsIntent(
            profileId = profileId,
            displayName = "Diagnostics",
            settings = settings,
            kind = kind,
            family = family,
            regionTag = null,
            executionPolicy =
                ExecutionPolicy(
                    manualOnly = false,
                    allowBackground = scanOrigin == DiagnosticsScanOrigin.AUTOMATIC_BACKGROUND,
                    requiresRawPath = kind == ScanKind.STRATEGY_PROBE,
                    probePersistencePolicy =
                        probePersistencePolicy
                            ?: if (kind == ScanKind.STRATEGY_PROBE &&
                                family == DiagnosticProfileFamily.AUTOMATIC_PROBING
                            ) {
                                ProbePersistencePolicy.BACKGROUND_ONLY
                            } else {
                                ProbePersistencePolicy.MANUAL_ONLY
                            },
                ),
            packRefs = emptyList(),
            domainTargets = emptyList(),
            dnsTargets = emptyList(),
            tcpTargets = emptyList(),
            quicTargets = emptyList(),
            serviceTargets = emptyList(),
            circumventionTargets = emptyList(),
            throughputTargets = emptyList(),
            whitelistSni = emptyList(),
            telegramTarget = null,
            strategyProbe = strategyProbeRequest,
            requestedPathMode = ScanPathMode.RAW_PATH,
        ),
    context =
        ScanContext(
            settings = settings,
            pathMode = ScanPathMode.RAW_PATH,
            networkFingerprint = networkFingerprint,
            preferredDnsPath = null,
            networkSnapshot = null,
            serviceMode = Mode.VPN.name,
            contextSnapshot = FakeDiagnosticsContextProvider().captureContextForTest(),
            approachSnapshot =
                createStoredApproachSnapshot(
                    diagnosticsTestJson(),
                    settings,
                    null,
                    FakeDiagnosticsContextProvider().captureContextForTest(),
                ),
        ),
    plan =
        ScanPlan(
            intent =
                DiagnosticsIntent(
                    profileId = profileId,
                    displayName = "Diagnostics",
                    settings = settings,
                    kind = kind,
                    family = family,
                    regionTag = null,
                    executionPolicy =
                        ExecutionPolicy(
                            manualOnly = false,
                            allowBackground = scanOrigin == DiagnosticsScanOrigin.AUTOMATIC_BACKGROUND,
                            requiresRawPath = kind == ScanKind.STRATEGY_PROBE,
                            probePersistencePolicy =
                                probePersistencePolicy
                                    ?: if (kind == ScanKind.STRATEGY_PROBE &&
                                        family == DiagnosticProfileFamily.AUTOMATIC_PROBING
                                    ) {
                                        ProbePersistencePolicy.BACKGROUND_ONLY
                                    } else {
                                        ProbePersistencePolicy.MANUAL_ONLY
                                    },
                        ),
                    packRefs = emptyList(),
                    domainTargets = emptyList(),
                    dnsTargets = emptyList(),
                    tcpTargets = emptyList(),
                    quicTargets = emptyList(),
                    serviceTargets = emptyList(),
                    circumventionTargets = emptyList(),
                    throughputTargets = emptyList(),
                    whitelistSni = emptyList(),
                    telegramTarget = null,
                    strategyProbe = strategyProbeRequest,
                    requestedPathMode = ScanPathMode.RAW_PATH,
                ),
            context =
                ScanContext(
                    settings = settings,
                    pathMode = ScanPathMode.RAW_PATH,
                    networkFingerprint = networkFingerprint,
                    preferredDnsPath = null,
                    networkSnapshot = null,
                    serviceMode = Mode.VPN.name,
                    contextSnapshot = FakeDiagnosticsContextProvider().captureContextForTest(),
                    approachSnapshot =
                        createStoredApproachSnapshot(
                            diagnosticsTestJson(),
                            settings,
                            null,
                            FakeDiagnosticsContextProvider().captureContextForTest(),
                        ),
                ),
            proxyHost = null,
            proxyPort = null,
            dnsTargets = emptyList(),
            probeTasks = emptyList(),
        ),
    requestJson = "{}",
    scanOrigin = scanOrigin,
    launchTrigger = null,
    exposeProgress = exposeProgress,
    registerActiveBridge = registerActiveBridge,
    networkFingerprint = networkFingerprint,
    preferredDnsPath = null,
    initialSession =
        diagnosticsSession(
            id = sessionId,
            profileId = profileId,
            pathMode = ScanPathMode.RAW_PATH.name,
            summary = "running",
            status = "running",
            reportJson = null,
        ),
    preScanSnapshot =
        com.poyka.ripdpi.data.diagnostics.schema.scan.NetworkSnapshotEntity(
            id = UUID.randomUUID().toString(),
            sessionId = sessionId,
            snapshotKind = "pre_scan",
            payloadJson =
                diagnosticsTestJson().encodeToString(
                    NetworkSnapshotModel.serializer(),
                    networkSnapshotModelForTest(),
                ),
            capturedAt = 10L,
        ),
    preScanContext =
        com.poyka.ripdpi.data.diagnostics.schema.scan.DiagnosticContextEntity(
            id = UUID.randomUUID().toString(),
            sessionId = sessionId,
            contextKind = "pre_scan",
            payloadJson =
                diagnosticsTestJson().encodeToString(
                    DiagnosticContextModel.serializer(),
                    FakeDiagnosticsContextProvider().captureContextForTest(),
                ),
            capturedAt = 10L,
        ),
)

internal suspend fun seedPreparedScan(
    stores: FakeDiagnosticsHistoryStores,
    prepared: PreparedDiagnosticsScan,
) {
    stores.upsertScanSession(prepared.initialSession)
    stores.upsertSnapshot(prepared.preScanSnapshot)
    stores.upsertContextSnapshot(prepared.preScanContext)
}

internal fun scanReportWithResolverRecommendation(sessionId: String) =
    ScanReport(
        sessionId = sessionId,
        profileId = "default",
        pathMode = ScanPathMode.RAW_PATH,
        startedAt = 10L,
        finishedAt = 20L,
        summary = "resolver recommendation",
        results =
            listOf(
                ProbeResult(
                    probeType = "dns_integrity",
                    target = "blocked.example",
                    outcome = "dns_nxdomain_mismatch",
                    details =
                        listOf(
                            ProbeDetail("encryptedResolverId", com.poyka.ripdpi.data.dns.DnsProviderCloudflare),
                            ProbeDetail("encryptedProtocol", com.poyka.ripdpi.data.dns.EncryptedDnsProtocolDoh),
                            ProbeDetail("encryptedAddresses", "1.1.1.1"),
                            ProbeDetail("encryptedBootstrapValidated", "true"),
                            ProbeDetail("oracleTrust", "trusted_agreement"),
                            ProbeDetail("oracleTermination", "quorum_reached"),
                            ProbeDetail("oracleSelectedResolverId", com.poyka.ripdpi.data.dns.DnsProviderCloudflare),
                            ProbeDetail("encryptedLatencyMs", "32"),
                        ),
                ),
            ),
    )

internal fun scanReportWithDnsFallbackResolverRecommendation(
    sessionId: String,
    settings: com.poyka.ripdpi.proto.AppSettings,
): ScanReport =
    scanReportWithStrategyProbe(
        sessionId = sessionId,
        settings = settings,
        completionKind = StrategyProbeCompletionKind.DNS_TAMPERING_WITH_FALLBACK,
        resolverRecommendation = resolverRecommendationForCoordinator(),
    ).copy(
        results = scanReportWithResolverRecommendation(sessionId).results,
    )

@Suppress("UnusedParameter")
internal fun scanReportWithStrategyProbe(
    sessionId: String,
    settings: com.poyka.ripdpi.proto.AppSettings,
    profileId: String = "automatic-probing",
    suiteId: String = "quick_v1",
    auditAssessment: StrategyProbeAuditAssessment? = strategyProbeAuditAssessmentForCoordinator(),
    completionKind: StrategyProbeCompletionKind = StrategyProbeCompletionKind.NORMAL,
    tcpSucceededTargets: Int = 1,
    quicSucceededTargets: Int = 1,
    resolverRecommendation: ResolverRecommendation? = null,
    pilotBucketLabels: List<String> = listOf("control:neutral:success"),
): ScanReport =
    ScanReport(
        sessionId = sessionId,
        profileId = profileId,
        pathMode = ScanPathMode.RAW_PATH,
        startedAt = 10L,
        finishedAt = 20L,
        summary = "strategy probe",
        resolverRecommendation = resolverRecommendation,
        results =
            listOf(
                ProbeResult(
                    probeType = "http",
                    target = "example.org",
                    outcome = "success",
                ),
            ),
        strategyProbeReport =
            StrategyProbeReport(
                suiteId = suiteId,
                tcpCandidates =
                    listOf(
                        coordinatorStrategyCandidate(
                            id = "tcp-1",
                            label = "TCP candidate",
                            family = "tlsrec_split",
                            succeededTargets = tcpSucceededTargets,
                        ),
                    ),
                quicCandidates =
                    listOf(
                        coordinatorStrategyCandidate(
                            id = "quic-1",
                            label = "QUIC candidate",
                            family = "quic_realistic_burst",
                            succeededTargets = quicSucceededTargets,
                        ),
                    ),
                recommendation =
                    StrategyProbeRecommendation(
                        tcpCandidateId = "tcp-1",
                        tcpCandidateLabel = "TCP candidate",
                        quicCandidateId = "quic-1",
                        quicCandidateLabel = "QUIC candidate",
                        rationale = "best path",
                        recommendedProxyConfigJson = validRecommendedProxyConfigJson(),
                    ),
                completionKind = completionKind,
                auditAssessment = auditAssessment,
                pilotBucketLabels = pilotBucketLabels,
            ),
    )

private fun coordinatorStrategyCandidate(
    id: String,
    label: String,
    family: String,
    succeededTargets: Int,
): StrategyProbeCandidateSummary =
    StrategyProbeCandidateSummary(
        id = id,
        label = label,
        family = family,
        emitterTier = productionEmitterForTests,
        proxyConfigJson = validRecommendedProxyConfigJson(),
        outcome = "success",
        rationale = "best",
        succeededTargets = succeededTargets,
        totalTargets = 1,
        weightedSuccessScore = 10,
        totalWeight = 10,
        qualityScore = 10,
        executionEvidenceComplete = true,
        runtimeTerminalStatus = StrategyProbeRuntimeTerminalStatus.CLEAN_SHUTDOWN,
        domainOutcomes =
            listOf(
                StrategyProbeDomainOutcome(domain = "control.example", succeeded = true, isControl = true),
            ),
    )

internal fun strategyProbeAuditAssessmentForCoordinator(
    confidenceLevel: StrategyProbeAuditConfidenceLevel = StrategyProbeAuditConfidenceLevel.HIGH,
    matrixCoveragePercent: Int = 100,
    winnerCoveragePercent: Int = 100,
): StrategyProbeAuditAssessment =
    StrategyProbeAuditAssessment(
        dnsShortCircuited = false,
        coverage =
            StrategyProbeAuditCoverage(
                tcpCandidatesPlanned = 2,
                tcpCandidatesExecuted = 2,
                tcpCandidatesSkipped = 0,
                tcpCandidatesNotApplicable = 0,
                quicCandidatesPlanned = 2,
                quicCandidatesExecuted = 2,
                quicCandidatesSkipped = 0,
                quicCandidatesNotApplicable = 0,
                tcpWinnerSucceededTargets = 1,
                tcpWinnerTotalTargets = 1,
                quicWinnerSucceededTargets = 1,
                quicWinnerTotalTargets = 1,
                matrixCoveragePercent = matrixCoveragePercent,
                winnerCoveragePercent = winnerCoveragePercent,
            ),
        confidence =
            StrategyProbeAuditConfidence(
                level = confidenceLevel,
                score = 100,
                rationale = "Matrix coverage and winner strength are consistent",
            ),
    )

internal fun resolverRecommendationForCoordinator(): ResolverRecommendation =
    ResolverRecommendation(
        triggerOutcome = "dns_substitution",
        selectedResolverId = "cloudflare",
        selectedProtocol = "doh",
        selectedEndpoint = "https://cloudflare-dns.com/dns-query",
        rationale = "DNS tampering detected",
    )

internal fun decodeRuntimeDns(request: EngineScanRequestWire) =
    requireNotNull(
        requireNotNull(
            decodeRipDpiProxyUiPreferences(requireNotNull(request.strategyProbe?.baseProxyConfigJson)),
        ).runtimeContext?.encryptedDns,
    )

internal fun strategyProbeFingerprint(
    ssid: String,
    gateway: String,
) = com.poyka.ripdpi.data.network.NetworkFingerprint(
    transport = "wifi",
    networkValidated = true,
    captivePortalDetected = false,
    privateDnsMode = "system",
    dnsServers = listOf("1.1.1.1"),
    wifi =
        com.poyka.ripdpi.data.network.WifiNetworkIdentityTuple(
            ssid = ssid,
            bssid = "aa:bb:cc:dd:ee:ff",
            gateway = gateway,
        ),
)
