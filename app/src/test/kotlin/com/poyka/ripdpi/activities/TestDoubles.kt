package com.poyka.ripdpi.activities

import android.content.Intent
import com.poyka.ripdpi.data.runtime.evidence.LatestDirectModeOutcomeSnapshot
import com.poyka.ripdpi.data.runtime.evidence.LatestDirectModeOutcomeStore
import com.poyka.ripdpi.data.status.Mode
import com.poyka.ripdpi.diagnostics.DiagnosticsBootstrapper
import com.poyka.ripdpi.diagnostics.DiagnosticsDetailLoader
import com.poyka.ripdpi.diagnostics.DiagnosticsHomeCompositeRunService
import com.poyka.ripdpi.diagnostics.DiagnosticsHomeWorkflowService
import com.poyka.ripdpi.diagnostics.DiagnosticsResolverActions
import com.poyka.ripdpi.diagnostics.DiagnosticsScanController
import com.poyka.ripdpi.diagnostics.DiagnosticsShareService
import com.poyka.ripdpi.diagnostics.DiagnosticsTimelineSource
import com.poyka.ripdpi.diagnostics.domain.DiagnosticConnectionSession
import com.poyka.ripdpi.diagnostics.domain.DiagnosticContextSnapshot
import com.poyka.ripdpi.diagnostics.domain.DiagnosticEvent
import com.poyka.ripdpi.diagnostics.domain.DiagnosticExportRecord
import com.poyka.ripdpi.diagnostics.domain.DiagnosticNetworkSnapshot
import com.poyka.ripdpi.diagnostics.domain.DiagnosticProfile
import com.poyka.ripdpi.diagnostics.domain.DiagnosticScanSession
import com.poyka.ripdpi.diagnostics.domain.DiagnosticTelemetrySample
import com.poyka.ripdpi.diagnostics.evidence.runtime.NetworkPathValidationSource
import com.poyka.ripdpi.diagnostics.export.DiagnosticsArchiveRequest
import com.poyka.ripdpi.diagnostics.model.DiagnosticsArchive
import com.poyka.ripdpi.diagnostics.model.NetworkPathValidationEvidence
import com.poyka.ripdpi.diagnostics.model.home.DiagnosticsAppliedSetting
import com.poyka.ripdpi.diagnostics.model.home.DiagnosticsHomeAuditOutcome
import com.poyka.ripdpi.diagnostics.model.home.DiagnosticsHomeCompositeOutcome
import com.poyka.ripdpi.diagnostics.model.home.DiagnosticsHomeCompositeProgress
import com.poyka.ripdpi.diagnostics.model.home.DiagnosticsHomeCompositeRunStarted
import com.poyka.ripdpi.diagnostics.model.home.DiagnosticsHomeCompositeRunStatus
import com.poyka.ripdpi.diagnostics.model.home.DiagnosticsHomeCompositeStageStatus
import com.poyka.ripdpi.diagnostics.model.home.DiagnosticsHomeCompositeStageSummary
import com.poyka.ripdpi.diagnostics.model.home.DiagnosticsHomeVerificationOutcome
import com.poyka.ripdpi.diagnostics.model.scan.DiagnosticsManualScanResolution
import com.poyka.ripdpi.diagnostics.model.scan.DiagnosticsManualScanStartResult
import com.poyka.ripdpi.diagnostics.model.scan.HiddenProbeConflictAction
import com.poyka.ripdpi.diagnostics.strategy.BypassApproachSummary
import com.poyka.ripdpi.platform.LauncherIconController
import com.poyka.ripdpi.platform.PermissionPlatformBridge
import com.poyka.ripdpi.platform.StringResolver
import com.poyka.ripdpi.platform.TrafficStatsReader
import com.poyka.ripdpi.platform.permissions.PermissionSnapshot
import com.poyka.ripdpi.platform.permissions.PermissionStatusProvider
import com.poyka.ripdpi.security.PinVerifier
import com.poyka.ripdpi.service.lifecycle.controller.ServiceStartResult
import com.poyka.ripdpi.service.vpn.killswitch.AndroidHardKillSwitchSnapshot
import com.poyka.ripdpi.service.vpn.killswitch.AndroidHardKillSwitchStateStore
import com.poyka.ripdpi.service.vpn.killswitch.AndroidHardKillSwitchStatus
import com.poyka.ripdpi.ui.screens.diagnostics.state.label
import com.poyka.ripdpi.ui.screens.diagnostics.state.summary
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.io.IOException

