package com.poyka.ripdpi.ui.screens.diagnostics.state.sections

import com.poyka.ripdpi.R
import com.poyka.ripdpi.diagnostics.domain.DiagnosticEvent
import com.poyka.ripdpi.diagnostics.domain.DiagnosticScanSession
import com.poyka.ripdpi.diagnostics.domain.DiagnosticTelemetrySample
import com.poyka.ripdpi.diagnostics.model.DiagnosticContextModel
import com.poyka.ripdpi.diagnostics.model.ScanProgress
import com.poyka.ripdpi.ui.feature.diagnostics.DiagnosticsUiFactorySupport
import com.poyka.ripdpi.ui.feature.diagnostics.model.DiagnosticsAutomaticProbeCalloutUiModel
import com.poyka.ripdpi.ui.feature.diagnostics.model.DiagnosticsEventUiModel
import com.poyka.ripdpi.ui.feature.diagnostics.model.DiagnosticsHealth
import com.poyka.ripdpi.ui.feature.diagnostics.model.DiagnosticsNetworkSnapshotUiModel
import com.poyka.ripdpi.ui.feature.diagnostics.model.DiagnosticsOverviewUiModel
import com.poyka.ripdpi.ui.feature.diagnostics.model.DiagnosticsProfileOptionUiModel
import com.poyka.ripdpi.ui.feature.diagnostics.model.DiagnosticsRememberedNetworkUiModel
import com.poyka.ripdpi.ui.feature.diagnostics.model.DiagnosticsSessionRowUiModel
import com.poyka.ripdpi.ui.feature.diagnostics.model.isStrategyProbe
import com.poyka.ripdpi.ui.screens.diagnostics.state.context.toOverviewContextGroup
import com.poyka.ripdpi.ui.screens.diagnostics.state.live.buildOverviewMetrics
import kotlinx.collections.immutable.toImmutableList

private const val MaxOverviewRememberedNetworks = 6

internal fun DiagnosticsUiFactorySupport.buildOverviewUiModel(
    health: DiagnosticsHealth,
    progress: ScanProgress?,
    latestSession: DiagnosticScanSession?,
    recentAutomaticProbe: DiagnosticsAutomaticProbeCalloutUiModel?,
    latestSnapshot: DiagnosticsNetworkSnapshotUiModel?,
    latestContext: DiagnosticContextModel?,
    currentTelemetry: DiagnosticTelemetrySample?,
    sessions: List<DiagnosticScanSession>,
    nativeEvents: List<DiagnosticEvent>,
    selectedProfile: DiagnosticsProfileOptionUiModel?,
    sessionRows: List<DiagnosticsSessionRowUiModel>,
    rememberedNetworkRows: List<DiagnosticsRememberedNetworkUiModel>,
    warnings: List<DiagnosticsEventUiModel>,
): DiagnosticsOverviewUiModel =
    DiagnosticsOverviewUiModel(
        health = health,
        headline = overviewHeadline(health, progress, latestSession, selectedProfile),
        body = overviewBody(health, latestSession, latestSnapshot, currentTelemetry),
        activeProfile = selectedProfile,
        recentAutomaticProbe = recentAutomaticProbe,
        latestSnapshot = latestSnapshot,
        latestSession = sessionRows.firstOrNull(),
        contextSummary = latestContext?.let(::toOverviewContextGroup),
        metrics = buildOverviewMetrics(health, sessions, nativeEvents, currentTelemetry).toImmutableList(),
        warnings = warnings.toImmutableList(),
        rememberedNetworks = rememberedNetworkRows.take(MaxOverviewRememberedNetworks).toImmutableList(),
    )

private fun DiagnosticsUiFactorySupport.overviewHeadline(
    health: DiagnosticsHealth,
    progress: ScanProgress?,
    latestSession: DiagnosticScanSession?,
    selectedProfile: DiagnosticsProfileOptionUiModel? = null,
): String =
    when {
        progress != null && selectedProfile?.isStrategyProbe == true -> {
            context.getString(R.string.diagnostics_headline_probe_active)
        }

        progress != null -> {
            context.getString(R.string.diagnostics_headline_scan_active)
        }

        latestSession == null -> {
            context.getString(R.string.diagnostics_headline_no_data)
        }

        health == DiagnosticsHealth.Degraded -> {
            context.getString(R.string.diagnostics_headline_degraded)
        }

        health == DiagnosticsHealth.Attention -> {
            context.getString(R.string.diagnostics_headline_attention)
        }

        health == DiagnosticsHealth.Healthy -> {
            context.getString(R.string.diagnostics_headline_healthy)
        }

        else -> {
            context.getString(R.string.diagnostics_headline_waiting)
        }
    }

private fun DiagnosticsUiFactorySupport.overviewBody(
    health: DiagnosticsHealth,
    latestSession: DiagnosticScanSession?,
    latestSnapshot: DiagnosticsNetworkSnapshotUiModel?,
    telemetry: DiagnosticTelemetrySample?,
): String {
    // No scan session yet: keep the body consistent with the "no diagnostics
    // captured yet" headline instead of surfacing a health-derived warning that
    // contradicts it (passive events alone can flip health to Attention).
    if (latestSession == null) {
        return context.getString(R.string.diagnostics_body_idle)
    }
    return when (health) {
        DiagnosticsHealth.Healthy -> {
            context.getString(R.string.diagnostics_body_healthy)
        }

        DiagnosticsHealth.Attention -> {
            context.getString(R.string.diagnostics_body_attention)
        }

        DiagnosticsHealth.Degraded -> {
            context.getString(R.string.diagnostics_body_degraded)
        }

        DiagnosticsHealth.Idle -> {
            latestSnapshot?.subtitle ?: telemetry?.connectionState ?: context.getString(R.string.diagnostics_body_idle)
        }
    }
}
