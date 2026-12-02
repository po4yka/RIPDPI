package com.poyka.ripdpi.diagnostics.strategy

import com.poyka.ripdpi.core.decodeRipDpiProxyUiPreferences
import com.poyka.ripdpi.core.preferences.applyStrategyToSettings
import com.poyka.ripdpi.diagnostics.model.StrategyProbeAuditConfidenceLevel
import com.poyka.ripdpi.diagnostics.model.StrategyProbeCompletionKind
import com.poyka.ripdpi.diagnostics.model.StrategyProbeReport
import com.poyka.ripdpi.diagnostics.model.strategy.StrategyProbeCandidateSummary
import com.poyka.ripdpi.diagnostics.model.strategy.StrategyProbeRuntimeTerminalStatus
import com.poyka.ripdpi.diagnostics.model.strategy.hasSupportedEmitter
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject

private const val BackgroundAutoPersistMinMatrixCoveragePercent = 75

private const val BackgroundAutoPersistMinWinnerCoveragePercent = 50

internal sealed interface BackgroundAutoPersistEligibility {
    data object Eligible : BackgroundAutoPersistEligibility

    data class Rejected(
        val reason: BackgroundAutoPersistRejectionReason,
    ) : BackgroundAutoPersistEligibility
}

internal enum class BackgroundAutoPersistRejectionReason {
    INCOMPLETE_STRATEGY_PROBE,
    MISSING_AUDIT_ASSESSMENT,
    LOW_CONFIDENCE,
    INSUFFICIENT_MATRIX_COVERAGE,
    INSUFFICIENT_WINNER_COVERAGE,
    MISSING_CONTROL_EVIDENCE,
    NO_WINNER_TARGET_SUCCESS,
}

internal fun evaluateBackgroundAutoPersistEligibility(
    strategyProbe: StrategyProbeReport,
): BackgroundAutoPersistEligibility {
    val assessment = strategyProbe.auditAssessment
    val rejectionReason =
        when {
            strategyProbe.completionKind != StrategyProbeCompletionKind.NORMAL -> {
                BackgroundAutoPersistRejectionReason.INCOMPLETE_STRATEGY_PROBE
            }

            assessment == null -> {
                BackgroundAutoPersistRejectionReason.MISSING_AUDIT_ASSESSMENT
            }

            assessment.confidence.level != StrategyProbeAuditConfidenceLevel.HIGH -> {
                BackgroundAutoPersistRejectionReason.LOW_CONFIDENCE
            }

            assessment.coverage.matrixCoveragePercent < BackgroundAutoPersistMinMatrixCoveragePercent -> {
                BackgroundAutoPersistRejectionReason.INSUFFICIENT_MATRIX_COVERAGE
            }

            assessment.coverage.winnerCoveragePercent < BackgroundAutoPersistMinWinnerCoveragePercent -> {
                BackgroundAutoPersistRejectionReason.INSUFFICIENT_WINNER_COVERAGE
            }

            !hasSuccessfulControlEvidence(strategyProbe) -> {
                BackgroundAutoPersistRejectionReason.MISSING_CONTROL_EVIDENCE
            }

            !hasWinningTargetSuccess(strategyProbe) -> {
                BackgroundAutoPersistRejectionReason.NO_WINNER_TARGET_SUCCESS
            }

            else -> {
                null
            }
        }
    return if (rejectionReason != null) {
        BackgroundAutoPersistEligibility.Rejected(rejectionReason)
    } else {
        BackgroundAutoPersistEligibility.Eligible
    }
}

internal fun candidateStrategySettings(
    candidate: StrategyProbeCandidateSummary,
    tcpLane: Boolean,
    settings: com.poyka.ripdpi.proto.AppSettings,
): com.poyka.ripdpi.proto.AppSettings? =
    candidate
        .takeIf { it.isPromotableStrategyWinner(settings) }
        ?.proxyConfigJson
        ?.let(::decodeEngineConfig)
        ?.applyStrategyToSettings(settings, applyTcp = tcpLane, applyQuic = !tcpLane)

internal fun decodeEngineConfig(configJson: String): com.poyka.ripdpi.core.RipDpiProxyUIPreferences? =
    runCatching { Json.parseToJsonElement(configJson).withoutNulls().toString() }
        .getOrNull()
        ?.let(::decodeRipDpiProxyUiPreferences)

private fun JsonElement.withoutNulls(): JsonElement =
    when (this) {
        is JsonObject -> {
            JsonObject(
                filterValues { it !is JsonNull }.mapValues { (_, value) ->
                    value.withoutNulls()
                },
            )
        }

        is JsonArray -> {
            JsonArray(map { it.withoutNulls() })
        }

        else -> {
            this
        }
    }

internal fun hasWinningTargetSuccess(strategyProbe: StrategyProbeReport): Boolean {
    val recommendation = strategyProbe.recommendation ?: return false
    val recommendedCandidateIds =
        setOf(
            recommendation.tcpCandidateId,
            recommendation.quicCandidateId,
        )
    return (strategyProbe.tcpCandidates + strategyProbe.quicCandidates).any { candidate ->
        candidate.id in recommendedCandidateIds && candidate.succeededTargets > 0
    }
}

private fun hasSuccessfulControlEvidence(strategyProbe: StrategyProbeReport): Boolean {
    val recommendation = strategyProbe.recommendation ?: return false
    val recommendedCandidateIds =
        setOf(
            recommendation.tcpCandidateId,
            recommendation.quicCandidateId,
        )
    return (strategyProbe.tcpCandidates + strategyProbe.quicCandidates).any { candidate ->
        candidate.id in recommendedCandidateIds &&
            !candidate.skipped &&
            candidate.domainOutcomes.any { outcome -> outcome.isControl && outcome.succeeded }
    }
}

internal fun StrategyProbeCandidateSummary.isPromotableStrategyWinner(
    settings: com.poyka.ripdpi.proto.AppSettings,
): Boolean {
    val hasTargetSuccess = !skipped && succeededTargets > 0 && succeededTargets * 2 >= totalTargets
    val hasPromotableOutcome = outcome.lowercase() !in NonPromotableStrategyProbeOutcomes
    val hasExecutionEvidence = !desyncExecutionRequired || executionEvidenceComplete
    val terminalSucceeded =
        runtimeTerminalStatus == StrategyProbeRuntimeTerminalStatus.CLEAN_SHUTDOWN ||
            runtimeTerminalStatus == StrategyProbeRuntimeTerminalStatus.FORCED_ABORT
    return hasTargetSuccess &&
        hasExecutionEvidence &&
        terminalSucceeded &&
        hasPromotableOutcome &&
        hasSupportedEmitter(settings)
}

private val NonPromotableStrategyProbeOutcomes =
    setOf("failed", "skipped", "not_applicable", "eliminated", "unverified_execution")
