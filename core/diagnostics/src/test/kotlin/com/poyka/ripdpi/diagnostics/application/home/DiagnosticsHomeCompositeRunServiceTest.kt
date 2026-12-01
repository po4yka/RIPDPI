package com.poyka.ripdpi.diagnostics.application.home

import com.poyka.ripdpi.data.NetworkHandoverEvent
import com.poyka.ripdpi.data.NetworkHandoverMonitor
import com.poyka.ripdpi.data.network.NetworkFingerprint
import com.poyka.ripdpi.data.network.NetworkHandoverEvent
import com.poyka.ripdpi.data.network.NetworkHandoverMonitor
import com.poyka.ripdpi.data.status.AppStatus
import com.poyka.ripdpi.data.status.Mode
import com.poyka.ripdpi.diagnostics.DiagnosticsHomeWorkflowService
import com.poyka.ripdpi.diagnostics.DiagnosticsScanController
import com.poyka.ripdpi.diagnostics.DiagnosticsScanTargetOverrides
import com.poyka.ripdpi.diagnostics.DiagnosticsTimelineSource
import com.poyka.ripdpi.diagnostics.application.execution.DiagnosticsHomeRunLease
import com.poyka.ripdpi.diagnostics.application.home.stage.HomeCompositeStageSpec
import com.poyka.ripdpi.diagnostics.application.home.stage.HomeDiagnosticsRunPersistence
import com.poyka.ripdpi.diagnostics.application.home.stage.NoopHomeAnalysisAugmentationSource
import com.poyka.ripdpi.diagnostics.application.home.stage.NoopHomeDetectionStageRunner
import com.poyka.ripdpi.diagnostics.application.home.stage.NoopHomeDetectorCatalogSource
import com.poyka.ripdpi.diagnostics.application.planning.CachedProbeOutcome
import com.poyka.ripdpi.diagnostics.application.planning.ProbeResultCache
import com.poyka.ripdpi.diagnostics.domain.DiagnosticConnectionSession
import com.poyka.ripdpi.diagnostics.domain.DiagnosticContextSnapshot
import com.poyka.ripdpi.diagnostics.domain.DiagnosticEvent
import com.poyka.ripdpi.diagnostics.domain.DiagnosticExportRecord
import com.poyka.ripdpi.diagnostics.domain.DiagnosticNetworkSnapshot
import com.poyka.ripdpi.diagnostics.domain.DiagnosticProfile
import com.poyka.ripdpi.diagnostics.domain.DiagnosticScanSession
import com.poyka.ripdpi.diagnostics.domain.DiagnosticTelemetrySample
import com.poyka.ripdpi.diagnostics.domain.toEngineScanReportWire
import com.poyka.ripdpi.diagnostics.evidence.comparison.ComparisonScanCoordinator
import com.poyka.ripdpi.diagnostics.evidence.context.ControllableNetworkHandoverMonitor
import com.poyka.ripdpi.diagnostics.evidence.context.FakeDiagnosticsHistoryStores
import com.poyka.ripdpi.diagnostics.evidence.context.FakeServiceStateStore
import com.poyka.ripdpi.diagnostics.evidence.context.NoopNetworkEdgePreferenceStore
import com.poyka.ripdpi.diagnostics.evidence.context.TestDiagnosticsHistoryClock
import com.poyka.ripdpi.diagnostics.evidence.context.UnavailableVpnRouteEvidenceProvider
import com.poyka.ripdpi.diagnostics.evidence.context.completedRawPathExecutionResult
import com.poyka.ripdpi.diagnostics.evidence.context.diagnosticsSession
import com.poyka.ripdpi.diagnostics.evidence.context.diagnosticsTestJson
import com.poyka.ripdpi.diagnostics.model.DomainObservationFact
import com.poyka.ripdpi.diagnostics.model.ObservationFact
import com.poyka.ripdpi.diagnostics.model.ObservationKind
import com.poyka.ripdpi.diagnostics.model.ScanKind
import com.poyka.ripdpi.diagnostics.model.ScanPathMode
import com.poyka.ripdpi.diagnostics.model.ScanProgress
import com.poyka.ripdpi.diagnostics.model.ScanReport
import com.poyka.ripdpi.diagnostics.model.StrategyProbeRecommendation
import com.poyka.ripdpi.diagnostics.model.StrategyProbeReport
import com.poyka.ripdpi.diagnostics.model.StrategyProbeTargetSelection
import com.poyka.ripdpi.diagnostics.model.TransportFailureKind
import com.poyka.ripdpi.diagnostics.model.home.DiagnosticsAppliedSetting
import com.poyka.ripdpi.diagnostics.model.home.DiagnosticsHomeAuditOutcome
import com.poyka.ripdpi.diagnostics.model.home.DiagnosticsHomeCompositeProgress
import com.poyka.ripdpi.diagnostics.model.home.DiagnosticsHomeCompositeRunStatus
import com.poyka.ripdpi.diagnostics.model.home.DiagnosticsHomeCompositeStageStatus
import com.poyka.ripdpi.diagnostics.model.home.DiagnosticsHomeCompositeStageSummary
import com.poyka.ripdpi.diagnostics.model.home.DiagnosticsHomeRunTerminatedException
import com.poyka.ripdpi.diagnostics.model.home.DiagnosticsHomeVerificationOutcome
import com.poyka.ripdpi.diagnostics.model.scan.DiagnosticsManualScanResolution
import com.poyka.ripdpi.diagnostics.model.scan.DiagnosticsManualScanStartResult
import com.poyka.ripdpi.diagnostics.model.scan.DiagnosticsScanStartRejectedException
import com.poyka.ripdpi.diagnostics.model.scan.DiagnosticsScanStartRejectionReason
import com.poyka.ripdpi.diagnostics.model.scan.HiddenProbeConflictAction
import com.poyka.ripdpi.diagnostics.presentation.ScanCompletedWithPartialResultsSummary
import com.poyka.ripdpi.diagnostics.strategy.BypassApproachSummary
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.yield
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class DiagnosticsHomeCompositeRunCancellationTest {
    @Test
    fun `cancelHomeRun cancels the engine and publishes a terminal state`() =
        runTest {
            val stores = FakeDiagnosticsHistoryStores()
            val timelineSource = MutableDiagnosticsTimelineSource()
            var cancelCalls = 0
            val cancelStarted = CompletableDeferred<Unit>()
            val allowCancelToFinish = CompletableDeferred<Unit>()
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
                    ): DiagnosticsManualScanStartResult = DiagnosticsManualScanStartResult.Started("active-session")

                    override suspend fun resolveHiddenProbeConflict(
                        requestId: String,
                        action: HiddenProbeConflictAction,
                    ): DiagnosticsManualScanResolution = error("unused")

                    override suspend fun cancelActiveScan() {
                        cancelCalls += 1
                        stores.sessionsState.value =
                            stores.sessionsState.value +
                            diagnosticsSession(
                                id = "active-session",
                                profileId = "automatic-audit",
                                pathMode = ScanPathMode.RAW_PATH.name,
                                summary = "completed during cancellation",
                            )
                        timelineSource.sessions.value =
                            timelineSource.sessions.value +
                            DiagnosticScanSession(
                                id = "active-session",
                                profileId = "automatic-audit",
                                pathMode = ScanPathMode.RAW_PATH.name,
                                serviceMode = "VPN",
                                status = "completed",
                                summary = "completed during cancellation",
                                startedAt = 10L,
                                finishedAt = 20L,
                            )
                        cancelStarted.complete(Unit)
                        allowCancelToFinish.await()
                        yield()
                    }

                    override suspend fun setActiveProfile(profileId: String) = Unit
                }
            val workflowService =
                object : DiagnosticsHomeWorkflowService {
                    override suspend fun currentFingerprintHash(): String = "fp-cancel"

                    override suspend fun finalizeHomeAudit(sessionId: String): DiagnosticsHomeAuditOutcome =
                        error("cancelled run must not finalize")

                    override suspend fun summarizeVerification(sessionId: String): DiagnosticsHomeVerificationOutcome =
                        error("unused")
                }
            val serviceStateStore = FakeServiceStateStore(AppStatus.Running to Mode.VPN)
            val service =
                DefaultDiagnosticsHomeCompositeRunService(
                    detectionStageRunner = NoopHomeDetectionStageRunner,
                    detectorCatalogSource = NoopHomeDetectorCatalogSource,
                    analysisAugmentationSource = NoopHomeAnalysisAugmentationSource,
                    networkEdgePreferenceStore = NoopNetworkEdgePreferenceStore,
                    diagnosticsProfileCatalog = stores,
                    diagnosticsHomeWorkflowService = workflowService,
                    persistencePorts =
                        HomeCompositePersistencePorts(
                            scanRecordStore = stores,
                            comparisonScanCoordinator = ComparisonScanCoordinator(),
                            homeRunPersistence =
                                HomeDiagnosticsRunPersistence(
                                    stores,
                                    TestDiagnosticsHistoryClock(),
                                    diagnosticsTestJson(),
                                ),
                            probeResultCache = NoOpProbeResultCache(),
                        ),
                    networkHandoverMonitor = NoOpNetworkHandoverMonitor(),
                    networkScopeFactory = stableHomeNetworkScopeFactory(),
                    serviceStateStore = serviceStateStore,
                    vpnRouteEvidenceProvider = UnavailableVpnRouteEvidenceProvider,
                    stageExecutor =
                        HomeCompositeStageExecutor(
                            diagnosticsScanController = scanController,
                            diagnosticsTimelineSource = timelineSource,
                            serviceStateStore = serviceStateStore,
                            homeRunLease = DiagnosticsHomeRunLease(),
                        ),
                    json = diagnosticsTestJson(),
                    scope = backgroundScope,
                )

            val started = service.startHomeAnalysis()
            runCurrent()
            val duplicateStartError = runCatching { service.startHomeAnalysis() }.exceptionOrNull()
            assertTrue(duplicateStartError is DiagnosticsScanStartRejectedException)
            assertEquals(
                DiagnosticsScanStartRejectionReason.ScanAlreadyActive,
                (duplicateStartError as DiagnosticsScanStartRejectedException).reason,
            )
            val cancellationJob = backgroundScope.launch { service.cancelHomeRun(started.runId) }
            cancelStarted.await()
            val teardownStartError = runCatching { service.startHomeAnalysis() }.exceptionOrNull()
            assertTrue(teardownStartError is DiagnosticsScanStartRejectedException)
            assertEquals(
                DiagnosticsHomeCompositeRunStatus.RUNNING,
                service.observeHomeRun(started.runId).first().status,
            )
            allowCancelToFinish.complete(Unit)
            cancellationJob.join()

            val progress = service.observeHomeRun(started.runId).first()
            assertEquals(1, cancelCalls)
            assertEquals(DiagnosticsHomeCompositeRunStatus.CANCELLED, progress.status)
            assertEquals(null, progress.activeStageIndex)
            assertEquals(null, progress.activeSessionId)
            val finalizeError = runCatching { service.finalizeHomeRun(started.runId) }.exceptionOrNull()
            assertTrue(finalizeError is DiagnosticsHomeRunTerminatedException)
            assertEquals(
                DiagnosticsHomeCompositeRunStatus.CANCELLED,
                (finalizeError as DiagnosticsHomeRunTerminatedException).status,
            )
        }

    @Test
    fun `cancelHomeRun fails when partial report retrieval fails`() =
        runTest {
            val stores = FakeDiagnosticsHistoryStores()
            val timelineSource = MutableDiagnosticsTimelineSource()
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
                    ): DiagnosticsManualScanStartResult = DiagnosticsManualScanStartResult.Started("active-session")

                    override suspend fun resolveHiddenProbeConflict(
                        requestId: String,
                        action: HiddenProbeConflictAction,
                    ): DiagnosticsManualScanResolution = error("unused")

                    override suspend fun cancelActiveScan() =
                        throw java.io.IOException("partial report retrieval failed")

                    override suspend fun setActiveProfile(profileId: String) = Unit
                }
            val workflowService =
                object : DiagnosticsHomeWorkflowService {
                    override suspend fun currentFingerprintHash(): String = "fp-cancel-failure"

                    override suspend fun finalizeHomeAudit(sessionId: String): DiagnosticsHomeAuditOutcome =
                        error("cancelled run must not finalize")

                    override suspend fun summarizeVerification(sessionId: String): DiagnosticsHomeVerificationOutcome =
                        error("unused")
                }
            val serviceStateStore = FakeServiceStateStore(AppStatus.Running to Mode.VPN)
            val service =
                DefaultDiagnosticsHomeCompositeRunService(
                    detectionStageRunner = NoopHomeDetectionStageRunner,
                    detectorCatalogSource = NoopHomeDetectorCatalogSource,
                    analysisAugmentationSource = NoopHomeAnalysisAugmentationSource,
                    networkEdgePreferenceStore = NoopNetworkEdgePreferenceStore,
                    diagnosticsProfileCatalog = stores,
                    diagnosticsHomeWorkflowService = workflowService,
                    persistencePorts =
                        HomeCompositePersistencePorts(
                            scanRecordStore = stores,
                            comparisonScanCoordinator = ComparisonScanCoordinator(),
                            homeRunPersistence =
                                HomeDiagnosticsRunPersistence(
                                    stores,
                                    TestDiagnosticsHistoryClock(),
                                    diagnosticsTestJson(),
                                ),
                            probeResultCache = NoOpProbeResultCache(),
                        ),
                    networkHandoverMonitor = NoOpNetworkHandoverMonitor(),
                    networkScopeFactory = stableHomeNetworkScopeFactory(),
                    serviceStateStore = serviceStateStore,
                    vpnRouteEvidenceProvider = UnavailableVpnRouteEvidenceProvider,
                    stageExecutor =
                        HomeCompositeStageExecutor(
                            diagnosticsScanController = scanController,
                            diagnosticsTimelineSource = timelineSource,
                            serviceStateStore = serviceStateStore,
                            homeRunLease = DiagnosticsHomeRunLease(),
                        ),
                    json = diagnosticsTestJson(),
                    scope = backgroundScope,
                )

            val started = service.startHomeAnalysis()
            runCurrent()
            val failure = runCatching { service.cancelHomeRun(started.runId) }.exceptionOrNull()

            assertTrue(failure is java.io.IOException)
            assertEquals("partial report retrieval failed", failure?.message)
            assertEquals(
                DiagnosticsHomeCompositeRunStatus.FAILED,
                service.observeHomeRun(started.runId).first().status,
            )
        }

    @Test
    fun `cancelRunStages reports a session cancellation failure after cancelling the rest`() =
        runTest {
            val cancelledSessionIds = mutableListOf<String>()
            val controller =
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
                    ): DiagnosticsManualScanStartResult = error("unused")

                    override suspend fun resolveHiddenProbeConflict(
                        requestId: String,
                        action: HiddenProbeConflictAction,
                    ): DiagnosticsManualScanResolution = error("unused")

                    override suspend fun cancelActiveScan() = error("run-scoped cancellation required")

                    override suspend fun cancelScan(sessionId: String) {
                        cancelledSessionIds += sessionId
                        if (sessionId == "session-one") throw java.io.IOException("partial report retrieval failed")
                    }

                    override suspend fun setActiveProfile(profileId: String) = Unit
                }
            val progressState =
                MutableStateFlow(
                    mapOf(
                        "parallel-run" to
                            DiagnosticsHomeCompositeProgress(
                                runId = "parallel-run",
                                stages =
                                    listOf(
                                        DiagnosticsHomeCompositeStageSummary(
                                            stageKey = "one",
                                            stageLabel = "One",
                                            profileId = "one",
                                            pathMode = ScanPathMode.RAW_PATH,
                                            status = DiagnosticsHomeCompositeStageStatus.RUNNING,
                                            headline = "running",
                                            summary = "running",
                                            sessionId = "session-one",
                                        ),
                                        DiagnosticsHomeCompositeStageSummary(
                                            stageKey = "two",
                                            stageLabel = "Two",
                                            profileId = "two",
                                            pathMode = ScanPathMode.RAW_PATH,
                                            status = DiagnosticsHomeCompositeStageStatus.RUNNING,
                                            headline = "running",
                                            summary = "running",
                                            sessionId = "session-two",
                                        ),
                                    ),
                            ),
                    ),
                )
            val executor =
                HomeCompositeStageExecutor(
                    diagnosticsScanController = controller,
                    diagnosticsTimelineSource = MutableDiagnosticsTimelineSource(),
                    serviceStateStore = FakeServiceStateStore(AppStatus.Running to Mode.VPN),
                    homeRunLease = DiagnosticsHomeRunLease(),
                )

            val failure = runCatching { executor.cancelRunStages("parallel-run", progressState) }.exceptionOrNull()

            assertEquals(listOf("session-one", "session-two"), cancelledSessionIds)
            assertTrue(failure is java.io.IOException)
            assertEquals("partial report retrieval failed", failure?.message)
        }

    @Test
    fun `failed terminal progress cannot wait forever for an outcome`() {
        val error =
            runCatching {
                DiagnosticsHomeCompositeProgress(
                    runId = "failed-run",
                    status = DiagnosticsHomeCompositeRunStatus.FAILED,
                ).outcomeOrThrowIfTerminal()
            }.exceptionOrNull()

        assertTrue(error is DiagnosticsHomeRunTerminatedException)
        assertEquals(DiagnosticsHomeCompositeRunStatus.FAILED, (error as DiagnosticsHomeRunTerminatedException).status)
    }
}