class FakeNetworkPathValidationSource(
    initialEvidence: NetworkPathValidationEvidence =
        NetworkPathValidationEvidence(captureStatus = "permission_unavailable"),
) : NetworkPathValidationSource {
    private val mutableEvidence = MutableStateFlow(initialEvidence)

    override val evidence: StateFlow<NetworkPathValidationEvidence> = mutableEvidence.asStateFlow()

    fun emit(value: NetworkPathValidationEvidence) {
        mutableEvidence.value = value
    }
}

typealias FakeAppSettingsRepository = com.poyka.ripdpi.data.fakes.FakeAppSettingsRepository

typealias FakeServiceStateStore = com.poyka.ripdpi.data.fakes.FakeServiceStateStore

class FakeServiceController : com.poyka.ripdpi.services.TestSynchronousServiceController() {
    val startedModes = mutableListOf<Mode>()
    var stopCount = 0
    var hardKillSwitchRefreshCount = 0
    var nextStartResult: ServiceStartResult? = null
    var nextCaptureFailure: IOException? = null

    override suspend fun captureRuntimeSnapshot(): com.poyka.ripdpi.data.runtime.state.RuntimeAuthoritySnapshot {
        val failure = nextCaptureFailure
        nextCaptureFailure = null
        if (failure != null) throw failure
        return super.captureRuntimeSnapshot()
    }

    override fun recordStart(
        mode: Mode,
        receipt: com.poyka.ripdpi.data.runtime.state.RuntimeActivationReceipt?,
    ): ServiceStartResult {
        startedModes += mode
        return nextStartResult
            ?: (receipt?.let(ServiceStartResult::Accepted) ?: ServiceStartResult.MaintenanceAccepted(mode))
    }

    override fun recordStop() {
        stopCount += 1
    }

    override fun refreshHardKillSwitchState() {
        hardKillSwitchRefreshCount += 1
    }
}

class FakeLauncherIconController : LauncherIconController {
    data class Selection(
        val iconKey: String,
        val iconStyle: String,
    )

    var lastSelection: Selection? = null

    override fun applySelection(
        iconKey: String,
        iconStyle: String,
    ) {
        lastSelection = Selection(iconKey, iconStyle)
    }
}

class FakeStringResolver : StringResolver {
    override fun getQuantityString(
        resId: Int,
        quantity: Int,
        vararg formatArgs: Any,
    ): String =
        org.robolectric.RuntimeEnvironment
            .getApplication()
            .resources
            .getQuantityString(resId, quantity, *formatArgs)

    override fun getString(
        resId: Int,
        vararg formatArgs: Any,
    ): String =
        buildString {
            append(resId)
            if (formatArgs.isNotEmpty()) {
                append(':')
                append(formatArgs.joinToString(","))
            }
        }
}

class ResourceStringResolver : StringResolver {
    override fun getQuantityString(
        resId: Int,
        quantity: Int,
        vararg formatArgs: Any,
    ): String =
        org.robolectric.RuntimeEnvironment
            .getApplication()
            .resources
            .getQuantityString(resId, quantity, *formatArgs)

    private val application: android.app.Application = org.robolectric.RuntimeEnvironment.getApplication()

    override fun getString(
        resId: Int,
        vararg formatArgs: Any,
    ): String = application.getString(resId, *formatArgs)
}

class FakeTrafficStatsReader(
    var transferredBytes: Long = 0L,
) : TrafficStatsReader {
    override fun currentTransferredBytes(): Long = transferredBytes
}

class FakeAndroidHardKillSwitchStateStore(
    initialSnapshot: AndroidHardKillSwitchSnapshot =
        AndroidHardKillSwitchSnapshot(
            status = AndroidHardKillSwitchStatus.ENABLED,
            alwaysOn = true,
            lockdown = true,
        ),
) : AndroidHardKillSwitchStateStore {
    private val _snapshot = MutableStateFlow(initialSnapshot)

    override val snapshot: StateFlow<AndroidHardKillSwitchSnapshot> = _snapshot.asStateFlow()

    override fun update(snapshot: AndroidHardKillSwitchSnapshot) {
        _snapshot.value = snapshot
    }
}

