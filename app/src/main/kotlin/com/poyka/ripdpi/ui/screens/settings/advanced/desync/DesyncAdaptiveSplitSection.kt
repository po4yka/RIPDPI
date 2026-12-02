package com.poyka.ripdpi.ui.screens.settings.advanced.desync

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import com.poyka.ripdpi.R
import com.poyka.ripdpi.data.strategy.AdaptiveMarkerBalanced
import com.poyka.ripdpi.data.strategy.AdaptiveMarkerEndHost
import com.poyka.ripdpi.data.strategy.AdaptiveMarkerHost
import com.poyka.ripdpi.data.strategy.AdaptiveMarkerSniExt
import com.poyka.ripdpi.data.strategy.formatOffsetExpressionLabel
import com.poyka.ripdpi.data.strategy.primaryTcpChainStep
import com.poyka.ripdpi.ui.components.buttons.RipDpiButton
import com.poyka.ripdpi.ui.components.buttons.RipDpiButtonVariant
import com.poyka.ripdpi.ui.components.cards.RadioIndicator
import com.poyka.ripdpi.ui.components.cards.RipDpiCard
import com.poyka.ripdpi.ui.components.feedback.AdvancedSection
import com.poyka.ripdpi.ui.components.feedback.RipDpiDialog
import com.poyka.ripdpi.ui.components.feedback.RipDpiDialogAction
import com.poyka.ripdpi.ui.components.feedback.RipDpiDialogVisuals
import com.poyka.ripdpi.ui.components.indicators.StatusIndicatorTone
import com.poyka.ripdpi.ui.feature.settings.AdaptiveSplitPresetCustom
import com.poyka.ripdpi.ui.feature.settings.AdaptiveSplitPresetManual
import com.poyka.ripdpi.ui.feature.settings.SettingsUiState
import com.poyka.ripdpi.ui.screens.settings.advanced.sections.AdaptiveSplitPresetUiModel
import com.poyka.ripdpi.ui.screens.settings.advanced.sections.ProfileSummaryLine
import com.poyka.ripdpi.ui.screens.settings.advanced.sections.SummaryCapsuleFlow
import com.poyka.ripdpi.ui.screens.settings.advanced.sections.SummaryCapsuleTone
import com.poyka.ripdpi.ui.theme.RipDpiThemeTokens
import com.poyka.ripdpi.ui.theme.state.RipDpiCardVariant
import com.poyka.ripdpi.ui.theme.state.RipDpiDialogTone
import kotlinx.collections.immutable.ImmutableList
import kotlinx.collections.immutable.toImmutableList

private data class AdaptiveSplitStatusContent(
    val label: String,
    val body: String,
    val tone: StatusIndicatorTone,
)

private data class AdaptiveSplitSummaryLines(
    val profile: String,
    val target: String,
    val focus: String,
    val protocols: String,
    val scope: String,
    val dsl: String,
)

@Composable
internal fun rememberAdaptiveSplitPresetOptions(
    uiState: SettingsUiState,
    includeCustom: Boolean = uiState.desync.hasCustomAdaptiveSplitPreset,
): ImmutableList<AdaptiveSplitPresetUiModel> =
    buildList<AdaptiveSplitPresetUiModel> {
        add(
            AdaptiveSplitPresetUiModel(
                value = AdaptiveSplitPresetManual,
                title = stringResource(R.string.adaptive_split_preset_manual),
                body = stringResource(R.string.adaptive_split_preset_manual_body),
            ),
        )
        add(
            AdaptiveSplitPresetUiModel(
                value = AdaptiveMarkerBalanced,
                title = stringResource(R.string.adaptive_split_preset_balanced),
                body = stringResource(R.string.adaptive_split_preset_balanced_body),
                isRecommended = true,
            ),
        )
        add(
            AdaptiveSplitPresetUiModel(
                value = AdaptiveMarkerHost,
                title = stringResource(R.string.adaptive_split_preset_host),
                body = stringResource(R.string.adaptive_split_preset_host_body),
            ),
        )
        add(
            AdaptiveSplitPresetUiModel(
                value = AdaptiveMarkerEndHost,
                title = stringResource(R.string.adaptive_split_preset_endhost),
                body = stringResource(R.string.adaptive_split_preset_endhost_body),
            ),
        )
        add(
            AdaptiveSplitPresetUiModel(
                value = AdaptiveMarkerSniExt,
                title = stringResource(R.string.adaptive_split_preset_sniext),
                body = stringResource(R.string.adaptive_split_preset_sniext_body),
            ),
        )
        if (includeCustom) {
            add(
                1,
                AdaptiveSplitPresetUiModel(
                    value = AdaptiveSplitPresetCustom,
                    title = stringResource(R.string.adaptive_split_preset_custom),
                    body =
                        stringResource(
                            R.string.adaptive_split_preset_custom_body,
                            formatOffsetExpressionLabel(uiState.desync.splitMarker),
                        ),
                ),
            )
        }
    }.toImmutableList()

