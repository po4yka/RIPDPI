package com.poyka.ripdpi.ui.screens.diagnostics

import android.content.ClipData
import android.content.ClipboardManager
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import com.poyka.ripdpi.R
import com.poyka.ripdpi.platform.withoutBidiIsolates
import com.poyka.ripdpi.ui.components.buttons.RipDpiButton
import com.poyka.ripdpi.ui.components.buttons.RipDpiButtonVariant
import com.poyka.ripdpi.ui.components.cards.RipDpiCard
import com.poyka.ripdpi.ui.components.cards.SettingsRow
import com.poyka.ripdpi.ui.components.feedback.RipDpiBottomSheet
import com.poyka.ripdpi.ui.components.foundation.RipDpiHapticFeedback
import com.poyka.ripdpi.ui.components.foundation.rememberRipDpiHapticPerformer
import com.poyka.ripdpi.ui.components.indicators.StatusIndicator
import com.poyka.ripdpi.ui.components.indicators.StatusIndicatorTone
import com.poyka.ripdpi.ui.feature.diagnostics.model.DiagnosticsApproachDetailUiModel
import com.poyka.ripdpi.ui.feature.diagnostics.model.DiagnosticsDiagnosisUiModel
import com.poyka.ripdpi.ui.feature.diagnostics.model.DiagnosticsEventUiModel
import com.poyka.ripdpi.ui.feature.diagnostics.model.DiagnosticsProbeResultUiModel
import com.poyka.ripdpi.ui.feature.diagnostics.model.DiagnosticsProfileOptionUiModel
import com.poyka.ripdpi.ui.feature.diagnostics.model.DiagnosticsSessionDetailUiModel
import com.poyka.ripdpi.ui.feature.diagnostics.model.DiagnosticsStrategyProbeCandidateDetailUiModel
import com.poyka.ripdpi.ui.navigation.Route
import com.poyka.ripdpi.ui.screens.diagnostics.cards.DiagnosticsConnectionStageCard
import com.poyka.ripdpi.ui.screens.diagnostics.cards.DiagnosticsTransferCard
import com.poyka.ripdpi.ui.screens.diagnostics.cards.isSelectiveMatrixProbe
import com.poyka.ripdpi.ui.screens.diagnostics.evidence.ContextGroupCard
import com.poyka.ripdpi.ui.screens.diagnostics.evidence.DedicatedProbeEvidenceCards
import com.poyka.ripdpi.ui.screens.diagnostics.evidence.DiagnosisMeasurementNotes
import com.poyka.ripdpi.ui.screens.diagnostics.evidence.DiagnosticsDnsResponseCards
import com.poyka.ripdpi.ui.screens.diagnostics.evidence.EventRow
import com.poyka.ripdpi.ui.screens.diagnostics.evidence.FatHeaderEvidenceRows
import com.poyka.ripdpi.ui.screens.diagnostics.evidence.ProbeOutcome
import com.poyka.ripdpi.ui.screens.diagnostics.evidence.ProbeResultRow
import com.poyka.ripdpi.ui.screens.diagnostics.evidence.SessionRow
import com.poyka.ripdpi.ui.screens.diagnostics.evidence.SnapshotCard
import com.poyka.ripdpi.ui.screens.diagnostics.evidence.VerifiedTransferComparisonRows
import com.poyka.ripdpi.ui.screens.diagnostics.evidence.diagnosticProbeTitle
import com.poyka.ripdpi.ui.screens.diagnostics.evidence.formatDiagnosticsProbeEvidence
import com.poyka.ripdpi.ui.screens.diagnostics.evidence.hasDedicatedEvidenceCard
import com.poyka.ripdpi.ui.screens.diagnostics.evidence.isVerifiedTransferComparison
import com.poyka.ripdpi.ui.screens.diagnostics.evidence.volumeTransferLegTitleResource
import com.poyka.ripdpi.ui.screens.diagnostics.sections.ProfilePickerContent
import com.poyka.ripdpi.ui.screens.diagnostics.strategy.StrategyProbeReportCard
import com.poyka.ripdpi.ui.screens.diagnostics.tools.replay.ProbeReplayAction
import com.poyka.ripdpi.ui.screens.diagnostics.widgets.MetricsRow
import com.poyka.ripdpi.ui.screens.diagnostics.widgets.label
import com.poyka.ripdpi.ui.screens.diagnostics.widgets.statusTone
import com.poyka.ripdpi.ui.screens.diagnostics.widgets.tone
import com.poyka.ripdpi.ui.testing.RipDpiTestTags
import com.poyka.ripdpi.ui.testing.ripDpiTestTag
import com.poyka.ripdpi.ui.theme.RipDpiIcons
import com.poyka.ripdpi.ui.theme.RipDpiThemeTokens