class FakePermissionPlatformBridge(
    var vpnPermissionIntent: Intent? = Intent("fake.vpn.permission"),
    var appSettingsIntent: Intent = Intent("fake.app.settings"),
    var vpnSettingsIntent: Intent = Intent("fake.vpn.settings"),
    var batteryOptimizationIntent: Intent = Intent("fake.battery.optimization"),
) : PermissionPlatformBridge {
    override fun prepareVpnPermissionIntent(): Intent? = vpnPermissionIntent

    override fun createAppSettingsIntent(): Intent = appSettingsIntent

    override fun createVpnSettingsIntent(): Intent = vpnSettingsIntent

    override fun createBatteryOptimizationIntent(): Intent = batteryOptimizationIntent
}

class FakePermissionStatusProvider(
    var snapshot: PermissionSnapshot = PermissionSnapshot(),
) : PermissionStatusProvider {
    var currentSnapshotCalls: Int = 0
        private set

    override fun currentSnapshot(): PermissionSnapshot {
        currentSnapshotCalls += 1
        return snapshot
    }
}

class StubDiagnosticsBootstrapper : DiagnosticsBootstrapper {
    var initializeCalls: Int = 0
        private set

    override suspend fun initialize() {
        initializeCalls += 1
    }
}

class StubDiagnosticsTimelineSource : DiagnosticsTimelineSource {
    override val activeScanProgress =
        MutableStateFlow<com.poyka.ripdpi.diagnostics.model.ScanProgress?>(null)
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

class StubDiagnosticsScanController : DiagnosticsScanController {
    override val hiddenAutomaticProbeActive = MutableStateFlow(false)
    var lastStartedPathMode: com.poyka.ripdpi.diagnostics.model.ScanPathMode? = null
    var cancelCount: Int = 0
        private set
    var lastActiveProfileId: String? = null
    val startedRequests = mutableListOf<Pair<com.poyka.ripdpi.diagnostics.model.ScanPathMode, String?>>()
    val startResults = ArrayDeque<DiagnosticsManualScanStartResult>()
    var startFailure: Throwable? = null

    override suspend fun startScan(
        pathMode: com.poyka.ripdpi.diagnostics.model.ScanPathMode,
        selectedProfileId: String?,
        skipActiveScanCheck: Boolean,
        allowSensitiveProfileStart: Boolean,
        scanDeadlineMs: Long?,
        maxCandidates: Int?,
        targetOverrides: com.poyka.ripdpi.diagnostics.DiagnosticsScanTargetOverrides?,
    ): DiagnosticsManualScanStartResult {
        startFailure?.let { throw it }
        lastStartedPathMode = pathMode
        lastActiveProfileId = selectedProfileId
        startedRequests += pathMode to selectedProfileId
        return startResults.removeFirstOrNull() ?: DiagnosticsManualScanStartResult.Started("session")
    }

    override suspend fun resolveHiddenProbeConflict(
        requestId: String,
        action: HiddenProbeConflictAction,
    ): DiagnosticsManualScanResolution = DiagnosticsManualScanResolution.Started("session")

    override suspend fun cancelActiveScan() {
        cancelCount += 1
    }

    override suspend fun setActiveProfile(profileId: String) {
        lastActiveProfileId = profileId
    }
}

class StubDiagnosticsDetailLoader : DiagnosticsDetailLoader {
    override suspend fun loadSessionDetail(
        sessionId: String,
    ): com.poyka.ripdpi.diagnostics.queries.DiagnosticSessionDetail {
        error("unused")
    }

    override suspend fun loadApproachDetail(
        kind: com.poyka.ripdpi.diagnostics.strategy.BypassApproachKind,
        id: String,
    ): com.poyka.ripdpi.diagnostics.strategy.BypassApproachDetail {
        error("unused")
    }
}

class StubDiagnosticsShareService : DiagnosticsShareService {
    var archiveRequest: DiagnosticsArchiveRequest? = null
    var archiveFailure: Throwable? = null
    var archiveResult: DiagnosticsArchive =
        DiagnosticsArchive(
            fileName = "diagnostics.zip",
            absolutePath = "/tmp/diagnostics.zip",
            sessionId = "session",
            createdAt = 1L,
            scope = "session",
            schemaVersion = 3,
            privacyMode = "redacted",
        )

