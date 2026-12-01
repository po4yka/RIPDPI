package com.poyka.ripdpi.diagnostics.application.home.stage

import com.poyka.ripdpi.diagnostics.domain.DiagnosticScanSession
import com.poyka.ripdpi.diagnostics.model.ScanPathMode
import com.poyka.ripdpi.diagnostics.model.home.DiagnosticsHomeCompositeProgress
import com.poyka.ripdpi.diagnostics.model.home.DiagnosticsHomeCompositeStageStatus
import com.poyka.ripdpi.diagnostics.model.home.DiagnosticsHomeCompositeStageSummary
import com.poyka.ripdpi.diagnostics.model.home.HomeCompositeStageEvidenceType
import com.poyka.ripdpi.diagnostics.model.home.HomeCompositeStageVantage
import com.poyka.ripdpi.diagnostics.model.home.HomeCompositeTargetReachability
import com.poyka.ripdpi.diagnostics.model.probe.Http3ProfileId
import com.poyka.ripdpi.diagnostics.model.probe.IpFamilyProfileId
import com.poyka.ripdpi.diagnostics.model.probe.PmtuProfileId

private const val DpiFullStageTimeoutMs = 240_000L
private const val StrategyProbeNativeDeadlineMs = 270_000L
private const val QuickScanStrategyProbeNativeDeadlineMs = 60_000L
private const val StrategyProbeFinalizationTimeoutMs = 60_000L
private const val DefaultStageFinalizationTimeoutMs = 30_000L
private const val StrategyProbeStageTimeoutMs = StrategyProbeNativeDeadlineMs + StrategyProbeFinalizationTimeoutMs
private const val DefaultStageTimeoutMs = 120_000L
private const val PathComparisonStageTimeoutMs = 180_000L
private const val ThrottlingStageTimeoutMs = 240_000L
private const val SensitiveServicesStageTimeoutMs = 240_000L
private const val QuickScanStrategyProbeTimeoutMs =
    QuickScanStrategyProbeNativeDeadlineMs + StrategyProbeFinalizationTimeoutMs

internal const val DetectionStageTimeoutMs = 90_000L

internal enum class HomeCompositeStageKind {
    PROFILE_SCAN,
    DETECTION_SIGNALS,
    PASSIVE_VPN_ROUTE_EVIDENCE,
}

internal const val DetectionStageProfileId = "detection-signals"

internal data class HomeCompositeStageSpec(
    val key: String,
    val label: String,
    val profileId: String,
    val pathMode: ScanPathMode?,
    val kind: HomeCompositeStageKind = HomeCompositeStageKind.PROFILE_SCAN,
    val evidenceType: HomeCompositeStageEvidenceType = defaultEvidenceType(kind),
    val vantage: HomeCompositeStageVantage = defaultStageVantage(pathMode),
    val targetReachability: HomeCompositeTargetReachability = HomeCompositeTargetReachability.VERIFIED_BY_STAGE,
    val startsScanSession: Boolean = kind != HomeCompositeStageKind.PASSIVE_VPN_ROUTE_EVIDENCE,
)

private fun defaultEvidenceType(kind: HomeCompositeStageKind): HomeCompositeStageEvidenceType =
    when (kind) {
        HomeCompositeStageKind.PROFILE_SCAN -> HomeCompositeStageEvidenceType.ACTIVE_SCAN
        HomeCompositeStageKind.DETECTION_SIGNALS -> HomeCompositeStageEvidenceType.DETECTION_SIGNALS
        HomeCompositeStageKind.PASSIVE_VPN_ROUTE_EVIDENCE -> HomeCompositeStageEvidenceType.PASSIVE_VPN_ROUTE
    }

private fun defaultStageVantage(pathMode: ScanPathMode?): HomeCompositeStageVantage =
    when (pathMode) {
        ScanPathMode.RAW_PATH -> HomeCompositeStageVantage.RAW_PATH
        ScanPathMode.IN_PATH -> HomeCompositeStageVantage.PROXY_VANTAGE
        null -> HomeCompositeStageVantage.VPN_ROUTE_OBSERVATION
    }

