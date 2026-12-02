package com.poyka.ripdpi.ui.screens.diagnostics.state.sections

import com.poyka.ripdpi.R
import com.poyka.ripdpi.diagnostics.domain.DiagnosticEvent
import com.poyka.ripdpi.diagnostics.domain.DiagnosticExportRecord
import com.poyka.ripdpi.diagnostics.domain.DiagnosticScanSession
import com.poyka.ripdpi.diagnostics.domain.DiagnosticTelemetrySample
import com.poyka.ripdpi.diagnostics.model.DiagnosticContextModel
import com.poyka.ripdpi.diagnostics.model.DiagnosticsSessionProjection
import com.poyka.ripdpi.diagnostics.strategy.BypassApproachKind
import com.poyka.ripdpi.diagnostics.strategy.BypassApproachSummary
import com.poyka.ripdpi.ui.feature.connection.localizedDisplayName
import com.poyka.ripdpi.ui.feature.diagnostics.DiagnosticsUiFactorySupport
import com.poyka.ripdpi.ui.feature.diagnostics.label
import com.poyka.ripdpi.ui.feature.diagnostics.model.ArchiveActionState
import com.poyka.ripdpi.ui.feature.diagnostics.model.DiagnosticsMetricUiModel
import com.poyka.ripdpi.ui.feature.diagnostics.model.DiagnosticsNetworkSnapshotUiModel
import com.poyka.ripdpi.ui.feature.diagnostics.model.DiagnosticsSessionDetailUiModel
import com.poyka.ripdpi.ui.feature.diagnostics.model.DiagnosticsShareUiModel
import com.poyka.ripdpi.ui.feature.diagnostics.strategy.uiEvidenceNote
import com.poyka.ripdpi.ui.feature.diagnostics.strategy.uiVerificationLabel
import com.poyka.ripdpi.ui.feature.diagnostics.summary
import com.poyka.ripdpi.ui.feature.diagnostics.toDiagnosticsTone
import com.poyka.ripdpi.ui.feature.diagnostics.tools.tone
import com.poyka.ripdpi.ui.feature.onboarding.isBusy
import kotlinx.collections.immutable.toImmutableList

internal fun DiagnosticsUiFactorySupport.buildShareUiModel(
    latestCompletedSession: DiagnosticScanSession?,
    latestSnapshot: DiagnosticsNetworkSnapshotUiModel?,
    latestContext: DiagnosticContextModel?,
    currentTelemetry: DiagnosticTelemetrySample?,
    nativeEvents: List<DiagnosticEvent>,
    latestReport: DiagnosticsSessionProjection?,
    approachStats: List<BypassApproachSummary>,
    selectedSessionDetail: DiagnosticsSessionDetailUiModel?,
    archiveActionState: ArchiveActionState,
    exports: List<DiagnosticExportRecord>,
): DiagnosticsShareUiModel {
    val sharePreview =
        buildSharePreview(
            latestSession = latestCompletedSession,
            latestSnapshot = latestSnapshot,
            latestContext = latestContext,
            telemetry = currentTelemetry,
            nativeEvents = nativeEvents,
            latestReport = latestReport,
        )
    return DiagnosticsShareUiModel(
        targetSessionId = selectedSessionDetail?.session?.id,
        previewTitle = sharePreview.title,
        previewBody =
            buildString {
                append(sharePreview.body)
                approachStats
                    .firstOrNull { it.approachId.kind == BypassApproachKind.Strategy }
                    ?.let { summary ->
                        append("\n\n")
                        append(
                            context.getString(
                                R.string.diagnostics_share_approach_format,
                                summary.localizedDisplayName(context),
                                summary.uiVerificationLabel(context),
                            ),
                        )
                        append('\n')
                        append(summary.uiEvidenceNote(context))
                    }
            },
        metrics =
            (
                sharePreview.compactMetrics.map { DiagnosticsMetricUiModel(it.label, it.value) } +
                    listOfNotNull(
                        approachStats
                            .firstOrNull { it.approachId.kind == BypassApproachKind.Strategy }
                            ?.let { summary ->
                                DiagnosticsMetricUiModel(
                                    label = context.getString(R.string.diagnostics_metric_approach),
                                    value = summary.localizedDisplayName(context),
                                    tone = summary.toDiagnosticsTone(),
                                )
                            },
                    )
            ).toImmutableList(),
        latestArchiveFileName = archiveActionState.latestArchiveFileName ?: exports.firstOrNull()?.fileName,
        archiveStateMessage = archiveActionState.message,
        archiveStateTone = archiveActionState.tone,
        isArchiveBusy = archiveActionState.isBusy,
    )
}
