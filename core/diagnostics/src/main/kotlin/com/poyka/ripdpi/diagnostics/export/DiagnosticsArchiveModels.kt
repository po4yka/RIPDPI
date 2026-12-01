package com.poyka.ripdpi.diagnostics.export

import com.poyka.ripdpi.data.diagnostics.retryCount
import com.poyka.ripdpi.data.diagnostics.rttBand
import com.poyka.ripdpi.data.diagnostics.schema.policy.BypassUsageSessionEntity
import com.poyka.ripdpi.data.diagnostics.schema.scan.DiagnosticContextEntity
import com.poyka.ripdpi.data.diagnostics.schema.scan.NetworkSnapshotEntity
import com.poyka.ripdpi.data.diagnostics.schema.scan.ProbeResultEntity
import com.poyka.ripdpi.data.diagnostics.schema.scan.ScanSessionEntity
import com.poyka.ripdpi.data.diagnostics.schema.telemetry.DiagnosticsNativeEventArchiveClassCounts
import com.poyka.ripdpi.data.diagnostics.schema.telemetry.NativeSessionEventEntity
import com.poyka.ripdpi.data.diagnostics.schema.telemetry.TelemetrySampleEntity
import com.poyka.ripdpi.data.diagnostics.schema.telemetry.archiveEventClassCounts
import com.poyka.ripdpi.data.diagnostics.winningStrategyFamily
import com.poyka.ripdpi.data.runtime.evidence.StartupJournalSnapshot
import com.poyka.ripdpi.diagnostics.contract.engine.EngineScanReportWire
import com.poyka.ripdpi.diagnostics.evidence.runtime.log.FileLogSnapshot
import com.poyka.ripdpi.diagnostics.evidence.runtime.log.LogcatSnapshot
import com.poyka.ripdpi.diagnostics.export.archive.DiagnosticsArchiveCompositeStageSelection
import com.poyka.ripdpi.diagnostics.export.archive.DiagnosticsArchiveDetectabilityMetrics
import com.poyka.ripdpi.diagnostics.export.archive.DiagnosticsArchiveRuntimeSnapshotRecord
import com.poyka.ripdpi.diagnostics.export.archive.DiagnosticsArchiveStageIndexEntry
import com.poyka.ripdpi.diagnostics.export.runtime.DiagnosticsArchiveInstalledArtifact
import com.poyka.ripdpi.diagnostics.export.runtime.DiagnosticsArchiveNativeEventCompleteness
import com.poyka.ripdpi.diagnostics.export.runtime.DiagnosticsArchivePostRuntimeRestoreEvidence
import com.poyka.ripdpi.diagnostics.export.runtime.DiagnosticsArchiveRelayAttemptKey
import com.poyka.ripdpi.diagnostics.export.runtime.archiveFingerprintProjection
import com.poyka.ripdpi.diagnostics.model.ConnectivityAssessment
import com.poyka.ripdpi.diagnostics.model.DiagnosticContextModel
import com.poyka.ripdpi.diagnostics.model.ExecutionPlanSnapshot
import com.poyka.ripdpi.diagnostics.model.HomeReproAction
import com.poyka.ripdpi.diagnostics.model.NetworkSnapshotModel
import com.poyka.ripdpi.diagnostics.model.RuntimeComponentSummary
import com.poyka.ripdpi.diagnostics.model.StrategyProbeReport
import com.poyka.ripdpi.diagnostics.model.home.DiagnosticsHomeCompositeOutcome
import com.poyka.ripdpi.diagnostics.model.strategy.BypassStrategySignature
import com.poyka.ripdpi.diagnostics.presentation.RedactedDiagnosticContextSummary
import com.poyka.ripdpi.diagnostics.presentation.RedactedNetworkSummary
import com.poyka.ripdpi.diagnostics.strategy.BypassApproachSummary
import com.poyka.ripdpi.diagnostics.strategy.CurrentStrategyAssessment
import com.poyka.ripdpi.diagnostics.strategy.replay.ReplayProbeResult
import com.poyka.ripdpi.proto.AppSettings
import kotlinx.serialization.EncodeDefault
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import java.io.File

