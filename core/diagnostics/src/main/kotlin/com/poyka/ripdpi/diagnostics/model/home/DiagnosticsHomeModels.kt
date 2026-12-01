package com.poyka.ripdpi.diagnostics.model.home

import com.poyka.ripdpi.core.detection.DetectionScope
import com.poyka.ripdpi.diagnostics.model.ConnectivityAssessment
import com.poyka.ripdpi.diagnostics.model.DirectModeVerdict
import com.poyka.ripdpi.diagnostics.model.HomeReproAction
import com.poyka.ripdpi.diagnostics.model.NetworkPathValidationEvidence
import com.poyka.ripdpi.diagnostics.model.ScanPathMode
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

enum class StrategyAdequacy {
    STRATEGY_APPLIED,
    STRATEGY_RECOMMENDED,
    ALL_CANDIDATES_FAILED,
    DNS_ONLY_APPLIED,
    NO_STRATEGY_PROBE,
}

data class DiagnosticsHomeAuditOutcome(
    val sessionId: String,
    val fingerprintHash: String? = null,
    val actionable: Boolean,
    val headline: String,
    val summary: String,
    val confidenceSummary: String? = null,
    val coverageSummary: String? = null,
    val recommendationSummary: String? = null,
    val appliedSettings: List<DiagnosticsAppliedSetting> = emptyList(),
    val capabilityEvidence: List<DiagnosticsCapabilityEvidence> = emptyList(),
    val strategyAdequacy: StrategyAdequacy? = null,
    val directModeVerdict: DirectModeVerdict? = null,
    val networkChanged: Boolean = false,
)

data class DiagnosticsHomeVerificationOutcome(
    val sessionId: String,
    val success: Boolean,
    val headline: String,
    val summary: String,
    val detail: String? = null,
)

data class DiagnosticsHomeCompositeRunStarted(
    val runId: String,
)

enum class DiagnosticsHomeCompositeRunStatus {
    RUNNING,
    COMPLETED,
    CANCELLED,
    FAILED,
}

class DiagnosticsHomeRunTerminatedException(
    val status: DiagnosticsHomeCompositeRunStatus,
) : IllegalStateException("Home diagnostics run terminated with status $status")

enum class DiagnosticsHomeCompositeStageStatus {
    PENDING,
    RUNNING,
    COMPLETED,
    FAILED,
    SKIPPED,
    UNAVAILABLE,
}

enum class DiagnosticsHomeCompositeStageUnavailableReason {
    SERVICE_NOT_RUNNING,
    ACTIVE_VPN_PATH_NOT_OBSERVED,
    PROXY_ENDPOINT_MISMATCH,
    RUNTIME_CHANGED_OR_UNAVAILABLE,
}

data class DiagnosticsHomeCompositeStageSummary(
    val stageKey: String,
    val stageLabel: String,
    val profileId: String,
    val pathMode: ScanPathMode?,
    val evidenceType: HomeCompositeStageEvidenceType =
        when (stageKey) {
            "detection_signals" -> HomeCompositeStageEvidenceType.DETECTION_SIGNALS
            "vpn_route_evidence" -> HomeCompositeStageEvidenceType.PASSIVE_VPN_ROUTE
            else -> HomeCompositeStageEvidenceType.ACTIVE_SCAN
        },
    val vantage: HomeCompositeStageVantage =
        when {
            evidenceType == HomeCompositeStageEvidenceType.PASSIVE_VPN_ROUTE -> {
                HomeCompositeStageVantage.VPN_ROUTE_OBSERVATION
            }

            pathMode == ScanPathMode.IN_PATH -> {
                HomeCompositeStageVantage.PROXY_VANTAGE
            }

            else -> {
                HomeCompositeStageVantage.RAW_PATH
            }
        },
    val targetReachability: HomeCompositeTargetReachability =
        if (evidenceType == HomeCompositeStageEvidenceType.PASSIVE_VPN_ROUTE) {
            HomeCompositeTargetReachability.UNVERIFIED
        } else {
            HomeCompositeTargetReachability.VERIFIED_BY_STAGE
        },
    val sessionId: String? = null,
    val status: DiagnosticsHomeCompositeStageStatus,
    val headline: String,
    val summary: String,
    val unavailableReason: DiagnosticsHomeCompositeStageUnavailableReason? = null,
    val recommendationContributor: Boolean = false,
    val wallClockMs: Long? = null,
    val passiveVpnRouteEvidence: NetworkPathValidationEvidence? = null,
)

