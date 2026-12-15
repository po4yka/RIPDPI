package com.poyka.ripdpi.diagnostics.finalization

import co.touchlab.kermit.Logger
import com.poyka.ripdpi.data.ServiceStateStore
import com.poyka.ripdpi.data.diagnostics.schema.scan.ProbeResultEntity
import com.poyka.ripdpi.data.diagnostics.schema.scan.ScanSessionEntity
import com.poyka.ripdpi.data.diagnostics.schema.telemetry.NativeSessionEventEntity
import com.poyka.ripdpi.data.diagnostics.store.DiagnosticsArtifactWriteStore
import com.poyka.ripdpi.data.diagnostics.store.DiagnosticsScanRecordStore
import com.poyka.ripdpi.data.status.RawPathExecutionOutcome
import com.poyka.ripdpi.data.status.RawPathExecutionResult
import com.poyka.ripdpi.diagnostics.contract.engine.EngineScanReportWire
import com.poyka.ripdpi.diagnostics.contract.engine.ScanReportDisposition
import com.poyka.ripdpi.diagnostics.evidence.DiagnosticsOutcomeTaxonomy
import com.poyka.ripdpi.diagnostics.model.NativeSessionEvent
import com.poyka.ripdpi.diagnostics.model.ProbeDetail
import com.poyka.ripdpi.diagnostics.model.ProbeResult
import com.poyka.ripdpi.diagnostics.model.ScanPathMode
import com.poyka.ripdpi.diagnostics.model.deriveProbeRetryCount
import com.poyka.ripdpi.diagnostics.model.scan.BackgroundAutomaticProbeCanceledToStartManualDiagnosticsSummary
import com.poyka.ripdpi.diagnostics.model.scan.hasAuthoritativeManualConflictCancellation
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json
import java.util.UUID

private const val MaxInlineReportJsonBytes = 1_500_000

internal object DiagnosticsReportPersister {
    suspend fun persistScanReport(
        report: EngineScanReportWire,
        scanRecordStore: DiagnosticsScanRecordStore,
        artifactWriteStore: DiagnosticsArtifactWriteStore,
        serviceStateStore: ServiceStateStore,
        json: Json,
        deferTerminal: Boolean,
    ) {
        val normalizedReport =
            report.copy(
                results = report.results.map { result -> result.withDerivedProbeRetryCount() },
            )
        val existing = scanRecordStore.getScanSession(report.sessionId)
        val manualConflictCancellation = existing?.takeIf { it.hasAuthoritativeManualConflictCancellation() }
        val safeReportJson = inlineJson(normalizedReport, json)
        val resultEntities = normalizedReport.probeEntities(json)
        scanRecordStore.persistCompletedScan(
            ScanSessionEntity(
                id = normalizedReport.sessionId,
                profileId = normalizedReport.profileId,
                approachProfileId = existing?.approachProfileId,
                approachProfileName = existing?.approachProfileName,
                strategyId = existing?.strategyId,
                strategyLabel = existing?.strategyLabel,
                strategyJson = existing?.strategyJson,
                pathMode = normalizedReport.pathMode.name,
                serviceMode =
                    if (deferTerminal && normalizedReport.pathMode == ScanPathMode.RAW_PATH) {
                        existing?.serviceMode
                    } else {
                        serviceStateStore.status.value.second.name
                    },
                status = manualConflictCancellation?.status ?: if (deferTerminal) "running" else "completed",
                summary = manualConflictCancellation?.summary ?: normalizedReport.summary,
                reportJson = safeReportJson,
                reportCompletionKind =
                    normalizedReport.completionKind
                        .takeIf { it != com.poyka.ripdpi.diagnostics.contract.engine.ScanCompletionKind.NORMAL }
                        ?.name,
                reportTerminationReason = normalizedReport.terminationReason?.name,
                startedAt = normalizedReport.startedAt,
                finishedAt =
                    manualConflictCancellation?.finishedAt
                        ?: normalizedReport.finishedAt.takeUnless { deferTerminal },
                launchOrigin = existing?.launchOrigin,
                triggerType = existing?.triggerType,
                triggerClassification = existing?.triggerClassification,
                triggerOccurredAt = existing?.triggerOccurredAt,
                triggerPreviousFingerprintHash = existing?.triggerPreviousFingerprintHash,
                triggerCurrentFingerprintHash = existing?.triggerCurrentFingerprintHash,
                networkScopeKey = existing?.networkScopeKey,
                networkTransport = existing?.networkTransport,
                matrixTargetSetRevision = existing?.matrixTargetSetRevision,
                matrixProbeRevision = existing?.matrixProbeRevision,
                matrixConfigRevision = existing?.matrixConfigRevision,
            ),
            resultEntities,
        )
        bridgeEventsToHistory(normalizedReport, artifactWriteStore)
    }