@Composable
internal fun AdaptiveSplitProfileCard(
    uiState: SettingsUiState,
    onResetAdaptiveSplit: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = RipDpiThemeTokens.colors
    val spacing = RipDpiThemeTokens.spacing
    val type = RipDpiThemeTokens.type
    val status = rememberAdaptiveSplitStatus(uiState)
    val summary = adaptiveSplitSummaryLines(uiState)
    val badges = adaptiveSplitBadges(uiState)

    // Plain column, not a nested card: the section already sits in a card.
    Column(
        modifier = modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(spacing.sm),
    ) {
        Text(
            text = status.label,
            style = type.bodyEmphasis,
            color = if (status.tone == StatusIndicatorTone.Warning) colors.warning else colors.foreground,
        )
        Text(
            text = status.body,
            style = type.secondaryBody,
            color = colors.mutedForeground,
        )
        SummaryCapsuleFlow(items = badges)
        AdvancedSection(title = stringResource(R.string.action_learn_more)) {
            Column(verticalArrangement = Arrangement.spacedBy(spacing.sm)) {
                ProfileSummaryLine(
                    label = stringResource(R.string.adaptive_split_summary_label_profile),
                    value = summary.profile,
                )
                ProfileSummaryLine(
                    label = stringResource(R.string.adaptive_split_summary_label_target),
                    value = summary.target,
                )
                ProfileSummaryLine(
                    label = stringResource(R.string.adaptive_split_summary_label_focus),
                    value = summary.focus,
                )
                ProfileSummaryLine(
                    label = stringResource(R.string.adaptive_split_summary_label_protocols),
                    value = summary.protocols,
                )
                ProfileSummaryLine(
                    label = stringResource(R.string.adaptive_split_summary_label_scope),
                    value = summary.scope,
                )
                ProfileSummaryLine(
                    label = stringResource(R.string.adaptive_split_summary_label_dsl),
                    value = summary.dsl,
                )
                Text(
                    text = stringResource(R.string.adaptive_split_editor_note),
                    style = type.caption,
                    color = colors.mutedForeground,
                )
            }
        }
        if (uiState.canResetAdaptiveSplitPreset) {
            AdaptiveSplitResetAction(
                onResetAdaptiveSplit = onResetAdaptiveSplit,
                modifier = Modifier.align(Alignment.End),
            )
        }
    }
}

@Composable
private fun adaptiveSplitSummaryLines(uiState: SettingsUiState): AdaptiveSplitSummaryLines =
    AdaptiveSplitSummaryLines(
        profile = adaptiveSplitProfileSummary(uiState),
        target = adaptiveSplitTargetSummary(uiState),
        focus = adaptiveSplitFocusSummary(uiState),
        protocols = adaptiveSplitProtocolSummary(uiState),
        scope = adaptiveSplitScopeSummary(uiState),
        dsl = stringResource(R.string.adaptive_split_dsl_only_summary),
    )

@Composable
private fun adaptiveSplitProfileSummary(uiState: SettingsUiState): String =
    when (uiState.desync.adaptiveSplitPreset) {
        AdaptiveSplitPresetManual -> {
            stringResource(R.string.adaptive_split_profile_manual)
        }

        AdaptiveSplitPresetCustom -> {
            stringResource(
                R.string.adaptive_split_profile_custom,
                formatOffsetExpressionLabel(uiState.desync.splitMarker),
            )
        }

        else -> {
            formatOffsetExpressionLabel(uiState.desync.splitMarker)
        }
    }

@Composable
private fun adaptiveSplitTargetSummary(uiState: SettingsUiState): String =
    if (uiState.settings.tcpChainStepsCount > 0 && primaryTcpChainStep(uiState.desync.tcpChainSteps) != null) {
        stringResource(R.string.adaptive_split_target_chain_step)
    } else {
        stringResource(R.string.adaptive_split_target_legacy)
    }

