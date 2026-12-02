package com.poyka.ripdpi.ui.screens.diagnostics.state.live

import com.poyka.ripdpi.diagnostics.domain.DiagnosticConnectionSession
import com.poyka.ripdpi.diagnostics.domain.DiagnosticEvent
import com.poyka.ripdpi.diagnostics.domain.DiagnosticScanSession
import com.poyka.ripdpi.diagnostics.domain.DiagnosticTelemetrySample
import com.poyka.ripdpi.diagnostics.model.DiagnosticsOutcomeBucket
import com.poyka.ripdpi.diagnostics.model.ScanProgress
import com.poyka.ripdpi.ui.feature.diagnostics.DiagnosticsUiFactorySupport
import com.poyka.ripdpi.ui.feature.diagnostics.aggregateBucketForProbeResults
import com.poyka.ripdpi.ui.feature.diagnostics.model.DiagnosticsHealth
import com.poyka.ripdpi.ui.feature.diagnostics.parsePathMode

internal fun DiagnosticsUiFactorySupport.deriveHealth(
    progress: ScanProgress?,
    latestSession: DiagnosticScanSession?,
    latestTelemetry: DiagnosticTelemetrySample?,
    nativeEvents: List<DiagnosticEvent>,
): DiagnosticsHealth {
    val events = nativeEvents.filterNot { isExpectedProcessExit(it.message) }
    val hasError = events.any { it.level.equals("error", ignoreCase = true) }
    val hasWarning = events.any { it.level.equals("warn", ignoreCase = true) }
    val latestSessionBucket =
        latestSession
            ?.report
            ?.results
            ?.takeIf { it.isNotEmpty() }
            ?.let { results ->
                core.aggregateBucketForProbeResults(parsePathMode(latestSession.pathMode), results)
            }
    return when {
        progress != null -> {
            DiagnosticsHealth.Attention
        }

        latestSession == null && latestTelemetry == null && events.isEmpty() -> {
            DiagnosticsHealth.Idle
        }

        hasError -> {
            DiagnosticsHealth.Degraded
        }

        latestSessionBucket == DiagnosticsOutcomeBucket.Failed -> {
            DiagnosticsHealth.Degraded
        }

        latestSession?.status.equals("failed", ignoreCase = true) -> {
            DiagnosticsHealth.Degraded
        }

        hasWarning -> {
            DiagnosticsHealth.Attention
        }

        latestSessionBucket == DiagnosticsOutcomeBucket.Attention ||
            latestSessionBucket == DiagnosticsOutcomeBucket.Inconclusive -> {
            DiagnosticsHealth.Attention
        }

        else -> {
            DiagnosticsHealth.Healthy
        }
    }
}

internal fun DiagnosticsUiFactorySupport.deriveLiveHealth(
    activeConnectionSession: DiagnosticConnectionSession?,
    latestTelemetry: DiagnosticTelemetrySample?,
    nativeEvents: List<DiagnosticEvent>,
): DiagnosticsHealth {
    if (activeConnectionSession == null) {
        return DiagnosticsHealth.Idle
    }

    val events = nativeEvents.filterNot { isExpectedProcessExit(it.message) }
    val hasError = events.any { it.level.equals("error", ignoreCase = true) }
    val hasWarning = events.any { it.level.equals("warn", ignoreCase = true) }
    return when {
        hasError -> DiagnosticsHealth.Degraded
        activeConnectionSession.connectionState.equals("failed", ignoreCase = true) -> DiagnosticsHealth.Degraded
        activeConnectionSession.health.equals("degraded", ignoreCase = true) -> DiagnosticsHealth.Degraded
        latestTelemetry?.connectionState.equals("failed", ignoreCase = true) -> DiagnosticsHealth.Degraded
        hasWarning -> DiagnosticsHealth.Attention
        latestTelemetry == null -> DiagnosticsHealth.Idle
        else -> DiagnosticsHealth.Healthy
    }
}