@Serializable
data class DiagnosticsArchiveRequest(
    val requestedSessionId: String? = null,
    val sessionIds: List<String> = emptyList(),
    val homeRunId: String? = null,
    val reason: DiagnosticsArchiveReason,
    val requestedAt: Long,
    val includePcap: Boolean = false,
)

@Serializable
enum class DiagnosticsArchiveReason {
    SHARE_ARCHIVE,
    SAVE_ARCHIVE,
    SHARE_DEBUG_BUNDLE,
    SHARE_HOME_ANALYSIS,
}

internal object DiagnosticsArchiveFormat {
    const val directoryName = "diagnostics-archives"
    const val fileNamePrefix = "ripdpi-diagnostics-"

    const val schemaVersion = 12
    const val privacyMode = "redacted_unlinkable_v2"
    const val scope = "hybrid"
    const val maxArchiveFiles = 5
    const val maxArchiveAgeMs = 3L * 24L * 60L * 60L * 1000L
    const val telemetryLimit = 120
    const val globalEventLimit = 200
    const val sessionEventLimit = 200
    const val criticalEventClassLimit = 16
    const val snapshotLimit = 250

    fun includedFiles(
        logcatIncluded: Boolean,
        fileLogIncluded: Boolean = false,
        startupJournalIncluded: Boolean = false,
        composite: Boolean = false,
        compositeStageKeys: List<String> = emptyList(),
        replayIncluded: Boolean = false,
    ): List<String> =
        buildList {
            add("summary.txt")
            add("manifest.json")
            add("report.json")
            add("execution-plan.json")
            add("strategy-matrix.json")
            if (composite) {
                add("home-analysis.json")
                add("stage-index.json")
                add("stage-summaries.json")
                compositeStageKeys.forEach { stageKey ->
                    val prefix = "stages/$stageKey"
                    add("$prefix/report.json")
                    add("$prefix/execution-plan.json")
                    add("$prefix/probe-results.csv")
                    add("$prefix/strategy-matrix.json")
                    add("$prefix/network-snapshots.json")
                    add("$prefix/diagnostic-context.json")
                    add("$prefix/native-events.csv")
                    add("$prefix/telemetry.csv")
                }
            }
            add("archive-provenance.json")
            add("runtime-config.json")
            add("analysis.json")
            add("completeness.json")
            add("network-snapshots.json")
            add("diagnostic-context.json")
            add("developer-analytics.json")
            add("probe-results.csv")
            add("native-events.csv")
            add("relay-attempt-traces.jsonl")
            add("relay-health-decisions.jsonl")
            add("telemetry.csv")
            if (logcatIncluded) {
                add("logcat.txt")
            }
            if (fileLogIncluded) {
                add("app-log.txt")
            }
            if (startupJournalIncluded) {
                add("startup-journal.txt")
            }
            if (replayIncluded) {
                add("replay-results.json")
            }
            add("integrity.json")
        }
}

internal data class DiagnosticsArchiveTarget(
    val file: File,
    val fileName: String,
    val createdAt: Long,
)

internal data class DiagnosticsArchiveEntry(
    val name: String,
    val bytes: ByteArray,
)

internal data class DiagnosticsArchiveSourceData(
    val usageSessions: List<BypassUsageSessionEntity>,
    val snapshots: List<NetworkSnapshotEntity>,
    val telemetry: List<TelemetrySampleEntity>,
    val events: List<NativeSessionEventEntity>,
    val globalEventSourceCounts: DiagnosticsNativeEventArchiveClassCounts = events.archiveEventClassCounts(),
    val contexts: List<DiagnosticContextEntity>,
    val approachSummaries: List<BypassApproachSummary>,
    val appSettings: AppSettings,
    val buildProvenance: DiagnosticsArchiveBuildProvenance,
    val collectionWarnings: List<String>,
    val logcatSnapshot: LogcatSnapshot?,
    val fileLogSnapshot: FileLogSnapshot?,
    val startupJournalSnapshot: StartupJournalSnapshot? = null,
    val replayResults: List<ReplayProbeResult> = emptyList(),
    val installedArtifact: DiagnosticsArchiveInstalledArtifact? = null,
)

