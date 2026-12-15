package com.poyka.ripdpi.diagnostics.application.home

import co.touchlab.kermit.Logger
import com.poyka.ripdpi.data.ServiceStateStore
import com.poyka.ripdpi.data.diagnostics.store.DiagnosticsProfileCatalog
import com.poyka.ripdpi.data.diagnostics.store.DiagnosticsScanRecordStore
import com.poyka.ripdpi.data.diagnostics.store.NetworkEdgePreferenceStore
import com.poyka.ripdpi.data.network.NetworkHandoverEvent
import com.poyka.ripdpi.data.network.NetworkHandoverMonitor
import com.poyka.ripdpi.data.network.VpnRouteEvidenceProvider
import com.poyka.ripdpi.data.runtime.ApplicationIoScope
import com.poyka.ripdpi.diagnostics.DiagnosticsHomeCompositeRunService
import com.poyka.ripdpi.diagnostics.DiagnosticsHomeRunOptions
import com.poyka.ripdpi.diagnostics.DiagnosticsHomeWorkflowService
import com.poyka.ripdpi.diagnostics.DiagnosticsScanTargetOverrides
import com.poyka.ripdpi.diagnostics.application.execution.hasActiveScan
import com.poyka.ripdpi.diagnostics.application.home.stage.HomeAnalysisAugmentationSource
import com.poyka.ripdpi.diagnostics.application.home.stage.HomeCompositeStageKind
import com.poyka.ripdpi.diagnostics.application.home.stage.HomeCompositeStageSpec
import com.poyka.ripdpi.diagnostics.application.home.stage.HomeCompositeStageSpecs
import com.poyka.ripdpi.diagnostics.application.home.stage.HomeDetectorCatalogSource
import com.poyka.ripdpi.diagnostics.application.home.stage.HomeDiagnosticsRunPersistence
import com.poyka.ripdpi.diagnostics.application.home.stage.HomeRawPathSupersededByUserStopException
import com.poyka.ripdpi.diagnostics.application.home.stage.PathComparisonSelection
import com.poyka.ripdpi.diagnostics.application.home.stage.QuickScanStageSpecs
import com.poyka.ripdpi.diagnostics.application.home.stage.buildCompletedStageSummary
import com.poyka.ripdpi.diagnostics.application.home.stage.crossValidateHomeStrategy
import com.poyka.ripdpi.diagnostics.application.home.stage.detectHomeRunDnsIssues
import com.poyka.ripdpi.diagnostics.application.home.stage.isCompletedStage
import com.poyka.ripdpi.diagnostics.application.home.stage.updatedRun
import com.poyka.ripdpi.diagnostics.application.planning.ActiveProbeSafetyPolicy
import com.poyka.ripdpi.diagnostics.application.planning.CachedProbeOutcome
import com.poyka.ripdpi.diagnostics.application.planning.ProbeResultCache
import com.poyka.ripdpi.diagnostics.domain.DiagnosticScanSession
import com.poyka.ripdpi.diagnostics.domain.DiagnosticsNetworkScope
import com.poyka.ripdpi.diagnostics.evidence.comparison.ComparisonScanCoordinator
import com.poyka.ripdpi.diagnostics.model.home.DiagnosticsHomeAuditOutcome
import com.poyka.ripdpi.diagnostics.model.home.DiagnosticsHomeCompositeOutcome
import com.poyka.ripdpi.diagnostics.model.home.DiagnosticsHomeCompositeProgress
import com.poyka.ripdpi.diagnostics.model.home.DiagnosticsHomeCompositeRunStarted
import com.poyka.ripdpi.diagnostics.model.home.DiagnosticsHomeCompositeRunStatus
import com.poyka.ripdpi.diagnostics.model.home.DiagnosticsHomeCompositeStageStatus
import com.poyka.ripdpi.diagnostics.model.home.DiagnosticsHomeCompositeStageSummary
import com.poyka.ripdpi.diagnostics.model.home.HomeDetectionStageOutcome
import com.poyka.ripdpi.diagnostics.model.home.HomeDetectionStageRunner
import com.poyka.ripdpi.diagnostics.model.scan.DiagnosticsScanStartRejectedException
import com.poyka.ripdpi.diagnostics.model.scan.DiagnosticsScanStartRejectionReason
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import javax.inject.Inject
import javax.inject.Named
import javax.inject.Singleton