private data class SerializedLifecycleFixture(
    val service: DefaultDiagnosticsHomeCompositeRunService,
    val tracker: SerializedLifecycleTracker,
)

private class SerializedLifecycleTracker(
    private val stores: FakeDiagnosticsHistoryStores,
    private val timelineSource: MutableDiagnosticsTimelineSource,
) {
    val allowMiddleStagesToFinish = CompletableDeferred<Unit>()
    val firstMiddleStageStarted = CompletableDeferred<Unit>()
    val startedProfiles = mutableListOf<String>()
    var maxActiveLifecycleSensitiveScans = 0
        private set
    private var activeLifecycleSensitiveScans = 0

    suspend fun recordStart(
        profileId: String?,
        sessionId: String,
    ) {
        val resolvedProfileId = requireNotNull(profileId)
        startedProfiles += resolvedProfileId
        if (resolvedProfileId != "automatic-audit") {
            activeLifecycleSensitiveScans += 1
            maxActiveLifecycleSensitiveScans = maxOf(maxActiveLifecycleSensitiveScans, activeLifecycleSensitiveScans)
            firstMiddleStageStarted.complete(Unit)
            allowMiddleStagesToFinish.await()
            activeLifecycleSensitiveScans -= 1
        }
        val session =
            diagnosticsSession(
                id = sessionId,
                profileId = resolvedProfileId,
                pathMode = ScanPathMode.RAW_PATH.name,
                summary = "$resolvedProfileId complete",
            )
        stores.sessionsState.value = stores.sessionsState.value + session
        timelineSource.sessions.value =
            timelineSource.sessions.value + serializedDiagnosticScanSession(sessionId, resolvedProfileId)
    }
}

