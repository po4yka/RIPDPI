package com.poyka.ripdpi.diagnostics.export

import com.poyka.ripdpi.data.diagnostics.schema.scan.ScanSessionEntity
import com.poyka.ripdpi.data.diagnostics.store.DiagnosticsArtifactQueryStore
import com.poyka.ripdpi.data.diagnostics.store.DiagnosticsArtifactReadStore
import com.poyka.ripdpi.data.diagnostics.store.DiagnosticsScanRecordStore
import com.poyka.ripdpi.diagnostics.domain.decodeStoredEngineScanReportWire
import com.poyka.ripdpi.diagnostics.domain.toSessionProjection
import com.poyka.ripdpi.diagnostics.evidence.redaction.redactDiagnosticsArchiveText
import com.poyka.ripdpi.diagnostics.model.DiagnosticContextModel
import com.poyka.ripdpi.diagnostics.model.NetworkSnapshotModel
import com.poyka.ripdpi.diagnostics.model.ShareSummary
import com.poyka.ripdpi.diagnostics.model.SummaryMetric
import com.poyka.ripdpi.diagnostics.presentation.DiagnosticsSummaryProjector
import com.poyka.ripdpi.diagnostics.presentation.DiagnosticsSummaryTextRenderer
import kotlinx.coroutines.flow.first
import kotlinx.serialization.json.Json

internal object DiagnosticsShareSummaryBuilder {
    private const val SessionArtifactLimit = 200
    private const val WarningLimit = 50
    private const val SessionIdPrefixLength = 8

    suspend fun build(
        sessionId: String?,
        scanRecordStore: DiagnosticsScanRecordStore,
        artifactReadStore: DiagnosticsArtifactReadStore,
        artifactQueryStore: DiagnosticsArtifactQueryStore,
        json: Json,
        projector: DiagnosticsSummaryProjector = DiagnosticsSummaryProjector(),
    ): ShareSummary {
        val redactor = DiagnosticsArchiveRedactor(json)
        val requestedSessionId = sessionId
        val selectedSession = resolveSelectedSession(requestedSessionId, scanRecordStore)
        if (requestedSessionId != null && selectedSession == null) {
            return missingSessionSummary(redactDiagnosticsArchiveText(requestedSessionId))
        }
        val selectedResults =
            selectedSession
                ?.id
                ?.let { id -> scanRecordStore.getProbeResults(id) }
                .orEmpty()
                .map(redactor::redact)
        val latestSnapshotModel =
            loadLatestSnapshotModel(selectedSession, artifactReadStore, artifactQueryStore, json)?.let(redactor::redact)
        val latestContextModel =
            loadLatestContextModel(selectedSession, artifactReadStore, artifactQueryStore, json)?.let(redactor::redact)
        val latestTelemetry = loadLatestTelemetry(selectedSession, artifactReadStore)?.redactForArchive()
        val latestWarnings =
            loadLatestWarnings(
                selectedSession,
                artifactReadStore,
                artifactQueryStore,
            ).map(redactor::redact)
        val selectedReport =
            selectedSession
                ?.reportJson
                ?.let { reportJson ->
                    runCatching {
                        redactor.redact(json.decodeStoredEngineScanReportWire(reportJson))?.toSessionProjection()
                    }.getOrNull()
                }
        val safeSession = redactor.redactSession(selectedSession)
        val summaryProjection =
            projector.project(
                session = safeSession,
                report = selectedReport,
                latestSnapshotModel = latestSnapshotModel,
                latestContextModel = latestContextModel,
                latestTelemetry = latestTelemetry,
                selectedResults = selectedResults,
                warnings = latestWarnings,
            )
        val title =
            safeSession?.let { "RIPDPI diagnostics ${it.id.take(SessionIdPrefixLength)}" }
                ?: "RIPDPI diagnostics summary"
        val body =
            DiagnosticsSummaryTextRenderer.render(
                document = summaryProjection,
                preludeLines =
                    listOf(
                        "RIPDPI diagnostics summary",
                        "session=${safeSession?.id ?: "latest-live"}",
                    ),
            )
        return ShareSummary(
            title = title,
            body = redactDiagnosticsArchiveText(body.trim()),
            compactMetrics =
                listOfNotNull(
                    selectedSession?.pathMode?.let { SummaryMetric(label = "Path", value = it) },
                    latestSnapshotModel?.transport?.let { SummaryMetric(label = "Transport", value = it) },
                    latestContextModel?.service?.activeMode?.let { SummaryMetric(label = "Mode", value = it) },
                    latestContextModel?.device?.appVersionName?.let { SummaryMetric(label = "App", value = it) },
                    latestTelemetry?.txBytes?.let { SummaryMetric(label = "TX", value = it.toString()) },
                    latestTelemetry?.rxBytes?.let { SummaryMetric(label = "RX", value = it.toString()) },
                ),
        )
    }

