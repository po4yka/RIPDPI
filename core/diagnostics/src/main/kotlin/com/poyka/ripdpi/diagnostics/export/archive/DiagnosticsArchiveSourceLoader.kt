package com.poyka.ripdpi.diagnostics.export.archive

import co.touchlab.kermit.Logger
import com.poyka.ripdpi.data.AppSettingsRepository
import com.poyka.ripdpi.data.LogTags
import com.poyka.ripdpi.data.diagnostics.schema.scan.DiagnosticContextEntity
import com.poyka.ripdpi.data.diagnostics.schema.scan.NetworkSnapshotEntity
import com.poyka.ripdpi.data.diagnostics.schema.scan.ProbeResultEntity
import com.poyka.ripdpi.data.diagnostics.schema.scan.ScanSessionEntity
import com.poyka.ripdpi.data.diagnostics.schema.telemetry.DiagnosticsNativeEventArchiveSource
import com.poyka.ripdpi.data.diagnostics.schema.telemetry.NativeSessionEventEntity
import com.poyka.ripdpi.data.diagnostics.schema.telemetry.TelemetrySampleEntity
import com.poyka.ripdpi.data.diagnostics.store.BypassUsageHistoryStore
import com.poyka.ripdpi.data.diagnostics.store.DiagnosticsArchiveNativeEventQueryStore
import com.poyka.ripdpi.data.diagnostics.store.DiagnosticsArtifactQueryStore
import com.poyka.ripdpi.data.diagnostics.store.DiagnosticsArtifactReadStore
import com.poyka.ripdpi.data.diagnostics.store.DiagnosticsScanRecordStore
import com.poyka.ripdpi.data.runtime.evidence.StartupJournal
import com.poyka.ripdpi.diagnostics.DiagnosticsHomeCompositeRunService
import com.poyka.ripdpi.diagnostics.evidence.runtime.log.FileLogSnapshot
import com.poyka.ripdpi.diagnostics.evidence.runtime.log.FileLogWriter
import com.poyka.ripdpi.diagnostics.evidence.runtime.log.LogcatSnapshot
import com.poyka.ripdpi.diagnostics.evidence.runtime.log.LogcatSnapshotCollector
import com.poyka.ripdpi.diagnostics.evidence.runtime.log.logSnapshotFailureDetails
import com.poyka.ripdpi.diagnostics.export.DiagnosticsArchiveBuildInfoProvider
import com.poyka.ripdpi.diagnostics.export.DiagnosticsArchiveFormat
import com.poyka.ripdpi.diagnostics.export.DiagnosticsArchiveSourceData
import com.poyka.ripdpi.diagnostics.model.home.DiagnosticsHomeCompositeOutcome
import com.poyka.ripdpi.diagnostics.queries.DiagnosticsSessionQueries
import com.poyka.ripdpi.diagnostics.strategy.replay.ReplayResultStore
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.first
import kotlinx.serialization.json.Json
import javax.inject.Inject
import javax.inject.Named
import javax.inject.Provider