private fun serializedDiagnosticScanSession(
    sessionId: String,
    profileId: String,
) = DiagnosticScanSession(
    id = sessionId,
    profileId = profileId,
    pathMode = ScanPathMode.RAW_PATH.name,
    serviceMode = "VPN",
    status = "completed",
    summary = "Completed",
    startedAt = 10L,
    finishedAt = 20L,
)

private fun serializedLifecycleFixture(scope: CoroutineScope): SerializedLifecycleFixture {
    val stores = FakeDiagnosticsHistoryStores()
    val timelineSource = MutableDiagnosticsTimelineSource()
    val tracker = SerializedLifecycleTracker(stores, timelineSource)
    val serviceStateStore = FakeServiceStateStore(AppStatus.Running to Mode.VPN)
    val service =
        DefaultDiagnosticsHomeCompositeRunService(
            detectionStageRunner = NoopHomeDetectionStageRunner,
            detectorCatalogSource = NoopHomeDetectorCatalogSource,
            analysisAugmentationSource = NoopHomeAnalysisAugmentationSource,
            networkEdgePreferenceStore = NoopNetworkEdgePreferenceStore,
            diagnosticsProfileCatalog = stores,
            diagnosticsHomeWorkflowService = serializedLifecycleWorkflowService(),
            persistencePorts = serializedLifecyclePersistencePorts(stores),
            networkHandoverMonitor = NoOpNetworkHandoverMonitor(),
            networkScopeFactory = stableHomeNetworkScopeFactory(),
            serviceStateStore = serviceStateStore,
            vpnRouteEvidenceProvider = UnavailableVpnRouteEvidenceProvider,
            stageExecutor =
                HomeCompositeStageExecutor(
                    diagnosticsScanController =
                        RecordingHomeCompositeScanController(timelineSource) { _, profileId, sessionId ->
                            tracker.recordStart(profileId, sessionId)
                        },
                    diagnosticsTimelineSource = timelineSource,
                    serviceStateStore = serviceStateStore,
                    homeRunLease = DiagnosticsHomeRunLease(),
                ),
            json = diagnosticsTestJson(),
            scope = scope,
        )
    return SerializedLifecycleFixture(service, tracker)
}

private fun serializedLifecycleWorkflowService(): DiagnosticsHomeWorkflowService =
    object : DiagnosticsHomeWorkflowService {
        override suspend fun currentFingerprintHash(): String = "fp-serialized"

        override suspend fun finalizeHomeAudit(sessionId: String): DiagnosticsHomeAuditOutcome =
            DiagnosticsHomeAuditOutcome(
                sessionId = sessionId,
                fingerprintHash = "fp-serialized",
                actionable = false,
                headline = "Analysis complete",
                summary = "No reusable settings found.",
            )

        override suspend fun summarizeVerification(sessionId: String): DiagnosticsHomeVerificationOutcome =
            error("unused")
    }

private fun serializedLifecyclePersistencePorts(stores: FakeDiagnosticsHistoryStores) =
    HomeCompositePersistencePorts(
        scanRecordStore = stores,
        comparisonScanCoordinator = ComparisonScanCoordinator(),
        homeRunPersistence =
            HomeDiagnosticsRunPersistence(
                stores,
                TestDiagnosticsHistoryClock(),
                diagnosticsTestJson(),
            ),
        probeResultCache = NoOpProbeResultCache(),
    )

@OptIn(ExperimentalCoroutinesApi::class)
class DiagnosticsHomeCompositeRunSettlementTest {
    @Test
    fun `superseded raw settlement cancels composite before later stages`() =
        runTest {
            val stores = FakeDiagnosticsHistoryStores()
            val timelineSource = MutableDiagnosticsTimelineSource()
            val scanController =
                RecordingHomeCompositeScanController(
                    timelineSource = timelineSource,
                    rawPathExecutionResult =
                        completedRawPathExecutionResult(
                            settlementOutcome =
                                com.poyka.ripdpi.data.status.RawPathExecutionSettlementOutcome.SupersededByUserStop,
                        ),
                    onStart = { _, profileId, sessionId ->
                        timelineSource.sessions.value =
                            timelineSource.sessions.value +
                            settlementDiagnosticScanSession(
                                sessionId = sessionId,
                                profileId = requireNotNull(profileId),
                                status = "failed",
                            )
                    },
                )
            val serviceStateStore = FakeServiceStateStore(AppStatus.Running to Mode.VPN)
            val service =
                DefaultDiagnosticsHomeCompositeRunService(
                    detectionStageRunner = NoopHomeDetectionStageRunner,
                    detectorCatalogSource = NoopHomeDetectorCatalogSource,
                    analysisAugmentationSource = NoopHomeAnalysisAugmentationSource,
                    networkEdgePreferenceStore = NoopNetworkEdgePreferenceStore,
                    diagnosticsProfileCatalog = stores,
                    diagnosticsHomeWorkflowService =
                        object : DiagnosticsHomeWorkflowService {
                            override suspend fun currentFingerprintHash(): String = "fp-superseded"

                            override suspend fun finalizeHomeAudit(sessionId: String): DiagnosticsHomeAuditOutcome =
                                error("superseded run must not finalize")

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
                                    diagnosticsTestJson(),
                                ),
                            probeResultCache = NoOpProbeResultCache(),
                        ),
                    networkHandoverMonitor = NoOpNetworkHandoverMonitor(),
                    networkScopeFactory = stableHomeNetworkScopeFactory(),
                    serviceStateStore = serviceStateStore,
                    vpnRouteEvidenceProvider = UnavailableVpnRouteEvidenceProvider,
                    stageExecutor =
                        HomeCompositeStageExecutor(
                            scanController,
                            timelineSource,
                            serviceStateStore,
                            homeRunLease = DiagnosticsHomeRunLease(),
                        ),
                    json = diagnosticsTestJson(),
                    scope = backgroundScope,
                )

