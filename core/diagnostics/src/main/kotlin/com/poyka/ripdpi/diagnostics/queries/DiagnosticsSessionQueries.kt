package com.poyka.ripdpi.diagnostics.queries

import com.poyka.ripdpi.data.diagnostics.schema.policy.BypassUsageSessionEntity
import com.poyka.ripdpi.data.diagnostics.schema.scan.ScanSessionEntity
import com.poyka.ripdpi.data.diagnostics.store.BypassUsageHistoryStore
import com.poyka.ripdpi.data.diagnostics.store.DiagnosticsArtifactQueryStore
import com.poyka.ripdpi.data.diagnostics.store.DiagnosticsScanRecordStore
import com.poyka.ripdpi.diagnostics.domain.decodeScanReport
import com.poyka.ripdpi.diagnostics.domain.toProbeResult
import com.poyka.ripdpi.diagnostics.evidence.DiagnosticsOutcomeClassification
import com.poyka.ripdpi.diagnostics.evidence.DiagnosticsOutcomeTaxonomy
import com.poyka.ripdpi.diagnostics.model.DiagnosticsOutcomeBucket
import com.poyka.ripdpi.diagnostics.model.ProbeResult
import com.poyka.ripdpi.diagnostics.model.ScanCompletionKind
import com.poyka.ripdpi.diagnostics.model.ScanPathMode
import com.poyka.ripdpi.diagnostics.model.ScanReport
import com.poyka.ripdpi.diagnostics.model.strategy.BypassStrategySignature
import com.poyka.ripdpi.diagnostics.presentation.DiagnosticsBoundaryMapper
import com.poyka.ripdpi.diagnostics.presentation.displaySummary
import com.poyka.ripdpi.diagnostics.strategy.BypassApproachDetail
import com.poyka.ripdpi.diagnostics.strategy.BypassApproachId
import com.poyka.ripdpi.diagnostics.strategy.BypassApproachKind
import com.poyka.ripdpi.diagnostics.strategy.BypassApproachSummary
import com.poyka.ripdpi.diagnostics.strategy.BypassApproachVerificationState
import com.poyka.ripdpi.diagnostics.strategy.BypassOutcomeBreakdown
import com.poyka.ripdpi.diagnostics.strategy.BypassRuntimeHealthSummary
import com.poyka.ripdpi.diagnostics.strategy.CurrentStrategyAssessment
import com.poyka.ripdpi.diagnostics.strategy.CurrentStrategyVerdictEvaluator
import com.poyka.ripdpi.diagnostics.strategy.isConfirmedWorkingStrategyApproach
import com.poyka.ripdpi.diagnostics.strategy.isEvaluatedStrategyApproachEvidence
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json

internal object DiagnosticsSessionQueries {
    private const val ApproachQueryLimit = 200
    private const val RecentSessionsLimit = 6
    private const val FailureNotesLimit = 8
    private const val TopFailureOutcomesLimit = 3
    private const val RecentUsageLimit = 5

    suspend fun loadSessionDetail(
        sessionId: String,
        scanRecordStore: DiagnosticsScanRecordStore,
        artifactReadStore: DiagnosticsArtifactQueryStore,
        mapper: DiagnosticsBoundaryMapper,
    ): DiagnosticSessionDetail =
        withContext(Dispatchers.IO) {
            val session =
                requireNotNull(
                    scanRecordStore.getScanSession(sessionId),
                ) { "Unknown diagnostics session: $sessionId" }
            val results = scanRecordStore.getProbeResults(sessionId)
            val snapshots = artifactReadStore.getSnapshotsForSession(sessionId)
            val latestContext =
                artifactReadStore
                    .getContextsForSession(sessionId)
                    .maxByOrNull { it.capturedAt }
            val events = artifactReadStore.getNativeEventsForSession(sessionId)
            DiagnosticSessionDetail(
                session = mapper.toDiagnosticScanSession(session),
                results = results.map(mapper::toProbeResult),
                snapshots = snapshots.map(mapper::toDiagnosticNetworkSnapshot),
                events = events.map(mapper::toDiagnosticEvent),
                context = latestContext?.let(mapper::toDiagnosticContextSnapshot),
            )
        }

