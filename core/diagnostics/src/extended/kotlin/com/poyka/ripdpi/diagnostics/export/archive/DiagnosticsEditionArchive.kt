package com.poyka.ripdpi.diagnostics.export.archive

import com.poyka.ripdpi.diagnostics.model.ExecutionPlanSnapshot
import com.poyka.ripdpi.diagnostics.model.strategy.StrategyProbeCandidateSummary
import com.poyka.ripdpi.diagnostics.model.strategy.isExternalEmitter

internal val editionArchiveCapabilities = setOf("root_helper_available")

internal fun StrategyProbeCandidateSummary.editionArchiveRecommendationNote(lane: String): String? =
    "recommended_${lane}_rooted_emitter".takeIf { emitterTier.isExternalEmitter }

internal fun StrategyProbeCandidateSummary.editionArchiveEvidence(): String =
    ";exactEmitterRequiresRoot=$requiresExternalEmitter"

internal const val detectabilityBudgetThreshold = "recommended winner stays non-root and non-downgraded"

internal fun DiagnosticsArchiveDetectabilityMetrics.editionDetectabilityBudgetActual(): String =
    "rooted=$recommendedUsesExternalEmitter;downgraded=$recommendedWasDowngraded"

internal fun ExecutionPlanSnapshot.projectEditionPlanForArchive(): ExecutionPlanSnapshot = this

internal fun StrategyProbeCandidateSummary.hasEditionDetectabilityEvidence(): Boolean = true