internal class HomeCompositePersistencePorts
    @Inject
    constructor(
        val scanRecordStore: DiagnosticsScanRecordStore,
        val comparisonScanCoordinator: ComparisonScanCoordinator,
        val homeRunPersistence: HomeDiagnosticsRunPersistence,
        val probeResultCache: ProbeResultCache,
    )

@Suppress("detekt.LargeClass", "detekt.TooManyFunctions")
@Singleton
internal class DefaultDiagnosticsHomeCompositeRunService
    @Inject
    constructor(
        private val detectionStageRunner: HomeDetectionStageRunner,
        private val detectorCatalogSource: HomeDetectorCatalogSource,
        private val analysisAugmentationSource: HomeAnalysisAugmentationSource,
        private val networkEdgePreferenceStore: NetworkEdgePreferenceStore,
        private val diagnosticsProfileCatalog: DiagnosticsProfileCatalog,
        private val diagnosticsHomeWorkflowService: DiagnosticsHomeWorkflowService,
        private val persistencePorts: HomeCompositePersistencePorts,
        private val networkHandoverMonitor: NetworkHandoverMonitor,
        private val networkScopeFactory: DiagnosticsNetworkScopeFactory,
        private val serviceStateStore: ServiceStateStore,
        private val vpnRouteEvidenceProvider: VpnRouteEvidenceProvider,
        private val stageExecutor: HomeCompositeStageExecutor,
        @param:Named("diagnosticsJson")
        private val json: Json,
        @param:ApplicationIoScope
        private val scope: CoroutineScope,
    ) : DiagnosticsHomeCompositeRunService {
        private companion object {
            private val log = Logger.withTag("HomeAnalysis")
        }

        private val scanRecordStore: DiagnosticsScanRecordStore = persistencePorts.scanRecordStore
        private val comparisonScanCoordinator: ComparisonScanCoordinator = persistencePorts.comparisonScanCoordinator
        private val homeRunPersistence: HomeDiagnosticsRunPersistence = persistencePorts.homeRunPersistence
        private val probeResultCache: ProbeResultCache = persistencePorts.probeResultCache
        private val progressState = MutableStateFlow<Map<String, DiagnosticsHomeCompositeProgress>>(emptyMap())
        private val completedRuns = ConcurrentHashMap<String, DiagnosticsHomeCompositeOutcome>()
        private val completionOrder = HomeCompositeCompletionOrder()
        private val packetCaptureCoordinator = HomePacketCaptureTerminalCoordinator(scope)
        private val runDetectionResults = ConcurrentHashMap<String, HomeDetectionStageOutcome>()
        private val runJobs = HomeCompositeRunJobs(scope, stageExecutor.homeRunLease) { !stageExecutor.hasActiveScan() }
        private val activeProbeSafetyPolicy = ActiveProbeSafetyPolicy()
        private val detectionStageCoordinator =
            HomeDetectionStageCoordinator(
                detectionStageRunner = detectionStageRunner,
                stageExecutor = stageExecutor,
                progressState = progressState,
                runDetectionResults = runDetectionResults,
            )
        private val passiveVpnRouteEvidenceStage =
            HomePassiveVpnRouteEvidenceStage(stageExecutor, progressState, vpnRouteEvidenceProvider, serviceStateStore)
        private val pathComparisonStage =
            HomePathComparisonStage(
                stageExecutor,
                progressState,
                diagnosticsProfileCatalog,
                scanRecordStore,
                serviceStateStore,
                json,
            )
        private val outcomeFinalizer =
            HomeCompositeOutcomeFinalizer(
                detectorCatalogSource = detectorCatalogSource,
                analysisAugmentationSource = analysisAugmentationSource,
                networkEdgePreferenceStore = networkEdgePreferenceStore,
                persistencePorts = persistencePorts,
                serviceStateStore = serviceStateStore,
                json = json,
                runtime =
                    HomeCompositeFinalizationRuntime(
                        progressState = progressState,
                        completedRuns = completedRuns,
                        completionOrder = completionOrder,
                    ),
            )

        override suspend fun startHomeAnalysis(options: DiagnosticsHomeRunOptions): DiagnosticsHomeCompositeRunStarted {
            val networkScope = networkScopeFactory.capture()
            val runId = UUID.randomUUID().toString()
            progressState.update { current ->
                current +
                    (
                        runId to
                            DiagnosticsHomeCompositeProgress(
                                runId = runId,
                                fingerprintHash = diagnosticsHomeWorkflowService.currentFingerprintHash(),
                                stages =
                                    HomeCompositeStageSpecs.map { spec ->
                                        DiagnosticsHomeCompositeStageSummary(
                                            stageKey = spec.key,
                                            stageLabel = spec.label,
                                            profileId = spec.profileId,
                                            pathMode = spec.pathMode,
                                            evidenceType = spec.evidenceType,
                                            vantage = spec.vantage,
                                            targetReachability = spec.targetReachability,
                                            status = DiagnosticsHomeCompositeStageStatus.PENDING,
                                            headline = "${spec.label} pending",
                                            summary = "Waiting to run.",
                                        )
                                    },
                            )
                    )
            }
            admitAndLaunchRun(runId, options) { executeRun(runId, networkScope) }
            return DiagnosticsHomeCompositeRunStarted(runId = runId)
        }

        override fun observeHomeRun(runId: String): Flow<DiagnosticsHomeCompositeProgress> =
            progressState
                .map { runs -> runs[runId] }
                .filterNotNull()

        override suspend fun cancelHomeRun(runId: String) {
            withContext(NonCancellable) {
                runJobs.cancel(runId) {
                    stageExecutor.cancelRunAndSetTerminalStatus(
                        runId = runId,
                        progressState = progressState,
                        updateRunStatus = ::updateRunStatus,
                        beforeTerminalStatus = { packetCaptureCoordinator.settle(runId) },
                    )
                }
            }
        }

        override suspend fun finalizeHomeRun(runId: String): DiagnosticsHomeCompositeOutcome {
            completedRuns[runId]?.let { return it }
            return observeHomeRun(runId)
                .map(DiagnosticsHomeCompositeProgress::outcomeOrThrowIfTerminal)
                .filterNotNull()
                .first()
        }

        override suspend fun getCompletedRun(runId: String): DiagnosticsHomeCompositeOutcome? =
            stageExecutor.homeRunLease.withAdmission {
                completedRuns[runId] ?: homeRunPersistence.getCompletedRun(runId)
            }

        internal suspend fun clearHistory(clearRecords: suspend () -> Unit) =
            stageExecutor.homeRunLease.withAdmission {
                check(!stageExecutor.homeRunLease.isActive() && !stageExecutor.hasActiveScan())
                withContext(NonCancellable) {
                    probeResultCache.clear()
                    clearRecords()
                    completedRuns.clear()
                    completionOrder.clear()
                    runDetectionResults.clear()
                    progressState.update { runs ->
                        runs.filterValues { it.status == DiagnosticsHomeCompositeRunStatus.RUNNING }
                    }
                }
            }

        override suspend fun lookupCachedOutcome(fingerprintHash: String): CachedProbeOutcome? =
            probeResultCache.lookup(fingerprintHash)

        override suspend fun evictCachedOutcome(fingerprintHash: String) = probeResultCache.evict(fingerprintHash)

        override suspend fun startQuickAnalysis(
            options: DiagnosticsHomeRunOptions,
        ): DiagnosticsHomeCompositeRunStarted {
            val networkScope = networkScopeFactory.capture()
            val runId = UUID.randomUUID().toString()
            progressState.update { current ->
                current +
                    (
                        runId to
                            DiagnosticsHomeCompositeProgress(
                                runId = runId,
                                fingerprintHash = diagnosticsHomeWorkflowService.currentFingerprintHash(),
                                stages =
                                    QuickScanStageSpecs.map { spec ->
                                        DiagnosticsHomeCompositeStageSummary(
                                            stageKey = spec.key,
                                            stageLabel = spec.label,
                                            profileId = spec.profileId,
                                            pathMode = spec.pathMode,
                                            evidenceType = spec.evidenceType,
                                            vantage = spec.vantage,
                                            targetReachability = spec.targetReachability,
                                            status = DiagnosticsHomeCompositeStageStatus.PENDING,
                                            headline = "${spec.label} pending",
                                            summary = "Waiting to run.",
                                        )
                                    },
                            )
                    )
            }
            admitAndLaunchRun(runId, options) {
                val quickScanRunner =
                    DiagnosticsQuickScanRunner(
                        scanRecordStore,
                        diagnosticsHomeWorkflowService,
                        json,
                        activeProbeSafetyPolicy,
                    )
                quickScanRunner.execute(
                    runId = runId,
                    executeStage = { rId, idx, spec, quickScan, maxCandidates ->
                        stageExecutor.executeStageWithTimeout(
                            runId = rId,
                            stageIndex = idx,
                            spec = spec,
                            progressState = progressState,
                            quickScan = quickScan,
                            maxCandidates = maxCandidates,
                        )
                    },
                    runDetectionStage = detectionStageCoordinator::runStage,
                    runPassiveVpnRouteEvidenceStage = passiveVpnRouteEvidenceStage::run,
                    markStageFailure = { rId, idx, headline, summary ->
                        stageExecutor.markStageFailure(progressState, rId, idx, headline, summary)
                    },
                    updateStage = { rId, idx, transform ->
                        stageExecutor.updateStage(progressState, rId, idx, transform)
                    },
                    isAuditRunning = {
                        progressState.value[runId]
                            ?.stages
                            ?.getOrNull(0)
                            ?.status ==
                            DiagnosticsHomeCompositeStageStatus.RUNNING
                    },
                    finalizeRun = { id, audit, coverage, dnsIssues, changed ->
                        finalizeRun(id, audit, coverage, dnsIssues, changed, networkScope)
                    },
                )
            }
            return DiagnosticsHomeCompositeRunStarted(runId = runId)
        }

        private suspend fun executeRun(
            runId: String,
            networkScope: DiagnosticsNetworkScope,
        ) {
            log.i { "started runId=$runId stages=${HomeCompositeStageSpecs.size}" }
            val auditSpec = HomeCompositeStageSpecs[0]
            val auditIndex = 0
            val networkEvents = mutableListOf<NetworkHandoverEvent>()
            val eventCollector =
                scope.launch {
                    networkHandoverMonitor.events.collect { event ->
                        if (event.isActionable) networkEvents += event
                    }
                }
            runJobs.trackChild(runId, eventCollector)

            val auditCompletedSession =
                stageExecutor.executeStageWithTimeout(
                    runId,
                    auditIndex,
                    auditSpec,
                    progressState,
                )
            if (auditCompletedSession == null) {
                val currentStageStatus =
                    progressState.value[runId]
                        ?.stages
                        ?.getOrNull(auditIndex)
                        ?.status
                if (currentStageStatus == DiagnosticsHomeCompositeStageStatus.RUNNING) {
                    stageExecutor.markStageFailure(
                        progressState = progressState,
                        runId = runId,
                        stageIndex = auditIndex,
                        headline = "${auditSpec.label} timed out",
                        summary = "The audit stage did not complete within the allowed time.",
                    )
                }
                skipRemainingStages(runId, reason = "Skipped due to audit stage failure.")
                eventCollector.cancel()
                finalizeRun(
                    runId,
                    auditOutcome = null,
                    coverageNote = null,
                    dnsIssuesDetected = false,
                    networkChanged = false,
                    networkScope = networkScope,
                )
                return
            }

            val auditOutcomeAfterAudit = processAuditStageResult(runId, auditIndex, auditSpec, auditCompletedSession)
            if (auditOutcomeAfterAudit == null) {
                eventCollector.cancel()
                finalizeRun(
                    runId,
                    auditOutcome = null,
                    coverageNote = null,
                    dnsIssuesDetected = false,
                    networkChanged = false,
                    networkScope = networkScope,
                )
                return
            }

            val comparisonSelection = runMiddleStages(runId)

            val auditOutcome = runDpiStrategyStage(runId, auditOutcomeAfterAudit)
            eventCollector.cancel()
            finalizeRun(
                runId = runId,
                auditOutcome = auditOutcome,
                coverageNote = crossValidateHomeStrategy(runId, progressState, scanRecordStore, json),
                dnsIssuesDetected = detectHomeRunDnsIssues(runId, progressState, scanRecordStore, json),
                networkChanged = networkEvents.isNotEmpty(),
                networkScope = networkScope,
                comparisonSelection = comparisonSelection,
            )
            log.i {
                val outcome = completedRuns[runId]
                "run completed: completed=${outcome?.completedStageCount}" +
                    " failed=${outcome?.failedStageCount}" +
                    " skipped=${outcome?.skippedStageCount}"
            }
        }

        private suspend fun launchRun(
            runId: String,
            block: suspend () -> Unit,
        ) {
            val launched =
                runJobs.launch(
                    runId = runId,
                    onFailure = { error ->
                        try {
                            stageExecutor.cancelRunStages(runId, progressState)
                        } finally {
                            packetCaptureCoordinator.settle(runId)
                            val status =
                                if (error is HomeRawPathSupersededByUserStopException) {
                                    log.i {
                                        "run stopped after user superseded raw-path restoration: runId=$runId"
                                    }
                                    DiagnosticsHomeCompositeRunStatus.CANCELLED
                                } else {
                                    log.e(error) { "run failed: runId=$runId" }
                                    DiagnosticsHomeCompositeRunStatus.FAILED
                                }
                            updateRunStatus(runId, status)
                        }
                    },
                    block = block,
                )
            if (!launched) {
                runDetectionResults.remove(runId)
                progressState.update { current -> current - runId }
                throw DiagnosticsScanStartRejectedException(DiagnosticsScanStartRejectionReason.ScanAlreadyActive)
            }
        }

        @Suppress("detekt.TooGenericExceptionCaught")
        private suspend fun admitAndLaunchRun(
            runId: String,
            options: DiagnosticsHomeRunOptions,
            block: suspend () -> Unit,
        ) {
            try {
                if (!runJobs.reserve(runId)) {
                    throw DiagnosticsScanStartRejectedException(DiagnosticsScanStartRejectionReason.ScanAlreadyActive)
                }
                packetCaptureCoordinator.admit(runId, options)
                launchRun(runId, block)
            } catch (error: Throwable) {
                clearRejectedRun(runId)
                throw error
            }
        }

        private suspend fun clearRejectedRun(runId: String) {
            withContext(NonCancellable) {
                try {
                    packetCaptureCoordinator.settle(runId)
                    runDetectionResults.remove(runId)
                    packetCaptureCoordinator.clear(runId)
                    progressState.update { current -> current - runId }
                } finally {
                    runJobs.releaseReservation(runId)
                }
            }
        }

        private fun updateRunStatus(
            runId: String,
            status: DiagnosticsHomeCompositeRunStatus,
        ) {
            runDetectionResults.remove(runId)
            packetCaptureCoordinator.clear(runId)
            progressState.update { current ->
                current.updatedRun(runId) { progress ->
                    if (progress.status == DiagnosticsHomeCompositeRunStatus.RUNNING) {
                        progress.copy(
                            status = status,
                            activeStageIndex = null,
                            activeSessionId = null,
                        )
                    } else {
                        progress
                    }
                }
            }
        }

        private suspend fun processAuditStageResult(
            runId: String,
            auditIndex: Int,
            auditSpec: HomeCompositeStageSpec,
            auditCompletedSession: Pair<String, DiagnosticScanSession>,
        ): DiagnosticsHomeAuditOutcome? {
            val auditSessionId = auditCompletedSession.first
            val auditSession = auditCompletedSession.second
            val completedSummary =
                buildCompletedStageSummary(
                    spec = auditSpec,
                    sessionId = auditSessionId,
                    session = auditSession,
                    scanRecordStore = scanRecordStore,
                    json = json,
                )
            var auditOutcome =
                DiagnosticsHomeAuditOutcome(
                    sessionId = completedSummary.sessionId.orEmpty(),
                    fingerprintHash = diagnosticsHomeWorkflowService.currentFingerprintHash(),
                    actionable = completedSummary.recommendationContributor,
                    headline = completedSummary.headline,
                    summary = completedSummary.summary,
                )
            stageExecutor.updateStage(progressState, runId, auditIndex) { completedSummary }
            if (completedSummary.status != DiagnosticsHomeCompositeStageStatus.COMPLETED) {
                skipRemainingStages(runId, reason = "Skipped due to network unavailability.")
                return null
            }
            val finalizedAuditOutcome = diagnosticsHomeWorkflowService.finalizeHomeAudit(auditSessionId)
            auditOutcome = finalizedAuditOutcome
            log.i { "audit finalized actionable=${finalizedAuditOutcome.actionable}" }
            stageExecutor.updateStage(progressState, runId, auditIndex) { current ->
                current.copy(
                    headline = finalizedAuditOutcome.headline,
                    summary = finalizedAuditOutcome.summary,
                    recommendationContributor = finalizedAuditOutcome.actionable,
                )
            }
            return auditOutcome
        }

        private suspend fun runMiddleStages(runId: String): PathComparisonSelection? {
            HomeCompositeStageSpecs
                .drop(1)
                .dropLast(1)
                .filter(HomeCompositeStageSpec::startsScanSession)
                .filterNot { it.key == "path_comparison" }
                .forEach { spec ->
                    val stageIndex = HomeCompositeStageSpecs.indexOf(spec)
                    if (spec.kind == HomeCompositeStageKind.DETECTION_SIGNALS) {
                        detectionStageCoordinator.runStage(runId, stageIndex, spec)
                        return@forEach
                    }
                    val result =
                        executeProfileStageWithRetry(
                            runId = runId,
                            stageIndex = stageIndex,
                            spec = spec,
                        )
                    if (result != null) {
                        val (sessionId, completedSession) = result
                        val completedSummary =
                            buildCompletedStageSummary(
                                spec,
                                sessionId,
                                completedSession,
                                scanRecordStore,
                                json,
                            )
                        stageExecutor.updateStage(progressState, runId, stageIndex) { completedSummary }
                    }
                }
            val pathComparisonIndex = HomeCompositeStageSpecs.indexOfFirst { it.key == "path_comparison" }
            val comparisonSelection =
                if (pathComparisonIndex >= 0) {
                    pathComparisonStage.run(
                        runId,
                        pathComparisonIndex,
                        HomeCompositeStageSpecs[pathComparisonIndex],
                        ::executeProfileStageWithRetry,
                    )
                } else {
                    null
                }
            val passiveVpnEvidenceIndex = HomeCompositeStageSpecs.indexOfFirst { it.key == "vpn_route_evidence" }
            if (passiveVpnEvidenceIndex >= 0) {
                passiveVpnRouteEvidenceStage.run(
                    runId = runId,
                    stageIndex = passiveVpnEvidenceIndex,
                    spec = HomeCompositeStageSpecs[passiveVpnEvidenceIndex],
                )
            }
            return comparisonSelection
        }

        private suspend fun executeProfileStageWithRetry(
            runId: String,
            stageIndex: Int,
            spec: HomeCompositeStageSpec,
            targetOverrides: DiagnosticsScanTargetOverrides? = null,
        ): Pair<String, DiagnosticScanSession>? {
            var result =
                stageExecutor.executeStageWithTimeout(
                    runId = runId,
                    stageIndex = stageIndex,
                    spec = spec,
                    progressState = progressState,
                    targetOverrides = targetOverrides,
                )
            if (spec.key != "path_comparison") {
                var retryCount = activeProbeSafetyPolicy.stageRetryBudget
                while (result == null && retryCount > 0) {
                    retryCount -= 1
                    delay(activeProbeSafetyPolicy.stageRetryDelayMs)
                    result =
                        stageExecutor.executeStageWithTimeout(
                            runId = runId,
                            stageIndex = stageIndex,
                            spec = spec,
                            progressState = progressState,
                            targetOverrides = targetOverrides,
                        )
                }
            }
            return result
        }

        private fun skipRemainingStages(
            runId: String,
            reason: String,
        ) {
            HomeCompositeStageSpecs.drop(1).forEachIndexed { i, spec ->
                val stageIndex = i + 1
                log.i { "stage ${spec.key} skipped: $reason" }
                stageExecutor.updateStage(progressState, runId, stageIndex) { current ->
                    current.copy(
                        status = DiagnosticsHomeCompositeStageStatus.SKIPPED,
                        headline = "${spec.label} skipped",
                        summary = reason,
                    )
                }
            }
        }

        private suspend fun runDpiStrategyStage(
            runId: String,
            currentAuditOutcome: DiagnosticsHomeAuditOutcome?,
        ): DiagnosticsHomeAuditOutcome? {
            var auditOutcome = currentAuditOutcome
            val dpiStrategySpec = HomeCompositeStageSpecs.last()
            val dpiStrategyIndex = HomeCompositeStageSpecs.lastIndex
            val dpiStrategyResult =
                executeProfileStageWithRetry(
                    runId = runId,
                    stageIndex = dpiStrategyIndex,
                    spec = dpiStrategySpec,
                )
            if (dpiStrategyResult != null) {
                val (dpiStrategySessionId, dpiStrategySession) = dpiStrategyResult
                val dpiStrategySummary =
                    buildCompletedStageSummary(
                        spec = dpiStrategySpec,
                        sessionId = dpiStrategySessionId,
                        session = dpiStrategySession,
                        scanRecordStore = scanRecordStore,
                        json = json,
                    )
                stageExecutor.updateStage(progressState, runId, dpiStrategyIndex) { dpiStrategySummary }
                if (auditOutcome?.actionable != true && dpiStrategySummary.isCompletedStage()) {
                    val strategyAuditOutcome =
                        diagnosticsHomeWorkflowService.finalizeHomeAudit(dpiStrategySessionId)
                    if (strategyAuditOutcome.actionable) {
                        auditOutcome = strategyAuditOutcome
                        stageExecutor.updateStage(progressState, runId, dpiStrategyIndex) { current ->
                            current.copy(
                                headline = strategyAuditOutcome.headline,
                                summary = strategyAuditOutcome.summary,
                                recommendationContributor = true,
                            )
                        }
                    }
                }
            }
            return auditOutcome
        }

        private suspend fun finalizeRun(
            runId: String,
            auditOutcome: DiagnosticsHomeAuditOutcome?,
            coverageNote: String?,
            dnsIssuesDetected: Boolean,
            networkChanged: Boolean,
            networkScope: DiagnosticsNetworkScope,
            comparisonSelection: PathComparisonSelection? = null,
        ) {
            packetCaptureCoordinator.settle(runId)
            val detectionResult = runDetectionResults.remove(runId)
            val previousOutcome = completionOrder.previousBefore(runId)
            outcomeFinalizer.finalize(
                HomeCompositeFinalizationRequest(
                    runId = runId,
                    auditOutcome = auditOutcome,
                    coverageNote = coverageNote,
                    dnsIssuesDetected = dnsIssuesDetected,
                    networkChanged = networkChanged || auditOutcome?.networkChanged == true,
                    networkScope = networkScope,
                    detectionResult = detectionResult,
                    comparisonSelection = comparisonSelection,
                    previousOutcome = previousOutcome,
                    packetCaptureDisposition = packetCaptureCoordinator.disposition(runId),
                ),
            )
            packetCaptureCoordinator.clear(runId)
        }
    }
