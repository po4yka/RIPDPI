package com.poyka.ripdpi.ui.screens.settings.advanced.routing

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import com.poyka.ripdpi.R
import com.poyka.ripdpi.data.HostPackApplyModeMerge
import com.poyka.ripdpi.data.HostPackApplyModeReplace
import com.poyka.ripdpi.data.HostPackCatalogSourceDownloaded
import com.poyka.ripdpi.data.HostPackPreset
import com.poyka.ripdpi.data.HostPackTargetBlacklist
import com.poyka.ripdpi.data.HostPackTargetWhitelist
import com.poyka.ripdpi.platform.locale.deviceIs24HourFormat
import com.poyka.ripdpi.platform.locale.formatLocalizedTimestamp
import com.poyka.ripdpi.ui.components.buttons.RipDpiButton
import com.poyka.ripdpi.ui.components.buttons.RipDpiButtonVariant
import com.poyka.ripdpi.ui.components.cards.PresetCard
import com.poyka.ripdpi.ui.components.cards.RipDpiCard
import com.poyka.ripdpi.ui.components.feedback.RipDpiDialog
import com.poyka.ripdpi.ui.components.feedback.RipDpiDialogAction
import com.poyka.ripdpi.ui.components.feedback.RipDpiDialogVisuals
import com.poyka.ripdpi.ui.components.indicators.StatusIndicator
import com.poyka.ripdpi.ui.components.indicators.StatusIndicatorTone
import com.poyka.ripdpi.ui.components.inputs.RipDpiDropdown
import com.poyka.ripdpi.ui.components.inputs.RipDpiDropdownOption
import com.poyka.ripdpi.ui.feature.settings.SettingsUiState
import com.poyka.ripdpi.ui.feature.settings.hosts.HostPackCatalogUiState
import com.poyka.ripdpi.ui.screens.settings.HostPackCoveragePreview
import com.poyka.ripdpi.ui.screens.settings.advanced.sections.AdvancedDropdownSetting
import com.poyka.ripdpi.ui.screens.settings.advanced.sections.AdvancedSettingsSection
import com.poyka.ripdpi.ui.screens.settings.advanced.sections.AdvancedTextSetting
import com.poyka.ripdpi.ui.screens.settings.advanced.sections.ProfileSummaryLine
import com.poyka.ripdpi.ui.screens.settings.advanced.sections.SummaryCapsuleFlow
import com.poyka.ripdpi.ui.screens.settings.advanced.sections.SummaryCapsuleTone
import com.poyka.ripdpi.ui.screens.settings.options.AdvancedOptionSetting
import com.poyka.ripdpi.ui.screens.settings.options.AdvancedTextSetting
import com.poyka.ripdpi.ui.screens.settings.rememberHostPackRuleChanges
import com.poyka.ripdpi.ui.testing.RipDpiTestTags
import com.poyka.ripdpi.ui.testing.ripDpiTestTag
import com.poyka.ripdpi.ui.theme.RipDpiThemeTokens
import com.poyka.ripdpi.ui.theme.state.RipDpiCardVariant
import kotlinx.collections.immutable.ImmutableList
import kotlinx.collections.immutable.persistentListOf

