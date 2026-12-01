package com.poyka.ripdpi.diagnostics.model.strategy

internal fun StrategyProbeCandidateSummary.editionRecommendationMetadata(lane: String): String? =
    "strategyRecommended${lane}RequiresRoot=true".takeIf { requiresExternalEmitter }