private const val SessionDetailMaxEvents = 6

@Immutable
internal data class DiagnosticsProbeSheetPresentation(
    val selectedProbe: DiagnosticsProbeResultUiModel?,
    val expertMode: Boolean = true,
    val onReplayProbe: ((Route.ReplayFailure) -> Unit)? = null,
)

/** One open Diagnostics detail: a bottom sheet on compact windows, the detail pane on wide ones. */
internal class DiagnosticsDetail(
    val title: String,
    val message: String?,
    val icon: ImageVector,
    val testTag: String,
    val onDismiss: () -> Unit,
    val content: @Composable ColumnScope.() -> Unit,
)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun DiagnosticsBottomSheetHost(
    selectedSessionDetail: DiagnosticsSessionDetailUiModel?,
    selectedApproachDetail: DiagnosticsApproachDetailUiModel?,
    selectedEvent: DiagnosticsEventUiModel?,
    probePresentation: DiagnosticsProbeSheetPresentation,
    selectedStrategyProbeCandidate: DiagnosticsStrategyProbeCandidateDetailUiModel?,
    onDismissSessionDetail: () -> Unit,
    onToggleSensitiveSessionDetails: () -> Unit,
    onSelectStrategyProbeCandidate: (DiagnosticsStrategyProbeCandidateDetailUiModel) -> Unit,
    onDismissStrategyProbeCandidate: () -> Unit,
    onSelectEvent: (String) -> Unit,
    onDismissEventDetail: () -> Unit,
    onSelectProbe: (DiagnosticsProbeResultUiModel) -> Unit,
    onDismissProbeDetail: () -> Unit,
    onDismissApproachDetail: () -> Unit,
) {
    diagnosticsDetails(
        selectedSessionDetail = selectedSessionDetail,
        selectedApproachDetail = selectedApproachDetail,
        selectedEvent = selectedEvent,
        probePresentation = probePresentation,
        selectedStrategyProbeCandidate = selectedStrategyProbeCandidate,
        onDismissSessionDetail = onDismissSessionDetail,
        onToggleSensitiveSessionDetails = onToggleSensitiveSessionDetails,
        onSelectStrategyProbeCandidate = onSelectStrategyProbeCandidate,
        onDismissStrategyProbeCandidate = onDismissStrategyProbeCandidate,
        onSelectEvent = onSelectEvent,
        onDismissEventDetail = onDismissEventDetail,
        onSelectProbe = onSelectProbe,
        onDismissProbeDetail = onDismissProbeDetail,
        onDismissApproachDetail = onDismissApproachDetail,
    ).let { DiagnosticsDetailSheets(it) }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun DiagnosticsDetailSheets(details: List<DiagnosticsDetail>) {
    details.forEach { detail ->
        key(detail.testTag) {
            RipDpiBottomSheet(
                onDismissRequest = detail.onDismiss,
                title = detail.title,
                message = detail.message,
                icon = detail.icon,
                testTag = detail.testTag,
                content = detail.content,
            )
        }
    }
}

@Composable
internal fun diagnosticsDetails(
    selectedSessionDetail: DiagnosticsSessionDetailUiModel?,
    selectedApproachDetail: DiagnosticsApproachDetailUiModel?,
    selectedEvent: DiagnosticsEventUiModel?,
    probePresentation: DiagnosticsProbeSheetPresentation,
    selectedStrategyProbeCandidate: DiagnosticsStrategyProbeCandidateDetailUiModel?,
    onDismissSessionDetail: () -> Unit,
    onToggleSensitiveSessionDetails: () -> Unit,
    onSelectStrategyProbeCandidate: (DiagnosticsStrategyProbeCandidateDetailUiModel) -> Unit,
    onDismissStrategyProbeCandidate: () -> Unit,
    onSelectEvent: (String) -> Unit,
    onDismissEventDetail: () -> Unit,
    onSelectProbe: (DiagnosticsProbeResultUiModel) -> Unit,
    onDismissProbeDetail: () -> Unit,
    onDismissApproachDetail: () -> Unit,
): List<DiagnosticsDetail> {
    val details = mutableListOf<DiagnosticsDetail>()
    // A selected strategy-probe candidate covers the session it came from.
    if (selectedStrategyProbeCandidate == null) {
        selectedSessionDetail?.let {
            details +=
                sessionDetail(
                    it,
                    onDismissSessionDetail,
                    onToggleSensitiveSessionDetails,
                    onSelectStrategyProbeCandidate,
                    onSelectEvent,
                    onSelectProbe,
                )
        }
    }
    selectedEvent?.let { details += eventDetail(it, onDismissEventDetail) }
    selectedApproachDetail?.let { details += approachDetail(it, onDismissApproachDetail) }
    probePresentation.selectedProbe?.let {
        details += probeDetail(it, probePresentation.expertMode, onDismissProbeDetail)
    }
    selectedStrategyProbeCandidate?.let {
        details += strategyCandidateDetail(it, probePresentation.onReplayProbe, onDismissStrategyProbeCandidate)
    }
    return details
}

@Composable
private fun ColumnScope.SessionDetailContent(
    detail: DiagnosticsSessionDetailUiModel,
    onToggleSensitiveDetails: () -> Unit,
    onSelectStrategyProbeCandidate: (DiagnosticsStrategyProbeCandidateDetailUiModel) -> Unit,
    onSelectEvent: (String) -> Unit,
    onSelectProbe: (DiagnosticsProbeResultUiModel) -> Unit,
) {
    val colors = RipDpiThemeTokens.colors
    StatusIndicator(
        label = detail.session.completionLabel ?: detail.session.status,
        tone = statusTone(detail.session.tone),
    )
    if (detail.hasSensitiveDetails) {
        RipDpiButton(
            text =
                if (detail.sensitiveDetailsVisible) {
                    stringResource(R.string.diagnostics_sensitive_hide)
                } else {
                    stringResource(R.string.diagnostics_sensitive_show)
                },
            onClick = onToggleSensitiveDetails,
            variant = RipDpiButtonVariant.Outline,
            modifier =
                Modifier
                    .fillMaxWidth()
                    .ripDpiTestTag(RipDpiTestTags.DiagnosticsSessionSensitiveToggle),
        )
    }
    if (detail.diagnoses.isNotEmpty() || detail.reportMetadata.isNotEmpty()) {
        DiagnosticsSessionDiagnosesCard(
            diagnoses = detail.diagnoses,
            reportMetadata = detail.reportMetadata,
        )
    }
    if (detail.capabilityEvidence.isNotEmpty()) {
        CapabilityEvidenceCard(evidence = detail.capabilityEvidence)
    }
    DedicatedProbeEvidenceCards(detail.probeGroups.flatMap { it.items })
    detail.strategyProbeReport?.let { report ->
        StrategyProbeReportCard(
            report = report,
            onSelectCandidate = onSelectStrategyProbeCandidate,
        )
    }
    detail.contextGroups.forEach { group ->
        ContextGroupCard(group = group)
    }
    detail.probeGroups.forEach { group ->
        val probes =
            group.items.filterNot {
                it.isSelectiveMatrixProbe() || it.hasDedicatedEvidenceCard()
            }
        if (probes.isEmpty()) return@forEach
        Text(
            text = group.title,
            style = RipDpiThemeTokens.type.bodyEmphasis,
            color = colors.foreground,
        )
        probes.forEach { probe ->
            ProbeResultRow(
                probe = probe,
                onClick = { onSelectProbe(probe) },
                modifier = Modifier.ripDpiTestTag(RipDpiTestTags.diagnosticsProbe(probe.id)),
            )
        }
    }
    detail.snapshots.forEach { snapshot ->
        SnapshotCard(snapshot = snapshot)
    }
    if (detail.events.isNotEmpty()) {
        Text(
            text = stringResource(R.string.diagnostics_events_title),
            style = RipDpiThemeTokens.type.bodyEmphasis,
            color = colors.foreground,
        )
        detail.events.take(SessionDetailMaxEvents).forEach { event ->
            EventRow(
                event = event,
                onClick = { onSelectEvent(event.id) },
                modifier = Modifier.ripDpiTestTag(RipDpiTestTags.diagnosticsEvent(event.id)),
            )
        }
    }
}

@Composable
private fun sessionDetail(
    detail: DiagnosticsSessionDetailUiModel,
    onDismiss: () -> Unit,
    onToggleSensitiveDetails: () -> Unit,
    onSelectStrategyProbeCandidate: (DiagnosticsStrategyProbeCandidateDetailUiModel) -> Unit,
    onSelectEvent: (String) -> Unit,
    onSelectProbe: (DiagnosticsProbeResultUiModel) -> Unit,
): DiagnosticsDetail =
    DiagnosticsDetail(
        onDismiss = onDismiss,
        title = detail.session.title,
        message = detail.session.subtitle,
        icon = RipDpiIcons.Info,
        testTag = RipDpiTestTags.DiagnosticsSessionDetailSheet,
    ) {
        SessionDetailContent(
            detail,
            onToggleSensitiveDetails,
            onSelectStrategyProbeCandidate,
            onSelectEvent,
            onSelectProbe,
        )
    }

@Composable
private fun eventDetail(
    event: DiagnosticsEventUiModel,
    onDismiss: () -> Unit,
): DiagnosticsDetail {
    val colors = RipDpiThemeTokens.colors
    return DiagnosticsDetail(
        onDismiss = onDismiss,
        title = event.source,
        message = event.createdAtLabel,
        icon = RipDpiIcons.Info,
        testTag = RipDpiTestTags.DiagnosticsEventDetailSheet,
    ) {
        StatusIndicator(label = event.severity, tone = statusTone(event.tone))
        Text(
            text = event.message,
            style = RipDpiThemeTokens.type.body,
            color = colors.foreground,
        )
    }
}

@Composable
private fun approachDetail(
    detail: DiagnosticsApproachDetailUiModel,
    onDismiss: () -> Unit,
): DiagnosticsDetail {
    val colors = RipDpiThemeTokens.colors
    return DiagnosticsDetail(
        onDismiss = onDismiss,
        title = detail.approach.title,
        message = detail.approach.subtitle,
        icon = RipDpiIcons.Search,
        testTag = RipDpiTestTags.DiagnosticsApproachDetailSheet,
    ) {
        StatusIndicator(label = detail.approach.verificationState, tone = statusTone(detail.approach.tone))
        if (detail.signature.isNotEmpty()) {
            Text(
                text = stringResource(R.string.diagnostics_approaches_signature_title),
                style = RipDpiThemeTokens.type.bodyEmphasis,
                color = colors.foreground,
            )
            detail.signature.forEach { item ->
                SettingsRow(title = item.label, value = item.value)
            }
        }
        if (detail.breakdown.isNotEmpty()) {
            MetricsRow(metrics = detail.breakdown)
        }
        if (detail.runtimeSummary.isNotEmpty()) {
            MetricsRow(metrics = detail.runtimeSummary)
        }
        detail.recentSessions.forEach { session ->
            SessionRow(
                session = session,
                onClick = null,
                modifier = Modifier.ripDpiTestTag(RipDpiTestTags.diagnosticsSession(session.id)),
            )
        }
        detail.recentUsageNotes.forEach { note ->
            Text(
                text = note,
                style = RipDpiThemeTokens.type.secondaryBody,
                color = colors.mutedForeground,
            )
        }
        detail.failureNotes.forEach { note ->
            Text(
                text = note,
                style = RipDpiThemeTokens.type.secondaryBody,
                color = colors.foreground,
            )
        }
    }
}

@Composable
private fun probeDetail(
    probe: DiagnosticsProbeResultUiModel,
    expertMode: Boolean,
    onDismiss: () -> Unit,
): DiagnosticsDetail {
    val context = LocalContext.current
    val clipboardManager = remember(context) { context.getSystemService(ClipboardManager::class.java) }
    val performHaptic = rememberRipDpiHapticPerformer()
    return DiagnosticsDetail(
        onDismiss = onDismiss,
        title =
            if (probe.isVerifiedTransferComparison) {
                diagnosticProbeTitle(probe, expertMode)
            } else {
                probe.pmtu?.title ?: probe.http3?.title ?: probe.ipFamily?.title ?: probe.target
            },
        message = if (probe.isVerifiedTransferComparison) null else diagnosticProbeTitle(probe, expertMode),
        icon = RipDpiIcons.Search,
        testTag = RipDpiTestTags.DiagnosticsProbeDetailSheet,
    ) {
        probe.connectionStages?.let { DiagnosticsConnectionStageCard(it, initiallyExpanded = true) }
        probe.transferEvidence?.let {
            DiagnosticsTransferCard(transfer = it, showTarget = probe.volumeTransferLegTitleResource() == null)
        }
        probe.ipFamily?.let { ContextGroupCard(it) }
        probe.http3?.let { ContextGroupCard(it) }
        probe.pmtu?.let { ContextGroupCard(it) }
        DiagnosticsDnsResponseCards(probe.dnsResponses, initiallyExpanded = true)
        ProbeOutcome(probe, expertMode)
        VerifiedTransferComparisonRows(probe)
        FatHeaderEvidenceRows(probe)
        probe.probeRetryCount?.takeIf { it > 0 }?.let { retryCount ->
            SettingsRow(
                title = stringResource(R.string.diagnostics_probe_retry_count_label),
                value = retryCount.toString(),
                monospaceValue = true,
            )
        }
        ProbeTechnicalDetails(probe, expertMode)
        val probeCopyLabel = stringResource(R.string.clipboard_label_probe_details)
        RipDpiButton(
            text = stringResource(R.string.diagnostics_probe_copy_action),
            onClick = {
                val text = formatDiagnosticsProbeEvidence(probe)
                clipboardManager?.setPrimaryClip(
                    ClipData.newPlainText(probeCopyLabel, text.trimEnd().withoutBidiIsolates()),
                )
                performHaptic(RipDpiHapticFeedback.Acknowledge)
            },
            variant = RipDpiButtonVariant.Outline,
            modifier = Modifier.fillMaxWidth(),
        )
    }
}

@Composable
private fun ColumnScope.StrategyCandidateDetailContent(
    candidate: DiagnosticsStrategyProbeCandidateDetailUiModel,
    onReplayProbe: ((Route.ReplayFailure) -> Unit)?,
) {
    val colors = RipDpiThemeTokens.colors
    val recommendedLabel = stringResource(R.string.diagnostics_probe_status_recommended)
    StatusIndicator(
        label = if (candidate.recommended) recommendedLabel else candidate.outcome,
        tone = if (candidate.recommended) StatusIndicatorTone.Active else statusTone(candidate.tone),
    )
    Text(
        text = candidate.rationale,
        style = RipDpiThemeTokens.type.body,
        color = colors.foreground,
    )
    MetricsRow(metrics = candidate.metrics)
    if (candidate.notes.isNotEmpty()) {
        Text(
            text = stringResource(R.string.diagnostics_audit_candidate_notes_title),
            modifier =
                Modifier.ripDpiTestTag(
                    RipDpiTestTags.DiagnosticsStrategyCandidateNotesSection,
                ),
            style = RipDpiThemeTokens.type.bodyEmphasis,
            color = colors.foreground,
        )
        candidate.notes.forEach { note ->
            Text(
                text = note,
                style = RipDpiThemeTokens.type.secondaryBody,
                color = colors.mutedForeground,
            )
        }
    }
    if (candidate.signature.isNotEmpty()) {
        Text(
            text = stringResource(R.string.diagnostics_audit_candidate_signature_title),
            modifier =
                Modifier.ripDpiTestTag(
                    RipDpiTestTags.DiagnosticsStrategyCandidateSignatureSection,
                ),
            style = RipDpiThemeTokens.type.bodyEmphasis,
            color = colors.foreground,
        )
        candidate.signature.forEach { field ->
            SettingsRow(
                title = field.label,
                value = field.value,
            )
        }
    }
    if (candidate.resultGroups.isNotEmpty()) {
        Text(
            text = stringResource(R.string.diagnostics_audit_candidate_results_title),
            modifier =
                Modifier.ripDpiTestTag(
                    RipDpiTestTags.DiagnosticsStrategyCandidateResultsSection,
                ),
            style = RipDpiThemeTokens.type.bodyEmphasis,
            color = colors.foreground,
        )
        candidate.resultGroups.forEach { group ->
            Text(
                text = group.title,
                style = RipDpiThemeTokens.type.secondaryBody,
                color = colors.mutedForeground,
            )
            group.items.forEach { probe ->
                ProbeResultRow(probe = probe, onClick = null)
                ProbeReplayAction(candidate.id, candidate.replaySessionId, probe, onReplayProbe)
            }
        }
    }
}

@Composable
private fun strategyCandidateDetail(
    candidate: DiagnosticsStrategyProbeCandidateDetailUiModel,
    onReplayProbe: ((Route.ReplayFailure) -> Unit)?,
    onDismiss: () -> Unit,
): DiagnosticsDetail =
    DiagnosticsDetail(
        onDismiss = onDismiss,
        title = candidate.label,
        message =
            stringResource(
                R.string.diagnostics_candidate_subtitle_format,
                candidate.familyLabel,
                candidate.suiteLabel,
            ),
        icon = RipDpiIcons.Search,
        testTag = RipDpiTestTags.DiagnosticsStrategyCandidateDetailSheet,
    ) {
        StrategyCandidateDetailContent(candidate, onReplayProbe)
    }

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun ProfileSelectionBottomSheet(
    profiles: List<DiagnosticsProfileOptionUiModel>,
    selectedProfileId: String?,
    search: com.poyka.ripdpi.ui.components.inputs.ProfileSearchState,
    onSelectProfile: (String) -> Unit,
    onDismiss: () -> Unit,
) {
    var selected by androidx.compose.runtime.remember { androidx.compose.runtime.mutableStateOf(false) }
    RipDpiBottomSheet(
        onDismissRequest = onDismiss,
        title = stringResource(R.string.diagnostics_profiles_title),
        icon = RipDpiIcons.Settings,
        testTag = RipDpiTestTags.DiagnosticProfileSearchSheet,
        secondaryAction =
            com.poyka.ripdpi.ui.components.feedback.RipDpiSheetAction(
                label = stringResource(R.string.config_cancel),
                onClick = onDismiss,
                testTag = RipDpiTestTags.profileSearchCancel(RipDpiTestTags.DiagnosticProfileSearch),
                variant = RipDpiButtonVariant.Outline,
                wrapLabel = true,
            ),
    ) {
        ProfilePickerContent(
            profiles = profiles,
            selectedProfileId = selectedProfileId,
            search = search,
            onSelectProfile = { profileId ->
                if (!selected) {
                    selected = true
                    onDismiss()
                    onSelectProfile(profileId)
                }
            },
        )
    }
}

@Composable
internal fun DiagnosticsSessionDiagnosesCard(
    diagnoses: List<DiagnosticsDiagnosisUiModel>,
    reportMetadata: List<com.poyka.ripdpi.ui.feature.diagnostics.model.DiagnosticsFieldUiModel>,
) {
    val colors = RipDpiThemeTokens.colors
    RipDpiCard {
        Text(
            text = stringResource(R.string.diagnostics_results_section),
            style = RipDpiThemeTokens.type.bodyEmphasis,
            color = colors.foreground,
        )
        diagnoses.forEach { diagnosis ->
            StatusIndicator(label = diagnosis.code, tone = statusTone(diagnosis.tone))
            Text(
                text = diagnosis.summary,
                style = RipDpiThemeTokens.type.secondaryBody,
                color = colors.foreground,
            )
            DiagnosisMeasurementNotes(diagnosis)
        }
        reportMetadata.forEach { field ->
            SettingsRow(title = field.label, value = field.value)
        }
    }
}

@Composable
private fun CapabilityEvidenceCard(
    evidence: List<com.poyka.ripdpi.ui.feature.diagnostics.model.DiagnosticsCapabilityEvidenceUiModel>,
) {
    val colors = RipDpiThemeTokens.colors
    RipDpiCard {
        Text(
            text = stringResource(R.string.diagnostics_capability_evidence_title),
            style = RipDpiThemeTokens.type.bodyEmphasis,
            color = colors.foreground,
        )
        evidence.forEach { item ->
            Text(
                text = item.authority,
                style = RipDpiThemeTokens.type.bodyEmphasis,
                color = colors.foreground,
            )
            Text(
                text = item.summary,
                style = RipDpiThemeTokens.type.secondaryBody,
                color = colors.mutedForeground,
            )
            item.fields.forEach { field ->
                SettingsRow(title = field.label, value = field.value)
            }
        }
    }
}

@Composable
private fun ProbeTechnicalDetails(
    probe: DiagnosticsProbeResultUiModel,
    expertMode: Boolean,
) {
    var expanded by androidx.compose.runtime.saveable.rememberSaveable(probe.id) {
        androidx.compose.runtime.mutableStateOf(false)
    }
    if (!expertMode) {
        RipDpiButton(
            text =
                stringResource(
                    if (expanded) R.string.diagnostics_probe_raw_hide else R.string.diagnostics_probe_raw_show,
                ),
            onClick = { expanded = !expanded },
            variant = RipDpiButtonVariant.Secondary,
            wrapLabel = true,
            modifier = Modifier.fillMaxWidth(),
        )
    }
    if (expertMode || expanded) {
        SettingsRow(title = probe.probeType, value = probe.outcome, monospaceValue = true)
        probe.details.forEach { detail ->
            SettingsRow(title = detail.label, value = detail.value, monospaceValue = true)
        }
    }
}
