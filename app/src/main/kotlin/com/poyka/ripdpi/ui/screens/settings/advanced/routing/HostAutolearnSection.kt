package com.poyka.ripdpi.ui.screens.settings.advanced.routing

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import com.poyka.ripdpi.R
import com.poyka.ripdpi.ui.components.buttons.RipDpiButton
import com.poyka.ripdpi.ui.components.buttons.RipDpiButtonVariant
import com.poyka.ripdpi.ui.components.cards.RipDpiCard
import com.poyka.ripdpi.ui.components.cards.SettingsRow
import com.poyka.ripdpi.ui.components.chrome.overlineText
import com.poyka.ripdpi.ui.components.feedback.RipDpiDialog
import com.poyka.ripdpi.ui.components.feedback.RipDpiDialogAction
import com.poyka.ripdpi.ui.components.feedback.RipDpiDialogVisuals
import com.poyka.ripdpi.ui.components.indicators.StatusIndicator
import com.poyka.ripdpi.ui.components.indicators.StatusIndicatorTone
import com.poyka.ripdpi.ui.components.inputs.validateIntRange
import com.poyka.ripdpi.ui.feature.settings.SettingsUiState
import com.poyka.ripdpi.ui.screens.settings.LearnedHostsRoute
import com.poyka.ripdpi.ui.screens.settings.advanced.sections.AdvancedSettingsSection
import com.poyka.ripdpi.ui.screens.settings.advanced.sections.AdvancedTextSetting
import com.poyka.ripdpi.ui.screens.settings.options.AdvancedTextSetting
import com.poyka.ripdpi.ui.screens.settings.options.AdvancedToggleSetting
import com.poyka.ripdpi.ui.screens.settings.options.advancedToggle
import com.poyka.ripdpi.ui.testing.RipDpiTestTags
import com.poyka.ripdpi.ui.theme.RipDpiIcons
import com.poyka.ripdpi.ui.theme.RipDpiThemeTokens
import com.poyka.ripdpi.ui.theme.state.RipDpiCardVariant
import com.poyka.ripdpi.ui.theme.state.RipDpiDialogTone

private const val hostAutolearnPenaltyTtlMaxHours = 24 * 30
private const val hostAutolearnMaxHosts = 50_000
private const val hostAutolearnShortAcronymMaxLength = 4

internal fun LazyListScope.hostAutolearnSection(
    uiState: SettingsUiState,
    visualEditorEnabled: Boolean,
    onToggleChanged: (AdvancedToggleSetting, Boolean) -> Unit,
    onTextConfirmed: (AdvancedTextSetting, String) -> Unit,
    onForgetLearnedHosts: () -> Unit,
) {
    item(key = "advanced_host_autolearn") {
        var showForgetDialog by remember { mutableStateOf(false) }

        if (showForgetDialog) {
            HostAutolearnForgetDialog(
                onDismiss = { showForgetDialog = false },
                onConfirm = {
                    showForgetDialog = false
                    onForgetLearnedHosts()
                },
            )
        }

        AdvancedSettingsSection(
            title = stringResource(R.string.host_autolearn_section_title),
            testTag = RipDpiTestTags.advancedSection("host_autolearn"),
        ) {
            HostAutolearnSettingsCard(
                uiState = uiState,
                visualEditorEnabled = visualEditorEnabled,
                onToggleChanged = onToggleChanged,
                onTextConfirmed = onTextConfirmed,
                onForgetClick = { showForgetDialog = true },
            )
        }
    }
}

private data class HostAutolearnStatusContent(
    val label: String,
    val body: String,
    val tone: StatusIndicatorTone,
)

private data class HostAutolearnSummaryText(
    val limits: String?,
    val runtime: String?,
    val storePresent: String?,
    val lastUpdate: String?,
)

