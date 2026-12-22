package com.poyka.ripdpi.diagnostics.application

import co.touchlab.kermit.Logger
import com.poyka.ripdpi.data.AppSettingsRepository
import com.poyka.ripdpi.data.DiagnosticsRuntimeCoordinator
import com.poyka.ripdpi.data.InPathRouteLeaseAcquisition
import com.poyka.ripdpi.data.InPathRouteUnavailableReason
import com.poyka.ripdpi.data.LogTags
import com.poyka.ripdpi.data.ServiceStateStore
import com.poyka.ripdpi.data.diagnostics.BackgroundRawPathScanRunner
import com.poyka.ripdpi.data.diagnostics.store.DiagnosticsArtifactWriteStore
import com.poyka.ripdpi.data.diagnostics.store.DiagnosticsScanRecordStore
import com.poyka.ripdpi.data.runtime.ApplicationIoScope
import com.poyka.ripdpi.data.runtime.evidence.PolicyHandoverEvent
import com.poyka.ripdpi.data.runtime.evidence.policyHandoverScanSessionId
import com.poyka.ripdpi.data.status.AppStatus
import com.poyka.ripdpi.data.status.Mode
import com.poyka.ripdpi.data.status.RawPathExecutionResult
import com.poyka.ripdpi.diagnostics.DiagnosticsScanController
import com.poyka.ripdpi.diagnostics.DiagnosticsScanTargetOverrides
import com.poyka.ripdpi.diagnostics.application.DiagnosticsScanRequestFactory
import com.poyka.ripdpi.diagnostics.application.execution.ActiveScanCancellation
import com.poyka.ripdpi.diagnostics.application.execution.ActiveScanRegistry
import com.poyka.ripdpi.diagnostics.application.execution.AutomaticProbeLaunchOutcome
import com.poyka.ripdpi.diagnostics.application.execution.AutomaticProbeLauncher
import com.poyka.ripdpi.diagnostics.application.execution.BridgeExecutionService
import com.poyka.ripdpi.diagnostics.application.execution.BridgeSessionHandle
import com.poyka.ripdpi.diagnostics.application.execution.DiagnosticsScanExecutionCoordinator
import com.poyka.ripdpi.diagnostics.application.execution.HiddenProbeCancellationResult
import com.poyka.ripdpi.diagnostics.application.execution.HiddenProbeConflictRequestFactory
import com.poyka.ripdpi.diagnostics.application.execution.InPathPreflightFailure
import com.poyka.ripdpi.diagnostics.application.execution.ManualStartAdmission
import com.poyka.ripdpi.diagnostics.application.execution.PendingHiddenConflictRequest
import com.poyka.ripdpi.diagnostics.application.execution.ScanAdmissionService
import com.poyka.ripdpi.diagnostics.application.execution.bindCurrentInPathRoute
import com.poyka.ripdpi.diagnostics.application.execution.hasActiveScan
import com.poyka.ripdpi.diagnostics.application.execution.inPathStartRejected
import com.poyka.ripdpi.diagnostics.application.execution.persistPartialScanSession
import com.poyka.ripdpi.diagnostics.application.execution.rawPathRunner
import com.poyka.ripdpi.diagnostics.application.execution.runManualRawPath
import com.poyka.ripdpi.diagnostics.application.execution.toConflictResult
import com.poyka.ripdpi.diagnostics.application.toLaunchTrigger
import com.poyka.ripdpi.diagnostics.domain.DiagnosticsScanOrigin
import com.poyka.ripdpi.diagnostics.domain.PreparedDiagnosticsScan
import com.poyka.ripdpi.diagnostics.finalization.DiagnosticsReportPersister
import com.poyka.ripdpi.diagnostics.finalization.RawPathSettlementBarrier
import com.poyka.ripdpi.diagnostics.model.ScanPathMode
import com.poyka.ripdpi.diagnostics.model.ScanProgress
import com.poyka.ripdpi.diagnostics.model.scan.BackgroundAutomaticProbeCanceledToStartManualDiagnosticsSummary
import com.poyka.ripdpi.diagnostics.model.scan.DiagnosticsInPathUnavailableReason
import com.poyka.ripdpi.diagnostics.model.scan.DiagnosticsManualScanResolution
import com.poyka.ripdpi.diagnostics.model.scan.DiagnosticsManualScanResolutionFailureReason
import com.poyka.ripdpi.diagnostics.model.scan.DiagnosticsManualScanStartResult
import com.poyka.ripdpi.diagnostics.model.scan.HiddenProbeConflictAction
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.Json
import javax.inject.Inject
import javax.inject.Named
import javax.inject.Singleton