internal data class DiagnosticsArchiveSelection(
    val runType: DiagnosticsArchiveRunType,
    val request: DiagnosticsArchiveRequest,
    val payload: DiagnosticsArchivePayload,
    val primarySession: ScanSessionEntity?,
    val primaryReport: EngineScanReportWire?,
    val primaryResults: List<ProbeResultEntity>,
    val primarySnapshots: List<NetworkSnapshotEntity>,
    val primaryContexts: List<DiagnosticContextEntity>,
    val primaryEvents: List<NativeSessionEventEntity>,
    val latestPassiveSnapshot: NetworkSnapshotEntity?,
    val latestPassiveContext: DiagnosticContextEntity?,
    val globalEvents: List<NativeSessionEventEntity>,
    val relayTraceEvents: List<NativeSessionEventEntity> = emptyList(),
    val relayTraceBudgetOmittedAttemptKeys: Set<DiagnosticsArchiveRelayAttemptKey> = emptySet(),
    val relayTraceSourceWindowOmittedAttemptKeys: Set<DiagnosticsArchiveRelayAttemptKey> = emptySet(),
    val relayTraceHydrationApplied: Boolean = false,
    val rootSourceCounts: DiagnosticsArchiveRootSourceCounts =
        DiagnosticsArchiveRootSourceCounts(
            telemetrySamples = payload.telemetry.size,
            primarySnapshots = primarySnapshots.size,
            primaryContexts = primaryContexts.size,
            globalEvents = globalEvents.size,
        ),
    val selectedApproachSummary: BypassApproachSummary?,
    val latestSnapshotModel: NetworkSnapshotModel?,
    val latestSnapshotSource: DiagnosticsArchiveSnapshotSource? = null,
    val latestContextModel: DiagnosticContextModel?,
    val sessionContextModel: DiagnosticContextModel?,
    val buildProvenance: DiagnosticsArchiveBuildProvenance,
    val sessionSelectionStatus: DiagnosticsArchiveSessionSelectionStatus,
    val pcapFiles: List<File> = emptyList(),
    val replayResults: List<ReplayProbeResult> = emptyList(),
    val homeRunId: String? = null,
    val homeCompositeOutcome: DiagnosticsHomeCompositeOutcome? = null,
    val compositeStages: List<DiagnosticsArchiveCompositeStageSelection> = emptyList(),
    val effectiveStrategySignature: BypassStrategySignature?,
    val appSettings: AppSettings,
    val sourceCounts: DiagnosticsArchiveScopedCounts,
    val nativeEventCompleteness: DiagnosticsArchiveNativeEventCompleteness =
        DiagnosticsArchiveNativeEventCompleteness(),
    val collectionWarnings: List<String>,
    val includedFiles: List<String>,
    val logcatSnapshot: LogcatSnapshot?,
    val fileLogSnapshot: FileLogSnapshot?,
    val startupJournalSnapshot: StartupJournalSnapshot? = null,
    val installedArtifact: DiagnosticsArchiveInstalledArtifact? = null,
    val runtimeSnapshots: List<NetworkSnapshotEntity> = emptyList(),
)

internal data class DiagnosticsArchiveRootSourceCounts(
    val telemetrySamples: Int,
    val primarySnapshots: Int,
    val primaryContexts: Int,
    val globalEvents: Int,
)

internal enum class DiagnosticsArchiveSnapshotSource {
    SESSION,
    PASSIVE,
}

@Serializable
internal enum class DiagnosticsArchiveRunType {
    @SerialName("single_session")
    SINGLE_SESSION,

    @SerialName("home_composite")
    HOME_COMPOSITE,
}

@Serializable
internal enum class DiagnosticsArchiveSessionSelectionStatus {
    @SerialName("requested_session")
    REQUESTED_SESSION,

    @SerialName("latest_completed_session")
    LATEST_COMPLETED_SESSION,

    @SerialName("latest_live_state")
    LATEST_LIVE_STATE,

    @SerialName("unavailable")
    UNAVAILABLE,

