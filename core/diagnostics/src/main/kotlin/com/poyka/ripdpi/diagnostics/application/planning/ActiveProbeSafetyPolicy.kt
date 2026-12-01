package com.poyka.ripdpi.diagnostics.application.planning

import com.poyka.ripdpi.diagnostics.domain.DiagnosticsIntent
import com.poyka.ripdpi.diagnostics.domain.DiagnosticsScanOrigin
import com.poyka.ripdpi.diagnostics.evidence.transfer.EchTransferComparisonProfileId
import com.poyka.ripdpi.diagnostics.evidence.transfer.Http3TransferComparisonProfileId
import com.poyka.ripdpi.diagnostics.evidence.transfer.TransferVolumeComparisonProfileId
import com.poyka.ripdpi.diagnostics.evidence.transfer.VerifiedDownloadProfileId
import com.poyka.ripdpi.diagnostics.evidence.transfer.VerifiedUploadProfileId
import com.poyka.ripdpi.diagnostics.evidence.transfer.isValidTransferVolumeComparison
import com.poyka.ripdpi.diagnostics.evidence.transfer.isValidVerifiedDownload
import com.poyka.ripdpi.diagnostics.evidence.transfer.isValidVerifiedEchComparison
import com.poyka.ripdpi.diagnostics.evidence.transfer.isValidVerifiedHttp3Comparison
import com.poyka.ripdpi.diagnostics.evidence.transfer.isValidVerifiedUpload
import com.poyka.ripdpi.diagnostics.model.DomainTarget
import com.poyka.ripdpi.diagnostics.model.QuicTarget
import com.poyka.ripdpi.diagnostics.model.ScanKind
import com.poyka.ripdpi.diagnostics.model.ScanPathMode
import com.poyka.ripdpi.diagnostics.model.StrategyFailureHandoverClassification
import com.poyka.ripdpi.diagnostics.model.StrategyProbeSuiteQuickV1

private const val MillisPerSecond = 1_000L
private const val SecondsPerMinute = 60L
private const val MinutesPerHour = 60L
private const val DefaultAutomaticHandoverProbeDelaySeconds = 15L
private const val DefaultAutomaticHandoverProbeCooldownHours = 24L
private const val DefaultAutomaticStrategyFailureProbeCooldownHours = 4L
private const val DefaultStageRetryDelayMs = 2_000L
private const val DefaultStageRetryBudget = 1
private const val DefaultQuickScanMaxCandidates = 5
private const val DefaultAutomaticStrategyMaxCandidates = 5
private const val DefaultAutomaticAuditDomainTargets = 3
private const val DefaultAutomaticAuditQuicTargets = 2
private const val DefaultManualStrategyDomainTargets = 12
private const val DefaultManualStrategyQuicTargets = 8