@Composable
private fun HostAutolearnSettingsCard(
    uiState: SettingsUiState,
    visualEditorEnabled: Boolean,
    onToggleChanged: (AdvancedToggleSetting, Boolean) -> Unit,
    onTextConfirmed: (AdvancedTextSetting, String) -> Unit,
    onForgetClick: () -> Unit,
) {
    val colors = RipDpiThemeTokens.colors
    val spacing = RipDpiThemeTokens.spacing

    RipDpiCard {
        HostAutolearnEnabledRow(
            uiState = uiState,
            visualEditorEnabled = visualEditorEnabled,
            onToggleChanged = onToggleChanged,
        )
        HostAutolearnStatusCard(
            uiState = uiState,
            modifier = Modifier.padding(top = spacing.xs, bottom = spacing.sm),
        )
        if (uiState.autolearn.hostAutolearnEnabled) {
            HorizontalDivider(color = colors.divider)
            HostAutolearnTextSettings(
                uiState = uiState,
                visualEditorEnabled = visualEditorEnabled,
                onTextConfirmed = onTextConfirmed,
            )
        }
        HostAutolearnFooter(
            uiState = uiState,
            onForgetClick = onForgetClick,
        )
    }
}

@Composable
private fun HostAutolearnEnabledRow(
    uiState: SettingsUiState,
    visualEditorEnabled: Boolean,
    onToggleChanged: (AdvancedToggleSetting, Boolean) -> Unit,
) {
    SettingsRow(
        title = stringResource(R.string.host_autolearn_enabled_title),
        subtitle = stringResource(R.string.host_autolearn_enabled_body),
        checked = uiState.autolearn.hostAutolearnEnabled,
        onCheckedChange = { onToggleChanged(AdvancedToggleSetting.HostAutolearnEnabled, it) },
        enabled = visualEditorEnabled,
        showDivider = uiState.autolearn.hostAutolearnEnabled,
        testTag = RipDpiTestTags.advancedToggle(AdvancedToggleSetting.HostAutolearnEnabled),
    )
}

@Composable
private fun HostAutolearnTextSettings(
    uiState: SettingsUiState,
    visualEditorEnabled: Boolean,
    onTextConfirmed: (AdvancedTextSetting, String) -> Unit,
) {
    val numericKeyboard =
        KeyboardOptions(
            keyboardType = KeyboardType.Number,
            imeAction = ImeAction.Done,
        )
    AdvancedTextSetting(
        title = stringResource(R.string.host_autolearn_penalty_ttl_title),
        description = stringResource(R.string.host_autolearn_penalty_ttl_body),
        value = uiState.autolearn.hostAutolearnPenaltyTtlHours.toString(),
        enabled = visualEditorEnabled,
        validator = { validateIntRange(it, 1, hostAutolearnPenaltyTtlMaxHours) },
        invalidMessage = stringResource(R.string.config_error_out_of_range),
        disabledMessage = stringResource(R.string.advanced_settings_visual_controls_disabled),
        keyboardOptions = numericKeyboard,
        setting = AdvancedTextSetting.HostAutolearnPenaltyTtlHours,
        onConfirm = onTextConfirmed,
        showDivider = true,
    )
    AdvancedTextSetting(
        title = stringResource(R.string.host_autolearn_max_hosts_title),
        description = stringResource(R.string.host_autolearn_max_hosts_body),
        value = uiState.autolearn.hostAutolearnMaxHosts.toString(),
        enabled = visualEditorEnabled,
        validator = { validateIntRange(it, 1, hostAutolearnMaxHosts) },
        invalidMessage = stringResource(R.string.config_error_out_of_range),
        disabledMessage = stringResource(R.string.advanced_settings_visual_controls_disabled),
        keyboardOptions = numericKeyboard,
        setting = AdvancedTextSetting.HostAutolearnMaxHosts,
        onConfirm = onTextConfirmed,
        showDivider = true,
    )
}