    @SerialName("support_bundle")
    SUPPORT_BUNDLE,
}

@Serializable
internal data class DiagnosticsArchivePayload(
    val schemaVersion: Int,
    val scope: String,
    val privacyMode: String,
    val session: ScanSessionEntity?,
    val primaryReport: EngineScanReportWire? = null,
    val results: List<ProbeResultEntity>,
    val sessionSnapshots: List<NetworkSnapshotEntity>,
    val sessionContexts: List<DiagnosticContextEntity>,
    val sessionEvents: List<NativeSessionEventEntity>,
    val latestPassiveSnapshot: NetworkSnapshotEntity?,
    val latestPassiveContext: DiagnosticContextEntity?,
    val telemetry: List<TelemetrySampleEntity>,
    val globalEvents: List<NativeSessionEventEntity>,
    val approachSummaries: List<BypassApproachSummary>,
)

@Serializable
internal data class StrategyMatrixArchivePayload(
    val sessionId: String?,
    val profileId: String?,
    val strategyProbeReport: StrategyProbeReport? = null,
)

@Serializable
internal data class ExecutionPlanArchivePayload(
    val sessionId: String?,
    val profileId: String?,
    val executionPlan: ExecutionPlanSnapshot? = null,
)

@Serializable
internal data class DiagnosticsArchiveSnapshotPayload(
    val sessionSnapshots: List<NetworkSnapshotModel>,
    val latestPassiveSnapshot: NetworkSnapshotModel?,
    val runtimeSnapshots: List<DiagnosticsArchiveRuntimeSnapshotRecord> = emptyList(),
    @kotlinx.serialization.Transient
    val includedSourceIds: Set<String> = emptySet(),
)

@Serializable
internal data class DiagnosticsArchiveContextPayload(
    val sessionContexts: List<DiagnosticContextModel>,
    val latestPassiveContext: DiagnosticContextModel?,
    val postRuntimeRestore: DiagnosticsArchivePostRuntimeRestoreEvidence? = null,
    @kotlinx.serialization.Transient
    val postRuntimeRestoreMalformedCount: Int = 0,
)

@Serializable
internal data class DiagnosticsArchiveNativeLibraryProvenance(
    val name: String,
    val version: String,
)

@Serializable
internal data class DiagnosticsArchiveBuildProvenance(
    val applicationId: String,
    val appVersionName: String,
    val appVersionCode: Long,
    val buildType: String,
    val gitCommit: String,
    val nativeLibraries: List<DiagnosticsArchiveNativeLibraryProvenance>,
)

@Serializable
internal data class DiagnosticsArchiveBuildProvenanceSummary(
    val applicationId: String,
    val appVersionName: String,
    val appVersionCode: Long,
    val buildType: String,
    val gitCommit: String,
    val nativeLibraries: List<String>,
)

@Serializable
internal data class DiagnosticsArchiveRuntimeProvenance(
    val runtimeId: String? = null,
    val mode: String? = null,
    val policySignature: String? = null,
    val fingerprintHash: String? = null,
    val networkScope: String? = null,
    val androidVersion: String? = null,
    val apiLevel: Int? = null,
    val primaryAbi: String? = null,
    val locale: String? = null,
    val timezone: String? = null,
)

@Serializable
internal data class DiagnosticsArchiveTriggerMetadata(
    val launchOrigin: String? = null,
    val triggerType: String? = null,
    val triggerClassification: String? = null,
    val triggerOccurredAt: Long? = null,
)

@Serializable
internal data class DiagnosticsArchiveProvenancePayload(
    val runType: DiagnosticsArchiveRunType = DiagnosticsArchiveRunType.SINGLE_SESSION,
    val homeRunId: String? = null,
    val archiveReason: DiagnosticsArchiveReason,
    val requestedAt: Long,
    val createdAt: Long,
    val requestedSessionId: String? = null,
    val selectedSessionId: String? = null,
    val bundleSessionIds: List<String> = emptyList(),
    val sessionSelectionStatus: DiagnosticsArchiveSessionSelectionStatus,
    val triggerMetadata: DiagnosticsArchiveTriggerMetadata? = null,
    val buildProvenance: DiagnosticsArchiveBuildProvenance,
    val runtimeProvenance: DiagnosticsArchiveRuntimeProvenance,
    val installedArtifact: DiagnosticsArchiveInstalledArtifact? = null,
)