@Composable
private fun adaptiveSplitFocusSummary(uiState: SettingsUiState): String =
    when (uiState.desync.adaptiveSplitPreset) {
        AdaptiveSplitPresetManual -> stringResource(R.string.adaptive_split_focus_manual)
        AdaptiveSplitPresetCustom -> stringResource(R.string.adaptive_split_focus_custom)
        AdaptiveMarkerBalanced -> stringResource(R.string.adaptive_split_focus_balanced)
        AdaptiveMarkerHost -> stringResource(R.string.adaptive_split_focus_host)
        AdaptiveMarkerEndHost -> stringResource(R.string.adaptive_split_focus_endhost)
        AdaptiveMarkerSniExt -> stringResource(R.string.adaptive_split_focus_sniext)
        else -> stringResource(R.string.adaptive_split_focus_custom)
    }

@Composable
private fun adaptiveSplitProtocolSummary(uiState: SettingsUiState): String =
    when {
        uiState.desyncHttpEnabled && uiState.desyncHttpsEnabled -> {
            stringResource(R.string.adaptive_split_protocol_http_https)
        }

        uiState.desyncHttpEnabled -> {
            stringResource(R.string.adaptive_split_protocol_http)
        }

        uiState.desyncHttpsEnabled -> {
            stringResource(R.string.adaptive_split_protocol_https)
        }

        else -> {
            stringResource(R.string.adaptive_split_protocol_none)
        }
    }

@Composable
private fun adaptiveSplitScopeSummary(uiState: SettingsUiState): String =
    when {
        uiState.enableCmdSettings -> stringResource(R.string.adaptive_split_scope_cli)
        !uiState.desyncEnabled -> stringResource(R.string.adaptive_split_scope_disabled)
        !uiState.desync.adaptiveSplitVisualEditorSupported -> stringResource(R.string.adaptive_split_scope_hostfake)
        uiState.desync.hasAdaptiveSplitPreset -> stringResource(R.string.adaptive_split_scope_active)
        else -> stringResource(R.string.adaptive_split_scope_manual)
    }

@Composable
private fun adaptiveSplitBadges(uiState: SettingsUiState): List<Pair<String, SummaryCapsuleTone>> =
    buildList {
        add(adaptiveSplitModeBadge(uiState))
        if (uiState.desync.hasCustomAdaptiveSplitPreset) {
            add(stringResource(R.string.adaptive_split_badge_custom) to SummaryCapsuleTone.Info)
        }
        if (uiState.desyncHttpsEnabled) {
            add(stringResource(R.string.adaptive_split_badge_https) to SummaryCapsuleTone.Info)
        }
        if (uiState.desyncHttpEnabled) {
            add(stringResource(R.string.adaptive_split_badge_http) to SummaryCapsuleTone.Info)
        }
    }

@Composable
private fun adaptiveSplitModeBadge(uiState: SettingsUiState): Pair<String, SummaryCapsuleTone> =
    if (uiState.desync.hasAdaptiveSplitPreset) {
        stringResource(R.string.adaptive_split_badge_adaptive) to SummaryCapsuleTone.Active
    } else {
        stringResource(R.string.adaptive_split_badge_manual) to SummaryCapsuleTone.Neutral
    }

@Composable
private fun AdaptiveSplitResetAction(
    onResetAdaptiveSplit: () -> Unit,
    modifier: Modifier = Modifier,
) {
    var showResetDialog by remember { mutableStateOf(false) }

    if (showResetDialog) {
        AdaptiveSplitResetDialog(
            onDismiss = { showResetDialog = false },
            onConfirm = {
                showResetDialog = false
                onResetAdaptiveSplit()
            },
        )
    }

    RipDpiButton(
        text = stringResource(R.string.adaptive_split_reset_action),
        onClick = { showResetDialog = true },
        variant = RipDpiButtonVariant.Outline,
        modifier = modifier,
    )
}

@Composable
private fun AdaptiveSplitResetDialog(
    onDismiss: () -> Unit,
    onConfirm: () -> Unit,
) {
    RipDpiDialog(
        onDismissRequest = onDismiss,
        title = stringResource(R.string.confirm_reset_adaptive_split_title),
        dismissAction =
            RipDpiDialogAction(
                label = stringResource(R.string.confirm_reset_adaptive_split_dismiss),
                onClick = onDismiss,
            ),
        confirmAction =
            RipDpiDialogAction(
                label = stringResource(R.string.confirm_reset_adaptive_split_confirm),
                destructive = true,
                onClick = onConfirm,
            ),
        visuals =
            RipDpiDialogVisuals(
                message = stringResource(R.string.confirm_reset_adaptive_split_body),
                tone = RipDpiDialogTone.Destructive,
            ),
    )
}

