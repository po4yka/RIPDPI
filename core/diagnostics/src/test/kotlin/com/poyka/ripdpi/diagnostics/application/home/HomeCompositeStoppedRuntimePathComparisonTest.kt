package com.poyka.ripdpi.diagnostics.application.home

import com.poyka.ripdpi.data.NetworkHandoverEvent
import com.poyka.ripdpi.data.NetworkHandoverMonitor
import com.poyka.ripdpi.data.diagnostics.schema.scan.DiagnosticContextEntity
import com.poyka.ripdpi.data.network.NetworkHandoverEvent
import com.poyka.ripdpi.data.network.NetworkHandoverMonitor
import com.poyka.ripdpi.data.status.AppStatus
import com.poyka.ripdpi.data.status.Mode
import com.poyka.ripdpi.data.status.RawPathExecutionResult
import com.poyka.ripdpi.diagnostics.DiagnosticsHomeWorkflowService
import com.poyka.ripdpi.diagnostics.DiagnosticsScanController
import com.poyka.ripdpi.diagnostics.DiagnosticsScanTargetOverrides
import com.poyka.ripdpi.diagnostics.application.execution.DiagnosticsHomeRunLease
import com.poyka.ripdpi.diagnostics.application.home.stage.HomeDiagnosticsRunPersistence
import com.poyka.ripdpi.diagnostics.application.home.stage.NoopHomeAnalysisAugmentationSource
import com.poyka.ripdpi.diagnostics.application.home.stage.NoopHomeDetectionStageRunner
import com.poyka.ripdpi.diagnostics.application.home.stage.NoopHomeDetectorCatalogSource
import com.poyka.ripdpi.diagnostics.application.planning.CachedProbeOutcome
import com.poyka.ripdpi.diagnostics.application.planning.ProbeResultCache
import com.poyka.ripdpi.diagnostics.evidence.comparison.ComparisonScanCoordinator
import com.poyka.ripdpi.diagnostics.evidence.context.FakeDiagnosticsHistoryStores
import com.poyka.ripdpi.diagnostics.evidence.context.FakeServiceStateStore
import com.poyka.ripdpi.diagnostics.evidence.context.NoopNetworkEdgePreferenceStore
import com.poyka.ripdpi.diagnostics.evidence.context.TestDiagnosticsHistoryClock
import com.poyka.ripdpi.diagnostics.evidence.context.UnavailableVpnRouteEvidenceProvider
import com.poyka.ripdpi.diagnostics.evidence.context.completedRawPathExecutionResult
import com.poyka.ripdpi.diagnostics.evidence.context.diagnosticsSession
import com.poyka.ripdpi.diagnostics.evidence.context.diagnosticsTestJson
import com.poyka.ripdpi.diagnostics.model.ScanPathMode
import com.poyka.ripdpi.diagnostics.model.home.DiagnosticsHomeAuditOutcome
import com.poyka.ripdpi.diagnostics.model.home.DiagnosticsHomeCompositeStageStatus
import com.poyka.ripdpi.diagnostics.model.home.DiagnosticsHomeVerificationOutcome
import com.poyka.ripdpi.diagnostics.model.scan.DiagnosticsManualScanResolution
import com.poyka.ripdpi.diagnostics.model.scan.DiagnosticsManualScanStartResult
import com.poyka.ripdpi.diagnostics.model.scan.HiddenProbeConflictAction
import com.poyka.ripdpi.diagnostics.presentation.DiagnosticsBoundaryMapper
import com.poyka.ripdpi.diagnostics.queries.DefaultDiagnosticsTimelineSource
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class HomeCompositeStoppedRuntimePathComparisonTest {
    @Test
    fun `newer user stop after raw stages marks physical path comparison unavailable`() =
        runTest {
            val json = diagnosticsTestJson()
            val stores = FakeDiagnosticsHistoryStores()
            val serviceStateStore = FakeServiceStateStore(AppStatus.Running to Mode.Proxy)
            val timelineSource =
                DefaultDiagnosticsTimelineSource(
                    profileCatalog = stores,
                    scanRecordStore = stores,
                    artifactReadStore = stores,
                    bypassUsageHistoryStore = stores,
                    mapper = DiagnosticsBoundaryMapper(json),
                    scope = backgroundScope,
                    json = json,
                )
            var nextSessionId = 0
            var inPathStarts = 0
            val scanController =
                object : DiagnosticsScanController {
                    override val hiddenAutomaticProbeActive = MutableStateFlow(false)

                    override suspend fun startScan(
                        pathMode: ScanPathMode,
                        selectedProfileId: String?,
                        skipActiveScanCheck: Boolean,
                        allowSensitiveProfileStart: Boolean,
                        scanDeadlineMs: Long?,
                        maxCandidates: Int?,
                        targetOverrides: DiagnosticsScanTargetOverrides?,
                    ): DiagnosticsManualScanStartResult {
                        if (pathMode == ScanPathMode.IN_PATH) inPathStarts += 1
                        nextSessionId += 1
                        val sessionId = "scan-$nextSessionId"
                        stores.sessionsState.value =
                            stores.sessionsState.value +
                            diagnosticsSession(
                                id = sessionId,
                                profileId = requireNotNull(selectedProfileId),
                                pathMode = pathMode.name,
                                summary = "$selectedProfileId complete",
                            )
                        if (pathMode == ScanPathMode.RAW_PATH) {
                            stores.publishRawPathSettlementContext(sessionId, json)
                        }
                        if (selectedProfileId == "ru-dpi-full") {
                            serviceStateStore.setStatus(AppStatus.Halted, Mode.Proxy)
                        }
                        return DiagnosticsManualScanStartResult.Started(sessionId)
                    }

                    override suspend fun resolveHiddenProbeConflict(
                        requestId: String,
                        action: HiddenProbeConflictAction,
                    ): DiagnosticsManualScanResolution = error("unused")

                    override suspend fun cancelActiveScan() = Unit

                    override suspend fun setActiveProfile(profileId: String) = Unit
                }
            val service =
                DefaultDiagnosticsHomeCompositeRunService(
                    detectionStageRunner = NoopHomeDetectionStageRunner,
                    detectorCatalogSource = NoopHomeDetectorCatalogSource,
                    analysisAugmentationSource = NoopHomeAnalysisAugmentationSource,
                    networkEdgePreferenceStore = NoopNetworkEdgePreferenceStore,
                    diagnosticsProfileCatalog = stores,
                    diagnosticsHomeWorkflowService =
                        object : DiagnosticsHomeWorkflowService {
                            override suspend fun currentFingerprintHash(): String = "fingerprint"

                            override suspend fun finalizeHomeAudit(sessionId: String) =
                                DiagnosticsHomeAuditOutcome(
                                    sessionId = sessionId,
                                    actionable = false,
                                    headline = "Audit complete",
                                    summary = "Audit complete",
                                )

                            override suspend fun summarizeVerification(
                                sessionId: String,
                            ): DiagnosticsHomeVerificationOutcome = error("unused")
                        },
                    persistencePorts =
                        HomeCompositePersistencePorts(
                            scanRecordStore = stores,
                            comparisonScanCoordinator = ComparisonScanCoordinator(),
                            homeRunPersistence =
                                HomeDiagnosticsRunPersistence(
                                    stores,
                                    TestDiagnosticsHistoryClock(),
                                    json,
                                ),
                            probeResultCache = StoppedRuntimeProbeResultCache,
                        ),
                    networkScopeFactory = stableHomeNetworkScopeFactory(),
                    networkHandoverMonitor =
                        object : NetworkHandoverMonitor {
                            override val events = MutableSharedFlow<NetworkHandoverEvent>()
                        },
                    serviceStateStore = serviceStateStore,
                    vpnRouteEvidenceProvider = UnavailableVpnRouteEvidenceProvider,
                    stageExecutor =
                        HomeCompositeStageExecutor(
                            scanController,
                            timelineSource,
                            serviceStateStore,
                            homeRunLease = DiagnosticsHomeRunLease(),
                        ),
                    json = json,
                    scope = backgroundScope,
                )

            val run = service.startHomeAnalysis()
            advanceUntilIdle()
            val outcome = service.finalizeHomeRun(run.runId)

            assertEquals(
                0 to DiagnosticsHomeCompositeStageStatus.UNAVAILABLE,
                inPathStarts to outcome.stageSummaries.single { it.stageKey == "path_comparison" }.status,
            )
        }
}

private object StoppedRuntimeProbeResultCache : ProbeResultCache {
    override suspend fun lookup(fingerprintHash: String): CachedProbeOutcome? = null

    override suspend fun store(outcome: CachedProbeOutcome) = Unit

    override suspend fun evict(fingerprintHash: String) = Unit

    override suspend fun clear() = Unit
}

private fun FakeDiagnosticsHistoryStores.publishRawPathSettlementContext(
    sessionId: String,
    json: kotlinx.serialization.json.Json,
) {
    contextsState.value =
        contextsState.value +
        DiagnosticContextEntity(
            id = "raw-path-settlement:$sessionId",
            sessionId = sessionId,
            contextKind = "post_runtime_restore",
            payloadJson =
                json.encodeToString(
                    RawPathExecutionResult.serializer(),
                    completedRawPathExecutionResult(),
                ),
            capturedAt = 30L,
        )
}
