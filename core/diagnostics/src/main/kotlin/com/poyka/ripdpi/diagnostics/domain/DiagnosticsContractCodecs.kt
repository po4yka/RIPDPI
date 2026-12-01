package com.poyka.ripdpi.diagnostics.domain

import com.poyka.ripdpi.diagnostics.contract.engine.DiagnosticsEngineSchemaVersion
import com.poyka.ripdpi.diagnostics.contract.engine.EngineProbeResultWire
import com.poyka.ripdpi.diagnostics.contract.engine.EngineProbeTaskFamily
import com.poyka.ripdpi.diagnostics.contract.engine.EngineProbeTaskWire
import com.poyka.ripdpi.diagnostics.contract.engine.EngineProgressWire
import com.poyka.ripdpi.diagnostics.contract.engine.EngineScanReportWire
import com.poyka.ripdpi.diagnostics.contract.engine.EngineScanRequestWire
import com.poyka.ripdpi.diagnostics.contract.profile.ProbePersistencePolicyWire
import com.poyka.ripdpi.diagnostics.contract.profile.ProfileExecutionPolicyWire
import com.poyka.ripdpi.diagnostics.contract.profile.ProfileSpecWire
import com.poyka.ripdpi.diagnostics.domain.DiagnosticsIntent
import com.poyka.ripdpi.diagnostics.domain.ProbeFamily
import com.poyka.ripdpi.diagnostics.domain.ProbeTask
import com.poyka.ripdpi.diagnostics.domain.ScanPlan
import com.poyka.ripdpi.diagnostics.model.DiagnosticsExecutionPolicyProjection
import com.poyka.ripdpi.diagnostics.model.DiagnosticsProfileProjection
import com.poyka.ripdpi.diagnostics.model.DiagnosticsSessionProjection
import com.poyka.ripdpi.diagnostics.model.ProbePersistencePolicy
import com.poyka.ripdpi.diagnostics.model.ProbeResult
import com.poyka.ripdpi.diagnostics.model.ScanCompletionKind
import com.poyka.ripdpi.diagnostics.model.ScanPathMode
import com.poyka.ripdpi.diagnostics.model.ScanProgress
import com.poyka.ripdpi.diagnostics.model.ScanReport
import com.poyka.ripdpi.diagnostics.model.ScanTerminationReason
import com.poyka.ripdpi.diagnostics.model.probe.validatedTransferProgress
import kotlinx.serialization.json.Json
import com.poyka.ripdpi.diagnostics.contract.engine.ScanReportDisposition as EngineScanReportDisposition

internal fun Json.decodeProfileSpecWire(payload: String): ProfileSpecWire =
    decodeFromString(ProfileSpecWire.serializer(), payload).backfillLegacyProbePersistencePolicy()

internal fun Json.decodeEngineScanReportWire(payload: String): EngineScanReportWire =
    decodeFromString(EngineScanReportWire.serializer(), payload).also(::validateDiagnosticsSchemaVersion)

internal fun Json.decodeStoredEngineScanReportWire(payload: String): EngineScanReportWire =
    decodeFromString(EngineScanReportWire.serializer(), payload).also { report ->
        require(report.schemaVersion in StoredDiagnosticsReportSchemaVersions) {
            "Unsupported stored diagnostics report schema version: ${report.schemaVersion}"
        }
    }

internal fun Json.decodeEngineScanReportDisposition(payload: String): EngineScanReportDisposition =
    decodeEngineScanReportWire(payload).reportDisposition

internal fun Json.decodeEngineProgressWire(payload: String): EngineProgressWire =
    decodeFromString(EngineProgressWire.serializer(), payload).also(::validateDiagnosticsSchemaVersion)

private fun validateDiagnosticsSchemaVersion(report: EngineScanReportWire) {
    require(report.schemaVersion == DiagnosticsEngineSchemaVersion) {
        "Unsupported diagnostics report schema version: ${report.schemaVersion}"
    }
}

private fun validateDiagnosticsSchemaVersion(progress: EngineProgressWire) {
    require(progress.schemaVersion == DiagnosticsEngineSchemaVersion) {
        "Unsupported diagnostics progress schema version: ${progress.schemaVersion}"
    }
}

private val StoredDiagnosticsReportSchemaVersions = setOf(8, 10, DiagnosticsEngineSchemaVersion)

