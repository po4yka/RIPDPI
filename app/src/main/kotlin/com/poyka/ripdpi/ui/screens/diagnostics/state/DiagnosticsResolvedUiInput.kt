package com.poyka.ripdpi.ui.screens.diagnostics.state

import com.poyka.ripdpi.diagnostics.domain.DiagnosticProfile
import com.poyka.ripdpi.diagnostics.domain.DiagnosticScanSession
import com.poyka.ripdpi.diagnostics.domain.DiagnosticTelemetrySample
import com.poyka.ripdpi.diagnostics.model.DiagnosticContextModel
import com.poyka.ripdpi.diagnostics.model.DiagnosticsProfileProjection
import com.poyka.ripdpi.diagnostics.model.DiagnosticsSessionProjection

internal data class ResolvedDiagnosticsUiInput(
    val activeProfile: DiagnosticProfile?,
    val visibleProfiles: List<DiagnosticProfile>,
    val omittedProfileCount: Int,
    val activeProfileRequest: DiagnosticsProfileProjection?,
    val selectedProfileUi: DiagnosticsProfileOptionUiModel?,
    val latestSnapshot: DiagnosticsNetworkSnapshotUiModel?,
    val latestContext: DiagnosticContextModel?,
    val latestCompletedSession: DiagnosticScanSession?,
    val recentAutomaticProbe: DiagnosticsAutomaticProbeCalloutUiModel?,
    val latestProfileSession: DiagnosticScanSession?,
    val latestReport: DiagnosticsSessionProjection?,
    val latestReportResults: List<DiagnosticsProbeResultUiModel>,
    val latestResolverRecommendation: DiagnosticsResolverRecommendationUiModel?,
    val latestStrategyProbeReport: DiagnosticsStrategyProbeReportUiModel?,
    val currentTelemetry: DiagnosticTelemetrySample?,
    val health: DiagnosticsHealth,
    val warnings: List<DiagnosticsEventUiModel>,
    val rememberedNetworkRows: List<DiagnosticsRememberedNetworkUiModel>,
    val selectedSection: DiagnosticsSection,
    val sessionDetailWithVisibility: DiagnosticsSessionDetailUiModel?,
    val selectedStrategyProbeCandidate: DiagnosticsStrategyProbeCandidateDetailUiModel?,
)

internal data class DiagnosticsEventsState(
    val model: DiagnosticsEventsUiModel,
    val selectedEvent: DiagnosticsEventUiModel?,
)