enum class DiagnosticsHomeDetectionVerdict {
    NOT_DETECTED,
    NEEDS_REVIEW,
    DETECTED,
}

enum class HomeBufferbloatGrade {
    A,
    B,
    C,
    D,
    F,
    UNKNOWN,
}

enum class HomeDnsResolverClass {
    SYSTEM_RESOLVER_OK,
    DOH_PREFERRED,
    POSSIBLE_TRANSPARENT_PROXY,
    POSSIBLE_POISONING,
    DOH_UNREACHABLE,
    UNKNOWN,
}

data class HomeNetworkCharacterSummary(
    val transport: String? = null,
    val operatorOrSsid: String? = null,
    val asn: String? = null,
    val publicIp: String? = null,
    val ipv6Reachable: Boolean? = null,
    val captivePortalDetected: Boolean? = null,
    val mtu: Int? = null,
    val transparentProxyDetected: Boolean? = null,
    val notes: List<String> = emptyList(),
    val networkValidated: Boolean? = null,
)

data class HomeStrategyEffectivenessEntry(
    val label: String,
    val successCount: Int,
    val failureCount: Int,
)

data class HomeRoutingSanityFinding(
    val packageName: String,
    val severity: String,
    val description: String,
)

data class HomeRoutingSanitySummary(
    val totalConfiguredApps: Int = 0,
    val confirmedDetectorCount: Int = 0,
    val findings: List<HomeRoutingSanityFinding> = emptyList(),
)

data class HomeRegressionDelta(
    val previousRunId: String,
    val newlyFailedStageKeys: List<String> = emptyList(),
    val newlyRecoveredStageKeys: List<String> = emptyList(),
    val unchangedStageCount: Int = 0,
)

data class HomeBufferbloatResult(
    val grade: HomeBufferbloatGrade,
    val idleRttMs: Int? = null,
    val loadedRttMs: Int? = null,
    val deltaMs: Int? = null,
)

data class HomeDnsCharacterization(
    val resolverClass: HomeDnsResolverClass,
    val systemResolver: String? = null,
    val dohEndpoint: String? = null,
    val poisonedHosts: List<String> = emptyList(),
    val notes: List<String> = emptyList(),
)

data class DiagnosticsHomeCompositeOutcome(
    val runId: String,
    val fingerprintHash: String? = null,
    val actionable: Boolean,
    val headline: String,
    val summary: String,
    val recommendationSummary: String? = null,
    val confidenceSummary: String? = null,
    val coverageSummary: String? = null,
    val appliedSettings: List<DiagnosticsAppliedSetting> = emptyList(),
    val capabilityEvidence: List<DiagnosticsCapabilityEvidence> = emptyList(),
    val directModeVerdict: DirectModeVerdict? = null,
    val recommendedSessionId: String? = null,
    val stageSummaries: List<DiagnosticsHomeCompositeStageSummary> = emptyList(),
    val completedStageCount: Int = 0,
    val failedStageCount: Int = 0,
    val skippedStageCount: Int = 0,
    val bundleSessionIds: List<String> = emptyList(),
    val detectionVerdict: DiagnosticsHomeDetectionVerdict? = null,
    val detectionFindings: List<String> = emptyList(),
    val detectionRuleApplied: String? = null,
    val detectionEvidenceScopes: List<DetectionScope> = emptyList(),
    val detectionSignalCount: Int? = null,
    val detectionLocalFindings: List<String> = emptyList(),
    val detectionNetworkFindings: List<String> = emptyList(),
    val detectionDecisionSignals: List<HomeDetectionDecisionSignal> = emptyList(),
    val installedVpnDetectorCount: Int? = null,
    val installedVpnDetectorTopApps: List<String> = emptyList(),
    val actionableHeadline: String? = null,
    val actionableNextSteps: List<String> = emptyList(),
    val networkCharacter: HomeNetworkCharacterSummary? = null,
    val strategyEffectiveness: List<HomeStrategyEffectivenessEntry> = emptyList(),
    val routingSanity: HomeRoutingSanitySummary? = null,
    val regressionDelta: HomeRegressionDelta? = null,
    val bufferbloat: HomeBufferbloatResult? = null,
    val dnsCharacterization: HomeDnsCharacterization? = null,
    val connectivityAssessment: ConnectivityAssessment? = null,
    val internetLossReproAction: HomeReproAction? = null,
    val packetCaptureDisposition: DiagnosticsHomePacketCaptureDisposition =
        DiagnosticsHomePacketCaptureDisposition.notRequested(),
)