internal class DiagnosticsArchiveSourceLoader
    @Inject
    constructor(
        private val appSettingsRepository: AppSettingsRepository,
        private val scanRecordStore: DiagnosticsScanRecordStore,
        private val artifactReadStore: DiagnosticsArtifactReadStore,
        private val artifactQueryStore: DiagnosticsArtifactQueryStore,
        private val archiveEventQueryStore: DiagnosticsArchiveNativeEventQueryStore,
        private val bypassUsageHistoryStore: BypassUsageHistoryStore,
        private val logcatSnapshotCollector: LogcatSnapshotCollector,
        private val fileLogWriter: FileLogWriter,
        private val startupJournal: StartupJournal,
        private val buildInfoProvider: DiagnosticsArchiveBuildInfoProvider,
        private val diagnosticsHomeCompositeRunService: Provider<DiagnosticsHomeCompositeRunService>,
        private val replayResultStore: ReplayResultStore,
        @param:Named("diagnosticsJson")
        private val json: Json,
    ) {
        internal suspend fun load(): DiagnosticsArchiveSourceData {
            val appSettings = appSettingsRepository.snapshot()
            val sessions = scanRecordStore.observeRecentScanSessions(limit = 50).first()
            val usageSessions =
                bypassUsageHistoryStore
                    .observeBypassUsageSessions(
                        limit = DiagnosticsArchiveFormat.telemetryLimit,
                    ).first()
            val snapshots =
                artifactReadStore.observeSnapshots(limit = DiagnosticsArchiveFormat.snapshotLimit + 1).first()
            val telemetry =
                artifactReadStore.observeTelemetry(limit = DiagnosticsArchiveFormat.telemetryLimit + 1).first()
            val eventSource =
                archiveEventQueryStore.getGlobalNativeEventArchiveSource(
                    newestLimit = DiagnosticsArchiveFormat.globalEventLimit,
                    criticalClassLimit = DiagnosticsArchiveFormat.criticalEventClassLimit,
                )
            val contexts =
                artifactReadStore.observeContexts(limit = DiagnosticsArchiveFormat.snapshotLimit + 1).first()
            val earliestSessionStart = sessions.minOfOrNull { it.startedAt }
            val logcatCapture = captureLogcatSnapshot(earliestSessionStart)
            val logcatSnapshot = logcatCapture.getOrNull()
            val fileLogCapture = captureFileLogSnapshot()
            val fileLogSnapshot = fileLogCapture.getOrNull()
            val startupJournalSnapshot = startupJournal.snapshot().takeIf { it.byteCount > 0 }
            val approachSummaries =
                DiagnosticsSessionQueries.buildApproachSummaries(
                    scanSessions = sessions,
                    usageSessions = usageSessions,
                    json = json,
                )
            val collectionWarnings =
                buildCollectionWarnings(
                    logcatCapture = logcatCapture,
                    fileLogCapture = fileLogCapture,
                    telemetryCount = telemetry.size,
                    globalEventCount = eventSource.sourceCounts.total,
                    snapshotCount = snapshots.size,
                    contextCount = contexts.size,
                )
            return DiagnosticsArchiveSourceData(
                usageSessions = usageSessions,
                snapshots = snapshots,
                telemetry = telemetry,
                events = eventSource.events,
                globalEventSourceCounts = eventSource.sourceCounts,
                contexts = contexts,
                approachSummaries = approachSummaries,
                appSettings = appSettings,
                buildProvenance = buildInfoProvider.buildProvenance(),
                collectionWarnings = collectionWarnings,
                logcatSnapshot = logcatSnapshot,
                fileLogSnapshot = fileLogSnapshot,
                startupJournalSnapshot = startupJournalSnapshot,
                replayResults = replayResultStore.recent(),
                installedArtifact = buildInfoProvider.installedArtifact(),
            )
        }

        private suspend fun captureLogcatSnapshot(earliestSessionStart: Long?): Result<LogcatSnapshot?> =
            runCatching { logcatSnapshotCollector.capture(sinceTimestampMs = earliestSessionStart) }
                .onFailure { error ->
                    when (error) {
                        is CancellationException -> {
                            throw error
                        }

                        is Error -> {
                            throw error
                        }

                        else -> {
                            Logger.w(
                                tag = LogTags.DIAGNOSTICS,
                            ) { diagnosticsArchiveCaptureFailureLogText("logcat", error) }
                        }
                    }
                }

        private fun captureFileLogSnapshot(): Result<FileLogSnapshot?> =
            fileLogWriter
                .readLogSnapshotResult()
                .onFailure { error ->
                    Logger.w(tag = LogTags.DIAGNOSTICS) { diagnosticsArchiveCaptureFailureLogText("app_log", error) }
                }

        private fun buildCollectionWarnings(
            logcatCapture: Result<LogcatSnapshot?>,
            fileLogCapture: Result<FileLogSnapshot?>,
            telemetryCount: Int,
            globalEventCount: Int,
            snapshotCount: Int,
            contextCount: Int,
        ): List<String> =
            buildList {
                logcatCapture.exceptionOrNull()?.let { error ->
                    add("logcat_capture_failed:${error::class.simpleName ?: "unknown"}")
                }
                fileLogCapture.exceptionOrNull()?.let { error ->
                    add("app_log_capture_failed:${error::class.simpleName ?: "unknown"}")
                }
                if (telemetryCount > DiagnosticsArchiveFormat.telemetryLimit) {
                    add("telemetry_samples_truncated_at_${DiagnosticsArchiveFormat.telemetryLimit}")
                }
                if (globalEventCount > DiagnosticsArchiveFormat.globalEventLimit) {
                    add("native_events_truncated_at_${DiagnosticsArchiveFormat.globalEventLimit}")
                }
                if (snapshotCount > DiagnosticsArchiveFormat.snapshotLimit) {
                    add("network_snapshots_truncated_at_${DiagnosticsArchiveFormat.snapshotLimit}")
                }
                if (contextCount > DiagnosticsArchiveFormat.snapshotLimit) {
                    add("diagnostic_contexts_truncated_at_${DiagnosticsArchiveFormat.snapshotLimit}")
                }
            }

        internal suspend fun getLatestCompletedScanSession(): ScanSessionEntity? =
            scanRecordStore.getLatestCompletedScanSession()

        internal suspend fun getScanSession(sessionId: String): ScanSessionEntity? =
            scanRecordStore.getScanSession(sessionId)

        internal suspend fun getScanSessions(sessionIds: List<String>): List<ScanSessionEntity> =
            sessionIds.mapNotNull { sessionId -> scanRecordStore.getScanSession(sessionId) }

        internal suspend fun getProbeResults(sessionId: String): List<ProbeResultEntity> =
            scanRecordStore.getProbeResults(sessionId)

        internal suspend fun getNativeEventArchiveSource(sessionId: String): DiagnosticsNativeEventArchiveSource =
            archiveEventQueryStore.getNativeEventArchiveSourceForSession(
                sessionId = sessionId,
                newestLimit = DiagnosticsArchiveFormat.sessionEventLimit,
                criticalClassLimit = DiagnosticsArchiveFormat.criticalEventClassLimit,
            )

        internal suspend fun getRelayAttemptTraceEvents(
            connectionSessionId: String,
            runtimeId: String,
            attemptId: Long,
        ): List<NativeSessionEventEntity> =
            artifactQueryStore.getRelayAttemptTraceEvents(
                connectionSessionId = connectionSessionId,
                runtimeId = runtimeId,
                attemptId = attemptId,
                limit = DiagnosticsArchiveFormat.sessionEventLimit + 1,
            )

        internal suspend fun getSnapshots(sessionId: String): List<NetworkSnapshotEntity> =
            artifactQueryStore.getSnapshotsForSession(
                sessionId = sessionId,
                limit = DiagnosticsArchiveFormat.snapshotLimit + 1,
            )

        internal suspend fun getContexts(sessionId: String): List<DiagnosticContextEntity> =
            artifactQueryStore.getContextsForSession(
                sessionId = sessionId,
                limit = DiagnosticsArchiveFormat.snapshotLimit + 1,
            )

        internal suspend fun getStageTelemetry(
            session: ScanSessionEntity,
            connectionSessionIds: Set<String>,
        ): List<TelemetrySampleEntity> =
            artifactQueryStore.getTelemetryForArchiveStage(
                sessionId = session.id,
                connectionSessionIds = connectionSessionIds.ifEmpty { setOf("") }.toList(),
                startedAt = session.startedAt,
                finishedAt = session.finishedAt ?: session.startedAt,
                limit = DiagnosticsArchiveFormat.telemetryLimit + 1,
            )

        internal suspend fun getCompletedHomeRun(runId: String): DiagnosticsHomeCompositeOutcome? =
            diagnosticsHomeCompositeRunService.get().getCompletedRun(runId)
    }

internal fun diagnosticsArchiveCaptureFailureLogText(
    captureKind: String,
    error: Throwable,
): String = "Diagnostics archive capture failed: captureKind=$captureKind ${logSnapshotFailureDetails(error)}"