    private fun inlineJson(
        normalizedReport: EngineScanReportWire,
        json: Json,
    ): String? {
        val encodedReport = json.encodeToString(EngineScanReportWire.serializer(), normalizedReport)
        val encodedReportBytes = encodedReport.toByteArray(Charsets.UTF_8).size
        return if (encodedReportBytes <= MaxInlineReportJsonBytes) {
            encodedReport
        } else {
            Logger.withTag("DiagnosticsReportPersister").w {
                "dropping oversized reportJson session=${normalizedReport.sessionId} bytes=$encodedReportBytes"
            }
            null
        }
    }

    private fun EngineScanReportWire.probeEntities(json: Json): List<ProbeResultEntity> =
        results.map { result ->
            ProbeResultEntity(
                id = UUID.randomUUID().toString(),
                sessionId = sessionId,
                probeType = result.probeType,
                target = result.target,
                outcome = result.outcome,
                detailJson = json.encodeToString(ListSerializer(ProbeDetail.serializer()), result.details),
                createdAt = finishedAt,
            )
        }

    suspend fun persistPartialReport(
        session: ScanSessionEntity,
        report: EngineScanReportWire?,
        scanRecordStore: DiagnosticsScanRecordStore,
        json: Json,
    ) {
        val inline = report?.let { inlineJson(it, json) }
        val saved = session.copy(reportJson = inline)
        if (report != null && inline == null) {
            scanRecordStore.persistCompletedScan(saved, report.probeEntities(json))
        } else {
            scanRecordStore.upsertScanSession(saved)
        }
    }

    suspend fun buildRawPathTerminalSession(
        sessionId: String,
        report: EngineScanReportWire?,
        result: RawPathExecutionResult,
        scanRecordStore: DiagnosticsScanRecordStore,
        finishedAt: Long,
    ): ScanSessionEntity {
        val existing =
            checkNotNull(scanRecordStore.getScanSession(sessionId)) {
                "Raw-path scan session disappeared before settlement: $sessionId"
            }
        val manualConflictCancellationRequested =
            existing.summary == BackgroundAutomaticProbeCanceledToStartManualDiagnosticsSummary
        val evaluation = result.evaluateForHomeContinuation()
        val usableReport =
            evaluation.disposition == RawPathHomeSettlementDisposition.USABLE &&
                report?.reportDisposition == ScanReportDisposition.TERMINAL
        return existing.copy(
            status = if (!manualConflictCancellationRequested && usableReport) "completed" else "failed",
            summary =
                when {
                    manualConflictCancellationRequested -> {
                        BackgroundAutomaticProbeCanceledToStartManualDiagnosticsSummary
                    }

                    evaluation.disposition == RawPathHomeSettlementDisposition.SUPERSEDED_BY_USER_STOP -> {
                        RawPathSettlementSupersededSummary
                    }

                    result.executionOutcome != RawPathExecutionOutcome.Completed -> {
                        result.executionFailure
                            ?: "$RawPathSettlementInconclusiveSummaryPrefix: ${evaluation.reason}"
                    }

                    !usableReport -> {
                        "$RawPathSettlementInconclusiveSummaryPrefix: ${evaluation.reason}"
                    }

                    else -> {
                        checkNotNull(report).summary
                    }
                },
            finishedAt = report?.finishedAt ?: finishedAt,
        )
    }