data class ActiveProbeSafetyPolicy(
    val automaticHandoverProbeDelayMs: Long = DefaultAutomaticHandoverProbeDelaySeconds * MillisPerSecond,
    val automaticHandoverProbeCooldownMs: Long =
        DefaultAutomaticHandoverProbeCooldownHours * MinutesPerHour * SecondsPerMinute * MillisPerSecond,
    val automaticStrategyFailureProbeCooldownMs: Long =
        DefaultAutomaticStrategyFailureProbeCooldownHours * MinutesPerHour * SecondsPerMinute * MillisPerSecond,
    val stageRetryDelayMs: Long = DefaultStageRetryDelayMs,
    val stageRetryBudget: Int = DefaultStageRetryBudget,
    val quickScanMaxCandidates: Int = DefaultQuickScanMaxCandidates,
    val automaticStrategyMaxCandidates: Int = DefaultAutomaticStrategyMaxCandidates,
    val automaticAuditDomainTargets: Int = DefaultAutomaticAuditDomainTargets,
    val automaticAuditQuicTargets: Int = DefaultAutomaticAuditQuicTargets,
    val manualStrategyDomainTargets: Int = DefaultManualStrategyDomainTargets,
    val manualStrategyQuicTargets: Int = DefaultManualStrategyQuicTargets,
) {
    init {
        require(automaticHandoverProbeDelayMs >= 0L)
        require(automaticHandoverProbeCooldownMs >= 0L)
        require(automaticStrategyFailureProbeCooldownMs >= 0L)
        require(stageRetryDelayMs >= 0L)
        require(stageRetryBudget >= 0)
        require(quickScanMaxCandidates > 0)
        require(automaticStrategyMaxCandidates > 0)
        require(automaticAuditDomainTargets > 0)
        require(automaticAuditQuicTargets > 0)
        require(manualStrategyDomainTargets >= automaticAuditDomainTargets)
        require(manualStrategyQuicTargets >= automaticAuditQuicTargets)
    }

    internal fun cooldownMsForHandoverClassification(classification: String): Long =
        if (classification == StrategyFailureHandoverClassification) {
            automaticStrategyFailureProbeCooldownMs
        } else {
            automaticHandoverProbeCooldownMs
        }

    internal fun enforceTargetBudget(
        intent: DiagnosticsIntent,
        scanOrigin: DiagnosticsScanOrigin,
        isManual: Boolean,
    ): DiagnosticsIntent {
        intent.http3Probe?.let { config ->
            require(isManual && scanOrigin == DiagnosticsScanOrigin.USER_INITIATED)
            require(intent.requestedPathMode == ScanPathMode.RAW_PATH)
            config.validate()
        }
        intent.tlsHopComparison?.let { config ->
            require(isManual && scanOrigin == DiagnosticsScanOrigin.USER_INITIATED)
            require(intent.requestedPathMode == ScanPathMode.RAW_PATH)
            config.validate()
        }
        intent.quicVersionMatrix?.let { config ->
            require(isManual && scanOrigin == DiagnosticsScanOrigin.USER_INITIATED)
            require(intent.requestedPathMode == ScanPathMode.RAW_PATH)
            config.validate()
        }
        intent.pmtuProbe?.let { config ->
            require(isManual && scanOrigin == DiagnosticsScanOrigin.USER_INITIATED)
            require(intent.requestedPathMode == ScanPathMode.RAW_PATH)
            config.validate()
        }
        intent.ipFamilyProbe?.let { config ->
            require(isManual && scanOrigin == DiagnosticsScanOrigin.USER_INITIATED)
            require(intent.requestedPathMode == ScanPathMode.RAW_PATH)
            config.validate()
        }
        intent.selectiveMatrix?.let { matrix ->
            require(isManual && scanOrigin == DiagnosticsScanOrigin.USER_INITIATED) {
                "Selective availability measurements require a manual scan"
            }
            matrix.validate()
        }
        validateVerifiedTransferAdmission(intent, scanOrigin, isManual)
        if (intent.strategyProbe == null) return intent
        val limits = targetLimits(scanOrigin, isManual)
        val distinctDomains = intent.domainTargets.distinctBy(DomainTarget::host)
        val cappedDomains = distinctDomains.take(limits.domainTargets)
        val control = distinctDomains.firstOrNull(DomainTarget::isControl)
        val isBackgroundQuickProbe =
            scanOrigin == DiagnosticsScanOrigin.AUTOMATIC_BACKGROUND &&
                intent.strategyProbe.suiteId == StrategyProbeSuiteQuickV1
        val domainTargets =
            if (isBackgroundQuickProbe &&
                control != null &&
                cappedDomains.none(DomainTarget::isControl)
            ) {
                cappedDomains.dropLast(1) + control
            } else {
                cappedDomains
            }
        val quicTargets = intent.quicTargets.distinctBy(QuicTarget::host).take(limits.quicTargets)
        return intent.copy(
            domainTargets = domainTargets,
            quicTargets = quicTargets,
            strategyProbe =
                intent.strategyProbe.copy(
                    targetSelection =
                        intent.strategyProbe.targetSelection?.copy(
                            domainHosts = domainTargets.map(DomainTarget::host),
                            quicHosts = quicTargets.map(QuicTarget::host),
                        ),
                ),
        )
    }

    internal fun enforceMaxCandidates(
        scanOrigin: DiagnosticsScanOrigin,
        requestedMaxCandidates: Int?,
    ): Int? {
        val budget =
            when {
                scanOrigin == DiagnosticsScanOrigin.AUTOMATIC_BACKGROUND -> automaticStrategyMaxCandidates
                scanOrigin == DiagnosticsScanOrigin.DNS_CORRECTED_REPROBE -> automaticStrategyMaxCandidates
                else -> null
            }
        return when {
            budget == null -> requestedMaxCandidates
            requestedMaxCandidates == null -> budget
            else -> requestedMaxCandidates.coerceAtMost(budget)
        }
    }

    internal fun validAutomaticAuditCohorts(intent: DiagnosticsIntent) =
        intent.strategyProbeTargetCohorts.filter { cohort ->
            cohort.domainTargets.size == automaticAuditDomainTargets &&
                cohort.quicTargets.size == automaticAuditQuicTargets
        }

    private fun targetLimits(
        scanOrigin: DiagnosticsScanOrigin,
        isManual: Boolean,
    ): ActiveProbeTargetLimits =
        when {
            scanOrigin == DiagnosticsScanOrigin.AUTOMATIC_BACKGROUND -> {
                ActiveProbeTargetLimits(automaticAuditDomainTargets, automaticAuditQuicTargets)
            }

            scanOrigin == DiagnosticsScanOrigin.DNS_CORRECTED_REPROBE -> {
                ActiveProbeTargetLimits(automaticAuditDomainTargets, automaticAuditQuicTargets)
            }

            isManual -> {
                ActiveProbeTargetLimits(manualStrategyDomainTargets, manualStrategyQuicTargets)
            }

            else -> {
                ActiveProbeTargetLimits(automaticAuditDomainTargets, automaticAuditQuicTargets)
            }
        }

    private data class ActiveProbeTargetLimits(
        val domainTargets: Int,
        val quicTargets: Int,
    )
}