@Serializable
internal data class DiagnosticsArchiveRuntimeConfigPayload(
    val configuredMode: String = "unavailable",
    val activeMode: String = "unavailable",
    val serviceStatus: String = "unavailable",
    val selectedProfileId: String = "unavailable",
    val selectedProfileName: String = "unavailable",
    val configSource: String = "unavailable",
    val desyncMethod: String = "unavailable",
    val chainSummary: String = "unavailable",
    val routeGroup: String = "unavailable",
    val restartCount: Int = 0,
    val sessionUptimeMs: Long? = null,
    val hostAutolearnEnabled: String = "unavailable",
    val learnedHostCount: Int = 0,
    val penalizedHostCount: Int = 0,
    val blockedHostCount: Int = 0,
    val lastBlockSignal: String = "unavailable",
    val lastBlockProvider: String = "unavailable",
    val lastAutolearnHost: String = "unavailable",
    val lastAutolearnGroup: String = "unavailable",
    val lastAutolearnAction: String = "unavailable",
    val lastNativeErrorHeadline: String = "unavailable",
    val resolverId: String = "unavailable",
    val resolverProtocol: String = "unavailable",
    val resolverEndpoint: String = "unavailable",
    val resolverLatencyMs: Long? = null,
    val resolverFallbackActive: Boolean = false,
    val resolverFallbackReason: String = "unavailable",
    val networkHandoverClass: String = "unavailable",
    val transport: String = "unavailable",
    val privateDnsMode: String = "unavailable",
    val mtu: Int? = null,
    val networkValidated: Boolean? = null,
    val captivePortalDetected: Boolean? = null,
    val batterySaverState: String = "unavailable",
    val powerSaveModeState: String = "unavailable",
    val dataSaverState: String = "unavailable",
    val batteryOptimizationState: String = "unavailable",
    val vpnPermissionState: String = "unavailable",
    val notificationPermissionState: String = "unavailable",
    val networkMeteredState: String = "unavailable",
    val roamingState: String = "unavailable",
    val commandLineSettingsEnabled: Boolean = false,
    val commandLineArgsHash: String? = null,
    val effectiveStrategySignature: BypassStrategySignature? = null,
    val proxyRuntime: RuntimeComponentSummary? = null,
    val tunnelRuntime: RuntimeComponentSummary? = null,
    val relayRuntime: RuntimeComponentSummary? = null,
    val warpRuntime: RuntimeComponentSummary? = null,
    val connectivityAssessment: ConnectivityAssessment? = null,
    @EncodeDefault(EncodeDefault.Mode.NEVER)
    val runtimeContextSource: String? = null,
    @EncodeDefault(EncodeDefault.Mode.NEVER)
    val runtimeContextCapturedAt: Long? = null,
    @EncodeDefault(EncodeDefault.Mode.NEVER)
    val networkSnapshotSource: String? = null,
    @EncodeDefault(EncodeDefault.Mode.NEVER)
    val networkSnapshotCapturedAt: Long? = null,
    @EncodeDefault(EncodeDefault.Mode.NEVER)
    val terminalServiceStatus: String? = null,
    @EncodeDefault(EncodeDefault.Mode.NEVER)
    val terminalContextSource: String? = null,
    @EncodeDefault(EncodeDefault.Mode.NEVER)
    val terminalContextCapturedAt: Long? = null,
)

@Serializable
internal data class DiagnosticsArchiveRetryCounters(
    val proxyRouteRetryCount: Long = 0,
    val tunnelRecoveryRetryCount: Long = 0,
    val totalRetryCount: Long = 0,
)