            val started = service.startHomeAnalysis()
            val progress =
                service.observeHomeRun(started.runId).first {
                    it.status != DiagnosticsHomeCompositeRunStatus.RUNNING
                }

            assertEquals(DiagnosticsHomeCompositeRunStatus.CANCELLED, progress.status)
            assertEquals(listOf(ScanPathMode.RAW_PATH to "automatic-audit"), scanController.startedRequests)
        }
}

@OptIn(ExperimentalCoroutinesApi::class)
class DiagnosticsHomeCompositeRunServiceTest {
    @Test
    fun `home analysis serializes lifecycle sensitive profile scans in stage order`() =
        runTest {
            val fixture = serializedLifecycleFixture(backgroundScope)

            val started = fixture.service.startHomeAnalysis()
            fixture.tracker.firstMiddleStageStarted.await()
            runCurrent()

            assertEquals(1, fixture.tracker.maxActiveLifecycleSensitiveScans)

            fixture.tracker.allowMiddleStagesToFinish.complete(Unit)
            advanceUntilIdle()
            fixture.service.finalizeHomeRun(started.runId)

            assertEquals(
                listOf(
                    "automatic-audit",
                    "default",
                    "ip-family-connectivity",
                    "http3-connectivity",
                    "pmtu-connectivity",
                    "ru-throttling",
                    "ru-circumvention",
                    "ru-dpi-full",
                    "ru-dpi-strategy",
                ),
                fixture.tracker.startedProfiles,
            )
        }

    @Test
    fun `startHomeAnalysis runs fixed stage order and keeps actionable audit recommendation`() =
        runTest {
            val stores = FakeDiagnosticsHistoryStores()
            val timelineSource = MutableDiagnosticsTimelineSource()
            val scanController =
                RecordingHomeCompositeScanController(
                    timelineSource = timelineSource,
                    onStart = { _, profileId, sessionId ->
                        val session =
                            diagnosticsSession(
                                id = sessionId,
                                profileId = requireNotNull(profileId),
                                pathMode = ScanPathMode.RAW_PATH.name,
                                summary = "$profileId complete",
                            )
                        stores.sessionsState.value = stores.sessionsState.value + session
                        timelineSource.sessions.value =
                            timelineSource.sessions.value + diagnosticScanSession(sessionId, profileId, "completed")
                    },
                )
            val workflowService =
                object : DiagnosticsHomeWorkflowService {
                    override suspend fun currentFingerprintHash(): String = "fp-1"

                    override suspend fun finalizeHomeAudit(sessionId: String): DiagnosticsHomeAuditOutcome =
                        DiagnosticsHomeAuditOutcome(
                            sessionId = sessionId,
                            fingerprintHash = "fp-1",
                            actionable = true,
                            headline = "Analysis complete and settings applied",
                            summary = "Reusable settings found.",
                            recommendationSummary = "TCP split + QUIC fake",
                            appliedSettings = listOf(DiagnosticsAppliedSetting("TCP/TLS lane", "Split")),
                        )

                    override suspend fun summarizeVerification(sessionId: String): DiagnosticsHomeVerificationOutcome =
                        error("unused")
                }
            val serviceStateStore = FakeServiceStateStore(AppStatus.Running to Mode.VPN)
            val service =
                DefaultDiagnosticsHomeCompositeRunService(
                    detectionStageRunner = NoopHomeDetectionStageRunner,
                    detectorCatalogSource = NoopHomeDetectorCatalogSource,
                    analysisAugmentationSource = NoopHomeAnalysisAugmentationSource,
                    networkEdgePreferenceStore = NoopNetworkEdgePreferenceStore,
                    diagnosticsProfileCatalog = stores,
                    diagnosticsHomeWorkflowService = workflowService,
                    persistencePorts =
                        HomeCompositePersistencePorts(
                            scanRecordStore = stores,
                            comparisonScanCoordinator = ComparisonScanCoordinator(),
                            homeRunPersistence =
                                HomeDiagnosticsRunPersistence(
                                    stores,
                                    TestDiagnosticsHistoryClock(),
                                    diagnosticsTestJson(),
                                ),
                            probeResultCache = NoOpProbeResultCache(),
                        ),
                    networkHandoverMonitor = NoOpNetworkHandoverMonitor(),
                    networkScopeFactory = stableHomeNetworkScopeFactory(),
                    serviceStateStore = serviceStateStore,
                    vpnRouteEvidenceProvider = UnavailableVpnRouteEvidenceProvider,
                    stageExecutor =
                        HomeCompositeStageExecutor(
                            diagnosticsScanController = scanController,
                            diagnosticsTimelineSource = timelineSource,
                            serviceStateStore = serviceStateStore,
                            homeRunLease = DiagnosticsHomeRunLease(),
                        ),
                    json = diagnosticsTestJson(),
                    scope = backgroundScope,
                )

            val started = service.startHomeAnalysis()
            advanceUntilIdle()
            val outcome = service.finalizeHomeRun(started.runId)

            assertEquals(
                listOf(
                    ScanPathMode.RAW_PATH to "automatic-audit",
                    ScanPathMode.RAW_PATH to "default",
                    ScanPathMode.RAW_PATH to "ip-family-connectivity",
                    ScanPathMode.RAW_PATH to "http3-connectivity",
                    ScanPathMode.RAW_PATH to "pmtu-connectivity",
                    ScanPathMode.RAW_PATH to "ru-throttling",
                    ScanPathMode.RAW_PATH to "ru-circumvention",
                    ScanPathMode.RAW_PATH to "ru-dpi-full",
                    ScanPathMode.RAW_PATH to "ru-dpi-strategy",
                ),
                scanController.startedRequests,
            )
            assertTrue(outcome.actionable)
            assertEquals("scan-1", outcome.recommendedSessionId)
            assertEquals(9, outcome.completedStageCount)
            assertEquals(2, outcome.failedStageCount)
        }

