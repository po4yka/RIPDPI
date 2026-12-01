package com.poyka.ripdpi.diagnostics.model.probe

import kotlinx.serialization.Serializable

@Serializable
enum class ConnectivityStageOutcome {
    SUCCEEDED,
    FAILED,
    UNMEASURED,
    CONFLICTING,
}

@Serializable
enum class ConnectivityActivePathCoverage {
    NOT_RUN,
    INCOMPLETE,
    COMPLETE,
}

@Serializable
data class ConnectivityStageMeasurement(
    val outcome: ConnectivityStageOutcome,
    val samples: Int,
) {
    val measured: Boolean
        get() = outcome == ConnectivityStageOutcome.SUCCEEDED || outcome == ConnectivityStageOutcome.FAILED
}

@Serializable
data class ConnectivityComparedStage(
    val target: String,
    val stage: String,
    val control: Boolean,
    val raw: ConnectivityStageMeasurement,
    val inPath: ConnectivityStageMeasurement,
) {
    val comparable: Boolean
        get() = raw.measured && inPath.measured
}

@Serializable
data class ConnectivityPathComparison(
    val completeRawReports: Int,
    val incompleteRawReports: Int,
    val activePathCoverage: ConnectivityActivePathCoverage,
    val activePathIsVpn: Boolean = false,
    val stages: List<ConnectivityComparedStage> = emptyList(),
    val unmeasuredTargets: List<String> = emptyList(),
    val httpRecoveredTargets: List<String> = emptyList(),
)