    private suspend fun resolveSelectedSession(
        requestedSessionId: String?,
        scanRecordStore: DiagnosticsScanRecordStore,
    ): ScanSessionEntity? =
        if (requestedSessionId != null) {
            scanRecordStore.getScanSession(requestedSessionId)
        } else {
            scanRecordStore.observeRecentScanSessions(limit = 1).first().firstOrNull()
        }

    private suspend fun loadLatestSnapshotModel(
        selectedSession: ScanSessionEntity?,
        artifactReadStore: DiagnosticsArtifactReadStore,
        artifactQueryStore: DiagnosticsArtifactQueryStore,
        json: Json,
    ): NetworkSnapshotModel? {
        val latestSnapshot =
            if (selectedSession != null) {
                artifactQueryStore
                    .getSnapshotsForSession(selectedSession.id, limit = SessionArtifactLimit)
                    .firstOrNull()
            } else {
                artifactReadStore.observeSnapshots(limit = 1).first().firstOrNull()
            }
        return latestSnapshot
            ?.payloadJson
            ?.let { payload ->
                runCatching { json.decodeFromString(NetworkSnapshotModel.serializer(), payload) }.getOrNull()
            }
    }

    private suspend fun loadLatestContextModel(
        selectedSession: ScanSessionEntity?,
        artifactReadStore: DiagnosticsArtifactReadStore,
        artifactQueryStore: DiagnosticsArtifactQueryStore,
        json: Json,
    ): DiagnosticContextModel? {
        val latestContext =
            if (selectedSession != null) {
                artifactQueryStore.getContextsForSession(selectedSession.id, limit = SessionArtifactLimit).firstOrNull()
            } else {
                artifactReadStore.observeContexts(limit = 1).first().firstOrNull()
            }
        return latestContext
            ?.payloadJson
            ?.let { payload ->
                runCatching { json.decodeFromString(DiagnosticContextModel.serializer(), payload) }.getOrNull()
            }
    }

    private suspend fun loadLatestTelemetry(
        selectedSession: ScanSessionEntity?,
        artifactReadStore: DiagnosticsArtifactReadStore,
    ) = if (selectedSession != null) {
        artifactReadStore.observeTelemetry(limit = SessionArtifactLimit).first().firstOrNull {
            it.sessionId == selectedSession.id
        }
    } else {
        artifactReadStore.observeTelemetry(limit = 1).first().firstOrNull()
    }

    private suspend fun loadLatestWarnings(
        selectedSession: ScanSessionEntity?,
        artifactReadStore: DiagnosticsArtifactReadStore,
        artifactQueryStore: DiagnosticsArtifactQueryStore,
    ) = if (selectedSession != null) {
        artifactQueryStore.getWarningNativeEventsForSession(selectedSession.id, limit = WarningLimit)
    } else {
        artifactReadStore.observeWarningNativeEvents(limit = WarningLimit).first()
    }

    private fun missingSessionSummary(requestedSessionId: String): ShareSummary =
        ShareSummary(
            title = "RIPDPI diagnostics ${requestedSessionId.take(SessionIdPrefixLength)}",
            body =
                listOf(
                    "RIPDPI diagnostics summary",
                    "session=$requestedSessionId",
                    "status=session_unavailable",
                ).joinToString(separator = "\n"),
            compactMetrics = emptyList(),
        )
}