@Composable
private fun HostAutolearnFooter(
    uiState: SettingsUiState,
    onForgetClick: () -> Unit,
) {
    val colors = RipDpiThemeTokens.colors
    var showHosts by remember { mutableStateOf(false) }
    val hostsTitle =
        if (uiState.enableCmdSettings) {
            stringResource(R.string.host_autolearn_default_store)
        } else {
            stringResource(R.string.host_autolearn_entries)
        }
    SettingsRow(
        title = hostsTitle,
        onClick = { showHosts = true },
        showChevron = true,
    )
    if (showHosts) {
        LearnedHostsRoute(onDismiss = { showHosts = false }, title = hostsTitle)
    }

    Text(
        text = stringResource(R.string.host_autolearn_helper),
        style = RipDpiThemeTokens.type.caption,
        color = colors.mutedForeground,
    )
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.End,
    ) {
        RipDpiButton(
            text = stringResource(R.string.host_autolearn_forget_action),
            onClick = onForgetClick,
            enabled = uiState.canForgetLearnedHosts,
            variant = RipDpiButtonVariant.Destructive,
            trailingIcon = RipDpiIcons.Close,
        )
    }
    Text(
        text = hostAutolearnResetHint(uiState),
        style = RipDpiThemeTokens.type.caption,
        color = colors.mutedForeground,
    )
}

@Composable
private fun HostAutolearnForgetDialog(
    onDismiss: () -> Unit,
    onConfirm: () -> Unit,
) {
    RipDpiDialog(
        onDismissRequest = onDismiss,
        title = stringResource(R.string.confirm_forget_learned_hosts_title),
        dismissAction =
            RipDpiDialogAction(
                label = stringResource(R.string.confirm_forget_learned_hosts_dismiss),
                onClick = onDismiss,
            ),
        confirmAction =
            RipDpiDialogAction(
                label = stringResource(R.string.confirm_forget_learned_hosts_confirm),
                destructive = true,
                onClick = onConfirm,
            ),
        visuals =
            RipDpiDialogVisuals(
                message = stringResource(R.string.confirm_forget_learned_hosts_body),
                tone = RipDpiDialogTone.Destructive,
            ),
    )
}

@Composable
private fun HostAutolearnStatusCard(
    uiState: SettingsUiState,
    modifier: Modifier = Modifier,
) {
    val colors = RipDpiThemeTokens.colors
    val spacing = RipDpiThemeTokens.spacing
    val type = RipDpiThemeTokens.type
    val status = rememberHostAutolearnStatus(uiState)
    val summary = hostAutolearnSummaryText(uiState)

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
        summary.limits?.let {
            Text(
                text = it,
                style = type.caption,
                color = colors.mutedForeground,
            )
        }
        if (summary.runtime != null) {
            Text(
                text = summary.runtime,
                style = type.caption,
                color = colors.foreground,
            )
        } else if (summary.storePresent != null) {
            Text(
                text = summary.storePresent,
                style = type.caption,
                color = colors.foreground,
            )
        }
        summary.lastUpdate?.let {
            Column(verticalArrangement = Arrangement.spacedBy(spacing.xs)) {
                Text(
                    text = overlineText(stringResource(R.string.host_autolearn_last_update_label)),
                    style = type.sectionTitle,
                    color = colors.mutedForeground,
                )
                Text(
                    text = it,
                    style = type.secondaryBody,
                    color = colors.foreground,
                )
            }
        }
    }
}

@Composable
private fun hostAutolearnSummaryText(uiState: SettingsUiState): HostAutolearnSummaryText =
    HostAutolearnSummaryText(
        limits = hostAutolearnLimitsSummary(uiState),
        runtime = hostAutolearnRuntimeSummary(uiState),
        storePresent = hostAutolearnStorePresentSummary(uiState),
        lastUpdate = hostAutolearnLastUpdate(uiState),
    )

@Composable
private fun hostAutolearnRuntimeSummary(uiState: SettingsUiState): String? =
    if (hostAutolearnHasRuntimeActivity(uiState)) {
        stringResource(
            R.string.host_autolearn_runtime_summary,
            uiState.autolearn.hostAutolearnLearnedHostCount,
            uiState.autolearn.hostAutolearnPenalizedHostCount,
            uiState.autolearn.hostAutolearnBlockedHostCount,
        )
    } else {
        null
    }