internal fun ProfileSpecWire.normalizedExecutionPolicy(): ProfileExecutionPolicyWire =
    requireNotNull(executionPolicy) {
        "Diagnostics profile '$profileId' is missing executionPolicy"
    }.also { policy ->
        requireNotNull(policy.probePersistencePolicy) {
            "Diagnostics profile '$profileId' is missing executionPolicy.probePersistencePolicy"
        }
    }

internal fun ProbePersistencePolicyWire.toDomainPolicy(): ProbePersistencePolicy =
    when (this) {
        ProbePersistencePolicyWire.MANUAL_ONLY -> ProbePersistencePolicy.MANUAL_ONLY
        ProbePersistencePolicyWire.BACKGROUND_ONLY -> ProbePersistencePolicy.BACKGROUND_ONLY
        ProbePersistencePolicyWire.ALWAYS -> ProbePersistencePolicy.ALWAYS
    }

internal fun ProfileExecutionPolicyWire.normalizedProbePersistencePolicy(): ProbePersistencePolicyWire =
    requireNotNull(probePersistencePolicy) {
        "Probe persistence policy must be normalized before use"
    }

private fun ProfileSpecWire.backfillLegacyProbePersistencePolicy(): ProfileSpecWire {
    val policy = executionPolicy ?: return this
    return if (policy.probePersistencePolicy != null) {
        this
    } else {
        copy(
            executionPolicy =
                policy.copy(
                    probePersistencePolicy = policy.legacyProbePersistencePolicy(),
                ),
        )
    }
}

private fun ProfileExecutionPolicyWire.legacyProbePersistencePolicy(): ProbePersistencePolicyWire =
    if (allowBackground) {
        ProbePersistencePolicyWire.BACKGROUND_ONLY
    } else {
        ProbePersistencePolicyWire.MANUAL_ONLY
    }

internal fun ProbeTask.toEngineProbeTaskWire(): EngineProbeTaskWire =
    EngineProbeTaskWire(
        family =
            when (family) {
                ProbeFamily.HTTP3 -> EngineProbeTaskFamily.HTTP3
                ProbeFamily.PMTU -> EngineProbeTaskFamily.PMTU
                ProbeFamily.TLS_HOP_COMPARISON -> EngineProbeTaskFamily.TLS_HOP_COMPARISON
                ProbeFamily.QUIC_VERSION_MATRIX -> EngineProbeTaskFamily.QUIC_VERSION_MATRIX
                ProbeFamily.IP_FAMILY -> EngineProbeTaskFamily.IP_FAMILY
                ProbeFamily.SELECTIVE_AVAILABILITY -> EngineProbeTaskFamily.SELECTIVE_AVAILABILITY
                ProbeFamily.DNS -> EngineProbeTaskFamily.DNS
                ProbeFamily.DOH_JSON_SURVEY -> EngineProbeTaskFamily.DOH_JSON_SURVEY
                ProbeFamily.WEB -> EngineProbeTaskFamily.WEB
                ProbeFamily.QUIC -> EngineProbeTaskFamily.QUIC
                ProbeFamily.TCP -> EngineProbeTaskFamily.TCP
                ProbeFamily.SERVICE -> EngineProbeTaskFamily.SERVICE
                ProbeFamily.CIRCUMVENTION -> EngineProbeTaskFamily.CIRCUMVENTION
                ProbeFamily.TELEGRAM -> EngineProbeTaskFamily.TELEGRAM
                ProbeFamily.THROUGHPUT -> EngineProbeTaskFamily.THROUGHPUT
            },
        targetId = targetId,
        label = label,
    )

internal fun DiagnosticsIntent.toProfileProjection(): DiagnosticsProfileProjection =
    DiagnosticsProfileProjection(
        kind = kind,
        family = family,
        intentBucket = intentBucket,
        legalSafety = legalSafety,
        regionTag = regionTag,
        executionPolicy =
            DiagnosticsExecutionPolicyProjection(
                manualOnly = executionPolicy.manualOnly,
                allowBackground = executionPolicy.allowBackground,
                requiresRawPath = executionPolicy.requiresRawPath,
                probePersistencePolicy = executionPolicy.probePersistencePolicy,
            ),
        manualOnly = executionPolicy.manualOnly,
        packRefs = packRefs,
        strategyProbeSuiteId = strategyProbe?.suiteId,
        selectiveMatrix = selectiveMatrix,
        ipFamilyProbe = ipFamilyProbe,
        http3Probe = http3Probe,
        pmtuProbe = pmtuProbe,
        tlsHopComparison = tlsHopComparison,
        quicVersionMatrix = quicVersionMatrix,
    )