    override suspend fun buildShareSummary(sessionId: String?): com.poyka.ripdpi.diagnostics.model.ShareSummary {
        error("unused")
    }

    override suspend fun createArchive(
        request: com.poyka.ripdpi.diagnostics.export.DiagnosticsArchiveRequest,
    ): com.poyka.ripdpi.diagnostics.model.DiagnosticsArchive {
        archiveRequest = request
        archiveFailure?.let { throw it }
        return archiveResult
    }
}

class StubDiagnosticsHomeWorkflowService : DiagnosticsHomeWorkflowService {
    var currentFingerprint: String? = "fingerprint-current"
    val finalizedSessionIds = mutableListOf<String>()
    val verificationSessionIds = mutableListOf<String>()
    val auditOutcomes = mutableMapOf<String, DiagnosticsHomeAuditOutcome>()
    val verificationOutcomes = mutableMapOf<String, DiagnosticsHomeVerificationOutcome>()

    override suspend fun currentFingerprintHash(): String? = currentFingerprint

    override suspend fun finalizeHomeAudit(sessionId: String): DiagnosticsHomeAuditOutcome {
        finalizedSessionIds += sessionId
        return auditOutcomes[sessionId]
            ?: DiagnosticsHomeAuditOutcome(
                sessionId = sessionId,
                fingerprintHash = currentFingerprint,
                actionable = false,
                headline = "Analysis complete",
                summary = "No reusable outcome",
                appliedSettings = emptyList<DiagnosticsAppliedSetting>(),
            )
    }

    override suspend fun summarizeVerification(sessionId: String): DiagnosticsHomeVerificationOutcome {
        verificationSessionIds += sessionId
        return verificationOutcomes[sessionId]
            ?: DiagnosticsHomeVerificationOutcome(
                sessionId = sessionId,
                success = false,
                headline = "Verification incomplete",
                summary = "No verification outcome",
            )
    }
}

class StubDiagnosticsHomeCompositeRunService : DiagnosticsHomeCompositeRunService {
    var nextRunId: String = "home-run"
    var startFailure: Throwable? = null
    var cancelFailure: Throwable? = null
    val startedRunIds = mutableListOf<String>()
    val cancelledRunIds = mutableListOf<String>()
    val runs = mutableMapOf<String, MutableStateFlow<DiagnosticsHomeCompositeProgress>>()
    var startGate: kotlinx.coroutines.CompletableDeferred<Unit>? = null

    override suspend fun lookupCachedOutcome(
        fingerprintHash: String,
    ): com.poyka.ripdpi.diagnostics.application.planning.CachedProbeOutcome? = null

    override suspend fun evictCachedOutcome(fingerprintHash: String) = Unit

    override suspend fun startQuickAnalysis(
        options: com.poyka.ripdpi.diagnostics.DiagnosticsHomeRunOptions,
    ): DiagnosticsHomeCompositeRunStarted {
        startFailure?.let { throw it }
        val runId = nextRunId
        startedRunIds += runId
        startGate?.await()
        runs.getOrPut(runId) {
            MutableStateFlow(
                DiagnosticsHomeCompositeProgress(
                    runId = runId,
                    stages = emptyList(),
                ),
            )
        }
        return DiagnosticsHomeCompositeRunStarted(runId)
    }

    override suspend fun startHomeAnalysis(
        options: com.poyka.ripdpi.diagnostics.DiagnosticsHomeRunOptions,
    ): DiagnosticsHomeCompositeRunStarted {
        startFailure?.let { throw it }
        val runId = nextRunId
        startedRunIds += runId
        startGate?.await()
        runs.getOrPut(runId) {
            MutableStateFlow(
                DiagnosticsHomeCompositeProgress(
                    runId = runId,
                    stages = emptyList(),
                ),
            )
        }
        return DiagnosticsHomeCompositeRunStarted(runId)
    }

    override fun observeHomeRun(runId: String): Flow<DiagnosticsHomeCompositeProgress> =
        runs.getOrPut(runId) {
            MutableStateFlow(
                DiagnosticsHomeCompositeProgress(
                    runId = runId,
                    stages = emptyList(),
                ),
            )
        }