@Singleton
internal class DefaultDiagnosticsScanController
    @Inject
    constructor(
        private val appSettingsRepository: AppSettingsRepository,
        private val rawPathSettlementBarrier: RawPathSettlementBarrier,
        private val scanRecordStore: DiagnosticsScanRecordStore,
        private val artifactWriteStore: DiagnosticsArtifactWriteStore,
        private val runtimeCoordinator: DiagnosticsRuntimeCoordinator,
        private val backgroundRawPathScanRunner: BackgroundRawPathScanRunner,
        private val serviceStateStore: ServiceStateStore,
        private val scanRequestFactory: DiagnosticsScanRequestFactory,
        private val scanAdmissionService: ScanAdmissionService,
        private val activeScanRegistry: ActiveScanRegistry,
        private val bridgeExecutionService: BridgeExecutionService,
        private val executionCoordinator: DiagnosticsScanExecutionCoordinator,
        private val hiddenProbeConflictRequestFactory: HiddenProbeConflictRequestFactory,
        @param:ApplicationIoScope
        private val scope: CoroutineScope,
        @param:Named("diagnosticsJson")
        private val json: Json,
    ) : DiagnosticsScanController,
        AutomaticProbeLauncher {
        private companion object {
            const val HiddenProbeCancellationTimeoutMs = 10_000L
            const val StartupCanceledSummary = "Diagnostics scan canceled during startup"
            const val StartupFailedSummary = "Diagnostics scan failed to start"
            const val ExecutionFailedSummary = "Diagnostics scan failed"
        }

        private val startMutex = Mutex()
        private var pendingHiddenConflictRequest: PendingHiddenConflictRequest? = null

        override val hiddenAutomaticProbeActive: StateFlow<Boolean> = activeScanRegistry.hiddenAutomaticProbeActive

        override suspend fun startScan(
            pathMode: ScanPathMode,
            selectedProfileId: String?,
            skipActiveScanCheck: Boolean,
            allowSensitiveProfileStart: Boolean,
            scanDeadlineMs: Long?,
            maxCandidates: Int?,
            targetOverrides: DiagnosticsScanTargetOverrides?,
        ): DiagnosticsManualScanStartResult =
            startManualScan(
                ownerId = null,
                pathMode = pathMode,
                selectedProfileId = selectedProfileId,
                skipActiveScanCheck = skipActiveScanCheck,
                allowSensitiveProfileStart = allowSensitiveProfileStart,
                scanDeadlineMs = scanDeadlineMs,
                maxCandidates = maxCandidates,
                targetOverrides = targetOverrides,
            )

        override suspend fun startScanOwnedBy(
            ownerId: String,
            pathMode: ScanPathMode,
            selectedProfileId: String?,
            skipActiveScanCheck: Boolean,
            allowSensitiveProfileStart: Boolean,
            scanDeadlineMs: Long?,
            maxCandidates: Int?,
            targetOverrides: DiagnosticsScanTargetOverrides?,
            resumeRuntimeAfterRawPath: Boolean,
        ): DiagnosticsManualScanStartResult =
            startManualScan(
                ownerId = ownerId,
                pathMode = pathMode,
                selectedProfileId = selectedProfileId,
                skipActiveScanCheck = skipActiveScanCheck,
                allowSensitiveProfileStart = allowSensitiveProfileStart,
                scanDeadlineMs = scanDeadlineMs,
                maxCandidates = maxCandidates,
                targetOverrides = targetOverrides,
                resumeRuntimeAfterRawPath = resumeRuntimeAfterRawPath,
            )

        private suspend fun startManualScan(
            ownerId: String?,
            pathMode: ScanPathMode,
            selectedProfileId: String?,
            skipActiveScanCheck: Boolean,
            allowSensitiveProfileStart: Boolean,
            scanDeadlineMs: Long?,
            maxCandidates: Int?,
            targetOverrides: DiagnosticsScanTargetOverrides?,
            resumeRuntimeAfterRawPath: Boolean = false,
        ): DiagnosticsManualScanStartResult =
            startMutex.withLock {
                scanAdmissionService.withManualAdmission(ownerId) {
                    when (
                        val admission =
                            scanAdmissionService.admitManualStart(
                                selectedProfileId = selectedProfileId,
                                ownerId = ownerId,
                                skipActiveScanCheck = skipActiveScanCheck,
                                allowSensitiveProfileStart = allowSensitiveProfileStart,
                            )
                    ) {
                        is ManualStartAdmission.Admitted -> {
                            pendingHiddenConflictRequest = null
                            DiagnosticsManualScanStartResult.Started(
                                startPreparedScan(
                                    prepared =
                                        scanRequestFactory.prepareScan(
                                            profile = admission.profile,
                                            settings = admission.settings,
                                            pathMode = pathMode,
                                            scanOrigin = DiagnosticsScanOrigin.USER_INITIATED,
                                            launchTrigger = null,
                                            exposeProgress = true,
                                            registerActiveBridge = true,
                                            scanDeadlineMs = scanDeadlineMs,
                                            targetOverrides = targetOverrides,
                                            maxCandidates = maxCandidates,
                                        ),
                                    rawPathRunner = { block ->
                                        runtimeCoordinator.runManualRawPath(block, resumeRuntimeAfterRawPath)
                                    },
                                    ownerId = ownerId,
                                ),
                            )
                        }

                        is ManualStartAdmission.HiddenAutomaticProbeConflict -> {
                            hiddenProbeConflictRequestFactory
                                .create(
                                    profile = admission.profile,
                                    settings = admission.settings,
                                    pathMode = pathMode,
                                    scanDeadlineMs = scanDeadlineMs,
                                    maxCandidates = maxCandidates,
                                    targetOverrides = targetOverrides,
                                    ownerId = ownerId,
                                    resumeRuntimeAfterRawPath = resumeRuntimeAfterRawPath,
                                ).also { pendingRequest ->
                                    pendingHiddenConflictRequest = pendingRequest
                                }.toConflictResult()
                        }
                    }
                }
            }

        override suspend fun resolveHiddenProbeConflict(
            requestId: String,
            action: HiddenProbeConflictAction,
        ): DiagnosticsManualScanResolution =
            startMutex.withLock {
                val pendingRequest =
                    pendingHiddenConflictRequest
                        ?.takeIf { it.requestId == requestId }
                        ?: return@withLock DiagnosticsManualScanResolution.Failed(
                            DiagnosticsManualScanResolutionFailureReason.REQUEST_NOT_FOUND,
                        )

                scanAdmissionService.withManualAdmission(pendingRequest.ownerId) {
                    when (action) {
                        HiddenProbeConflictAction.WAIT -> {
                            if (activeScanRegistry.hasHiddenActiveScan) {
                                return@withManualAdmission DiagnosticsManualScanResolution.Failed(
                                    DiagnosticsManualScanResolutionFailureReason.HIDDEN_PROBE_STILL_ACTIVE,
                                )
                            }
                        }

                        HiddenProbeConflictAction.CANCEL_AND_RUN -> {
                            if (activeScanRegistry.hasHiddenActiveScan) {
                                if (!activeScanRegistry.cancelHiddenProbeForManualDiagnostics(
                                        scanRecordStore,
                                        HiddenProbeCancellationTimeoutMs,
                                    )
                                ) {
                                    return@withManualAdmission DiagnosticsManualScanResolution.Failed(
                                        DiagnosticsManualScanResolutionFailureReason.CANCELLATION_FAILED,
                                    )
                                }
                            }
                        }
                    }

                    pendingHiddenConflictRequest = null
                    runCatching {
                        startPreparedScan(
                            prepared =
                                scanRequestFactory.prepareScan(
                                    profile = pendingRequest.profile,
                                    settings = pendingRequest.settings,
                                    pathMode = pendingRequest.pathMode,
                                    scanOrigin = DiagnosticsScanOrigin.USER_INITIATED,
                                    launchTrigger = null,
                                    exposeProgress = true,
                                    registerActiveBridge = true,
                                    scanDeadlineMs = pendingRequest.scanDeadlineMs,
                                    maxCandidates = pendingRequest.maxCandidates,
                                    targetOverrides = pendingRequest.targetOverrides,
                                ),
                            rawPathRunner = pendingRequest.rawPathRunner(runtimeCoordinator),
                            ownerId = pendingRequest.ownerId,
                        )
                    }.fold(
                        onSuccess = { sessionId -> DiagnosticsManualScanResolution.Started(sessionId) },
                        onFailure = { failure ->
                            if (failure is CancellationException) throw failure
                            DiagnosticsManualScanResolution.Failed(
                                DiagnosticsManualScanResolutionFailureReason.START_FAILED,
                            )
                        },
                    )
                }
            }

        override suspend fun cancelActiveScan() {
            val cancellation = activeScanRegistry.cancelActiveScan() ?: return
            persistCancellationResult(cancellation)
        }

        override suspend fun cancelScan(sessionId: String) {
            val cancellation = activeScanRegistry.cancelScan(sessionId) ?: return
            persistCancellationResult(cancellation)
        }

        override fun activeSessionIdsOwnedBy(ownerId: String): Set<String> =
            activeScanRegistry.sessionOwnership.activeSessionIds(ownerId)

        override suspend fun releaseSessionsOwnedBy(ownerId: String) {
            val ownedSessionIds = activeScanRegistry.sessionOwnership.activeSessionIds(ownerId)
            activeScanRegistry.ownerExecutions.cancel(ownerId)
            ownedSessionIds.forEach { sessionId ->
                val runningSession = scanRecordStore.getScanSession(sessionId)?.takeIf { it.status == "running" }
                if (runningSession != null) {
                    DiagnosticsReportPersister.persistScanFailure(
                        sessionId,
                        "Diagnostics scan canceled during startup",
                        scanRecordStore,
                    )
                }
                activeScanRegistry.removePreparedScan(sessionId)
            }
        }

        private suspend fun persistCancellationResult(cancellation: ActiveScanCancellation) {
            var failure = cancellation.failure
            withContext(NonCancellable) {
                runCatching { scanRecordStore.persistCancelledScan(cancellation, activeScanRegistry, json) }
                    .exceptionOrNull()
                    ?.let { persistenceFailure ->
                        if (failure == null) {
                            failure = persistenceFailure
                        } else {
                            failure?.addSuppressed(persistenceFailure)
                        }
                    }
            }
            failure?.let { throw it }
        }

        override fun hasActiveScan(): Boolean = activeScanRegistry.hasActiveScan()

        override fun hasActiveHomeRun(): Boolean = scanAdmissionService.hasActiveHomeRun()

        override suspend fun setActiveProfile(profileId: String) {
            scanAdmissionService.updateProfile(profileId) {
                appSettingsRepository.update {
                    diagnosticsActiveProfileId = profileId
                }
            }
        }

        override suspend fun launchAutomaticProbe(
            settings: com.poyka.ripdpi.proto.AppSettings,
            event: PolicyHandoverEvent,
        ): AutomaticProbeLaunchOutcome =
            startMutex.withLock {
                scanAdmissionService.withAutomaticAdmission {
                    val sessionId = policyHandoverScanSessionId(event.deliveryId)
                    val existingSession = scanRecordStore.getScanSession(sessionId)
                    if (existingSession != null && existingSession.status != "running") {
                        return@withAutomaticAdmission AutomaticProbeLaunchOutcome.SETTLED
                    }
                    if (existingSession?.status == "running" && activeScanRegistry.hasRegisteredExecution(sessionId)) {
                        return@withAutomaticAdmission AutomaticProbeLaunchOutcome.RETRY
                    }
                    val profile =
                        scanAdmissionService.admitAutomaticProbe()
                            ?: return@withAutomaticAdmission AutomaticProbeLaunchOutcome.RETRY
                    val prepared =
                        scanRequestFactory.prepareScan(
                            profile = profile,
                            settings = settings,
                            pathMode = ScanPathMode.RAW_PATH,
                            scanOrigin = DiagnosticsScanOrigin.AUTOMATIC_BACKGROUND,
                            launchTrigger = event.toLaunchTrigger(),
                            exposeProgress = false,
                            registerActiveBridge = false,
                            sessionIdOverride = sessionId,
                        )
                    val preparedFingerprintHash =
                        prepared.networkFingerprint?.scopeKey()
                            ?: return@withAutomaticAdmission AutomaticProbeLaunchOutcome.RETRY
                    val modeMatches = prepared.context.serviceMode.equals(event.mode.name, ignoreCase = true)
                    if (preparedFingerprintHash != event.currentFingerprintHash || !modeMatches) {
                        return@withAutomaticAdmission AutomaticProbeLaunchOutcome.SETTLED
                    }
                    if (serviceStateStore.status.value.first != AppStatus.Halted) {
                        return@withAutomaticAdmission AutomaticProbeLaunchOutcome.RETRY
                    }
                    startPreparedScan(
                        prepared = prepared,
                        rawPathRunner = backgroundRawPathScanRunner::runBackgroundRawPathScan,
                    )
                    AutomaticProbeLaunchOutcome.LAUNCHED
                }
            }

        private suspend fun startPreparedScan(
            prepared: PreparedDiagnosticsScan,
            rawPathRunner: suspend (suspend () -> Unit) -> RawPathExecutionResult,
            ownerId: String? = null,
        ): String {
            val routedPrepared =
                prepared.bindCurrentInPathRoute(
                    serviceStateStore = serviceStateStore,
                    runtimeCoordinator = runtimeCoordinator,
                    scanRequestFactory = scanRequestFactory,
                )
            val startup = StartupTransactionResources()
            val startupFailure =
                runCatching {
                    val admitted = scanRequestFactory.admitLocalNetworkAccess(routedPrepared)
                    persistPreparedScan(admitted, ownerId)
                    ensureStartupActive(scope)
                    val bridgeSession = createStartedBridge(admitted, startup)
                    ensureStartupActive(scope)
                    launchPreparedScan(admitted, bridgeSession, rawPathRunner, startup)
                }.exceptionOrNull()
            if (startupFailure != null) {
                val summary =
                    if (startupFailure is CancellationException) StartupCanceledSummary else StartupFailedSummary
                cleanupStartupFailure(routedPrepared, startup, summary, startupFailure)
                throw startupFailure
            }
            return routedPrepared.sessionId
        }

        private suspend fun persistPreparedScan(
            prepared: PreparedDiagnosticsScan,
            ownerId: String?,
        ) {
            if (ownerId != null) {
                prepared
                    .inPathPreflightFailure(serviceStateStore.status.value)
                    ?.let { failure -> throw inPathStartRejected(failure.reason) }
            }
            rawPathSettlementBarrier.recoverBeforeFirstScan()
            activeScanRegistry.rememberPreparedScan(prepared, ownerId)
            ensureStartupActive(scope)
            scanRecordStore.upsertScanSession(prepared.initialSession)
            ensureStartupActive(scope)
            artifactWriteStore.upsertSnapshot(prepared.preScanSnapshot)
            ensureStartupActive(scope)
            artifactWriteStore.upsertContextSnapshot(prepared.preScanContext)
            ensureStartupActive(scope)

            val failure = prepared.inPathPreflightFailure() ?: return
            activeScanRegistry.removePreparedScan(prepared.sessionId)
            clearPreparedProgress(prepared)
            DiagnosticsReportPersister.persistScanFailure(
                prepared.sessionId,
                failure.summary,
                scanRecordStore,
            )
            throw inPathStartRejected(failure.reason)
        }

        private suspend fun createStartedBridge(
            prepared: PreparedDiagnosticsScan,
            startup: StartupTransactionResources,
        ): PreparedBridgeSession {
            val handle =
                bridgeExecutionService.createHandle(
                    sessionId = prepared.sessionId,
                    registerActiveBridge = prepared.registerActiveBridge,
                )
            startup.handle = handle
            ensureStartupActive(scope)
            val startBridgeBeforeAwait = prepared.pathMode == ScanPathMode.RAW_PATH
            if (startBridgeBeforeAwait) return PreparedBridgeSession(handle, true)

            prepared.intent.blockcheckVerification?.let { verification ->
                check(prepared.networkScope?.isCurrent() == true)
                check(verification.matches(prepared.networkFingerprint?.scopeKey(), prepared.inPathRouteLease))
            }
            prepared.inPathRouteLease?.let { lease ->
                runtimeCoordinator.validateInPathRouteLease(lease)?.let { unavailable ->
                    throw inPathStartRejected(DiagnosticsInPathUnavailableReason.Route(unavailable))
                }
            }

            bridgeExecutionService.start(
                handle = handle,
                requestJson = prepared.requestJson,
            )
            ensureStartupActive(scope)
            return PreparedBridgeSession(handle, false)
        }

        private suspend fun launchPreparedScan(
            prepared: PreparedDiagnosticsScan,
            bridgeSession: PreparedBridgeSession,
            rawPathRunner: suspend (suspend () -> Unit) -> RawPathExecutionResult,
            startup: StartupTransactionResources,
        ) {
            if (prepared.exposeProgress) {
                activeScanRegistry.updateProgress(
                    prepared.sessionId,
                    ScanProgress(
                        sessionId = prepared.sessionId,
                        phase = "preparing",
                        completedSteps = 0,
                        totalSteps = 1,
                        message = "Preparing diagnostics session",
                    ),
                )
                ensureStartupActive(scope)
            }
            ensureStartupActive(scope)

            val executionJob =
                scope.launch(start = CoroutineStart.LAZY) {
                    val failure =
                        runCatching {
                            executionCoordinator.execute(
                                prepared = prepared,
                                handle = bridgeSession.handle,
                                rawPathRunner = rawPathRunner,
                                startBridgeBeforeAwait = bridgeSession.startBeforeAwait,
                            )
                        }.exceptionOrNull()
                    if (failure is CancellationException || failure is Error) throw failure
                    failure?.let { Logger.e(it, tag = LogTags.DIAGNOSTICS) { "Diagnostics scan execution failed" } }
                    if (failure == null || prepared.pathMode == ScanPathMode.RAW_PATH) return@launch
                    val summary =
                        activeScanRegistry.cancellationSummaryFor(prepared.sessionId) ?: ExecutionFailedSummary
                    withContext(NonCancellable) { retryScanFailureWrite(prepared.sessionId, summary, scanRecordStore) }
                }
            startup.executionJob = executionJob
            ensureStartupActive(scope)
            val executionRegistered =
                activeScanRegistry.registerExecution(
                    sessionId = prepared.sessionId,
                    job = executionJob,
                    registerActiveBridge = prepared.registerActiveBridge,
                )
            ensureStartupActive(scope)
            if (!executionRegistered || !executionJob.start()) {
                throw CancellationException(StartupCanceledSummary)
            }
        }

        private suspend fun cleanupStartupFailure(
            prepared: PreparedDiagnosticsScan,
            startup: StartupTransactionResources,
            summary: String,
            primaryFailure: Throwable,
        ) {
            withContext(NonCancellable) {
                startup.executionJob?.cancel()
                runCleanupStep(primaryFailure) {
                    startup.executionJob?.cancelAndJoin()
                }
                runCleanupStep(primaryFailure) {
                    scanRecordStore
                        .getScanSession(prepared.sessionId)
                        ?.takeIf { session -> session.status == "running" }
                        ?.let {
                            DiagnosticsReportPersister.persistScanFailure(prepared.sessionId, summary, scanRecordStore)
                        }
                }
                startup.handle?.let { handle ->
                    runCatching { bridgeExecutionService.retireAfterStartupFailure(handle) }
                        .exceptionOrNull()
                        ?.takeIf { it !== primaryFailure }
                        ?.let(primaryFailure::addSuppressed)
                }
                activeScanRegistry.removePreparedScan(prepared.sessionId)
                runCleanupStep(primaryFailure) { clearPreparedProgress(prepared) }
            }
        }

        private suspend fun clearPreparedProgress(prepared: PreparedDiagnosticsScan) {
            if (prepared.exposeProgress) {
                activeScanRegistry.updateProgress(prepared.sessionId, null)
            }
        }
    }