internal fun ProfileSpecWire.toProfileProjection(): DiagnosticsProfileProjection =
    run {
        val executionPolicy = normalizedExecutionPolicy()
        DiagnosticsProfileProjection(
            kind = kind,
            family = family,
            intentBucket = intentBucket,
            legalSafety = legalSafety,
            regionTag = regionTag,
            executionPolicy =
                DiagnosticsExecutionPolicyProjection(
                    manualOnly = executionPolicy.manualOnly,
                    allowBackground = executionPolicy.allowBackground,
                    requiresRawPath = executionPolicy.requiresRawPath,
                    probePersistencePolicy = executionPolicy.normalizedProbePersistencePolicy().toDomainPolicy(),
                ),
            manualOnly = executionPolicy.manualOnly,
            packRefs = packRefs,
            strategyProbeSuiteId = strategyProbe?.suiteId,
            selectiveMatrix = selectiveMatrix,
            ipFamilyProbe = ipFamilyProbe,
            http3Probe = http3Probe,
            pmtuProbe = pmtuProbe,
            tlsHopComparison = tlsHopComparison,
            quicVersionMatrix = quicVersionMatrix,
        )
    }

internal fun ScanPlan.toEngineScanRequestWire(): EngineScanRequestWire =
    EngineScanRequestWire(
        profileId = intent.profileId,
        displayName = intent.displayName,
        pathMode = context.pathMode,
        kind = intent.kind,
        family = intent.family,
        regionTag = intent.regionTag,
        packRefs = intent.packRefs,
        proxyHost = proxyHost,
        proxyPort = proxyPort,
        probeTasks = probeTasks.map(ProbeTask::toEngineProbeTaskWire),
        domainTargets = domainTargets,
        dnsTargets = dnsTargets,
        tcpTargets = intent.tcpTargets,
        quicTargets = quicTargets,
        serviceTargets = intent.serviceTargets,
        circumventionTargets = intent.circumventionTargets,
        throughputTargets = throughputTargets,
        whitelistSni = intent.whitelistSni,
        telegramTarget = intent.telegramTarget,
        strategyProbe = intent.strategyProbe,
        confirmGoodDpiEvidence = confirmGoodDpiEvidence,
        networkSnapshot = context.networkSnapshot,
        routeProbe = routeProbe,
        selectiveMatrix = selectiveMatrix,
        ipFamilyProbe = ipFamilyProbe,
        http3Probe = http3Probe,
        pmtuProbe = pmtuProbe,
        tlsHopComparison = tlsHopComparison,
        quicVersionMatrix = quicVersionMatrix,
        nativeLogLevel = diagnosticsNativeLogLevel(context.pathMode),
    )

private fun diagnosticsNativeLogLevel(pathMode: ScanPathMode): String =
    when (pathMode) {
        ScanPathMode.RAW_PATH -> "debug"
        ScanPathMode.IN_PATH -> "info"
    }

internal fun EngineProbeResultWire.toProbeResult(): ProbeResult =
    ProbeResult(
        probeType = probeType,
        target = target,
        outcome = outcome,
        details = details,
        probeRetryCount = probeRetryCount,
    )

internal fun ProbeResult.toEngineProbeResultWire(): EngineProbeResultWire =
    EngineProbeResultWire(
        probeType = probeType,
        target = target,
        outcome = outcome,
        details = details,
        probeRetryCount = probeRetryCount,
    )

internal fun EngineScanReportWire.toSessionProjection(): DiagnosticsSessionProjection =
    DiagnosticsSessionProjection(
        completionKind = completionKind.toDomain(),
        terminationReason = terminationReason?.toDomain(),
        results = results.map(EngineProbeResultWire::toProbeResult),
        resolverRecommendation = resolverRecommendation,
        strategyRecommendation = strategyRecommendation,
        directModeVerdict = directModeVerdict,
        strategyProbeReport = strategyProbeReport,
        confirmGoodDpiVerdict = confirmGoodDpiVerdict,
        observations = observations,
        engineAnalysisVersion = engineAnalysisVersion,
        diagnoses = diagnoses,
        classifierVersion = classifierVersion,
        packVersions = packVersions,
        logHealthSummary = logHealthSummary,
    )