private fun validateVerifiedTransferAdmission(
    intent: DiagnosticsIntent,
    scanOrigin: DiagnosticsScanOrigin,
    isManual: Boolean,
) {
    val target = intent.throughputTargets.singleOrNull()
    val validTarget =
        when (intent.profileId) {
            VerifiedDownloadProfileId -> {
                target?.isValidVerifiedDownload() == true
            }

            VerifiedUploadProfileId -> {
                target?.isValidVerifiedUpload() == true
            }

            EchTransferComparisonProfileId -> {
                target?.isValidVerifiedEchComparison() == true
            }

            Http3TransferComparisonProfileId, TransferVolumeComparisonProfileId -> {
                intent.hasValidRawTransferComparison()
            }

            else -> {
                require(intent.throughputTargets.none { it.verification != null || it.uploadBodyBytes != null })
                return
            }
        }
    require(validTarget && intent.kind == ScanKind.CONNECTIVITY)
    require(isManual && scanOrigin == DiagnosticsScanOrigin.USER_INITIATED)
}

private fun DiagnosticsIntent.hasValidRawTransferComparison(): Boolean {
    if (requestedPathMode != ScanPathMode.RAW_PATH || !hasNoOtherProbes()) return false
    return if (profileId == Http3TransferComparisonProfileId) {
        throughputTargets.singleOrNull()?.isValidVerifiedHttp3Comparison() == true
    } else {
        throughputTargets.isValidTransferVolumeComparison()
    }
}

private fun DiagnosticsIntent.hasNoOtherProbes(): Boolean =
    listOf(
        domainTargets,
        dnsTargets,
        tcpTargets,
        quicTargets,
        serviceTargets,
        circumventionTargets,
    ).all { it.isEmpty() } &&
        routeProbe == null && strategyProbe == null && telegramTarget == null && selectiveMatrix == null &&
        ipFamilyProbe == null && http3Probe == null && pmtuProbe == null &&
        tlsHopComparison == null && quicVersionMatrix == null