internal val HomeCompositeStageSpecs =
    listOf(
        HomeCompositeStageSpec(
            key = "automatic_audit",
            label = "Automatic audit",
            profileId = "automatic-audit",
            pathMode = ScanPathMode.RAW_PATH,
        ),
        HomeCompositeStageSpec(
            key = "detection_signals",
            label = "Detection signals",
            profileId = DetectionStageProfileId,
            pathMode = ScanPathMode.RAW_PATH,
            kind = HomeCompositeStageKind.DETECTION_SIGNALS,
        ),
        HomeCompositeStageSpec(
            key = "default_connectivity",
            label = "Default diagnostics",
            profileId = "default",
            pathMode = ScanPathMode.RAW_PATH,
        ),
        HomeCompositeStageSpec(
            key = "ip_family",
            label = "IPv4, IPv6 and NAT64",
            profileId = IpFamilyProfileId,
            pathMode = ScanPathMode.RAW_PATH,
        ),
        HomeCompositeStageSpec(
            key = "http3",
            label = "HTTP/3",
            profileId = Http3ProfileId,
            pathMode = ScanPathMode.RAW_PATH,
        ),
        HomeCompositeStageSpec(
            key = "pmtu",
            label = "Active packet sizes / PMTU",
            profileId = PmtuProfileId,
            pathMode = ScanPathMode.RAW_PATH,
        ),
        HomeCompositeStageSpec(
            key = "ru_throttling",
            label = "Neutral download speed",
            profileId = "ru-throttling",
            pathMode = ScanPathMode.RAW_PATH,
        ),
        HomeCompositeStageSpec(
            key = "ru_circumvention",
            label = "Sensitive services reachability",
            profileId = "ru-circumvention",
            pathMode = ScanPathMode.RAW_PATH,
        ),
        HomeCompositeStageSpec(
            key = "dpi_full",
            label = "DPI detector full",
            profileId = "ru-dpi-full",
            pathMode = ScanPathMode.RAW_PATH,
        ),
        HomeCompositeStageSpec(
            key = "path_comparison",
            label = "Proxy vs direct path",
            profileId = "path-comparison",
            pathMode = ScanPathMode.IN_PATH,
        ),
        HomeCompositeStageSpec(
            key = "vpn_route_evidence",
            label = "VPN route evidence",
            profileId = "vpn-route-evidence",
            pathMode = null,
            kind = HomeCompositeStageKind.PASSIVE_VPN_ROUTE_EVIDENCE,
            evidenceType = HomeCompositeStageEvidenceType.PASSIVE_VPN_ROUTE,
            vantage = HomeCompositeStageVantage.VPN_ROUTE_OBSERVATION,
            targetReachability = HomeCompositeTargetReachability.UNVERIFIED,
            startsScanSession = false,
        ),
        HomeCompositeStageSpec(
            key = "dpi_strategy",
            label = "DPI strategy probe",
            profileId = "ru-dpi-strategy",
            pathMode = ScanPathMode.RAW_PATH,
        ),
    )

internal val QuickScanStageSpecs =
    listOf(
        HomeCompositeStageSpec(
            key = "automatic_audit",
            label = "Automatic audit",
            profileId = "automatic-audit",
            pathMode = ScanPathMode.RAW_PATH,
        ),
        HomeCompositeStageSpec(
            key = "detection_signals",
            label = "Detection signals",
            profileId = DetectionStageProfileId,
            pathMode = ScanPathMode.RAW_PATH,
            kind = HomeCompositeStageKind.DETECTION_SIGNALS,
        ),
        HomeCompositeStageSpec(
            key = "vpn_route_evidence",
            label = "VPN route evidence",
            profileId = "vpn-route-evidence",
            pathMode = null,
            kind = HomeCompositeStageKind.PASSIVE_VPN_ROUTE_EVIDENCE,
            evidenceType = HomeCompositeStageEvidenceType.PASSIVE_VPN_ROUTE,
            vantage = HomeCompositeStageVantage.VPN_ROUTE_OBSERVATION,
            targetReachability = HomeCompositeTargetReachability.UNVERIFIED,
            startsScanSession = false,
        ),
        HomeCompositeStageSpec(
            key = "dpi_strategy",
            label = "DPI strategy probe",
            profileId = "ru-dpi-strategy",
            pathMode = ScanPathMode.RAW_PATH,
        ),
    )