internal fun EngineScanReportWire.toScanReport(): ScanReport =
    ScanReport(
        sessionId = sessionId,
        profileId = profileId,
        pathMode = pathMode,
        startedAt = startedAt,
        finishedAt = finishedAt,
        summary = summary,
        completionKind = completionKind.toDomain(),
        terminationReason = terminationReason?.toDomain(),
        results = results.map(EngineProbeResultWire::toProbeResult),
        resolverRecommendation = resolverRecommendation,
        strategyRecommendation = strategyRecommendation,
        directModeVerdict = directModeVerdict,
        strategyProbeReport = strategyProbeReport,
        confirmGoodDpiVerdict = confirmGoodDpiVerdict,
        observations = observations,
        engineAnalysisVersion = engineAnalysisVersion,
        diagnoses = diagnoses,
        classifierVersion = classifierVersion,
        packVersions = packVersions,
        logHealthSummary = logHealthSummary,
        executionPlan = executionPlan,
        candidateRuntimeCleanup = candidateRuntimeCleanup,
    )

internal fun ScanReport.toEngineScanReportWire(): EngineScanReportWire =
    EngineScanReportWire(
        sessionId = sessionId,
        profileId = profileId,
        pathMode = pathMode,
        startedAt = startedAt,
        finishedAt = finishedAt,
        summary = summary,
        completionKind = completionKind.toWire(),
        terminationReason = terminationReason?.toWire(),
        results = results.map(ProbeResult::toEngineProbeResultWire),
        resolverRecommendation = resolverRecommendation,
        strategyRecommendation = strategyRecommendation,
        directModeVerdict = directModeVerdict,
        strategyProbeReport = strategyProbeReport,
        confirmGoodDpiVerdict = confirmGoodDpiVerdict,
        observations = observations,
        engineAnalysisVersion = engineAnalysisVersion,
        diagnoses = diagnoses,
        classifierVersion = classifierVersion,
        packVersions = packVersions,
        logHealthSummary = logHealthSummary,
        executionPlan = executionPlan,
        candidateRuntimeCleanup = candidateRuntimeCleanup,
    )

private fun com.poyka.ripdpi.diagnostics.contract.engine.ScanCompletionKind.toDomain(): ScanCompletionKind =
    ScanCompletionKind.valueOf(name)

private fun com.poyka.ripdpi.diagnostics.contract.engine.ScanTerminationReason.toDomain(): ScanTerminationReason =
    ScanTerminationReason.valueOf(name)

private fun ScanCompletionKind.toWire(): com.poyka.ripdpi.diagnostics.contract.engine.ScanCompletionKind =
    com.poyka.ripdpi.diagnostics.contract.engine.ScanCompletionKind
        .valueOf(name)

private fun ScanTerminationReason.toWire(): com.poyka.ripdpi.diagnostics.contract.engine.ScanTerminationReason =
    com.poyka.ripdpi.diagnostics.contract.engine.ScanTerminationReason
        .valueOf(name)

internal fun ScanProgress.toEngineProgressWire(): EngineProgressWire =
    EngineProgressWire(
        sessionId = sessionId,
        phase = phase,
        completedSteps = completedSteps,
        totalSteps = totalSteps,
        message = message,
        isFinished = isFinished,
        latestProbeTarget = latestProbeTarget,
        latestProbeOutcome = latestProbeOutcome,
        strategyProbeProgress = strategyProbeProgress,
        transferProgress =
            transferProgress?.validatedTransferProgress()?.takeIf {
                phase == "throughput" && !isFinished
            },
    )

internal fun EngineProgressWire.toScanProgress(): ScanProgress =
    ScanProgress(
        sessionId = sessionId,
        phase = phase,
        completedSteps = completedSteps,
        totalSteps = totalSteps,
        message = message,
        isFinished = isFinished,
        latestProbeTarget = latestProbeTarget,
        latestProbeOutcome = latestProbeOutcome,
        strategyProbeProgress = strategyProbeProgress,
        transferProgress =
            transferProgress?.validatedTransferProgress()?.takeIf {
                phase == "throughput" && !isFinished
            },
    )

internal fun decodeScanReport(
    json: Json,
    payload: String?,
): ScanReport? =
    payload?.takeIf { it.isNotBlank() }?.let {
        runCatching { json.decodeStoredEngineScanReportWire(it).toScanReport() }.getOrNull()
    }