    suspend fun persistScanFailure(
        sessionId: String,
        summary: String,
        scanRecordStore: DiagnosticsScanRecordStore,
    ) {
        val existing = scanRecordStore.getScanSession(sessionId) ?: return
        val manualConflictCancellationWasPersisted =
            summary == BackgroundAutomaticProbeCanceledToStartManualDiagnosticsSummary &&
                existing.summary == BackgroundAutomaticProbeCanceledToStartManualDiagnosticsSummary
        if (existing.status != "running" && !manualConflictCancellationWasPersisted) {
            Logger.withTag("DiagnosticsReportPersister").w {
                "ignoring failure after terminal scan persistence session=$sessionId status=${existing.status}"
            }
            return
        }
        scanRecordStore.upsertScanSession(
            existing.copy(
                status = "failed",
                summary = summary,
                finishedAt = System.currentTimeMillis(),
            ),
        )
    }

    suspend fun persistScanCancellationCause(
        sessionId: String,
        summary: String,
        scanRecordStore: DiagnosticsScanRecordStore,
    ) {
        scanRecordStore.updateRunningSummary(sessionId, summary)
    }

    suspend fun persistNativeEvents(
        sessionId: String,
        payload: String?,
        artifactWriteStore: DiagnosticsArtifactWriteStore,
        json: Json,
    ) {
        val events =
            payload
                ?.takeIf { it.isNotBlank() && it != "[]" }
                ?.let { json.decodeFromString(ListSerializer(NativeSessionEvent.serializer()), it) }
                .orEmpty()
        events.forEach { event ->
            artifactWriteStore.insertNativeSessionEvent(
                NativeSessionEventEntity(
                    id = UUID.randomUUID().toString(),
                    sessionId = sessionId,
                    source = event.source,
                    level = event.level,
                    message = event.message,
                    createdAt = event.createdAt,
                    runtimeId = event.runtimeId,
                    mode = event.mode,
                    policySignature = event.policySignature,
                    fingerprintHash = event.fingerprintHash,
                    subsystem = event.subsystem,
                ),
            )
        }
    }

    private suspend fun bridgeEventsToHistory(
        report: EngineScanReportWire,
        artifactWriteStore: DiagnosticsArtifactWriteStore,
    ) {
        val reportResults = report.results.map { it.toProbeResult() }
        report.results.forEach { result ->
            val classification =
                DiagnosticsOutcomeTaxonomy.classifyProbeResult(
                    pathMode = report.pathMode,
                    result = result.toProbeResult(),
                    reportResults = reportResults,
                )
            artifactWriteStore.insertNativeSessionEvent(
                NativeSessionEventEntity(
                    id = UUID.randomUUID().toString(),
                    sessionId = report.sessionId,
                    source = result.probeType,
                    level = classification.eventLevel,
                    message = "${result.target}: ${result.outcome}",
                    createdAt = report.finishedAt,
                    subsystem = "diagnostics",
                ),
            )
        }
    }

    private fun EngineScanReportWire.withDerivedProbeRetryCount(): EngineScanReportWire =
        copy(
            results =
                results.map { result ->
                    result.withDerivedProbeRetryCount()
                },
        )

    private fun com.poyka.ripdpi.diagnostics.contract.engine.EngineProbeResultWire.withDerivedProbeRetryCount():
        com.poyka.ripdpi.diagnostics.contract.engine.EngineProbeResultWire {
        val retryCount = deriveProbeRetryCount(details)
        return copy(probeRetryCount = probeRetryCount ?: retryCount)
    }

    private fun com.poyka.ripdpi.diagnostics.contract.engine.EngineProbeResultWire.toProbeResult(): ProbeResult =
        ProbeResult(
            probeType = probeType,
            target = target,
            outcome = outcome,
            details = details,
            probeRetryCount = probeRetryCount,
        )
}