internal sealed interface StageSessionSignal {
    data class Finished(
        val session: DiagnosticScanSession,
    ) : StageSessionSignal

    data class RawPathSettled(
        val session: DiagnosticScanSession,
        val result: com.poyka.ripdpi.data.status.RawPathExecutionResult?,
    ) : StageSessionSignal

    data object VpnHalted : StageSessionSignal
}

internal class HomeRawPathSupersededByUserStopException(
    sessionId: String,
) : IllegalStateException("Raw-path runtime settlement was superseded by user stop: $sessionId")

internal fun stageTimeoutMs(
    spec: HomeCompositeStageSpec,
    quickScan: Boolean = false,
): Long =
    when {
        spec.kind == HomeCompositeStageKind.DETECTION_SIGNALS -> DetectionStageTimeoutMs
        quickScan && spec.profileId == "ru-dpi-strategy" -> QuickScanStrategyProbeTimeoutMs
        spec.profileId == "ru-dpi-full" -> DpiFullStageTimeoutMs
        spec.profileId in listOf("automatic-audit", "ru-dpi-strategy") -> StrategyProbeStageTimeoutMs
        spec.profileId == "path-comparison" -> PathComparisonStageTimeoutMs
        spec.profileId == "ru-throttling" -> ThrottlingStageTimeoutMs
        spec.profileId == "ru-circumvention" -> SensitiveServicesStageTimeoutMs
        else -> DefaultStageTimeoutMs
    }

internal fun stageScanDeadlineMs(
    spec: HomeCompositeStageSpec,
    quickScan: Boolean = false,
): Long =
    when {
        quickScan && spec.profileId == "ru-dpi-strategy" -> QuickScanStrategyProbeNativeDeadlineMs
        spec.profileId in listOf("automatic-audit", "ru-dpi-strategy") -> StrategyProbeNativeDeadlineMs
        else -> stageTimeoutMs(spec, quickScan) - DefaultStageFinalizationTimeoutMs
    }

internal inline fun Map<String, DiagnosticsHomeCompositeProgress>.updatedRun(
    runId: String,
    transform: (DiagnosticsHomeCompositeProgress) -> DiagnosticsHomeCompositeProgress,
): Map<String, DiagnosticsHomeCompositeProgress> = this[runId]?.let { this + (runId to transform(it)) } ?: this

internal inline fun List<DiagnosticsHomeCompositeStageSummary>.updated(
    index: Int,
    transform: (DiagnosticsHomeCompositeStageSummary) -> DiagnosticsHomeCompositeStageSummary,
): List<DiagnosticsHomeCompositeStageSummary> =
    mapIndexed { currentIndex, value -> if (currentIndex == index) transform(value) else value }

internal fun List<DiagnosticsHomeCompositeStageSummary>.activeStageIndexAfterUpdate(
    previousIndex: Int?,
    updatedIndex: Int,
): Int? {
    val preferredIndex =
        updatedIndex.takeIf { getOrNull(it)?.status == DiagnosticsHomeCompositeStageStatus.RUNNING }
            ?: previousIndex?.takeIf { getOrNull(it)?.status == DiagnosticsHomeCompositeStageStatus.RUNNING }
    return preferredIndex ?: indexOfLast { it.status == DiagnosticsHomeCompositeStageStatus.RUNNING }.takeIf { it >= 0 }
}