    suspend fun loadApproachDetail(
        kind: BypassApproachKind,
        id: String,
        scanRecordStore: DiagnosticsScanRecordStore,
        bypassUsageHistoryStore: BypassUsageHistoryStore,
        mapper: DiagnosticsBoundaryMapper,
        json: Json,
    ): BypassApproachDetail =
        withContext(Dispatchers.IO) {
            val sessions = scanRecordStore.observeRecentScanSessions(limit = ApproachQueryLimit).first()
            val usageSessions = bypassUsageHistoryStore.observeBypassUsageSessions(limit = ApproachQueryLimit).first()
            val summary =
                buildApproachSummaries(scanSessions = sessions, usageSessions = usageSessions, json = json)
                    .firstOrNull { it.approachId.kind == kind && it.approachId.value == id }
                    ?: throw IllegalArgumentException("Unknown bypass approach: $kind/$id")

            val matchingSessions =
                sessions.filter { session ->
                    when (kind) {
                        BypassApproachKind.Profile -> session.approachProfileId == id || session.profileId == id
                        BypassApproachKind.Strategy -> session.strategyId == id
                    }
                }
            val matchingUsageSessions =
                usageSessions.filter { usage ->
                    when (kind) {
                        BypassApproachKind.Profile -> usage.approachProfileId == id
                        BypassApproachKind.Strategy -> usage.strategyId == id
                    }
                }
            val failureNotes =
                matchingSessions
                    .flatMap { session ->
                        decodeScanReport(json, session.reportJson)
                            ?.results
                            .orEmpty()
                            .filterNot { result ->
                                DiagnosticsOutcomeTaxonomy
                                    .classifyProbeOutcome(
                                        probeType = result.probeType,
                                        pathMode = parsePathModeOrDefault(session.pathMode),
                                        outcome = result.outcome,
                                    ).healthyEnoughForSummary
                            }.map { result -> "${result.probeType}:${result.target}=${result.outcome}" }
                    }.take(FailureNotesLimit)
            val strategySignature =
                when (kind) {
                    BypassApproachKind.Profile -> {
                        matchingSessions
                            .firstNotNullOfOrNull { decodeStrategySignature(json, it.strategyJson) }
                            ?: matchingUsageSessions.firstNotNullOfOrNull {
                                decodeStrategySignature(
                                    json,
                                    it.strategyJson,
                                )
                            }
                    }

                    BypassApproachKind.Strategy -> {
                        matchingSessions
                            .firstNotNullOfOrNull { decodeStrategySignature(json, it.strategyJson) }
                            ?: matchingUsageSessions.firstNotNullOfOrNull {
                                decodeStrategySignature(
                                    json,
                                    it.strategyJson,
                                )
                            }
                    }
                }

            BypassApproachDetail(
                summary = summary,
                strategySignature = strategySignature,
                recentValidatedSessions =
                    matchingSessions
                        .take(RecentSessionsLimit)
                        .map(mapper::toDiagnosticScanSession),
                recentUsageSessions =
                    matchingUsageSessions
                        .take(RecentSessionsLimit)
                        .map(mapper::toDiagnosticConnectionSession),
                commonProbeFailures = summary.topFailureOutcomes,
                recentFailureNotes = failureNotes,
            )
        }

    fun buildApproachSummaries(
        scanSessions: List<ScanSessionEntity>,
        usageSessions: List<BypassUsageSessionEntity>,
        json: Json,
    ): List<BypassApproachSummary> {
        val profileIds =
            (
                scanSessions.mapNotNull {
                    it.approachProfileId ?: it.profileId.takeIf { value ->
                        value.isNotBlank()
                    }
                } +
                    usageSessions.mapNotNull { it.approachProfileId }
            ).distinct()
        val strategyIds =
            (
                scanSessions.mapNotNull { it.strategyId } +
                    usageSessions.map { it.strategyId }
            ).distinct()

        val profileSummaries =
            profileIds.map { profileId ->
                val matchingSessions =
                    scanSessions.filter { session ->
                        session.approachProfileId == profileId || session.profileId == profileId
                    }
                val matchingUsage = usageSessions.filter { it.approachProfileId == profileId }
                aggregateApproachSummary(
                    kind = BypassApproachKind.Profile,
                    id = profileId,
                    displayName =
                        matchingSessions.firstNotNullOfOrNull { it.approachProfileName }
                            ?: matchingUsage.firstNotNullOfOrNull { it.approachProfileName }
                            ?: profileId,
                    secondaryLabel = "Profile",
                    matchingSessions = matchingSessions,
                    matchingUsage = matchingUsage,
                    json = json,
                )
            }

        val strategySummaries =
            strategyIds.map { strategyId ->
                val matchingSessions = scanSessions.filter { it.strategyId == strategyId }
                val matchingUsage = usageSessions.filter { it.strategyId == strategyId }
                aggregateApproachSummary(
                    kind = BypassApproachKind.Strategy,
                    id = strategyId,
                    displayName =
                        matchingSessions.firstNotNullOfOrNull { it.strategyLabel }
                            ?: matchingUsage.firstOrNull()?.strategyLabel
                            ?: strategyId,
                    secondaryLabel = "Strategy",
                    matchingSessions = matchingSessions,
                    matchingUsage = matchingUsage,
                    json = json,
                )
            }

        return (profileSummaries + strategySummaries)
            .sortedWith(
                compareByDescending<BypassApproachSummary> { it.validatedSuccessRate ?: -1f }
                    .thenByDescending { it.validatedScanCount }
                    .thenByDescending { it.usageCount }
                    .thenByDescending { it.lastUsedAt ?: 0L },
            )
    }

