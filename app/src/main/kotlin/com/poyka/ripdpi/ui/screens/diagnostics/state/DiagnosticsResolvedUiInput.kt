package com.poyka.ripdpi.ui.screens.diagnostics.state

import com.poyka.ripdpi.diagnostics.domain.DiagnosticProfile
import com.poyka.ripdpi.diagnostics.domain.DiagnosticScanSession
import com.poyka.ripdpi.diagnostics.domain.DiagnosticTelemetrySample
import com.poyka.ripdpi.diagnostics.model.DiagnosticContextModel
import com.poyka.ripdpi.diagnostics.model.DiagnosticsProfileProjection
import com.poyka.ripdpi.diagnostics.model.DiagnosticsSessionProjection
import com.poyka.ripdpi.ui.feature.diagnostics.DiagnosticsAutomaticProbeCalloutUiModel
import com.poyka.ripdpi.ui.feature.diagnostics.DiagnosticsEventUiModel
import com.poyka.ripdpi.ui.feature.diagnostics.DiagnosticsEventsUiModel
import com.poyka.ripdpi.ui.feature.diagnostics.DiagnosticsHealth
import com.poyka.ripdpi.ui.feature.diagnostics.DiagnosticsNetworkSnapshotUiModel
import com.poyka.ripdpi.ui.feature.diagnostics.DiagnosticsProbeResultUiModel
import com.poyka.ripdpi.ui.feature.diagnostics.DiagnosticsProfileOptionUiModel
import com.poyka.ripdpi.ui.feature.diagnostics.DiagnosticsRememberedNetworkUiModel
import com.poyka.ripdpi.ui.feature.diagnostics.DiagnosticsResolverRecommendationUiModel
import com.poyka.ripdpi.ui.feature.diagnostics.DiagnosticsSection
import com.poyka.ripdpi.ui.feature.diagnostics.DiagnosticsSessionDetailUiModel
import com.poyka.ripdpi.ui.feature.diagnostics.DiagnosticsStrategyProbeCandidateDetailUiModel
import com.poyka.ripdpi.ui.feature.diagnostics.DiagnosticsStrategyProbeReportUiModel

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
