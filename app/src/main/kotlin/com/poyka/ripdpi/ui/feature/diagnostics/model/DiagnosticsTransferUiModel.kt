package com.poyka.ripdpi.ui.feature.diagnostics.model

import androidx.compose.runtime.Immutable
import com.poyka.ripdpi.diagnostics.evidence.stage.toConnectionStageScale
import com.poyka.ripdpi.diagnostics.model.ProbeResult
import com.poyka.ripdpi.diagnostics.model.probe.TransferMeasurement
import com.poyka.ripdpi.diagnostics.model.probe.TransferProgress
import com.poyka.ripdpi.diagnostics.model.probe.TransferWindowReadings
import com.poyka.ripdpi.diagnostics.model.probe.parseTransferEvidence
import com.poyka.ripdpi.diagnostics.model.probe.parseTransferWindowReadings
import kotlinx.collections.immutable.ImmutableList
import kotlinx.collections.immutable.persistentListOf
import kotlinx.collections.immutable.toImmutableList

@Immutable
data class DiagnosticsTransferUiModel(
    val target: String,
    val runs: ImmutableList<DiagnosticsTransferRunUiModel>,
    val networkScopeUnverified: Boolean = false,
    val connectionStages: DiagnosticsConnectionStageUiModel? = null,
    val comparisonUnavailable: Boolean = false,
    val windowReadings: TransferWindowReadings? = null,
)

@Immutable
data class DiagnosticsTransferRunUiModel(
    val runIndex: Int,
    val runCount: Int,
    val receivedBodyByteCount: Long,
    val expectedBodyByteCount: Long?,
    val elapsedMs: Long,
    val firstBodyByteMs: Long?,
    val lastBodyProgressMs: Long?,
    val terminationReason: String?,
    val responseComplete: Boolean,
    val windowComplete: Boolean,
    val samples: ImmutableList<DiagnosticsTransferSampleUiModel> = persistentListOf(),
)

@Immutable
data class DiagnosticsTransferSampleUiModel(
    val elapsedMs: Long,
    val bodyByteCount: Long,
)

internal fun TransferProgress.toTransferUiModel(): DiagnosticsTransferUiModel =
    DiagnosticsTransferUiModel(
        target = target,
        runs = persistentListOf(measurement.toTransferRunUiModel()),
        connectionStages = toConnectionStageScale().toConnectionStageUiModel(),
    )

internal fun ProbeResult.toTransferUiModel(
    reportResults: List<ProbeResult> = emptyList(),
    reportScopeUnverified: Boolean = false,
): DiagnosticsTransferUiModel? {
    val evidence = parseTransferEvidence(details)
    val runs = evidence?.runs.orEmpty()
    val windows = parseTransferWindowReadings(details, runs)
    if (evidence == null && windows == null) return null
    val scope = comparisonScope(windows).takeUnless { reportScopeUnverified }
    return DiagnosticsTransferUiModel(
        target = target,
        runs = runs.map { it.toTransferRunUiModel() }.toImmutableList(),
        networkScopeUnverified =
            reportScopeUnverified || details.any { it.key == "transferNetworkScope" && it.value == "unverified" },
        comparisonUnavailable =
            details.any { it.key == "isControl" && it.value == "true" } &&
                (
                    scope == null ||
                        reportResults.none {
                            it.details.any { detail -> detail.key == "isControl" && detail.value == "false" } &&
                                scope == it.comparisonScope(parseTransferWindowReadings(it.details))
                        }
                ),
        windowReadings = windows,
    )
}

private data class TransferComparisonScope(
    val windowBytes: Long,
    val scheme: String,
    val addressFamily: String,
)

private fun ProbeResult.comparisonScope(windows: TransferWindowReadings?): TransferComparisonScope? =
    when {
        probeType != "throughput_window" || outcome != "throughput_measured" -> null
        windows == null -> null
        windows.isIncompleteForComparison() -> null
        details.any { it.key == "transferNetworkScope" && it.value == "unverified" } -> null
        else -> comparisonScopeFields(windows)
    }

private fun TransferWindowReadings.isIncompleteForComparison(): Boolean =
    plannedRuns < 2 || acceptedRuns != plannedRuns || bodyGoodputRatesBps.any { it == null }

private fun ProbeResult.comparisonScopeFields(windows: TransferWindowReadings): TransferComparisonScope? {
    fun value(key: String): String? = details.singleOrNull { it.key == key }?.value
    val window = value("windowBytes")?.toLongOrNull()?.takeIf { it > 0 }
    val scheme = window?.let { value("url")?.substringBefore("://", "")?.takeIf { it == "http" || it == "https" } }
    val families = if (scheme != null) value("addressFamilyReadings")?.split('|').orEmpty() else emptyList()
    val family = families.firstOrNull()?.takeIf { it == "ipv4" || it == "ipv6" }
    return if (window != null && scheme != null && family != null) {
        TransferComparisonScope(window, scheme, family)
            .takeIf { families.size == windows.plannedRuns && families.all { it == family } }
    } else {
        null
    }
}

private fun TransferMeasurement.toTransferRunUiModel(): DiagnosticsTransferRunUiModel =
    DiagnosticsTransferRunUiModel(
        runIndex = runIndex,
        runCount = runCount,
        receivedBodyByteCount = receivedBodyByteCount,
        expectedBodyByteCount = expectedBodyByteCount,
        elapsedMs = elapsedMs,
        firstBodyByteMs = firstBodyByteMs,
        lastBodyProgressMs = lastBodyProgressMs,
        terminationReason = terminationReason,
        responseComplete = responseComplete,
        windowComplete = windowComplete,
        samples = samples.map { DiagnosticsTransferSampleUiModel(it.elapsedMs, it.bodyByteCount) }.toImmutableList(),
    )