private data class PreparedBridgeSession(
    val handle: BridgeSessionHandle,
    val startBeforeAwait: Boolean,
)

private data class StartupTransactionResources(
    var handle: BridgeSessionHandle? = null,
    var executionJob: Job? = null,
)

private const val StartupCleanupStepTimeoutMs = 2_000L

private suspend fun ensureStartupActive(scope: CoroutineScope) {
    if (!currentCoroutineContext().isActive || !scope.isActive) {
        throw CancellationException("Diagnostics scan canceled during startup")
    }
}

private suspend fun runCleanupStep(
    primaryFailure: Throwable,
    block: suspend () -> Unit,
) {
    runCatching {
        withTimeout(StartupCleanupStepTimeoutMs) { block() }
    }.exceptionOrNull()
        ?.takeIf { it !== primaryFailure }
        ?.let(primaryFailure::addSuppressed)
}

private suspend fun DiagnosticsScanRecordStore.persistCancelledScan(
    cancellation: ActiveScanCancellation,
    activeScanRegistry: ActiveScanRegistry,
    json: Json,
) {
    val session =
        getScanSession(cancellation.sessionId)
            ?.takeIf { it.status == "running" }
            ?: return

    val partialReportJson =
        cancellation.partialReportJson
            ?: activeScanRegistry.consumeCancelledSessionReport(cancellation.sessionId)
    if (partialReportJson != null) {
        persistPartialScanSession(
            session = session,
            partialReportJson = partialReportJson,
            prepared = cancellation.prepared,
            scanRecordStore = this,
            json = json,
        )
    } else {
        DiagnosticsReportPersister.persistScanFailure(
            cancellation.sessionId,
            "Diagnostics scan canceled",
            this,
        )
    }
}

