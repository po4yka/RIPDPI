package com.poyka.ripdpi.ui.screens.diagnostics.evidence

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import com.poyka.ripdpi.R
import com.poyka.ripdpi.diagnostics.evidence.transfer.EchTransferComparisonProfileId
import com.poyka.ripdpi.diagnostics.evidence.transfer.Http3TransferComparisonProfileId
import com.poyka.ripdpi.diagnostics.evidence.transfer.TransferVolumeComparisonProfileId
import com.poyka.ripdpi.diagnostics.evidence.transfer.VerifiedDownloadProfileId
import com.poyka.ripdpi.diagnostics.evidence.transfer.VerifiedUploadProfileId
import com.poyka.ripdpi.ui.components.buttons.RipDpiButton
import com.poyka.ripdpi.ui.components.buttons.RipDpiButtonVariant
import com.poyka.ripdpi.ui.components.cards.RipDpiCard
import com.poyka.ripdpi.ui.components.cards.SettingsRow
import com.poyka.ripdpi.ui.components.feedback.RipDpiDialog
import com.poyka.ripdpi.ui.components.feedback.RipDpiDialogAction
import com.poyka.ripdpi.ui.components.feedback.RipDpiDialogVisuals
import com.poyka.ripdpi.ui.components.inputs.RipDpiChip
import com.poyka.ripdpi.ui.feature.diagnostics.home.StatusDiagnosticsUiState
import com.poyka.ripdpi.ui.feature.diagnostics.home.StatusDiagnosticsVerificationSheetUiState
import com.poyka.ripdpi.ui.feature.diagnostics.model.DiagnosticsScanUiModel
import com.poyka.ripdpi.ui.feature.diagnostics.model.DiagnosticsSection
import com.poyka.ripdpi.ui.feature.diagnostics.model.DiagnosticsStrategyProbeCandidateDetailUiModel
import com.poyka.ripdpi.ui.screens.diagnostics.widgets.label
import com.poyka.ripdpi.ui.testing.RipDpiTestTags
import com.poyka.ripdpi.ui.testing.ripDpiTestTag
import com.poyka.ripdpi.ui.theme.RipDpiThemeTokens

internal fun DiagnosticsScanUiModel.recommendedCandidate(): DiagnosticsStrategyProbeCandidateDetailUiModel? {
    val report = strategyProbeReport ?: return null
    return report.winningPath
        ?.tcpWinner
        ?.id
        ?.let(report.candidateDetails::get)
}

@Composable
internal fun DiagnosticsExpertToggle(
    expanded: Boolean,
    onExpandedChange: (Boolean) -> Unit,
) {
    RipDpiChip(
        text = stringResource(R.string.diagnostics_technical_details),
        selected = expanded,
        role = Role.Button,
        onClick = { onExpandedChange(!expanded) },
        modifier = Modifier.ripDpiTestTag(RipDpiTestTags.DiagnosticsExpertToggle),
    )
}

private val guidedToolSummaries =
    mapOf(
        "selective-availability-matrix" to R.string.diagnostics_guided_tool_matrix_summary,
        "ru-throttling" to R.string.diagnostics_profile_desc_throttling,
        VerifiedDownloadProfileId to R.string.diagnostics_verified_download_description,
        VerifiedUploadProfileId to R.string.diagnostics_verified_upload_description,
        EchTransferComparisonProfileId to R.string.diagnostics_ech_transfer_description,
        Http3TransferComparisonProfileId to R.string.diagnostics_http3_transfer_description,
        TransferVolumeComparisonProfileId to R.string.diagnostics_volume_transfer_description,
    )