    private fun decodeStrategySignature(
        json: Json,
        payload: String?,
    ): BypassStrategySignature? =
        payload?.takeIf { it.isNotBlank() }?.let {
            runCatching { json.decodeFromString(BypassStrategySignature.serializer(), it) }.getOrNull()
        }

    private fun aggregateApproachSummary(
        kind: BypassApproachKind,
        id: String,
        displayName: String,
        secondaryLabel: String,
        matchingSessions: List<ScanSessionEntity>,
        matchingUsage: List<BypassUsageSessionEntity>,
        json: Json,
    ): BypassApproachSummary {
        val decodedReports =
            matchingSessions
                .filter { it.status == "completed" && it.finishedAt != null }
                .mapNotNull { session -> decodeScanReport(json, session.reportJson)?.let { session to it } }
        val strategyAssessments =
            buildStrategyAssessments(kind, id, decodedReports) { session ->
                decodeStrategySignature(json, session.strategyJson)
            }
        val validatedReports =
            if (kind == BypassApproachKind.Strategy) {
                strategyAssessments
                    .filter { (_, _, assessment) ->
                        assessment.isEvaluatedStrategyApproachEvidence()
                    }.map { (session, report, _) -> session to report }
            } else {
                decodedReports.filter { (_, report) -> report.isValidatedApproachEvidence() }
            }
        val allResults = if (kind == BypassApproachKind.Profile) classifyAllResults(validatedReports) else emptyList()
        val successfulReports =
            if (kind == BypassApproachKind.Strategy) {
                strategyAssessments.count { (_, _, assessment) ->
                    assessment.isConfirmedWorkingStrategyApproach()
                }
            } else {
                countSuccessfulReports(validatedReports)
            }
        val recentUsage = matchingUsage.sortedByDescending { it.startedAt }.take(RecentUsageLimit)
        val latestValidated = validatedReports.maxByOrNull { it.first.startedAt }
        return BypassApproachSummary(
            approachId = BypassApproachId(kind = kind, value = id),
            displayName = displayName,
            secondaryLabel = secondaryLabel,
            verificationState =
                verificationStateFor(
                    reportCount = validatedReports.size,
                    successCount = successfulReports,
                    incompleteReportCount = decodedReports.size - validatedReports.size,
                ),
            validatedScanCount = validatedReports.size,
            validatedSuccessCount = successfulReports,
            validatedSuccessRate =
                validatedReports.size
                    .takeIf { it > 0 }
                    ?.let { successfulReports.toFloat() / it.toFloat() },
            lastValidatedResult =
                if (kind == BypassApproachKind.Strategy) {
                    null
                } else {
                    latestValidated?.let { (session, report) -> session.displaySummary(report) }
                },
            usageCount = matchingUsage.size,
            totalRuntimeDurationMs =
                matchingUsage.sumOf {
                    (it.finishedAt ?: System.currentTimeMillis()) - it.startedAt
                },
            recentRuntimeHealth =
                BypassRuntimeHealthSummary(
                    totalErrors = recentUsage.sumOf { it.totalErrors },
                    routeChanges = recentUsage.sumOf { it.routeChanges },
                    restartCount = recentUsage.maxOfOrNull { it.restartCount } ?: 0,
                    lastEndedReason = recentUsage.firstOrNull { !it.endedReason.isNullOrBlank() }?.endedReason,
                ),
            lastUsedAt = matchingUsage.maxOfOrNull { it.finishedAt ?: it.startedAt },
            topFailureOutcomes = buildTopFailureOutcomes(allResults),
            outcomeBreakdown = buildOutcomeBreakdown(allResults),
            currentStrategyAssessment =
                strategyAssessments.maxByOrNull { (session, _, _) -> session.startedAt }?.third,
        )
    }