@Serializable
data class DiagnosticsHomePacketCaptureDisposition(
    val requested: Boolean,
    val outcome: DiagnosticsHomePacketCaptureOutcome,
    val captureSetId: Long? = null,
    val totalDrops: Long? = null,
    val failureCode: String? = null,
) {
    init {
        require(captureSetId == null || captureSetId > 0L)
        require(totalDrops == null || totalDrops >= 0L)
        require(failureCode == null || failureCode.matches(SafePacketCaptureFailureCode))
        when (outcome) {
            DiagnosticsHomePacketCaptureOutcome.NOT_REQUESTED -> {
                require(!requested && captureSetId == null && totalDrops == null && failureCode == null)
            }

            DiagnosticsHomePacketCaptureOutcome.UNAVAILABLE -> {
                require(requested && captureSetId == null && totalDrops == null && failureCode != null)
            }

            DiagnosticsHomePacketCaptureOutcome.RECORDING -> {
                require(requested && totalDrops == null)
            }

            DiagnosticsHomePacketCaptureOutcome.CLEANUP_PENDING -> {
                require(requested && totalDrops == null && failureCode != null)
            }

            DiagnosticsHomePacketCaptureOutcome.CAPTURED_SEPARATE -> {
                require(requested && totalDrops != null && failureCode == null)
            }

            DiagnosticsHomePacketCaptureOutcome.FAILED -> {
                require(requested && failureCode != null)
            }
        }
    }

    companion object {
        private val SafePacketCaptureFailureCode = Regex("[a-z0-9_]{1,64}")

        fun notRequested(): DiagnosticsHomePacketCaptureDisposition =
            DiagnosticsHomePacketCaptureDisposition(
                requested = false,
                outcome = DiagnosticsHomePacketCaptureOutcome.NOT_REQUESTED,
            )
    }
}

@Serializable
enum class DiagnosticsHomePacketCaptureOutcome {
    @SerialName("not_requested")
    NOT_REQUESTED,

    @SerialName("unavailable")
    UNAVAILABLE,

    @SerialName("recording")
    RECORDING,

    @SerialName("cleanup_pending")
    CLEANUP_PENDING,

    @SerialName("captured_separate")
    CAPTURED_SEPARATE,

    @SerialName("failed")
    FAILED,
}

data class DiagnosticsHomeCompositeProgress(
    val runId: String,
    val fingerprintHash: String? = null,
    val status: DiagnosticsHomeCompositeRunStatus = DiagnosticsHomeCompositeRunStatus.RUNNING,
    val activeStageIndex: Int? = null,
    val activeSessionId: String? = null,
    val stages: List<DiagnosticsHomeCompositeStageSummary> = emptyList(),
    val outcome: DiagnosticsHomeCompositeOutcome? = null,
)

enum class HomeCompositeStageEvidenceType {
    ACTIVE_SCAN,
    DETECTION_SIGNALS,
    PASSIVE_VPN_ROUTE,
}

enum class HomeCompositeStageVantage {
    RAW_PATH,
    PROXY_VANTAGE,
    VPN_ROUTE_OBSERVATION,
}

enum class HomeCompositeTargetReachability {
    VERIFIED_BY_STAGE,
    UNVERIFIED,
}

@Serializable
data class DiagnosticsAppliedSetting(
    val label: String,
    val value: String,
)

data class DiagnosticsCapabilityEvidence(
    val authority: String,
    val summary: String,
    val details: List<DiagnosticsAppliedSetting> = emptyList(),
    val source: String = "diagnostics",
    val updatedAt: Long = 0L,
)