    @Test
    fun `stage failure does not abort later home analysis stages`() =
        runTest {
            val stores = FakeDiagnosticsHistoryStores()
            val timelineSource = MutableDiagnosticsTimelineSource()
            val scanController =
                RecordingHomeCompositeScanController(
                    timelineSource = timelineSource,
                    onStart = { _, profileId, sessionId ->
                        val failed = profileId == "default"
                        val session =
                            diagnosticsSession(
                                id = sessionId,
                                profileId = requireNotNull(profileId),
                                pathMode = ScanPathMode.RAW_PATH.name,
                                summary = if (failed) "$profileId failed" else "$profileId complete",
                                status = if (failed) "failed" else "completed",
                                reportJson = null,
                            )
                        stores.sessionsState.value = stores.sessionsState.value + session
                        timelineSource.sessions.value =
                            timelineSource.sessions.value +
                            diagnosticScanSession(
                                sessionId = sessionId,
                                profileId = profileId,
                                status = if (failed) "failed" else "completed",
                                summary = session.summary,
                            )
                    },
                )
            val workflowService =
                object : DiagnosticsHomeWorkflowService {
                    override suspend fun currentFingerprintHash(): String = "fp-2"

                    override suspend fun finalizeHomeAudit(sessionId: String): DiagnosticsHomeAuditOutcome =
                        DiagnosticsHomeAuditOutcome(
                            sessionId = sessionId,
                            fingerprintHash = "fp-2",
                            actionable = false,
                            headline = "Analysis complete",
                            summary = "No reusable settings found.",
                        )

                    override suspend fun summarizeVerification(sessionId: String): DiagnosticsHomeVerificationOutcome =
                        error("unused")
                }
            val serviceStateStore = FakeServiceStateStore(AppStatus.Running to Mode.VPN)
            val service =
                createHomeCompositeRunService(
                    stores = stores,
                    timelineSource = timelineSource,
                    scanController = scanController,
                    workflowService = workflowService,
                    serviceStateStore = serviceStateStore,
                    scope = backgroundScope,
                )

            val started = service.startHomeAnalysis()
            advanceUntilIdle()
            val outcome = service.finalizeHomeRun(started.runId)

            assertEquals(9, scanController.startedRequests.size)
            assertFalse(outcome.actionable)
            assertEquals(8, outcome.completedStageCount)
            assertEquals(3, outcome.failedStageCount)
            assertEquals(
                DiagnosticsHomeCompositeStageStatus.FAILED,
                outcome.stageSummaries.first { it.profileId == "default" }.status,
            )
            assertTrue(outcome.bundleSessionIds.contains("scan-3"))
            assertTrue(outcome.bundleSessionIds.contains("scan-4"))
        }

    @Test
    fun `strategy stage timeout reuses partial cancellation results instead of retrying immediately`() =
        runTest {
            val stores = FakeDiagnosticsHistoryStores()
            val timelineSource = MutableDiagnosticsTimelineSource()
            val scanController =
                object : DiagnosticsScanController {
                    override val hiddenAutomaticProbeActive = MutableStateFlow(false)
                    val startedRequests = mutableListOf<Pair<ScanPathMode, String?>>()
                    val cancelledSessionIds = mutableListOf<String>()
                    val liveSessionIds = linkedSetOf("sibling-session")
                    private var nextId = 0
                    private var activeStrategySessionId: String? = null

                    override suspend fun startScan(
                        pathMode: ScanPathMode,
                        selectedProfileId: String?,
                        skipActiveScanCheck: Boolean,
                        allowSensitiveProfileStart: Boolean,
                        scanDeadlineMs: Long?,
                        maxCandidates: Int?,
                        targetOverrides: DiagnosticsScanTargetOverrides?,
                    ): DiagnosticsManualScanStartResult {
                        nextId += 1
                        val sessionId = "scan-$nextId"
                        val profileId = requireNotNull(selectedProfileId)
                        startedRequests += pathMode to profileId
                        val status = if (profileId == "ru-dpi-strategy") "running" else "completed"
                        val summary =
                            if (status == "running") {
                                "$profileId running"
                            } else {
                                "$profileId complete"
                            }
                        val session =
                            diagnosticsSession(
                                id = sessionId,
                                profileId = profileId,
                                pathMode = pathMode.name,
                                status = status,
                                summary = summary,
                                reportJson = if (status == "running") null else "{}",
                            )
                        stores.sessionsState.value = stores.sessionsState.value + session
                        timelineSource.sessions.value =
                            timelineSource.sessions.value + diagnosticScanSession(sessionId, profileId, status, summary)
                        if (pathMode == ScanPathMode.RAW_PATH && status != "running") {
                            timelineSource.publishRawSettlement(sessionId)
                        }
                        if (profileId == "ru-dpi-strategy") {
                            activeStrategySessionId = sessionId
                            liveSessionIds += sessionId
                        }
                        return DiagnosticsManualScanStartResult.Started(sessionId)
                    }

                    override suspend fun resolveHiddenProbeConflict(
                        requestId: String,
                        action: HiddenProbeConflictAction,
                    ): DiagnosticsManualScanResolution = error("unused")

                    override suspend fun cancelActiveScan() = error("timeout cancellation must be session-scoped")

                    override suspend fun cancelScan(sessionId: String) {
                        require(sessionId == activeStrategySessionId)
                        cancelledSessionIds += sessionId
                        liveSessionIds -= sessionId
                        val recoveredSession =
                            diagnosticsSession(
                                id = sessionId,
                                profileId = "ru-dpi-strategy",
                                pathMode = ScanPathMode.RAW_PATH.name,
                                status = "completed",
                                summary = ScanCompletedWithPartialResultsSummary,
                                reportJson = "{}",
                            )
                        stores.sessionsState.value =
                            stores.sessionsState.value.filterNot { it.id == sessionId } + recoveredSession
                        timelineSource.sessions.value =
                            timelineSource.sessions.value.filterNot { it.id == sessionId } +
                            diagnosticScanSession(
                                sessionId,
                                "ru-dpi-strategy",
                                "completed",
                                ScanCompletedWithPartialResultsSummary,
                            )
                        timelineSource.publishRawSettlement(sessionId)
                        activeStrategySessionId = null
                    }

                    override suspend fun setActiveProfile(profileId: String) = Unit
                }
            val workflowService =
                object : DiagnosticsHomeWorkflowService {
                    override suspend fun currentFingerprintHash(): String = "fp-partial"

                    override suspend fun finalizeHomeAudit(sessionId: String): DiagnosticsHomeAuditOutcome =
                        DiagnosticsHomeAuditOutcome(
                            sessionId = sessionId,
                            fingerprintHash = "fp-partial",
                            actionable = true,
                            headline = "Analysis complete and settings applied",
                            summary = "Reusable settings found.",
                        )

                    override suspend fun summarizeVerification(sessionId: String): DiagnosticsHomeVerificationOutcome =
                        error("unused")
                }
            val serviceStateStore = FakeServiceStateStore(AppStatus.Running to Mode.VPN)
            val service =
                DefaultDiagnosticsHomeCompositeRunService(
                    detectionStageRunner = NoopHomeDetectionStageRunner,
                    detectorCatalogSource = NoopHomeDetectorCatalogSource,
                    analysisAugmentationSource = NoopHomeAnalysisAugmentationSource,
                    networkEdgePreferenceStore = NoopNetworkEdgePreferenceStore,
                    diagnosticsProfileCatalog = stores,
                    diagnosticsHomeWorkflowService = workflowService,
                    persistencePorts =
                        HomeCompositePersistencePorts(
                            scanRecordStore = stores,
                            comparisonScanCoordinator = ComparisonScanCoordinator(),
                            homeRunPersistence =
                                HomeDiagnosticsRunPersistence(
                                    stores,
                                    TestDiagnosticsHistoryClock(),
                                    diagnosticsTestJson(),
                                ),
                            probeResultCache = NoOpProbeResultCache(),
                        ),
                    networkHandoverMonitor = NoOpNetworkHandoverMonitor(),
                    networkScopeFactory = stableHomeNetworkScopeFactory(),
                    serviceStateStore = serviceStateStore,
                    vpnRouteEvidenceProvider = UnavailableVpnRouteEvidenceProvider,
                    stageExecutor =
                        HomeCompositeStageExecutor(
                            diagnosticsScanController = scanController,
                            diagnosticsTimelineSource = timelineSource,
                            serviceStateStore = serviceStateStore,
                            homeRunLease = DiagnosticsHomeRunLease(),
                        ),
                    json = diagnosticsTestJson(),
                    scope = backgroundScope,
                )

            val started = service.startHomeAnalysis()
            advanceUntilIdle()
            val outcome = service.finalizeHomeRun(started.runId)

            assertEquals(1, scanController.startedRequests.count { it.second == "ru-dpi-strategy" })
            assertEquals(listOf("scan-9"), scanController.cancelledSessionIds)
            assertEquals(setOf("sibling-session"), scanController.liveSessionIds)
            assertEquals(
                DiagnosticsHomeCompositeStageStatus.COMPLETED,
                outcome.stageSummaries.first { it.stageKey == "dpi_strategy" }.status,
            )
            assertTrue(outcome.bundleSessionIds.contains("scan-9"))
        }