private fun hostAutolearnHasRuntimeActivity(uiState: SettingsUiState): Boolean =
    uiState.isServiceRunning &&
        (
            uiState.autolearn.hostAutolearnRuntimeEnabled ||
                uiState.autolearn.hostAutolearnLearnedHostCount > 0 ||
                uiState.autolearn.hostAutolearnBlockedHostCount > 0
        )

@Composable
private fun hostAutolearnLimitsSummary(uiState: SettingsUiState): String? =
    if (uiState.enableCmdSettings) {
        null
    } else {
        pluralStringResource(
            R.plurals.host_autolearn_limits_summary,
            uiState.autolearn.hostAutolearnMaxHosts,
            uiState.autolearn.hostAutolearnPenaltyTtlHours,
            uiState.autolearn.hostAutolearnMaxHosts,
        )
    }

@Composable
private fun hostAutolearnStorePresentSummary(uiState: SettingsUiState): String? =
    if (uiState.autolearn.hostAutolearnStorePresent && !uiState.enableCmdSettings) {
        stringResource(R.string.host_autolearn_store_present_summary)
    } else {
        null
    }

@Composable
private fun rememberHostAutolearnStatus(uiState: SettingsUiState): HostAutolearnStatusContent =
    when {
        uiState.enableCmdSettings && uiState.isServiceRunning && uiState.autolearn.hostAutolearnRuntimeEnabled -> {
            HostAutolearnStatusContent(
                label = stringResource(R.string.host_autolearn_live_status_title),
                body = stringResource(R.string.host_autolearn_cli_live_status_body),
                tone = StatusIndicatorTone.Active,
            )
        }

        uiState.enableCmdSettings -> {
            HostAutolearnStatusContent(
                label = stringResource(R.string.host_autolearn_cli_status_title),
                body = stringResource(R.string.host_autolearn_cli_status_body),
                tone = StatusIndicatorTone.Warning,
            )
        }

        uiState.isServiceRunning && uiState.autolearn.hostAutolearnEnabled &&
            uiState.autolearn.hostAutolearnRuntimeEnabled -> {
            HostAutolearnStatusContent(
                label = stringResource(R.string.host_autolearn_live_status_title),
                body = stringResource(R.string.host_autolearn_live_status_body),
                tone = StatusIndicatorTone.Active,
            )
        }

        uiState.isServiceRunning && uiState.autolearn.hostAutolearnEnabled -> {
            HostAutolearnStatusContent(
                label = stringResource(R.string.host_autolearn_pending_enable_title),
                body = stringResource(R.string.host_autolearn_pending_enable_body),
                tone = StatusIndicatorTone.Warning,
            )
        }

        uiState.isServiceRunning && uiState.autolearn.hostAutolearnRuntimeEnabled -> {
            HostAutolearnStatusContent(
                label = stringResource(R.string.host_autolearn_pending_disable_title),
                body = stringResource(R.string.host_autolearn_pending_disable_body),
                tone = StatusIndicatorTone.Warning,
            )
        }

        uiState.autolearn.hostAutolearnEnabled -> {
            HostAutolearnStatusContent(
                label = stringResource(R.string.host_autolearn_ready_title),
                body = stringResource(R.string.host_autolearn_ready_body),
                tone = StatusIndicatorTone.Active,
            )
        }

        uiState.autolearn.hostAutolearnStorePresent -> {
            HostAutolearnStatusContent(
                label = stringResource(R.string.host_autolearn_store_title),
                body = stringResource(R.string.host_autolearn_store_body),
                tone = StatusIndicatorTone.Idle,
            )
        }

        else -> {
            HostAutolearnStatusContent(
                label = stringResource(R.string.host_autolearn_off_title),
                body = stringResource(R.string.host_autolearn_off_body),
                tone = StatusIndicatorTone.Idle,
            )
        }
    }