@Serializable
internal data class DiagnosticsArchiveFailureEnvelope(
    val firstFailureTimestamp: Long? = null,
    val lastFailureTimestamp: Long? = null,
    val latestFailureClass: String? = null,
    val lastFallbackAction: String? = null,
    val retryCounters: DiagnosticsArchiveRetryCounters = DiagnosticsArchiveRetryCounters(),
    val failureClassTransitions: List<String> = emptyList(),
    val failureRecords: List<DiagnosticsArchiveFailureRecord> = emptyList(),
)

@Serializable
internal data class DiagnosticsArchiveFailureRecord(
    val failureClass: String,
    val occurredAt: Long,
    val correlation: String,
    val deltaMs: Long? = null,
    val snapshotRef: String? = null,
)

@Serializable
internal data class DiagnosticsArchiveCandidateFactBreakdown(
    val observationCount: Int = 0,
    val statusCounts: Map<String, Int> = emptyMap(),
    val transportFailureCounts: Map<String, Int> = emptyMap(),
    val tlsErrorSamples: List<String> = emptyList(),
)

@Serializable
internal data class DiagnosticsArchiveCandidateExecutionDetail(
    val lane: String,
    val id: String,
    val label: String,
    val family: String,
    val quicLayoutFamily: String? = null,
    val outcome: String,
    val rationale: String,
    val succeededTargets: Int,
    val totalTargets: Int,
    val weightedSuccessScore: Int,
    val totalWeight: Int,
    val qualityScore: Int,
    val averageLatencyMs: Long? = null,
    val skipped: Boolean = false,
    val observationRole: com.poyka.ripdpi.diagnostics.model.strategy.StrategyProbeObservationRole =
        com.poyka.ripdpi.diagnostics.model.strategy.StrategyProbeObservationRole.UNAVAILABLE,
    val desyncExecutionRequired: Boolean = true,
    val runtimeTerminalStatus: com.poyka.ripdpi.diagnostics.model.strategy.StrategyProbeRuntimeTerminalStatus =
        com.poyka.ripdpi.diagnostics.model.strategy.StrategyProbeRuntimeTerminalStatus.UNAVAILABLE,
    val executionEvidenceComplete: Boolean = false,
    val executionAttempts: List<com.poyka.ripdpi.diagnostics.model.strategy.StrategyProbeAttemptExecutionEvidence> =
        emptyList(),
    val routeFeatures: List<com.poyka.ripdpi.diagnostics.model.strategy.StrategyProbeRouteFeature> = emptyList(),
    val skipReasons: List<String> = emptyList(),
    val notes: List<String> = emptyList(),
    val factBreakdown: DiagnosticsArchiveCandidateFactBreakdown = DiagnosticsArchiveCandidateFactBreakdown(),
)

@Serializable
internal data class DiagnosticsArchiveRecommendationTrace(
    val selectedApproach: String,
    val selectedStrategy: String,
    val quicLayoutFamily: String? = null,
    val selectedResolver: String? = null,
    val confidenceLevel: String? = null,
    val confidenceScore: Int? = null,
    val coveragePercent: Int? = null,
    val winnerCoveragePercent: Int? = null,
    val targetCohort: String? = null,
    val evidence: List<String> = emptyList(),
)

@Serializable
internal data class DiagnosticsArchiveCapabilitySnapshot(
    val source: String = "strategy_report_inference_v1",
    val inferredUnavailableCapabilities: List<String> = emptyList(),
    val evidence: List<String> = emptyList(),
)

@Serializable
internal data class DiagnosticsArchiveAcceptanceMetrics(
    val acceptanceCorpusVersion: String = DiagnosticsMeasurementConstants.AcceptanceCorpusVersion,
    val matrixCoveragePercent: Int? = null,
    val winnerCoveragePercent: Int? = null,
    val tcpCandidatesPlanned: Int = 0,
    val tcpCandidatesExecuted: Int = 0,
    val quicCandidatesPlanned: Int = 0,
    val quicCandidatesExecuted: Int = 0,
    val tcpWinnerSucceededTargets: Int = 0,
    val tcpWinnerTotalTargets: Int = 0,
    val quicWinnerSucceededTargets: Int = 0,
    val quicWinnerTotalTargets: Int = 0,
    val confidenceLevel: String? = null,
    val confidenceScore: Int? = null,
)