    @Test
    fun `network change during run, or an audit measured on another network, appends warning to summary`() =
        runTest {
            for ((handover, auditOnAnotherNetwork) in listOf(true to false, false to true)) {
                val stores = FakeDiagnosticsHistoryStores()
                val timelineSource = MutableDiagnosticsTimelineSource()
                val monitor = ControllableNetworkHandoverMonitor()

                val scanController =
                    RecordingHomeCompositeScanController(
                        timelineSource = timelineSource,
                        onStart = { _, profileId, sessionId ->
                            if (handover && profileId == "default") {
                                monitor.emit(cellularNetworkHandoverEvent())
                            }
                            val session =
                                diagnosticsSession(
                                    id = sessionId,
                                    profileId = requireNotNull(profileId),
                                    pathMode = ScanPathMode.RAW_PATH.name,
                                    summary = "$profileId complete",
                                )
                            stores.sessionsState.value = stores.sessionsState.value + session
                            timelineSource.sessions.value =
                                timelineSource.sessions.value + diagnosticScanSession(sessionId, profileId, "completed")
                        },
                    )
                val workflowService =
                    object : DiagnosticsHomeWorkflowService {
                        override suspend fun currentFingerprintHash(): String = "fp-net"

                        override suspend fun finalizeHomeAudit(sessionId: String): DiagnosticsHomeAuditOutcome =
                            DiagnosticsHomeAuditOutcome(
                                sessionId = sessionId,
                                fingerprintHash = "fp-net",
                                actionable = false,
                                headline = "Analysis complete",
                                summary = "No reusable settings found.",
                                networkChanged = auditOnAnotherNetwork,
                            )

                        override suspend fun summarizeVerification(
                            sessionId: String,
                        ): DiagnosticsHomeVerificationOutcome = error("unused")
                    }
                val serviceStateStore = FakeServiceStateStore(AppStatus.Running to Mode.VPN)
                val service =
                    DefaultDiagnosticsHomeCompositeRunService(
                        detectionStageRunner = NoopHomeDetectionStageRunner,
                        detectorCatalogSource = NoopHomeDetectorCatalogSource,
                        analysisAugmentationSource = NoopHomeAnalysisAugmentationSource,
                        networkEdgePreferenceStore = NoopNetworkEdgePreferenceStore,
                        diagnosticsProfileCatalog = stores,
                        diagnosticsHomeWorkflowService = workflowService,
                        persistencePorts =
                            HomeCompositePersistencePorts(
                                scanRecordStore = stores,
                                comparisonScanCoordinator = ComparisonScanCoordinator(),
                                homeRunPersistence =
                                    HomeDiagnosticsRunPersistence(
                                        stores,
                                        TestDiagnosticsHistoryClock(),
                                        diagnosticsTestJson(),
                                    ),
                                probeResultCache = NoOpProbeResultCache(),
                            ),
                        networkHandoverMonitor = monitor,
                        networkScopeFactory = stableHomeNetworkScopeFactory(),
                        serviceStateStore = serviceStateStore,
                        vpnRouteEvidenceProvider = UnavailableVpnRouteEvidenceProvider,
                        stageExecutor =
                            HomeCompositeStageExecutor(
                                diagnosticsScanController = scanController,
                                diagnosticsTimelineSource = timelineSource,
                                serviceStateStore = serviceStateStore,
                                homeRunLease = DiagnosticsHomeRunLease(),
                            ),
                        json = diagnosticsTestJson(),
                        scope = backgroundScope,
                    )

                val started = service.startHomeAnalysis()
                advanceUntilIdle()
                val outcome = service.finalizeHomeRun(started.runId)

                assertTrue(
                    "Expected summary to mention network change, got: ${outcome.summary}",
                    outcome.summary.contains("Network changed during analysis"),
                )
            }
        }

    @Test
    fun `transient stage failure retries once before failing`() =
        runTest {
            val stores = FakeDiagnosticsHistoryStores()
            val timelineSource = MutableDiagnosticsTimelineSource()
            val attemptCounts = mutableMapOf<String, Int>()
            val scanController =
                object : DiagnosticsScanController {
                    override val hiddenAutomaticProbeActive = MutableStateFlow(false)
                    val startedRequests = mutableListOf<Pair<ScanPathMode, String?>>()
                    private var nextId = 0

                    override suspend fun startScan(
                        pathMode: ScanPathMode,
                        selectedProfileId: String?,
                        skipActiveScanCheck: Boolean,
                        allowSensitiveProfileStart: Boolean,
                        scanDeadlineMs: Long?,
                        maxCandidates: Int?,
                        targetOverrides: DiagnosticsScanTargetOverrides?,
                    ): DiagnosticsManualScanStartResult {
                        val count = (attemptCounts[selectedProfileId] ?: 0) + 1
                        attemptCounts[selectedProfileId ?: ""] = count
                        startedRequests += pathMode to selectedProfileId

                        if (selectedProfileId == "default" && count == 1) {
                            return DiagnosticsManualScanStartResult.RequiresHiddenProbeResolution(
                                requestId = "req-retry",
                                profileName = "default",
                                pathMode = pathMode,
                                scanKind = ScanKind.CONNECTIVITY,
                                isFullAudit = false,
                            )
                        }

                        nextId += 1
                        val sessionId = "scan-$nextId"
                        val session =
                            diagnosticsSession(
                                id = sessionId,
                                profileId = requireNotNull(selectedProfileId),
                                pathMode = ScanPathMode.RAW_PATH.name,
                                summary = "$selectedProfileId complete",
                            )
                        stores.sessionsState.value = stores.sessionsState.value + session
                        timelineSource.sessions.value =
                            timelineSource.sessions.value +
                            diagnosticScanSession(sessionId, selectedProfileId, "completed")
                        timelineSource.publishRawSettlement(sessionId)
                        return DiagnosticsManualScanStartResult.Started(sessionId)
                    }

                    override suspend fun resolveHiddenProbeConflict(
                        requestId: String,
                        action: HiddenProbeConflictAction,
                    ): DiagnosticsManualScanResolution = error("unused")

                    override suspend fun cancelActiveScan() = Unit

                    override suspend fun setActiveProfile(profileId: String) = Unit
                }
            val workflowService =
                object : DiagnosticsHomeWorkflowService {
                    override suspend fun currentFingerprintHash(): String = "fp-retry"

                    override suspend fun finalizeHomeAudit(sessionId: String): DiagnosticsHomeAuditOutcome =
                        DiagnosticsHomeAuditOutcome(
                            sessionId = sessionId,
                            fingerprintHash = "fp-retry",
                            actionable = false,
                            headline = "Analysis complete",
                            summary = "No reusable settings found.",
                        )

                    override suspend fun summarizeVerification(sessionId: String): DiagnosticsHomeVerificationOutcome =
                        error("unused")
                }
            val serviceStateStore = FakeServiceStateStore(AppStatus.Running to Mode.VPN)
            val service =
                DefaultDiagnosticsHomeCompositeRunService(
                    detectionStageRunner = NoopHomeDetectionStageRunner,
                    detectorCatalogSource = NoopHomeDetectorCatalogSource,
                    analysisAugmentationSource = NoopHomeAnalysisAugmentationSource,
                    networkEdgePreferenceStore = NoopNetworkEdgePreferenceStore,
                    diagnosticsProfileCatalog = stores,
                    diagnosticsHomeWorkflowService = workflowService,
                    persistencePorts =
                        HomeCompositePersistencePorts(
                            scanRecordStore = stores,
                            comparisonScanCoordinator = ComparisonScanCoordinator(),
                            homeRunPersistence =
                                HomeDiagnosticsRunPersistence(
                                    stores,
                                    TestDiagnosticsHistoryClock(),
                                    diagnosticsTestJson(),
                                ),
                            probeResultCache = NoOpProbeResultCache(),
                        ),
                    networkHandoverMonitor = NoOpNetworkHandoverMonitor(),
                    networkScopeFactory = stableHomeNetworkScopeFactory(),
                    serviceStateStore = serviceStateStore,
                    vpnRouteEvidenceProvider = UnavailableVpnRouteEvidenceProvider,
                    stageExecutor =
                        HomeCompositeStageExecutor(
                            diagnosticsScanController = scanController,
                            diagnosticsTimelineSource = timelineSource,
                            serviceStateStore = serviceStateStore,
                            homeRunLease = DiagnosticsHomeRunLease(),
                        ),
                    json = diagnosticsTestJson(),
                    scope = backgroundScope,
                )

            val started = service.startHomeAnalysis()
            advanceUntilIdle()
            val outcome = service.finalizeHomeRun(started.runId)

            assertEquals(9, outcome.completedStageCount)
            assertEquals(2, outcome.failedStageCount)
            assertEquals(2, attemptCounts["default"])
        }