private suspend fun ActiveScanRegistry.cancelHiddenProbeForManualDiagnostics(
    scanRecordStore: DiagnosticsScanRecordStore,
    timeoutMs: Long,
): Boolean {
    val cancellation =
        cancelHiddenAutomaticProbe(
            cancellationSummary = BackgroundAutomaticProbeCanceledToStartManualDiagnosticsSummary,
            timeoutMs = timeoutMs,
            beforeCancel = { sessionId ->
                DiagnosticsReportPersister.persistScanCancellationCause(
                    sessionId,
                    BackgroundAutomaticProbeCanceledToStartManualDiagnosticsSummary,
                    scanRecordStore,
                )
            },
        )
    return when (cancellation) {
        is HiddenProbeCancellationResult.Failed -> {
            false
        }

        is HiddenProbeCancellationResult.Cancelled -> {
            if (scanRecordStore.getScanSession(cancellation.sessionId) == null) {
                false
            } else {
                DiagnosticsReportPersister.persistScanFailure(
                    cancellation.sessionId,
                    BackgroundAutomaticProbeCanceledToStartManualDiagnosticsSummary,
                    scanRecordStore,
                )
                true
            }
        }

        else -> {
            true
        }
    }
}

private suspend fun retryScanFailureWrite(
    sessionId: String,
    summary: String,
    scanRecordStore: DiagnosticsScanRecordStore,
) {
    val failure =
        runCatching { DiagnosticsReportPersister.persistScanFailure(sessionId, summary, scanRecordStore) }
            .exceptionOrNull() ?: return
    if (failure is Error) throw failure
    Logger.w(failure, tag = LogTags.DIAGNOSTICS) { "Diagnostics scan left in running state" }
}