internal fun LazyListScope.hostsSection(
    uiState: SettingsUiState,
    hostPackCatalog: HostPackCatalogUiState,
    visualEditorEnabled: Boolean,
    hostPackApplyControlsEnabled: Boolean,
    hostsOptions: ImmutableList<RipDpiDropdownOption<String>>,
    pendingHostPack: HostPackPreset?,
    onPresetSelected: (HostPackPreset) -> Unit,
    onRefreshHostPackCatalog: () -> Unit,
    onOptionSelected: (AdvancedOptionSetting, String) -> Unit,
    onTextConfirmed: (AdvancedTextSetting, String) -> Unit,
) {
    item(key = "advanced_hosts") {
        val colors = RipDpiThemeTokens.colors
        val spacing = RipDpiThemeTokens.spacing

        AdvancedSettingsSection(
            title = stringResource(R.string.ripdpi_hosts_mode_setting),
            testTag = RipDpiTestTags.advancedSection("hosts"),
        ) {
            Column(verticalArrangement = Arrangement.spacedBy(spacing.md)) {
                HostPackCatalogStatusCard(
                    hostPackCatalog = hostPackCatalog,
                    onRefreshCatalog = onRefreshHostPackCatalog,
                )
                RipDpiCard {
                    if (hostPackCatalog.presets.isNotEmpty()) {
                        HostPackPresetSelector(
                            presets = hostPackCatalog.presets,
                            enabled = hostPackApplyControlsEnabled,
                            selectedPresetId = pendingHostPack?.id,
                            onPresetSelected = onPresetSelected,
                        )
                        if (!hostPackApplyControlsEnabled) {
                            Text(
                                text = stringResource(R.string.advanced_settings_visual_controls_disabled),
                                style = RipDpiThemeTokens.type.caption,
                                color = colors.mutedForeground,
                            )
                        }
                        Text(
                            text = stringResource(R.string.host_pack_semantics_note),
                            style = RipDpiThemeTokens.type.caption,
                            color = colors.mutedForeground,
                        )
                        HorizontalDivider(color = colors.divider)
                    }
                    AdvancedDropdownSetting(
                        title = stringResource(R.string.ripdpi_hosts_mode_setting),
                        value = uiState.hostsMode,
                        enabled = visualEditorEnabled,
                        options = hostsOptions,
                        setting = AdvancedOptionSetting.HostsMode,
                        onSelected = onOptionSelected,
                        showDivider = uiState.hostsMode != "disable",
                    )
                    when (uiState.hostsMode) {
                        "blacklist" -> {
                            HostListEditor(
                                title = stringResource(R.string.ripdpi_hosts_blacklist_setting),
                                value = uiState.hostsBlacklist,
                                enabled = visualEditorEnabled,
                                setting = AdvancedTextSetting.HostsBlacklist,
                                onConfirm = onTextConfirmed,
                            )
                        }

                        "whitelist" -> {
                            HostListEditor(
                                title = stringResource(R.string.ripdpi_hosts_whitelist_setting),
                                value = uiState.hostsWhitelist,
                                enabled = visualEditorEnabled,
                                setting = AdvancedTextSetting.HostsWhitelist,
                                onConfirm = onTextConfirmed,
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun HostListEditor(
    title: String,
    value: String,
    enabled: Boolean,
    setting: AdvancedTextSetting,
    onConfirm: (AdvancedTextSetting, String) -> Unit,
) {
    AdvancedTextSetting(
        title = title,
        value = value,
        description = stringResource(R.string.ripdpi_hosts_rule_syntax),
        enabled = enabled,
        multiline = true,
        disabledMessage = stringResource(R.string.advanced_settings_visual_controls_disabled),
        setting = setting,
        onConfirm = onConfirm,
    )
}

private data class HostPackCatalogStatusContent(
    val label: String,
    val body: String,
    val tone: StatusIndicatorTone,
)

private data class HostPackCatalogMetadata(
    val generatedAt: String?,
    val lastFetchedAt: String?,
    val lastRefreshAttempt: String?,
)

@Composable
internal fun HostPackCatalogStatusCard(
    hostPackCatalog: HostPackCatalogUiState,
    onRefreshCatalog: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = RipDpiThemeTokens.colors
    val spacing = RipDpiThemeTokens.spacing
    val type = RipDpiThemeTokens.type
    val status = rememberHostPackCatalogStatus(hostPackCatalog)
    val metadata = rememberHostPackCatalogMetadata(hostPackCatalog)
    val badges = hostPackCatalogBadges(hostPackCatalog)

    RipDpiCard(
        modifier = modifier,
        variant = RipDpiCardVariant.Tonal,
    ) {
        StatusIndicator(
            label = status.label,
            tone = status.tone,
        )
        Text(
            text = status.body,
            style = type.secondaryBody,
            color = colors.foreground,
        )
        SummaryCapsuleFlow(items = badges)
        metadata.generatedAt?.let {
            ProfileSummaryLine(
                label = stringResource(R.string.host_pack_snapshot_built_label),
                value = it,
            )
        }
        ProfileSummaryLine(
            label = stringResource(R.string.host_pack_last_fetch_label),
            value = metadata.lastFetchedAt ?: stringResource(R.string.host_pack_last_fetch_never),
        )
        ProfileSummaryLine(
            label = stringResource(R.string.host_pack_last_refresh_attempt_label),
            value = metadata.lastRefreshAttempt ?: stringResource(R.string.host_pack_last_refresh_attempt_never),
        )
        hostPackCatalog.lastRefreshFailureMessage
            ?.takeIf { hostPackCatalog.lastRefreshFailureCode != null }
            ?.let { detail ->
                Text(
                    text = detail,
                    style = type.caption,
                    color = colors.mutedForeground,
                )
            }
        Text(
            text = stringResource(R.string.host_pack_refresh_source_hint),
            style = type.caption,
            color = colors.mutedForeground,
        )
        HostPackRefreshButton(
            hostPackCatalog = hostPackCatalog,
            onRefreshCatalog = onRefreshCatalog,
        )
    }
}

@Composable
private fun rememberHostPackCatalogMetadata(hostPackCatalog: HostPackCatalogUiState): HostPackCatalogMetadata {
    val locale = LocalConfiguration.current.locales[0]
    val is24Hour = deviceIs24HourFormat()
    val generatedAt =
        remember(hostPackCatalog.snapshot.catalog.generatedAt, locale, is24Hour) {
            formatHostPackGeneratedAt(hostPackCatalog.snapshot.catalog.generatedAt, locale, is24Hour)
        }
    val lastFetchedAt =
        remember(hostPackCatalog.snapshot.lastFetchedAtEpochMillis, locale, is24Hour) {
            hostPackCatalog.snapshot.lastFetchedAtEpochMillis?.let { formatLocalizedTimestamp(it, locale, is24Hour) }
        }
    val lastRefreshAttempt =
        remember(hostPackCatalog.lastRefreshAttemptAtEpochMillis, locale, is24Hour) {
            hostPackCatalog.lastRefreshAttemptAtEpochMillis?.let { formatLocalizedTimestamp(it, locale, is24Hour) }
        }
    return HostPackCatalogMetadata(
        generatedAt = generatedAt,
        lastFetchedAt = lastFetchedAt,
        lastRefreshAttempt = lastRefreshAttempt,
    )
}

@Composable
private fun hostPackCatalogBadges(hostPackCatalog: HostPackCatalogUiState): List<Pair<String, SummaryCapsuleTone>> =
    listOf(
        hostPackCatalogSourceBadge(hostPackCatalog),
        pluralStringResource(
            R.plurals.host_pack_packs_badge,
            hostPackCatalog.snapshot.packs.size,
            hostPackCatalog.snapshot.packs.size,
        ) to
            SummaryCapsuleTone.Neutral,
        hostPackCatalogFreshnessBadge(hostPackCatalog),
    )

@Composable
private fun hostPackCatalogSourceBadge(hostPackCatalog: HostPackCatalogUiState): Pair<String, SummaryCapsuleTone> =
    if (hostPackCatalog.snapshot.source == HostPackCatalogSourceDownloaded) {
        stringResource(R.string.host_pack_badge_downloaded) to SummaryCapsuleTone.Active
    } else {
        stringResource(R.string.host_pack_badge_bundled) to SummaryCapsuleTone.Info
    }

@Composable
private fun hostPackCatalogFreshnessBadge(hostPackCatalog: HostPackCatalogUiState): Pair<String, SummaryCapsuleTone> =
    if (hostPackCatalog.snapshot.lastFetchedAtEpochMillis != null) {
        stringResource(R.string.host_pack_badge_checksum_verified) to SummaryCapsuleTone.Active
    } else {
        stringResource(R.string.host_pack_badge_offline_snapshot) to SummaryCapsuleTone.Neutral
    }

@Composable
private fun HostPackRefreshButton(
    hostPackCatalog: HostPackCatalogUiState,
    onRefreshCatalog: () -> Unit,
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.End,
    ) {
        RipDpiButton(
            text =
                if (hostPackCatalog.isRefreshing) {
                    stringResource(R.string.host_pack_refresh_in_progress)
                } else {
                    stringResource(R.string.host_pack_refresh_action)
                },
            onClick = onRefreshCatalog,
            enabled = hostPackRefreshEnabled(hostPackCatalog),
            loading = hostPackCatalog.isRefreshing,
            variant = RipDpiButtonVariant.Outline,
        )
    }
}

@Composable
private fun rememberHostPackCatalogStatus(hostPackCatalog: HostPackCatalogUiState): HostPackCatalogStatusContent =
    hostPackCatalogStatusSpec(hostPackCatalog).let { spec ->
        HostPackCatalogStatusContent(
            label = stringResource(spec.labelResId),
            body = stringResource(spec.bodyResId),
            tone = spec.tone,
        )
    }

@Composable
private fun HostPackPresetSelector(
    presets: List<HostPackPreset>,
    enabled: Boolean,
    selectedPresetId: String?,
    onPresetSelected: (HostPackPreset) -> Unit,
    modifier: Modifier = Modifier,
) {
    val spacing = RipDpiThemeTokens.spacing
    val colors = RipDpiThemeTokens.colors
    val type = RipDpiThemeTokens.type

    Column(
        modifier = modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(spacing.sm),
    ) {
        Text(
            text = stringResource(R.string.host_pack_presets_title),
            style = type.bodyEmphasis,
            color = colors.foreground,
        )
        Text(
            text = stringResource(R.string.host_pack_presets_body),
            style = type.secondaryBody,
            color = colors.mutedForeground,
        )
        presets.forEach { preset ->
            HostPackPresetCard(
                preset = preset,
                enabled = enabled,
                selected = selectedPresetId == preset.id,
                onClick = { onPresetSelected(preset) },
            )
        }
    }
}

@Composable
internal fun HostPackPresetCard(
    preset: HostPackPreset,
    enabled: Boolean,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val sourceSummary = hostPackSourceSummary(preset)
    val presetDescription = hostPackDescriptionResId(preset)?.let { stringResource(it) } ?: preset.description
    val description =
        if (sourceSummary.isBlank()) {
            presetDescription
        } else {
            stringResource(R.string.host_pack_preset_body, presetDescription, sourceSummary)
        }

    PresetCard(
        title = preset.title,
        description = description,
        modifier = modifier.ripDpiTestTag(RipDpiTestTags.hostPackPreset(preset.id)),
        badgeText =
            (preset.hostCount.takeIf { it > 0 } ?: preset.hosts.size).let { hostCount ->
                pluralStringResource(R.plurals.host_pack_hosts_count, hostCount, hostCount)
            },
        selected = selected,
        enabled = enabled,
        onClick = onClick,
    )
}

@Composable
internal fun HostPackApplyDialog(
    uiState: SettingsUiState,
    preset: HostPackPreset,
    targetMode: String,
    applyMode: String,
    onTargetModeChanged: (String) -> Unit,
    onApplyModeChanged: (String) -> Unit,
    onDismiss: () -> Unit,
    onApply: () -> Unit,
) {
    val changes = rememberHostPackRuleChanges(uiState, preset, targetMode, applyMode)
    RipDpiDialog(
        onDismissRequest = onDismiss,
        title = stringResource(R.string.host_pack_apply_dialog_title, preset.title),
        dialogTestTag = RipDpiTestTags.HostPackApplyDialog,
        dismissAction =
            RipDpiDialogAction(
                label = stringResource(R.string.host_pack_apply_dismiss),
                onClick = onDismiss,
                testTag = RipDpiTestTags.HostPackApplyDismiss,
            ),
        confirmAction =
            changes?.let {
                RipDpiDialogAction(
                    label = stringResource(R.string.host_pack_apply_confirm),
                    onClick = onApply,
                    testTag = RipDpiTestTags.HostPackApplyConfirm,
                )
            },
        visuals =
            RipDpiDialogVisuals(
                message = stringResource(R.string.host_pack_apply_dialog_message),
            ),
    ) {
        HostPackApplyDialogContent(
            preset = preset,
            targetMode = targetMode,
            applyMode = applyMode,
            onTargetModeChanged = onTargetModeChanged,
            onApplyModeChanged = onApplyModeChanged,
        )
        HostPackCoveragePreview(uiState.hostsMode, targetMode, changes)
    }
}

@Composable
private fun HostPackApplyDialogContent(
    preset: HostPackPreset,
    targetMode: String,
    applyMode: String,
    onTargetModeChanged: (String) -> Unit,
    onApplyModeChanged: (String) -> Unit,
) {
    Column(
        verticalArrangement = Arrangement.spacedBy(RipDpiThemeTokens.spacing.md),
    ) {
        Text(
            text = hostPackApplySummary(preset),
            style = RipDpiThemeTokens.type.caption,
            color = RipDpiThemeTokens.colors.mutedForeground,
        )
        HostPackDialogDropdown(
            title = stringResource(R.string.host_pack_target_title),
            value = targetMode,
            options = rememberHostPackTargetOptions(),
            onSelected = onTargetModeChanged,
            testTag = RipDpiTestTags.HostPackTargetDropdown,
            optionTagForValue = RipDpiTestTags.hostPackTargetOption,
        )
        HostPackDialogDropdown(
            title = stringResource(R.string.host_pack_action_title),
            value = applyMode,
            options = rememberHostPackApplyModeOptions(),
            onSelected = onApplyModeChanged,
            testTag = RipDpiTestTags.HostPackApplyModeDropdown,
            optionTagForValue = RipDpiTestTags.hostPackApplyModeOption,
        )
    }
}

@Composable
private fun rememberHostPackTargetOptions(): ImmutableList<RipDpiDropdownOption<String>> {
    val blacklistLabel = stringResource(R.string.host_pack_target_blacklist)
    val whitelistLabel = stringResource(R.string.host_pack_target_whitelist)
    return remember(blacklistLabel, whitelistLabel) {
        persistentListOf(
            RipDpiDropdownOption(value = HostPackTargetBlacklist, label = blacklistLabel),
            RipDpiDropdownOption(value = HostPackTargetWhitelist, label = whitelistLabel),
        )
    }
}

@Composable
private fun rememberHostPackApplyModeOptions(): ImmutableList<RipDpiDropdownOption<String>> {
    val mergeLabel = stringResource(R.string.host_pack_apply_merge)
    val replaceLabel = stringResource(R.string.host_pack_apply_replace)
    return remember(mergeLabel, replaceLabel) {
        persistentListOf(
            RipDpiDropdownOption(value = HostPackApplyModeMerge, label = mergeLabel),
            RipDpiDropdownOption(value = HostPackApplyModeReplace, label = replaceLabel),
        )
    }
}

@Composable
private fun hostPackApplySummary(preset: HostPackPreset): String {
    val sourceSummary = hostPackSourceSummary(preset)
    val hostCount = preset.hostCount.takeIf { it > 0 } ?: preset.hosts.size
    return if (sourceSummary.isBlank()) {
        pluralStringResource(R.plurals.host_pack_hosts_count, hostCount, hostCount)
    } else {
        pluralStringResource(R.plurals.host_pack_apply_summary, hostCount, hostCount, sourceSummary)
    }
}

@Composable
private fun HostPackDialogDropdown(
    title: String,
    value: String,
    options: ImmutableList<RipDpiDropdownOption<String>>,
    onSelected: (String) -> Unit,
    modifier: Modifier = Modifier,
    testTag: String? = null,
    optionTagForValue: ((String) -> String)? = null,
) {
    val spacing = RipDpiThemeTokens.spacing
    val colors = RipDpiThemeTokens.colors
    val type = RipDpiThemeTokens.type

    Column(
        modifier = modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(spacing.xs),
    ) {
        Text(
            text = title,
            style = type.bodyEmphasis,
            color = colors.foreground,
        )
        RipDpiDropdown(
            options = options,
            selectedValue = value,
            onValueSelected = onSelected,
            testTag = testTag,
            optionTagForValue = optionTagForValue,
        )
    }
}