    @Test
    fun `cross-stage validation detects coverage gaps`() =
        runTest {
            val json = diagnosticsTestJson()
            val stores = FakeDiagnosticsHistoryStores()
            val timelineSource = MutableDiagnosticsTimelineSource()

            val auditReportJson = encodeScanReport(auditReportWithHosts("youtube.com"))
            val dpiFullReportJson = encodeScanReport(dpiFullReportWithObservations("signal.org"))

            val scanController =
                RecordingHomeCompositeScanController(
                    timelineSource = timelineSource,
                    onStart = { _, profileId, sessionId ->
                        val reportJson =
                            when (profileId) {
                                "automatic-audit" -> auditReportJson
                                "ru-dpi-full" -> dpiFullReportJson
                                else -> null
                            }
                        val session =
                            diagnosticsSession(
                                id = sessionId,
                                profileId = requireNotNull(profileId),
                                pathMode = ScanPathMode.RAW_PATH.name,
                                summary = "$profileId complete",
                                reportJson = reportJson,
                            )
                        stores.sessionsState.value = stores.sessionsState.value + session
                        timelineSource.sessions.value =
                            timelineSource.sessions.value + diagnosticScanSession(sessionId, profileId, "completed")
                    },
                )
            val workflowService =
                object : DiagnosticsHomeWorkflowService {
                    override suspend fun currentFingerprintHash(): String = "fp-cov"

                    override suspend fun finalizeHomeAudit(sessionId: String): DiagnosticsHomeAuditOutcome =
                        DiagnosticsHomeAuditOutcome(
                            sessionId = sessionId,
                            fingerprintHash = "fp-cov",
                            actionable = false,
                            headline = "Analysis complete",
                            summary = "No reusable settings found.",
                        )

                    override suspend fun summarizeVerification(sessionId: String): DiagnosticsHomeVerificationOutcome =
                        error("unused")
                }
            val serviceStateStore = FakeServiceStateStore(AppStatus.Running to Mode.VPN)
            val service =
                createHomeCompositeRunService(
                    stores = stores,
                    timelineSource = timelineSource,
                    scanController = scanController,
                    workflowService = workflowService,
                    serviceStateStore = serviceStateStore,
                    json = json,
                    scope = backgroundScope,
                )

            val started = service.startHomeAnalysis()
            advanceUntilIdle()
            val outcome = service.finalizeHomeRun(started.runId)

            assertTrue(
                "Expected summary to mention additional domains, got: ${outcome.summary}",
                outcome.summary.contains("additional domain") && outcome.summary.contains("connectivity issues"),
            )
        }

    private fun auditReportWithHosts(vararg hosts: String): ScanReport =
        ScanReport(
            sessionId = "scan-1",
            profileId = "automatic-audit",
            pathMode = ScanPathMode.RAW_PATH,
            startedAt = 10L,
            finishedAt = 20L,
            summary = "Audit complete",
            strategyProbeReport =
                StrategyProbeReport(
                    suiteId = "quick_v1",
                    recommendation =
                        StrategyProbeRecommendation(
                            tcpCandidateId = "split",
                            tcpCandidateLabel = "Split",
                            quicCandidateId = "fake",
                            quicCandidateLabel = "Fake",
                            rationale = "Best performing candidate",
                            recommendedProxyConfigJson = "{}",
                        ),
                    targetSelection =
                        StrategyProbeTargetSelection(
                            cohortId = "manual-sensitive",
                            cohortLabel = "Manual sensitive",
                            domainHosts = hosts.toList(),
                        ),
                ),
        )

    private fun dpiFullReportWithObservations(vararg failedHosts: String): ScanReport =
        ScanReport(
            sessionId = "scan-3",
            profileId = "ru-dpi-full",
            pathMode = ScanPathMode.RAW_PATH,
            startedAt = 10L,
            finishedAt = 20L,
            summary = "DPI full complete",
            observations =
                failedHosts.map { host ->
                    ObservationFact(
                        kind = ObservationKind.DOMAIN,
                        target = host,
                        domain =
                            DomainObservationFact(
                                host = host,
                                transportFailure = TransportFailureKind.RESET,
                            ),
                    )
                },
        )

    private fun encodeScanReport(report: ScanReport): String =
        kotlinx.serialization.json.Json.encodeToString(
            com.poyka.ripdpi.diagnostics.contract.engine.EngineScanReportWire
                .serializer(),
            report.toEngineScanReportWire(),
        )

    private fun diagnosticScanSession(
        sessionId: String,
        profileId: String,
        status: String,
        summary: String = "Completed",
    ): DiagnosticScanSession =
        DiagnosticScanSession(
            id = sessionId,
            profileId = profileId,
            pathMode = ScanPathMode.RAW_PATH.name,
            serviceMode = "VPN",
            status = status,
            summary = summary,
            startedAt = 10L,
            finishedAt = if (status == "completed" || status == "failed") 20L else null,
        )

    private fun createHomeCompositeRunService(
        stores: FakeDiagnosticsHistoryStores,
        timelineSource: MutableDiagnosticsTimelineSource,
        scanController: DiagnosticsScanController,
        workflowService: DiagnosticsHomeWorkflowService,
        serviceStateStore: FakeServiceStateStore,
        json: kotlinx.serialization.json.Json = diagnosticsTestJson(),
        scope: CoroutineScope,
    ): DefaultDiagnosticsHomeCompositeRunService =
        DefaultDiagnosticsHomeCompositeRunService(
            detectionStageRunner = NoopHomeDetectionStageRunner,
            detectorCatalogSource = NoopHomeDetectorCatalogSource,
            analysisAugmentationSource = NoopHomeAnalysisAugmentationSource,
            networkEdgePreferenceStore = NoopNetworkEdgePreferenceStore,
            diagnosticsProfileCatalog = stores,
            diagnosticsHomeWorkflowService = workflowService,
            persistencePorts =
                HomeCompositePersistencePorts(
                    scanRecordStore = stores,
                    comparisonScanCoordinator = ComparisonScanCoordinator(),
                    homeRunPersistence = HomeDiagnosticsRunPersistence(stores, TestDiagnosticsHistoryClock(), json),
                    probeResultCache = NoOpProbeResultCache(),
                ),
            networkHandoverMonitor = NoOpNetworkHandoverMonitor(),
            networkScopeFactory = stableHomeNetworkScopeFactory(),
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
            scope = scope,
        )
}

private fun cellularNetworkHandoverEvent() =
    NetworkHandoverEvent(
        previousFingerprint = null,
        currentFingerprint =
            NetworkFingerprint(
                transport = "cellular",
                networkValidated = true,
                captivePortalDetected = false,
                privateDnsMode = "system",
                dnsServers = listOf("8.8.8.8"),
            ),
        classification = "wifi_to_cellular",
        occurredAt = 1000L,
    )

private fun settlementDiagnosticScanSession(
    sessionId: String,
    profileId: String,
    status: String,
): DiagnosticScanSession =
    DiagnosticScanSession(
        id = sessionId,
        profileId = profileId,
        pathMode = ScanPathMode.RAW_PATH.name,
        serviceMode = "VPN",
        status = status,
        summary = "Completed",
        startedAt = 10L,
        finishedAt = if (status == "completed" || status == "failed") 20L else null,
    )