@Serializable
internal data class DiagnosticsArchiveRolloutGateResult(
    val id: String,
    val passed: Boolean,
    val threshold: String,
    val actual: String? = null,
    val rationale: String? = null,
)

@Serializable
internal data class DiagnosticsArchiveRolloutGateAssessment(
    val policyVersion: String = DiagnosticsMeasurementConstants.RolloutPolicyVersion,
    val overallPassed: Boolean = false,
    val results: List<DiagnosticsArchiveRolloutGateResult> = emptyList(),
)

@Serializable
internal data class DiagnosticsArchiveMeasurementSnapshot(
    val networkIdentityBucket: String = "unavailable",
    val targetBucket: String = "unavailable",
    val recommendedTcpEmitterTier: String? = null,
    val recommendedQuicEmitterTier: String? = null,
    val capabilitySnapshot: DiagnosticsArchiveCapabilitySnapshot = DiagnosticsArchiveCapabilitySnapshot(),
    val acceptanceMetrics: DiagnosticsArchiveAcceptanceMetrics = DiagnosticsArchiveAcceptanceMetrics(),
    val detectabilityMetrics: DiagnosticsArchiveDetectabilityMetrics = DiagnosticsArchiveDetectabilityMetrics(),
    val rolloutGateAssessment: DiagnosticsArchiveRolloutGateAssessment = DiagnosticsArchiveRolloutGateAssessment(),
)

@Serializable
internal data class DiagnosticsArchiveStrategyExecutionDetail(
    val suiteId: String? = null,
    val completionKind: String? = null,
    val currentStrategyAssessment: CurrentStrategyAssessment? = null,
    val tcpCandidates: List<DiagnosticsArchiveCandidateExecutionDetail> = emptyList(),
    val quicCandidates: List<DiagnosticsArchiveCandidateExecutionDetail> = emptyList(),
)

@Serializable
internal enum class DiagnosticsArchiveSectionStatus {
    @SerialName("included")
    INCLUDED,

    @SerialName("redacted")
    REDACTED,

    @SerialName("omitted")
    OMITTED,

    @SerialName("unavailable")
    UNAVAILABLE,

    @SerialName("truncated")
    TRUNCATED,
}

@Serializable
internal data class DiagnosticsArchiveArchiveWideCounts(
    val telemetrySamples: Int,
    val nativeEvents: Int,
    val snapshots: Int,
    val contexts: Int,
)

@Serializable
internal data class DiagnosticsArchivePrimarySessionCounts(
    val results: Int,
    val snapshots: Int,
    val contexts: Int,
    val events: Int,
)

@Serializable
internal data class DiagnosticsArchiveScopedCounts(
    val archiveWide: DiagnosticsArchiveArchiveWideCounts,
    val primarySession: DiagnosticsArchivePrimarySessionCounts,
)

@Serializable
internal data class DiagnosticsArchiveIntegrityFileEntry(
    val name: String,
    val byteCount: Int,
    val sha256: String,
)

@Serializable
internal data class DiagnosticsArchiveIntegrityPayload(
    val hashAlgorithm: String,
    val schemaVersion: Int,
    val generatedAt: Long,
    val files: List<DiagnosticsArchiveIntegrityFileEntry>,
)