private fun PreparedDiagnosticsScan.inPathPreflightFailure(
    liveRuntime: Pair<AppStatus, Mode>? = null,
): InPathPreflightFailure? {
    val service = context.contextSnapshot.service
    val liveStatus = liveRuntime?.first
    val expectedEndpoint = expectedProxyEndpoint()
    val listenerAddress = service.proxy?.listenerAddress?.takeIf { it.isNotBlank() }
    return when {
        pathMode != ScanPathMode.IN_PATH -> {
            null
        }

        liveStatus != null && liveStatus != AppStatus.Running -> {
            InPathPreflightFailure(
                summary = "In-path diagnostics unavailable: RuntimeAbsent",
                reason =
                    DiagnosticsInPathUnavailableReason.Route(
                        InPathRouteLeaseAcquisition.Unavailable(InPathRouteUnavailableReason.RuntimeAbsent),
                    ),
            )
        }

        liveStatus == null && !service.serviceStatus.equals(AppStatus.Running.name, ignoreCase = true) -> {
            InPathPreflightFailure(
                summary = "In-path diagnostics unavailable: RuntimeAbsent",
                reason =
                    DiagnosticsInPathUnavailableReason.Route(
                        InPathRouteLeaseAcquisition.Unavailable(InPathRouteUnavailableReason.RuntimeAbsent),
                    ),
            )
        }

        preparedRouteAbsent() && listenerAddress != null && listenerAddress != expectedEndpoint -> {
            InPathPreflightFailure(
                summary = "In-path diagnostics unavailable: ProxyEndpointMismatch",
                reason = DiagnosticsInPathUnavailableReason.ProxyEndpointMismatch,
            )
        }

        else -> {
            null
        }
    }
}

private fun PreparedDiagnosticsScan.preparedRouteAbsent(): Boolean = inPathRouteLease == null

private fun PreparedDiagnosticsScan.expectedProxyEndpoint(): String =
    plan.proxyHost?.let { host ->
        plan.proxyPort?.let { port -> "$host:$port" } ?: host
    } ?: "unknown"