    override suspend fun cancelHomeRun(runId: String) {
        cancelledRunIds += runId
        cancelFailure?.let { throw it }
        val current = runs[runId]?.value ?: return
        runs[runId]?.value =
            current.copy(
                status = DiagnosticsHomeCompositeRunStatus.CANCELLED,
                activeStageIndex = null,
                activeSessionId = null,
            )
    }

    override suspend fun finalizeHomeRun(runId: String): DiagnosticsHomeCompositeOutcome =
        runs
            .getOrPut(runId) {
                MutableStateFlow(
                    DiagnosticsHomeCompositeProgress(
                        runId = runId,
                        stages = emptyList(),
                    ),
                )
            }.value
            .outcome
            ?: error("No finalized run for $runId")

    override suspend fun getCompletedRun(runId: String): DiagnosticsHomeCompositeOutcome? = runs[runId]?.value?.outcome

    fun emitProgress(
        runId: String = nextRunId,
        progress: DiagnosticsHomeCompositeProgress,
    ) {
        runs.getOrPut(runId) { MutableStateFlow(progress) }.value = progress
    }

    fun completeRun(
        runId: String = nextRunId,
        outcome: DiagnosticsHomeCompositeOutcome,
    ) {
        emitProgress(
            runId = runId,
            progress =
                DiagnosticsHomeCompositeProgress(
                    runId = runId,
                    fingerprintHash = outcome.fingerprintHash,
                    status = DiagnosticsHomeCompositeRunStatus.COMPLETED,
                    stages = outcome.stageSummaries,
                    outcome = outcome,
                ),
        )
    }

    fun runningProgress(
        runId: String = nextRunId,
        activeStageIndex: Int = 0,
        activeSessionId: String? = null,
        stages: List<DiagnosticsHomeCompositeStageSummary> = emptyList(),
    ): DiagnosticsHomeCompositeProgress =
        DiagnosticsHomeCompositeProgress(
            runId = runId,
            status = DiagnosticsHomeCompositeRunStatus.RUNNING,
            activeStageIndex = activeStageIndex,
            activeSessionId = activeSessionId,
            stages = stages,
        )

    fun stage(
        key: String,
        label: String,
        profileId: String,
        pathMode: com.poyka.ripdpi.diagnostics.model.ScanPathMode,
        sessionId: String? = null,
        status: DiagnosticsHomeCompositeStageStatus = DiagnosticsHomeCompositeStageStatus.PENDING,
        headline: String = label,
        summary: String = "",
        recommendationContributor: Boolean = false,
    ): DiagnosticsHomeCompositeStageSummary =
        DiagnosticsHomeCompositeStageSummary(
            stageKey = key,
            stageLabel = label,
            profileId = profileId,
            pathMode = pathMode,
            sessionId = sessionId,
            status = status,
            headline = headline,
            summary = summary,
            recommendationContributor = recommendationContributor,
        )
}

class StubDiagnosticsResolverActions : DiagnosticsResolverActions {
    var keptSessionId: String? = null
    var savedSessionId: String? = null

    override suspend fun keepResolverRecommendationForSession(sessionId: String): Boolean {
        keptSessionId = sessionId
        return true
    }

    override suspend fun saveResolverRecommendation(sessionId: String): Boolean {
        savedSessionId = sessionId
        return true
    }
}

class FakePinVerifier : PinVerifier {
    override fun hashPin(pin: String): String {
        val digest = java.security.MessageDigest.getInstance("SHA-256")
        return digest.digest(pin.toByteArray()).joinToString("") { "%02x".format(it) }
    }

    override fun verify(
        candidatePin: String,
        storedHash: String,
    ): Boolean {
        if (storedHash.isBlank()) return false
        return hashPin(candidatePin) == storedHash
    }

    override fun isKeyAvailable(): Boolean = true
}

class FakeLatestDirectModeOutcomeStore : LatestDirectModeOutcomeStore {
    private val state = MutableStateFlow<LatestDirectModeOutcomeSnapshot?>(null)
    val publishedSnapshots = mutableListOf<LatestDirectModeOutcomeSnapshot?>()

    override val outcome: StateFlow<LatestDirectModeOutcomeSnapshot?> = state.asStateFlow()

    override fun publish(snapshot: LatestDirectModeOutcomeSnapshot?) {
        publishedSnapshots += snapshot
        state.value = snapshot
    }
}