@Composable
internal fun DiagnosticsGuidedTools(
    scan: DiagnosticsScanUiModel,
    busy: Boolean,
    onSelectProfile: (String) -> Unit,
    onSelectSection: (DiagnosticsSection) -> Unit,
    header: @Composable () -> Unit,
) {
    val guidedProfiles = scan.profiles.filter { it.id in guidedToolSummaries }
    Column(
        modifier =
            Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(
                    horizontal = RipDpiThemeTokens.layout.horizontalPadding,
                    vertical = RipDpiThemeTokens.spacing.sm,
                ),
        verticalArrangement = Arrangement.spacedBy(RipDpiThemeTokens.spacing.md),
    ) {
        header()
        if (guidedProfiles.isNotEmpty()) {
            RipDpiCard {
                guidedProfiles.forEachIndexed { index, profile ->
                    SettingsRow(
                        title = profile.name,
                        subtitle = stringResource(guidedToolSummaries.getValue(profile.id)),
                        onClick = {
                            onSelectProfile(profile.id)
                            onSelectSection(DiagnosticsSection.Scan)
                        },
                        enabled = !busy,
                        showChevron = true,
                        showDivider = index < guidedProfiles.lastIndex,
                    )
                }
            }
        }
    }
}

@Composable
internal fun DiagnosticsGuidedActions(
    state: StatusDiagnosticsUiState,
    onRecheck: () -> Unit,
    onStartVerifiedVpn: () -> Unit,
    showSummary: Boolean = true,
) {
    val audit = state.latestAudit ?: return
    var confirmStart by rememberSaveable { mutableStateOf(false) }
    val colors = RipDpiThemeTokens.colors
    Column(
        verticalArrangement =
            androidx.compose.foundation.layout.Arrangement
                .spacedBy(RipDpiThemeTokens.spacing.sm),
    ) {
        if (showSummary) {
            Text(audit.headline, style = RipDpiThemeTokens.type.bodyEmphasis, color = colors.foreground)
            Text(audit.summary, style = RipDpiThemeTokens.type.secondaryBody, color = colors.mutedForeground)
        }
        audit.comparisonSummary?.let {
            Text(it, style = RipDpiThemeTokens.type.secondaryBody, color = colors.mutedForeground)
        }
        audit.recommendationSummary?.let {
            Text(it, style = RipDpiThemeTokens.type.body, color = colors.foreground)
        }
        RipDpiButton(
            text = state.verifiedVpnAction.label,
            onClick = { confirmStart = true },
            enabled = state.verifiedVpnAction.enabled,
            loading = state.verifiedVpnAction.busy,
            variant = if (showSummary) RipDpiButtonVariant.Primary else RipDpiButtonVariant.Outline,
            modifier = Modifier.fillMaxWidth(),
        )
        Text(
            state.verifiedVpnAction.supportingText,
            style = RipDpiThemeTokens.type.caption,
            color = colors.mutedForeground,
        )
        if (showSummary) {
            RipDpiButton(
                text = stringResource(R.string.diagnostics_guided_recheck),
                onClick = onRecheck,
                enabled = state.analysisAction.enabled && !state.analysisAction.busy,
                variant = RipDpiButtonVariant.Outline,
                modifier = Modifier.fillMaxWidth(),
            )
        }
    }
    if (confirmStart) {
        RipDpiDialog(
            title = stringResource(R.string.diagnostics_guided_verify_title),
            onDismissRequest = { confirmStart = false },
            visuals = RipDpiDialogVisuals(message = stringResource(R.string.diagnostics_guided_verify_body)),
            dismissAction =
                RipDpiDialogAction(
                    stringResource(R.string.biometric_dialog_cancel),
                    { confirmStart = false },
                ),
            confirmAction =
                if (state.verifiedVpnAction.enabled) {
                    RipDpiDialogAction(stringResource(R.string.diagnostics_guided_verify_confirm), {
                        confirmStart = false
                        onStartVerifiedVpn()
                    })
                } else {
                    null
                },
        )
    }
}

@Composable
internal fun DiagnosticsVerificationResult(
    result: StatusDiagnosticsVerificationSheetUiState?,
    onDismiss: () -> Unit,
) {
    result ?: return
    RipDpiDialog(
        title = result.headline,
        onDismissRequest = onDismiss,
        visuals = RipDpiDialogVisuals(message = listOfNotNull(result.summary, result.detail).joinToString("\n\n")),
        dismissAction = RipDpiDialogAction(stringResource(R.string.action_dismiss), onDismiss),
    )
}
