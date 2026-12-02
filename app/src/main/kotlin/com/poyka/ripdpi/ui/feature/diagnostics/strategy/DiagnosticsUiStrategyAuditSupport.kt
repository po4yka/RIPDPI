package com.poyka.ripdpi.ui.feature.diagnostics.strategy

import com.poyka.ripdpi.R
import com.poyka.ripdpi.diagnostics.model.StrategyProbeAuditAssessment
import com.poyka.ripdpi.diagnostics.model.StrategyProbeAuditConfidenceLevel
import com.poyka.ripdpi.diagnostics.model.StrategyProbeReport
import com.poyka.ripdpi.platform.StringResolver
import com.poyka.ripdpi.ui.feature.diagnostics.model.DiagnosticsMetricUiModel
import com.poyka.ripdpi.ui.feature.diagnostics.model.DiagnosticsTone

internal fun buildStrategyProbeSummaryMetrics(
    report: StrategyProbeReport,
    stringResolver: StringResolver,
): List<DiagnosticsMetricUiModel> {
    val candidates = report.tcpCandidates + report.quicCandidates
    val worked = candidates.count { it.outcome.equals("success", ignoreCase = true) }
    val partial = candidates.count { it.outcome.equals("partial", ignoreCase = true) }
    val failed =
        candidates.count { candidate ->
            !candidate.skipped &&
                !candidate.outcome.equals("success", ignoreCase = true) &&
                !candidate.outcome.equals("partial", ignoreCase = true) &&
                !candidate.outcome.equals("not_applicable", ignoreCase = true)
        }
    val notApplicable = candidates.count { it.outcome.equals("not_applicable", ignoreCase = true) }
    val skipped = candidates.count { it.skipped }
    return buildList {
        add(
            DiagnosticsMetricUiModel(
                stringResolver.getString(R.string.diagnostics_strategy_summary_worked),
                worked.toString(),
                DiagnosticsTone.Positive,
            ),
        )
        add(
            DiagnosticsMetricUiModel(
                stringResolver.getString(R.string.diagnostics_stages_partial),
                partial.toString(),
                DiagnosticsTone.Warning,
            ),
        )
        add(
            DiagnosticsMetricUiModel(
                stringResolver.getString(R.string.diagnostics_stages_failed),
                failed.toString(),
                DiagnosticsTone.Negative,
            ),
        )
        add(
            DiagnosticsMetricUiModel(
                stringResolver.getString(R.string.diagnostics_strategy_summary_na),
                notApplicable.toString(),
                DiagnosticsTone.Neutral,
            ),
        )
        if (skipped > 0) {
            add(
                DiagnosticsMetricUiModel(
                    stringResolver.getString(R.string.diagnostics_probe_status_skipped),
                    skipped.toString(),
                    DiagnosticsTone.Neutral,
                ),
            )
        }
    }
}

internal fun auditConfidenceLabel(
    level: StrategyProbeAuditConfidenceLevel,
    stringResolver: StringResolver,
): String =
    stringResolver.getString(
        when (level) {
            StrategyProbeAuditConfidenceLevel.HIGH -> R.string.diagnostics_audit_confidence_high
            StrategyProbeAuditConfidenceLevel.MEDIUM -> R.string.diagnostics_audit_confidence_medium
            StrategyProbeAuditConfidenceLevel.LOW -> R.string.diagnostics_audit_confidence_low
        },
    )

internal fun auditConfidenceTone(level: StrategyProbeAuditConfidenceLevel): DiagnosticsTone =
    when (level) {
        StrategyProbeAuditConfidenceLevel.HIGH -> DiagnosticsTone.Positive
        StrategyProbeAuditConfidenceLevel.MEDIUM -> DiagnosticsTone.Warning
        StrategyProbeAuditConfidenceLevel.LOW -> DiagnosticsTone.Negative
    }

internal fun auditAssessmentMetrics(
    assessment: StrategyProbeAuditAssessment,
    stringResolver: StringResolver,
): List<DiagnosticsMetricUiModel> =
    listOf(
        DiagnosticsMetricUiModel(
            label = stringResolver.getString(R.string.diagnostics_audit_confidence_label),
            value =
                stringResolver.getString(
                    R.string.diagnostics_audit_confidence_value,
                    auditConfidenceLabel(assessment.confidence.level, stringResolver),
                    assessment.confidence.score,
                ),
            tone = auditConfidenceTone(assessment.confidence.level),
        ),
        DiagnosticsMetricUiModel(
            label = stringResolver.getString(R.string.diagnostics_audit_matrix_coverage_label),
            value = "${assessment.coverage.matrixCoveragePercent}%",
            tone = coverageTone(assessment.coverage.matrixCoveragePercent, passingPercent = 75),
        ),
        DiagnosticsMetricUiModel(
            label = stringResolver.getString(R.string.diagnostics_audit_winner_coverage_label),
            value = "${assessment.coverage.winnerCoveragePercent}%",
            tone = coverageTone(assessment.coverage.winnerCoveragePercent, passingPercent = 50),
        ),
    )

private fun coverageTone(
    valuePercent: Int,
    passingPercent: Int,
): DiagnosticsTone =
    if (valuePercent >= passingPercent) {
        DiagnosticsTone.Positive
    } else {
        DiagnosticsTone.Warning
    }