@Composable
private fun hostAutolearnResetHint(uiState: SettingsUiState): String =
    when {
        uiState.enableCmdSettings -> {
            stringResource(R.string.host_autolearn_reset_hint_cli)
        }

        !uiState.autolearn.hostAutolearnStorePresent &&
            (uiState.autolearn.hostAutolearnEnabled || uiState.autolearn.hostAutolearnRuntimeEnabled) -> {
            stringResource(R.string.host_autolearn_reset_hint_waiting)
        }

        !uiState.autolearn.hostAutolearnStorePresent -> {
            stringResource(R.string.host_autolearn_reset_hint_empty)
        }

        uiState.isServiceRunning -> {
            stringResource(R.string.host_autolearn_reset_hint_running)
        }

        else -> {
            stringResource(R.string.host_autolearn_reset_hint_ready)
        }
    }

@Composable
private fun hostAutolearnLastUpdate(uiState: SettingsUiState): String? {
    val rawAction = uiState.autolearn.hostAutolearnLastAction
    val action =
        when (rawAction) {
            "host_promoted" -> stringResource(R.string.host_autolearn_action_host_promoted)
            "group_penalized" -> stringResource(R.string.host_autolearn_action_group_penalized)
            "host_blocked" -> stringResource(R.string.host_autolearn_action_host_blocked)
            "store_reset" -> stringResource(R.string.host_autolearn_action_store_reset)
            else -> null
        } ?: return null

    val host = uiState.autolearn.hostAutolearnLastHost?.takeIf { it.isNotBlank() }
    val group =
        uiState.autolearn.hostAutolearnLastGroup?.let {
            stringResource(
                R.string.host_autolearn_route_group,
                it,
            )
        }
    val blockSignal =
        uiState.autolearn.hostAutolearnLastBlockSignal
            ?.takeIf { it.isNotBlank() }
            ?.let { hostAutolearnBlockSignalLabel(it) }
    val blockProvider =
        uiState.autolearn.hostAutolearnLastBlockProvider
            ?.takeIf { it.isNotBlank() }
            ?.let(::hostAutolearnBlockProviderLabel)
    val blockDetails =
        if (rawAction == "host_blocked" || uiState.autolearn.hostAutolearnBlockedHostCount > 0) {
            listOfNotNull(blockSignal, blockProvider)
        } else {
            emptyList()
        }
    val details =
        if (rawAction == "host_blocked") {
            listOfNotNull(action, host) + blockDetails
        } else {
            listOfNotNull(action, host, group) + blockDetails
        }
    return details.joinToString(" · ")
}

@Composable
internal fun hostAutolearnBlockSignalLabel(signal: String): String =
    when (signal) {
        "http_blockpage" -> stringResource(R.string.block_signal_http_blockpage)
        "http_redirect" -> stringResource(R.string.block_signal_http_redirect)
        "tls_alert" -> stringResource(R.string.block_signal_tls_alert)
        "silent_drop" -> stringResource(R.string.block_signal_silent_drop)
        "tcp_reset" -> stringResource(R.string.block_signal_tcp_reset)
        "connection_freeze" -> stringResource(R.string.block_signal_connection_freeze)
        "quic_breakage" -> stringResource(R.string.block_signal_quic_breakage)
        "tcp_retransmissions" -> stringResource(R.string.block_signal_tcp_retransmissions)
        else -> signal.replace('_', ' ')
    }

internal fun hostAutolearnBlockProviderLabel(provider: String): String {
    val normalized = provider.trim()
    val isShortAcronym =
        normalized.none { it == '_' || it == '-' || it == ' ' } &&
            normalized.length <= hostAutolearnShortAcronymMaxLength
    return when {
        normalized.isEmpty() -> {
            provider
        }

        isShortAcronym -> {
            normalized.uppercase()
        }

        else -> {
            normalized
                .split('_', '-', ' ')
                .filter { it.isNotBlank() }
                .joinToString(" ") { token ->
                    token.lowercase().replaceFirstChar { char -> char.uppercase() }
                }
        }
    }
}