private class NoOpNetworkHandoverMonitor : NetworkHandoverMonitor {
    override val events = MutableSharedFlow<NetworkHandoverEvent>()
}

private class RecordingHomeCompositeScanController(
    private val timelineSource: MutableDiagnosticsTimelineSource,
    private val rawPathExecutionResult: com.poyka.ripdpi.data.status.RawPathExecutionResult =
        completedRawPathExecutionResult(),
    private val onStart: suspend (ScanPathMode, String?, String) -> Unit,
) : DiagnosticsScanController {
    override val hiddenAutomaticProbeActive = MutableStateFlow(false)
    val startedRequests = mutableListOf<Pair<ScanPathMode, String?>>()
    private var nextId = 0

    override suspend fun startScan(
        pathMode: ScanPathMode,
        selectedProfileId: String?,
        skipActiveScanCheck: Boolean,
        allowSensitiveProfileStart: Boolean,
        scanDeadlineMs: Long?,
        maxCandidates: Int?,
        targetOverrides: DiagnosticsScanTargetOverrides?,
    ): DiagnosticsManualScanStartResult {
        nextId += 1
        val sessionId = "scan-$nextId"
        startedRequests += pathMode to selectedProfileId
        onStart(pathMode, selectedProfileId, sessionId)
        if (pathMode == ScanPathMode.RAW_PATH) {
            timelineSource.publishRawSettlement(sessionId, rawPathExecutionResult)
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

private class NoOpProbeResultCache : ProbeResultCache {
    override suspend fun lookup(fingerprintHash: String): CachedProbeOutcome? = null

    override suspend fun store(outcome: CachedProbeOutcome) = Unit

    override suspend fun evict(fingerprintHash: String) = Unit

    override suspend fun clear() = Unit
}

private class MutableDiagnosticsTimelineSource : DiagnosticsTimelineSource {
    override val activeScanProgress = MutableStateFlow<ScanProgress?>(null)
    override val activeConnectionSession = MutableStateFlow<DiagnosticConnectionSession?>(null)
    override val profiles = MutableStateFlow(emptyList<DiagnosticProfile>())
    override val sessions = MutableStateFlow(emptyList<DiagnosticScanSession>())
    override val approachStats = MutableStateFlow(emptyList<BypassApproachSummary>())
    override val snapshots = MutableStateFlow(emptyList<DiagnosticNetworkSnapshot>())
    override val contexts = MutableStateFlow(emptyList<DiagnosticContextSnapshot>())
    override val telemetry = MutableStateFlow(emptyList<DiagnosticTelemetrySample>())
    override val nativeEvents = MutableStateFlow(emptyList<DiagnosticEvent>())
    override val liveSnapshots = MutableStateFlow(emptyList<DiagnosticNetworkSnapshot>())
    override val liveContexts = MutableStateFlow(emptyList<DiagnosticContextSnapshot>())
    override val liveTelemetry = MutableStateFlow(emptyList<DiagnosticTelemetrySample>())
    override val liveNativeEvents = MutableStateFlow(emptyList<DiagnosticEvent>())
    override val exports = MutableStateFlow(emptyList<DiagnosticExportRecord>())
}

private fun MutableDiagnosticsTimelineSource.publishRawSettlement(
    sessionId: String,
    result: com.poyka.ripdpi.data.status.RawPathExecutionResult = completedRawPathExecutionResult(),
) {
    contexts.value =
        contexts.value +
        DiagnosticContextSnapshot(
            id = "raw-path-settlement:$sessionId",
            sessionId = sessionId,
            contextKind = "post_runtime_restore",
            rawPathExecutionResult = result,
            capturedAt = 30L,
        )
}

@OptIn(ExperimentalCoroutinesApi::class)
class HomeCompositeStageExecutorVpnHaltTest {
    @Test
    fun `raw path stage ignores the expected vpn halt and waits for its session`() =
        runTest {
            val timelineSource = MutableDiagnosticsTimelineSource()
            val serviceStateStore = FakeServiceStateStore(AppStatus.Running to Mode.VPN)
            val spec = stageSpec(ScanPathMode.RAW_PATH)
            val progressState = stageProgress(spec)
            timelineSource.sessions.value = listOf(stageSession(spec, status = "running"))
            val executor =
                HomeCompositeStageExecutor(
                    diagnosticsScanController = unusedScanController(),
                    diagnosticsTimelineSource = timelineSource,
                    serviceStateStore = serviceStateStore,
                    homeRunLease = DiagnosticsHomeRunLease(),
                )

            val result =
                async {
                    executor.awaitStageSignal(
                        runId = RunId,
                        stageIndex = 0,
                        spec = spec,
                        stageSessionId = SessionId,
                        progressState = progressState,
                    )
                }
            runCurrent()

            serviceStateStore.setStatus(AppStatus.Halted, Mode.VPN)
            runCurrent()
            assertFalse(result.isCompleted)

            timelineSource.sessions.value = listOf(stageSession(spec, status = "completed"))
            timelineSource.publishRawSettlement(SessionId)
            assertEquals(SessionId, result.await()?.first)
        }

    @Test
    fun `in path stage fails when vpn halts before its session completes`() =
        runTest {
            val timelineSource = MutableDiagnosticsTimelineSource()
            val serviceStateStore = FakeServiceStateStore(AppStatus.Running to Mode.VPN)
            val spec = stageSpec(ScanPathMode.IN_PATH)
            val progressState = stageProgress(spec)
            timelineSource.sessions.value = listOf(stageSession(spec, status = "running"))
            val executor =
                HomeCompositeStageExecutor(
                    diagnosticsScanController = unusedScanController(),
                    diagnosticsTimelineSource = timelineSource,
                    serviceStateStore = serviceStateStore,
                    homeRunLease = DiagnosticsHomeRunLease(),
                )

            val result =
                async {
                    executor.awaitStageSignal(
                        runId = RunId,
                        stageIndex = 0,
                        spec = spec,
                        stageSessionId = SessionId,
                        progressState = progressState,
                    )
                }
            runCurrent()

            serviceStateStore.setStatus(AppStatus.Halted, Mode.VPN)
            assertEquals(null, result.await())
            assertEquals(
                DiagnosticsHomeCompositeStageStatus.FAILED,
                progressState.value
                    .getValue(RunId)
                    .stages
                    .single()
                    .status,
            )
        }

    private fun stageSpec(pathMode: ScanPathMode) =
        HomeCompositeStageSpec(
            key = "test-stage",
            label = "Test stage",
            profileId = "test-profile",
            pathMode = pathMode,
        )

    private fun stageProgress(spec: HomeCompositeStageSpec) =
        MutableStateFlow(
            mapOf(
                RunId to
                    DiagnosticsHomeCompositeProgress(
                        runId = RunId,
                        stages =
                            listOf(
                                DiagnosticsHomeCompositeStageSummary(
                                    stageKey = spec.key,
                                    stageLabel = spec.label,
                                    profileId = spec.profileId,
                                    pathMode = spec.pathMode,
                                    sessionId = SessionId,
                                    status = DiagnosticsHomeCompositeStageStatus.RUNNING,
                                    headline = "Running",
                                    summary = "Running",
                                ),
                            ),
                    ),
            ),
        )

    private fun stageSession(
        spec: HomeCompositeStageSpec,
        status: String,
    ) = DiagnosticScanSession(
        id = SessionId,
        profileId = spec.profileId,
        pathMode = requireNotNull(spec.pathMode).name,
        serviceMode = "VPN",
        status = status,
        summary = status,
        startedAt = 10L,
        finishedAt = if (status == "running") null else 20L,
    )

    private fun unusedScanController() =
        RecordingHomeCompositeScanController(MutableDiagnosticsTimelineSource()) { _, _, _ -> error("unused") }

    private companion object {
        const val RunId = "run"
        const val SessionId = "session"
    }
}