@Serializable
internal data class DiagnosticsArchiveManifest(
    val fileName: String,
    val createdAt: Long,
    val schemaVersion: Int,
    val privacyMode: String,
    val scope: String,
    val runType: DiagnosticsArchiveRunType = DiagnosticsArchiveRunType.SINGLE_SESSION,
    val homeRunId: String? = null,
    val archiveReason: DiagnosticsArchiveReason? = null,
    val requestedSessionId: String? = null,
    val selectedSessionId: String? = null,
    val sessionSelectionStatus: DiagnosticsArchiveSessionSelectionStatus? = null,
    val recommendedSessionId: String? = null,
    val stageIndex: List<DiagnosticsArchiveStageIndexEntry> = emptyList(),
    val includedSessionId: String?,
    val sessionResultCount: Int,
    val sessionSnapshotCount: Int,
    val contextSnapshotCount: Int,
    val sessionEventCount: Int,
    val telemetrySampleCount: Int,
    val globalEventCount: Int,
    val approachCount: Int,
    val selectedApproach: BypassApproachSummary?,
    val networkSummary: RedactedNetworkSummary?,
    val contextSummary: RedactedDiagnosticContextSummary?,
    val latestTelemetrySummary: ArchiveTelemetrySummary? = null,
    val runtimeId: String? = null,
    val mode: String? = null,
    val policySignature: String? = null,
    val fingerprintHash: String? = null,
    val networkScope: String? = null,
    val lastFailure: String? = null,
    val lifecycleMilestones: List<String> = emptyList(),
    val recentNativeWarnings: List<String> = emptyList(),
    val classifierVersion: String? = null,
    val diagnosisCount: Int = 0,
    val packVersions: Map<String, Int> = emptyMap(),
    val connectivityAssessment: ConnectivityAssessment? = null,
    val internetLossReproAction: HomeReproAction? = null,
    val buildProvenance: DiagnosticsArchiveBuildProvenanceSummary? = null,
    val sectionStatusSummary: Map<String, DiagnosticsArchiveSectionStatus> = emptyMap(),
    val integrityAlgorithm: String? = null,
    val includedFiles: List<String>,
    val logcatIncluded: Boolean,
    val logcatCaptureScope: String,
    val logcatByteCount: Int,
)

internal fun TelemetrySampleEntity.toArchiveTelemetrySummary(): ArchiveTelemetrySummary =
    ArchiveTelemetrySummary(
        failureClass = failureClass,
        lastFailureClass = lastFailureClass,
        lastFallbackAction = lastFallbackAction,
        proxyTelemetryState = proxyTelemetryState,
        proxyTelemetryMessage = proxyTelemetryMessage,
        relayTelemetryState = relayTelemetryState,
        relayTelemetryMessage = relayTelemetryMessage,
        warpTelemetryState = warpTelemetryState,
        warpTelemetryMessage = warpTelemetryMessage,
        tunnelTelemetryState = tunnelTelemetryState,
        tunnelTelemetryMessage = tunnelTelemetryMessage,
        telemetryNetworkFingerprintHash = archiveFingerprintProjection(telemetryNetworkFingerprintHash),
        winningTcpStrategyFamily = winningTcpStrategyFamily,
        winningQuicStrategyFamily = winningQuicStrategyFamily,
        winningStrategyFamily = winningStrategyFamily(),
        proxyRttBand = proxyRttBand,
        resolverRttBand = resolverRttBand,
        rttBand = rttBand(),
        proxyRouteRetryCount = proxyRouteRetryCount,
        tunnelRecoveryRetryCount = tunnelRecoveryRetryCount,
        retryCount = retryCount(),
    )

@Serializable
internal data class ArchiveTelemetrySummary(
    val failureClass: String? = null,
    val lastFailureClass: String? = null,
    val lastFallbackAction: String? = null,
    val proxyTelemetryState: String? = null,
    val proxyTelemetryMessage: String? = null,
    val relayTelemetryState: String? = null,
    val relayTelemetryMessage: String? = null,
    val warpTelemetryState: String? = null,
    val warpTelemetryMessage: String? = null,
    val tunnelTelemetryState: String? = null,
    val tunnelTelemetryMessage: String? = null,
    val telemetryNetworkFingerprintHash: String? = null,
    val winningTcpStrategyFamily: String? = null,
    val winningQuicStrategyFamily: String? = null,
    val winningStrategyFamily: String? = null,
    val proxyRttBand: String = "unknown",
    val resolverRttBand: String = "unknown",
    val rttBand: String = "unknown",
    val proxyRouteRetryCount: Long = 0,
    val tunnelRecoveryRetryCount: Long = 0,
    val retryCount: Long = 0,
)

internal object DiagnosticsMeasurementConstants {
    const val AcceptanceCorpusVersion = "phase16_acceptance_corpus_v1"
    const val RolloutPolicyVersion = "phase16_rollout_gates_v1"
}
