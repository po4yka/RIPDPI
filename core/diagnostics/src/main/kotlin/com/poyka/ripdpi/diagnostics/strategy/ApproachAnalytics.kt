package com.poyka.ripdpi.diagnostics.strategy

import com.poyka.ripdpi.diagnostics.domain.DiagnosticConnectionSession
import com.poyka.ripdpi.diagnostics.domain.DiagnosticScanSession
import com.poyka.ripdpi.diagnostics.model.probe.ConnectionStage
import com.poyka.ripdpi.diagnostics.model.strategy.BypassStrategySignature
import com.poyka.ripdpi.diagnostics.model.strategy.StrategyProbeObservationRole
import kotlinx.serialization.Serializable

@Serializable
data class BypassApproachId(
    val kind: BypassApproachKind,
    val value: String,
)

@Serializable
enum class BypassApproachKind {
    Profile,
    Strategy,
}

@Serializable
enum class BypassApproachVerificationState {
    NOT_EVALUATED,
    INCOMPLETE_EVIDENCE,
    EVALUATED_NO_SUCCESS,
    EVALUATED_PARTIAL_SUCCESS,
    CONFIRMED_WORKING,
}

@Serializable
enum class CurrentStrategyCandidateVerdict {
    WORKING_ON_TESTED_CANDIDATE_PATH,
    INEFFECTIVE_ON_TESTED_CANDIDATE_PATH,
    INCOMPLETE,
    UNVERIFIED_EXECUTION,
}

@Serializable
enum class ActiveStrategyPathOutcome {
    WORKING,
    INEFFECTIVE,
    UNVERIFIED,
}

@Serializable
enum class ActiveStrategyPathUnavailableReason {
    ACTIVE_VPN_PATH_NOT_OBSERVED,
    ACTIVE_SERVICE_PATH_NOT_OBSERVED,
    OBSERVATION_ROLE_UNAVAILABLE,
}

@Serializable
enum class CurrentStrategyEvidenceReason {
    APPLIED_ATTEMPT_SUCCEEDED,
    APPLIED_ATTEMPTS_FAILED,
    OUTER_SCAN_INCOMPLETE,
    INNER_STRATEGY_SCAN_INCOMPLETE,
    STRATEGY_SNAPSHOT_MISMATCH,
    BASELINE_MISSING_OR_AMBIGUOUS,
    ATTEMPT_EVIDENCE_MISSING,
    RUNTIME_TERMINAL_FAILURE,
    RESPONSE_STAGE_MISMATCH,
    STRATEGY_EXECUTION_NOT_APPLIED,
    STRATEGY_PLAN_MISMATCH,
    OBSERVATION_PATH_MISMATCH,
}

@Serializable
enum class CurrentStrategyLastProvenStage {
    NONE,
    CANDIDATE_RUNTIME,
    DESYNC_WRITES_COMMITTED,
    ENDPOINT_RESPONSE,
}

@Serializable
data class CurrentStrategyAssessment(
    val candidateVerdict: CurrentStrategyCandidateVerdict,
    val activePathOutcome: ActiveStrategyPathOutcome = ActiveStrategyPathOutcome.UNVERIFIED,
    val observationRole: StrategyProbeObservationRole,
    val reason: CurrentStrategyEvidenceReason,
    val lastProvenStage: CurrentStrategyLastProvenStage = CurrentStrategyLastProvenStage.NONE,
    val activePathUnavailableReason: ActiveStrategyPathUnavailableReason? = null,
    val activePathLastProvenStage: ConnectionStage? = null,
)

@Serializable
data class BypassRuntimeHealthSummary(
    val totalErrors: Long = 0,
    val routeChanges: Long = 0,
    val restartCount: Int = 0,
    val lastEndedReason: String? = null,
)

@Serializable
data class BypassOutcomeBreakdown(
    val probeType: String,
    val successCount: Int,
    val warningCount: Int,
    val failureCount: Int,
    val dominantFailureOutcome: String? = null,
)

@Serializable
data class BypassApproachSummary(
    val approachId: BypassApproachId,
    val displayName: String,
    val secondaryLabel: String,
    val verificationState: BypassApproachVerificationState,
    val validatedScanCount: Int,
    val validatedSuccessCount: Int,
    val validatedSuccessRate: Float?,
    val lastValidatedResult: String?,
    val usageCount: Int,
    val totalRuntimeDurationMs: Long,
    val recentRuntimeHealth: BypassRuntimeHealthSummary,
    val lastUsedAt: Long?,
    val topFailureOutcomes: List<String> = emptyList(),
    val outcomeBreakdown: List<BypassOutcomeBreakdown> = emptyList(),
    val currentStrategyAssessment: CurrentStrategyAssessment? = null,
)

@Serializable
data class BypassApproachDetail(
    val summary: BypassApproachSummary,
    val strategySignature: BypassStrategySignature? = null,
    val recentValidatedSessions: List<DiagnosticScanSession> = emptyList(),
    val recentUsageSessions: List<DiagnosticConnectionSession> = emptyList(),
    val commonProbeFailures: List<String> = emptyList(),
    val recentFailureNotes: List<String> = emptyList(),
)