    private fun classifyAllResults(
        validatedReports: List<Pair<ScanSessionEntity, ScanReport>>,
    ): List<ClassifiedReportResult> =
        validatedReports.flatMap { (_, report) ->
            report.results.map { result ->
                ClassifiedReportResult(
                    result = result,
                    classification =
                        DiagnosticsOutcomeTaxonomy.classifyProbeOutcome(
                            probeType = result.probeType,
                            pathMode = report.pathMode,
                            outcome = result.outcome,
                        ),
                )
            }
        }

    private fun countSuccessfulReports(validatedReports: List<Pair<ScanSessionEntity, ScanReport>>): Int =
        validatedReports.count { (_, report) ->
            report.results.isNotEmpty() &&
                report.results.all { result ->
                    DiagnosticsOutcomeTaxonomy
                        .classifyProbeOutcome(
                            probeType = result.probeType,
                            pathMode = report.pathMode,
                            outcome = result.outcome,
                        ).healthyEnoughForSummary
                }
        }

    private fun buildTopFailureOutcomes(allResults: List<ClassifiedReportResult>): List<String> =
        allResults
            .filterNot { it.classification.healthyEnoughForSummary }
            .groupingBy { it.result.outcome }
            .eachCount()
            .entries
            .sortedByDescending { it.value }
            .map { "${it.key} (${it.value})" }
            .take(TopFailureOutcomesLimit)

    private fun buildOutcomeBreakdown(allResults: List<ClassifiedReportResult>): List<BypassOutcomeBreakdown> =
        allResults
            .groupBy { it.result.probeType }
            .map { (probeType, results) ->
                val unhealthy = results.filterNot { it.classification.healthyEnoughForSummary }
                BypassOutcomeBreakdown(
                    probeType = probeType,
                    successCount = results.count { it.classification.bucket == DiagnosticsOutcomeBucket.Healthy },
                    warningCount = results.count { it.classification.bucket == DiagnosticsOutcomeBucket.Attention },
                    failureCount =
                        results.count {
                            it.classification.bucket == DiagnosticsOutcomeBucket.Failed ||
                                it.classification.bucket == DiagnosticsOutcomeBucket.Inconclusive
                        },
                    dominantFailureOutcome =
                        unhealthy
                            .groupingBy { it.result.outcome }
                            .eachCount()
                            .maxByOrNull { it.value }
                            ?.key,
                )
            }.sortedBy { it.probeType }
}

private fun buildStrategyAssessments(
    kind: BypassApproachKind,
    expectedStrategyId: String,
    decodedReports: List<Pair<ScanSessionEntity, ScanReport>>,
    signatureFor: (ScanSessionEntity) -> BypassStrategySignature?,
): List<Triple<ScanSessionEntity, ScanReport, CurrentStrategyAssessment>> =
    if (kind == BypassApproachKind.Strategy) {
        decodedReports.map { (session, report) ->
            Triple(
                session,
                report,
                CurrentStrategyVerdictEvaluator.evaluate(
                    report = report,
                    sessionStrategyId = session.strategyId,
                    expectedStrategyId = expectedStrategyId,
                    expectedStrategySignature = signatureFor(session),
                ),
            )
        }
    } else {
        emptyList()
    }

private data class ClassifiedReportResult(
    val result: ProbeResult,
    val classification: DiagnosticsOutcomeClassification,
)

private fun parsePathModeOrDefault(value: String): ScanPathMode =
    runCatching { ScanPathMode.valueOf(value) }.getOrDefault(ScanPathMode.RAW_PATH)

private fun verificationStateFor(
    reportCount: Int,
    successCount: Int,
    incompleteReportCount: Int,
): BypassApproachVerificationState =
    when {
        reportCount == 0 && incompleteReportCount > 0 -> BypassApproachVerificationState.INCOMPLETE_EVIDENCE
        reportCount == 0 -> BypassApproachVerificationState.NOT_EVALUATED
        successCount == 0 -> BypassApproachVerificationState.EVALUATED_NO_SUCCESS
        successCount < reportCount -> BypassApproachVerificationState.EVALUATED_PARTIAL_SUCCESS
        else -> BypassApproachVerificationState.CONFIRMED_WORKING
    }

private fun ScanReport.isValidatedApproachEvidence(): Boolean =
    completionKind == ScanCompletionKind.NORMAL &&
        terminationReason == null &&
        results.isNotEmpty() &&
        executionPlan?.stageExecutions?.any { stage -> stage.executedSteps > 0 } != false