@Composable
private fun rememberAdaptiveSplitStatus(uiState: SettingsUiState): AdaptiveSplitStatusContent =
    when {
        uiState.enableCmdSettings -> {
            AdaptiveSplitStatusContent(
                label = stringResource(R.string.adaptive_split_cli_title),
                body = stringResource(R.string.adaptive_split_cli_body),
                tone = StatusIndicatorTone.Warning,
            )
        }

        !uiState.desync.adaptiveSplitVisualEditorSupported -> {
            AdaptiveSplitStatusContent(
                label = stringResource(R.string.adaptive_split_hostfake_title),
                body = stringResource(R.string.adaptive_split_hostfake_body),
                tone = StatusIndicatorTone.Idle,
            )
        }

        !uiState.desyncEnabled && uiState.desync.hasAdaptiveSplitPreset -> {
            AdaptiveSplitStatusContent(
                label = stringResource(R.string.adaptive_split_saved_title),
                body = stringResource(R.string.adaptive_split_saved_body),
                tone = StatusIndicatorTone.Idle,
            )
        }

        !uiState.desyncEnabled -> {
            AdaptiveSplitStatusContent(
                label = stringResource(R.string.adaptive_split_off_title),
                body = stringResource(R.string.adaptive_split_off_body),
                tone = StatusIndicatorTone.Idle,
            )
        }

        uiState.isServiceRunning && uiState.desync.hasAdaptiveSplitPreset -> {
            AdaptiveSplitStatusContent(
                label = stringResource(R.string.adaptive_split_restart_title),
                body = stringResource(R.string.adaptive_split_restart_body),
                tone = StatusIndicatorTone.Warning,
            )
        }

        uiState.desync.hasAdaptiveSplitPreset -> {
            AdaptiveSplitStatusContent(
                label = stringResource(R.string.adaptive_split_ready_title),
                body = stringResource(R.string.adaptive_split_ready_body),
                tone = StatusIndicatorTone.Active,
            )
        }

        else -> {
            AdaptiveSplitStatusContent(
                label = stringResource(R.string.adaptive_split_manual_title),
                body = stringResource(R.string.adaptive_split_manual_body),
                tone = StatusIndicatorTone.Idle,
            )
        }
    }

@Composable
internal fun AdaptiveSplitPresetSelector(
    uiState: SettingsUiState,
    presets: ImmutableList<AdaptiveSplitPresetUiModel>,
    enabled: Boolean,
    onPresetSelected: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = RipDpiThemeTokens.colors
    val spacing = RipDpiThemeTokens.spacing

    Column(
        modifier = modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(spacing.sm),
    ) {
        Text(
            text = stringResource(R.string.adaptive_split_selector_title),
            style = RipDpiThemeTokens.type.bodyEmphasis,
            color = colors.foreground,
        )
        Text(
            text = stringResource(R.string.adaptive_split_selector_body),
            style = RipDpiThemeTokens.type.secondaryBody,
            color = colors.mutedForeground,
        )
        presets.forEach { preset ->
            AdaptiveSplitPresetCard(
                preset = preset,
                selected = uiState.desync.adaptiveSplitPreset == preset.value,
                enabled = enabled && preset.value != AdaptiveSplitPresetCustom,
                onClick = { onPresetSelected(preset.value) },
            )
        }
    }
}

/** A radio card, like the DNS and VPN mode pickers: the radio marks the selection, not a fill or tag. */
@Composable
private fun AdaptiveSplitPresetCard(
    preset: AdaptiveSplitPresetUiModel,
    selected: Boolean,
    enabled: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = RipDpiThemeTokens.colors
    val type = RipDpiThemeTokens.type
    val note =
        when {
            preset.isRecommended -> stringResource(R.string.adaptive_split_preset_recommended)
            preset.value == AdaptiveSplitPresetCustom -> stringResource(R.string.adaptive_split_preset_dsl_only)
            else -> null
        }

    RipDpiCard(
        modifier =
            modifier.semantics {
                role = Role.RadioButton
                this.selected = selected
            },
        variant = RipDpiCardVariant.Outlined,
        enabled = enabled,
        onClick = onClick,
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(RipDpiThemeTokens.spacing.md),
            verticalAlignment = Alignment.Top,
        ) {
            RadioIndicator(selected = selected)
            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(RipDpiThemeTokens.spacing.xs),
            ) {
                Text(
                    text = preset.title,
                    style = type.bodyEmphasis,
                    color = colors.foreground,
                )
                note?.let {
                    Text(
                        text = it,
                        style = type.caption,
                        color = colors.mutedForeground,
                    )
                }
                Text(
                    text = preset.body,
                    style = type.secondaryBody,
                    color = colors.mutedForeground,
                )
            }
        }
    }
}
