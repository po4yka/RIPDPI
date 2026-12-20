package com.poyka.ripdpi.ui.screens.settings.preferences

import androidx.annotation.StringRes
import androidx.biometric.BiometricManager
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.input.KeyboardActionHandler
import androidx.compose.foundation.text.input.TextObfuscationMode
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringArrayResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import com.poyka.ripdpi.R
import com.poyka.ripdpi.platform.launcher.LauncherIconManager
import com.poyka.ripdpi.platform.permissions.PermissionStatus
import com.poyka.ripdpi.platform.permissions.PermissionSummaryUiState
import com.poyka.ripdpi.ui.components.buttons.RipDpiButton
import com.poyka.ripdpi.ui.components.buttons.RipDpiButtonVariant
import com.poyka.ripdpi.ui.components.cards.RipDpiCard
import com.poyka.ripdpi.ui.components.cards.SettingsRow
import com.poyka.ripdpi.ui.components.feedback.AdvancedSection
import com.poyka.ripdpi.ui.components.feedback.WarningBanner
import com.poyka.ripdpi.ui.components.inputs.RipDpiDropdown
import com.poyka.ripdpi.ui.components.inputs.RipDpiDropdownLabels
import com.poyka.ripdpi.ui.components.inputs.RipDpiDropdownOption
import com.poyka.ripdpi.ui.components.inputs.RipDpiTextField
import com.poyka.ripdpi.ui.components.inputs.RipDpiTextFieldBehavior
import com.poyka.ripdpi.ui.components.inputs.RipDpiTextFieldDecoration
import com.poyka.ripdpi.ui.components.navigation.SettingsCategoryHeader
import com.poyka.ripdpi.ui.feature.settings.SettingsUiState
import com.poyka.ripdpi.ui.navigation.Route
import com.poyka.ripdpi.ui.navigation.distributionSettingsDetails
import com.poyka.ripdpi.ui.testing.RipDpiTestTags
import com.poyka.ripdpi.ui.testing.ripDpiTestTag
import com.poyka.ripdpi.ui.theme.RipDpiThemeTokens
import com.poyka.ripdpi.ui.theme.state.RipDpiCardVariant
import com.poyka.ripdpi.ui.theme.state.WarningBannerTone
import kotlinx.collections.immutable.toImmutableList

@Composable
internal fun SettingsConnectivitySection(
    uiState: SettingsUiState,
    actions: SettingsScreenActions,
    permissionSummary: PermissionSummaryUiState = PermissionSummaryUiState(),
    batteryOptimizationIgnored: Boolean = true,
    hasVendorAutostart: Boolean = false,
) {
    Column(verticalArrangement = Arrangement.spacedBy(RipDpiThemeTokens.spacing.md)) {
        SettingsSection(title = stringResource(R.string.settings_connectivity_section), singleRow = true) {
            SettingsRow(
                title = stringResource(R.string.settings_start_on_boot_title),
                checked = uiState.startOnBootEnabled,
                onCheckedChange = actions.onStartOnBootChanged,
                testTag = RipDpiTestTags.SettingsStartOnBoot,
            )
        }
        if (uiState.startOnBootEnabled && !batteryOptimizationIgnored) {
            WarningBanner(
                title = stringResource(R.string.settings_permission_action_open_settings),
                message = stringResource(R.string.settings_start_on_boot_battery_warning),
                tone = WarningBannerTone.Warning,
                onClick = actions.onOpenBootSettings,
            )
        }
        if (uiState.startOnBootEnabled && hasVendorAutostart) {
            RipDpiButton(
                text = stringResource(R.string.settings_start_on_boot_vendor_settings),
                onClick = actions.onOpenVendorAutostart,
                variant = RipDpiButtonVariant.Outline,
            )
        }
        SettingsAdvancedConnectivitySection(uiState = uiState, actions = actions)
        SettingsPermissionsSection(permissionSummary = permissionSummary, actions = actions)
    }
}

@Composable
private fun SettingsAdvancedConnectivitySection(
    uiState: SettingsUiState,
    actions: SettingsScreenActions,
) {
    AdvancedSection(
        initiallyExpanded = uiState.uiPersona == "advanced",
        testTag = RipDpiTestTags.SettingsAdvancedConnectivity,
        title = stringResource(R.string.settings_advanced_group_title),
    ) {
        SettingsRow(
            title = stringResource(R.string.title_advanced_settings),
            subtitle = stringResource(R.string.settings_advanced_body),
            showChevron = true,
            onClick = actions.onOpenAdvancedSettings,
            variant = settingsDetailVariant(Route.AdvancedSettings),
            showDivider = true,
            testTag = RipDpiTestTags.SettingsAdvancedSettings,
        )
        SettingsRow(
            title = stringResource(R.string.title_domain_bypass_list),
            subtitle = stringResource(R.string.settings_domain_bypass_body),
            showChevron = true,
            onClick = actions.onOpenDomainBypass,
            variant = settingsDetailVariant(Route.DomainBypassList),
            showDivider = true,
            testTag = RipDpiTestTags.SettingsDomainBypass,
        )
        SettingsRow(
            title = stringResource(R.string.title_routes),
            subtitle = stringResource(R.string.settings_routing_rules_body),
            showChevron = true,
            onClick = actions.onOpenRoutingRules,
            variant = settingsDetailVariant(Route.Routes),
            showDivider = true,
            testTag = RipDpiTestTags.SettingsRoutingRules,
        )
        SettingsRow(
            title = stringResource(R.string.title_split_tunnel),
            subtitle = stringResource(R.string.settings_split_tunnel_body),
            showChevron = true,
            onClick = actions.onOpenSplitTunnel,
            variant = settingsDetailVariant(Route.SplitTunnel),
            showDivider = distributionSettingsDetails.isNotEmpty(),
            testTag = RipDpiTestTags.SettingsSplitTunnel,
        )
        distributionSettingsDetails.forEachIndexed { index, detail ->
            SettingsRow(
                title = stringResource(detail.route.titleRes),
                subtitle = stringResource(detail.subtitleRes),
                showChevron = true,
                onClick = { actions.onOpenDistributionSettingsDetail(detail.route) },
                variant = settingsDetailVariant(detail.route),
                showDivider = index < distributionSettingsDetails.lastIndex,
                testTag = detail.testTag,
            )
        }
    }
}

@Composable
internal fun SettingsSecuritySection(
    uiState: SettingsUiState,
    localState: SettingsScreenLocalState,
    actions: SettingsScreenActions,
) {
    val motion = RipDpiThemeTokens.motion
    val spacing = RipDpiThemeTokens.spacing

    Column(verticalArrangement = Arrangement.spacedBy(spacing.md)) {
        SettingsCategoryHeader(title = stringResource(R.string.settings_security_section))
        AnimatedVisibility(
            visible = uiState.biometricEnabled && !uiState.hasBackupPin && localState.backupPinDraft.isBlank(),
            enter = motion.sectionEnterTransition(),
            exit = motion.sectionExitTransition(),
        ) {
            WarningBanner(
                title = stringResource(R.string.settings_warning_backup_pin_title),
                message = stringResource(R.string.settings_warning_backup_pin_body),
                tone = WarningBannerTone.Restricted,
                testTag = RipDpiTestTags.SettingsBackupPinWarning,
            )
        }
        RipDpiCard {
            SecurityToggleRows(
                uiState = uiState,
                actions = actions,
                localState = localState,
            )
            HorizontalDivider(color = RipDpiThemeTokens.colors.divider)
            SettingsRow(
                title = stringResource(R.string.settings_field_report_title),
                subtitle = stringResource(R.string.settings_field_report_body),
                checked = uiState.settings.fieldReportEnabled,
                onCheckedChange = actions.onFieldReportChanged,
                showDivider = true,
                testTag = RipDpiTestTags.SettingsFieldReport,
            )
            SettingsRow(
                title = stringResource(R.string.title_data_transparency),
                subtitle = stringResource(R.string.settings_data_transparency_body),
                onClick = actions.onOpenDataTransparency,
                variant = settingsDetailVariant(Route.DataTransparency),
                showChevron = true,
                showDivider = uiState.isVpn,
                testTag = RipDpiTestTags.SettingsDataTransparency,
            )
            SettingsVpnSecurityNotes(visible = uiState.isVpn)
        }
    }
}

@Composable
private fun SettingsVpnSecurityNotes(visible: Boolean) {
    if (!visible) return
    // Static VPN caveats, not live conditions: plain rows after the controls instead of tinted banners.
    SettingsRow(
        title = stringResource(R.string.settings_vpn_flag_warning_title),
        subtitle = stringResource(R.string.settings_vpn_flag_warning_body),
        showDivider = true,
    )
    SettingsRow(
        title = stringResource(R.string.settings_tethering_dns_warning_title),
        subtitle = stringResource(R.string.settings_tethering_dns_warning_body),
    )
}

@Composable
private fun SecurityToggleRows(
    uiState: SettingsUiState,
    actions: SettingsScreenActions,
    localState: SettingsScreenLocalState,
) {
    val motion = RipDpiThemeTokens.motion

    SettingsRow(
        title = stringResource(R.string.settings_webrtc_title),
        subtitle = stringResource(R.string.settings_webrtc_body),
        checked = uiState.trafficPolicy.webrtcProtectionEnabled,
        onCheckedChange = actions.onWebRtcProtectionChanged,
        showDivider = true,
        testTag = RipDpiTestTags.SettingsWebRtcProtection,
    )
    if (uiState.isVpn) {
        SettingsRow(
            title = stringResource(R.string.settings_engine_failure_block_title),
            subtitle = stringResource(R.string.settings_engine_failure_block_body),
            checked = uiState.trafficPolicy.blockTrafficOnEngineFailure,
            onCheckedChange = actions.onBlockTrafficOnEngineFailureChanged,
            showDivider = true,
            testTag = RipDpiTestTags.SettingsBlockTrafficOnEngineFailure,
        )
    }
    FullTunnelExclusionsRows(uiState, actions)
    SettingsRow(
        title = stringResource(R.string.settings_biometric_title),
        subtitle = stringResource(biometricSubtitleRes(uiState)),
        checked = uiState.biometricEnabled,
        enabled = uiState.isBiometricHardwareAvailable,
        onCheckedChange = { enabled ->
            handleBiometricToggle(enabled, uiState, localState, actions)
        },
        showDivider = localState.showBackupPinEditor,
        testTag = RipDpiTestTags.SettingsBiometric,
    )
    AnimatedVisibility(
        visible = localState.showBackupPinEditor,
        enter = motion.sectionEnterTransition(),
        exit = motion.sectionExitTransition(),
    ) {
        BackupPinEditor(
            value = localState.backupPinDraft,
            errorText = localState.pinErrorText,
            hasSavedPin = uiState.hasBackupPin,
            onValueChange = localState.onBackupPinDraftChanged,
            onSave = { actions.onSaveBackupPin(localState.backupPinDraft) },
            onClear = {
                localState.onBackupPinDraftCleared()
                actions.onSaveBackupPin("")
            },
            canSave = localState.canSaveBackupPin,
        )
    }
}

@Composable
private fun FullTunnelExclusionsRows(
    uiState: SettingsUiState,
    actions: SettingsScreenActions,
) {
    // Full tunnel wins at runtime (computeAppRoutingPlan), so the stored choice is shown but inert.
    SettingsRow(
        title = stringResource(R.string.settings_exclude_russian_apps_title),
        subtitle =
            stringResource(
                if (uiState.trafficPolicy.fullTunnelMode) {
                    R.string.settings_exclude_russian_apps_full_tunnel_body
                } else {
                    R.string.settings_exclude_russian_apps_body
                },
            ),
        checked = uiState.trafficPolicy.excludeRussianAppsEnabled,
        onCheckedChange = actions.onExcludeRussianAppsChanged,
        enabled = !uiState.trafficPolicy.fullTunnelMode,
        showDivider = true,
        testTag = RipDpiTestTags.SettingsExcludeRussianApps,
    )
    Column {
        SettingsRow(
            title = stringResource(R.string.settings_full_tunnel_title),
            subtitle = stringResource(R.string.settings_full_tunnel_body),
            checked = uiState.trafficPolicy.fullTunnelMode,
            onCheckedChange = actions.onFullTunnelModeChanged,
            showDivider = !uiState.trafficPolicy.fullTunnelMode,
        )
        FullTunnelHelperFooter(
            visible = uiState.trafficPolicy.fullTunnelMode,
            textRes = R.string.settings_full_tunnel_helper,
        )
    }
}

private fun handleBiometricToggle(
    enabled: Boolean,
    uiState: SettingsUiState,
    localState: SettingsScreenLocalState,
    actions: SettingsScreenActions,
) {
    if (!enabled) {
        actions.onBiometricChanged(false)
        return
    }
    if (uiState.hasBackupPin) {
        localState.onShowBiometricConfirmDialogChanged(true)
    } else {
        localState.onShowPinRequiredDialogChanged(true)
    }
}

@Composable
internal fun SettingsAppearanceSection(
    uiState: SettingsUiState,
    actions: SettingsScreenActions,
    dynamicColorSupported: Boolean = isDynamicColorSupported(),
) {
    val colors = RipDpiThemeTokens.colors
    val themeLabels = stringArrayResource(R.array.themes)
    val themeEntries = stringArrayResource(R.array.themes_entries)
    val themeOptions =
        remember(themeLabels, themeEntries) {
            themeLabels
                .zip(themeEntries)
                .map { (label, value) ->
                    RipDpiDropdownOption(value = value, label = label)
                }.toImmutableList()
        }

    SettingsSection(title = stringResource(R.string.settings_appearance_section)) {
        SettingsLanguagePreference()
        HorizontalDivider(color = colors.divider)
        RipDpiDropdown(
            options = themeOptions,
            selectedValue = uiState.appTheme,
            onValueSelected = actions.onThemeSelected,
            labels =
                stringResource(R.string.theme_settings).let { label ->
                    val selected = themeOptions.firstOrNull { it.value == uiState.appTheme }?.label.orEmpty()
                    RipDpiDropdownLabels(
                        label = label,
                        accessibilityLabel = stringResource(R.string.haptic_feedback_accessibility, label, selected),
                    )
                },
            testTag = RipDpiTestTags.SettingsThemeDropdown,
            optionTagForValue = { value ->
                RipDpiTestTags.dropdownOption(RipDpiTestTags.SettingsThemeDropdown, value)
            },
        )
        if (dynamicColorSupported) {
            HorizontalDivider(color = colors.divider)
            SettingsRow(
                title = stringResource(R.string.settings_dynamic_color_title),
                subtitle = stringResource(R.string.settings_dynamic_color_body),
                checked = uiState.dynamicColorEnabled,
                onCheckedChange = actions.onDynamicColorChanged,
                testTag = RipDpiTestTags.SettingsDynamicColor,
            )
        }
        HorizontalDivider(color = colors.divider)
        HapticFeedbackPreference(
            disabled = uiState.hapticFeedbackDisabled,
            onDisabledChange = actions.onHapticFeedbackDisabledChanged,
        )
        HorizontalDivider(color = colors.divider)
        SettingsPersonaPreference(persona = uiState.uiPersona, onPersonaSelected = actions.onPersonaSelected)
        SettingsRow(
            title = stringResource(R.string.title_app_customization),
            value = stringResource(LauncherIconManager.resolveOption(uiState.appIconVariant).labelRes),
            showChevron = true,
            onClick = actions.onOpenCustomization,
            variant = settingsDetailVariant(Route.AppCustomization),
            testTag = RipDpiTestTags.SettingsCustomization,
        )
    }
}

@Composable
internal fun SettingsPermissionsSection(
    permissionSummary: PermissionSummaryUiState,
    actions: SettingsScreenActions,
) {
    val colors = RipDpiThemeTokens.colors
    val motion = RipDpiThemeTokens.motion
    val hasUnansweredPermission =
        permissionSummary.snapshot.localNetwork == PermissionStatus.Unknown ||
            permissionSummary.snapshot.notifications == PermissionStatus.Unknown

    if (permissionSummary.items.isEmpty() && permissionSummary.backgroundGuidance == null) return
    RipDpiCard {
        Text(
            text = stringResource(R.string.settings_permissions_section),
            style = RipDpiThemeTokens.type.bodyEmphasis,
            color = colors.foreground,
        )
        AnimatedVisibility(
            visible = permissionSummary.backgroundGuidance != null,
            enter = motion.sectionEnterTransition(),
            exit = motion.sectionExitTransition(),
        ) {
            permissionSummary.backgroundGuidance?.let { guidance ->
                WarningBanner(
                    title = guidance.title,
                    message = guidance.message,
                    tone = WarningBannerTone.Info,
                    testTag = RipDpiTestTags.SettingsBackgroundGuidanceBanner,
                    onDismiss = actions.onDismissBackgroundGuidance,
                )
            }
        }
        permissionSummary.items.forEachIndexed { index, item ->
            // The third line is always the state; a settled row needs no explanation, and the chevron is the action.
            val actionable = item.actionLabel != null
            SettingsRow(
                title = item.title,
                subtitle = item.subtitle.takeIf { actionable },
                value = item.statusLabel,
                onClick = if (actionable) ({ actions.onRepairPermission(item.kind) }) else null,
                enabled = item.enabled,
                showDivider = hasUnansweredPermission || index != permissionSummary.items.lastIndex,
                testTag = RipDpiTestTags.settingsPermission(item.kind),
            )
        }
        if (hasUnansweredPermission) {
            SettingsRow(
                title = stringResource(R.string.settings_permission_action_open_settings),
                onClick = actions.onOpenPermissionSettings,
            )
        }
    }
}

@Composable
internal fun SettingsSupportSection(
    communityApiUrl: String,
    communityApiUrlDraft: String,
    appVersionName: String,
    actions: SettingsScreenActions,
    onCommunityApiUrlDraftChanged: (String) -> Unit,
    onResetClick: () -> Unit,
) {
    SettingsSection(title = stringResource(R.string.settings_support_section)) {
        SettingsRow(
            title = stringResource(R.string.settings_support_debug_bundle_title),
            subtitle = stringResource(R.string.settings_support_debug_bundle_body),
            onClick = actions.onShareDebugBundle,
            showChevron = true,
            showDivider = true,
            testTag = RipDpiTestTags.SettingsSupportBundle,
        )
        SettingsRow(
            title = stringResource(R.string.logs),
            subtitle = stringResource(R.string.settings_logs_body),
            showChevron = true,
            onClick = actions.onOpenLogs,
            showDivider = true,
            testTag = RipDpiTestTags.SettingsLogs,
        )
        SettingsRow(
            title = stringResource(R.string.title_detection_check),
            subtitle = stringResource(R.string.detection_check_subtitle),
            onClick = actions.onOpenDetectionCheck,
            variant = settingsDetailVariant(Route.DetectionCheck),
            showChevron = true,
            showDivider = true,
            testTag = RipDpiTestTags.SettingsDetectionCheck,
        )
        CommunityStatsSettingsRows(
            communityApiUrl = communityApiUrl,
            communityApiUrlDraft = communityApiUrlDraft,
            onCommunityApiUrlDraftChanged = onCommunityApiUrlDraftChanged,
            onCommunityApiUrlChanged = actions.onCommunityApiUrlChanged,
            onClearCommunityCache = actions.onClearCommunityCache,
        )
        SettingsRow(
            title = stringResource(R.string.about_category),
            subtitle = stringResource(R.string.settings_about_body),
            value = appVersionName,
            onClick = actions.onOpenAbout,
            variant = settingsDetailVariant(Route.About),
            showDivider = true,
            testTag = RipDpiTestTags.SettingsAbout,
        )
        SettingsMaintenanceRows(actions = actions, onResetClick = onResetClick)
    }
}

@Composable
private fun SettingsMaintenanceRows(
    actions: SettingsScreenActions,
    onResetClick: () -> Unit,
) {
    SettingsRow(
        title = stringResource(R.string.title_backup_restore),
        subtitle = stringResource(R.string.settings_backup_body),
        onClick = actions.onOpenBackupRestore,
        variant = settingsDetailVariant(Route.BackupRestore),
        showChevron = true,
        showDivider = true,
        testTag = RipDpiTestTags.SettingsBackupRestore,
    )
    SettingsRow(
        title = stringResource(R.string.settings_reset_title),
        subtitle = stringResource(R.string.settings_reset_body),
    )
    RipDpiButton(
        text = stringResource(R.string.settings_reset_action),
        onClick = onResetClick,
        variant = RipDpiButtonVariant.DestructiveGhost,
    )
}

private fun biometricSubtitleRes(uiState: SettingsUiState): Int =
    when {
        !uiState.isBiometricHardwareAvailable -> {
            when (uiState.biometricAvailability) {
                BiometricManager.BIOMETRIC_ERROR_NONE_ENROLLED -> {
                    R.string.settings_biometric_no_enrollment
                }

                else -> {
                    R.string.settings_biometric_unavailable
                }
            }
        }

        uiState.biometricEnabled && uiState.hasBackupPin -> {
            R.string.settings_biometric_body_with_pin
        }

        uiState.biometricEnabled -> {
            R.string.settings_biometric_body_without_pin
        }

        else -> {
            R.string.settings_biometric_body_disabled
        }
    }

@Composable
private fun SettingsSection(
    title: String,
    singleRow: Boolean = false,
    content: @Composable () -> Unit,
) {
    val spacing = RipDpiThemeTokens.spacing
    val cardPadding = RipDpiThemeTokens.layout.cardPadding

    Column(verticalArrangement = Arrangement.spacedBy(spacing.md)) {
        SettingsCategoryHeader(title = title)
        RipDpiCard(
            variant = RipDpiCardVariant.Tonal,
            // A row has its own vertical padding, so a card of one row adds none.
            paddingValues = PaddingValues(horizontal = cardPadding, vertical = if (singleRow) 0.dp else cardPadding),
            content = { content() },
        )
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun BackupPinEditor(
    value: String,
    errorText: String?,
    hasSavedPin: Boolean,
    onValueChange: (String) -> Unit,
    onSave: () -> Unit,
    onClear: () -> Unit,
    canSave: Boolean,
) {
    val colors = RipDpiThemeTokens.colors
    val spacing = RipDpiThemeTokens.spacing
    val type = RipDpiThemeTokens.type

    Column(verticalArrangement = Arrangement.spacedBy(spacing.sm)) {
        Text(
            text = stringResource(R.string.biometric_prompt_pin_title),
            style = type.bodyEmphasis,
            color = colors.foreground,
        )
        Text(
            text = stringResource(R.string.settings_backup_pin_body),
            style = type.body,
            color = colors.mutedForeground,
        )
        RipDpiTextField(
            value = value,
            onValueChange = onValueChange,
            decoration =
                RipDpiTextFieldDecoration(
                    label = stringResource(R.string.biometric_prompt_pin_label),
                    placeholder = stringResource(R.string.biometric_prompt_pin_placeholder),
                    helperText =
                        if (hasSavedPin && errorText == null && value.length == 4) {
                            stringResource(R.string.settings_backup_pin_helper_saved)
                        } else {
                            stringResource(R.string.biometric_prompt_pin_helper)
                        },
                    errorText = errorText,
                    testTag = RipDpiTestTags.SettingsBackupPinField,
                ),
            behavior =
                RipDpiTextFieldBehavior(
                    keyboardOptions =
                        KeyboardOptions(
                            keyboardType = KeyboardType.NumberPassword,
                            imeAction = ImeAction.Done,
                        ),
                    onKeyboardAction =
                        KeyboardActionHandler {
                            if (canSave) {
                                onSave()
                            }
                        },
                    textObfuscationMode = TextObfuscationMode.Hidden,
                ),
        )
        FlowRow(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(spacing.sm),
            verticalArrangement = Arrangement.spacedBy(spacing.sm),
        ) {
            RipDpiButton(
                text = stringResource(R.string.settings_backup_pin_save),
                onClick = onSave,
                enabled = canSave,
                modifier =
                    Modifier
                        .ripDpiTestTag(RipDpiTestTags.SettingsBackupPinSave),
            )
            if (hasSavedPin) {
                BackupPinClearButton(onClear = onClear)
            }
        }
    }
}

/** Clearing the PIN removes the fallback authentication, so it asks first. */
@Composable
private fun BackupPinClearButton(onClear: () -> Unit) {
    var showClearConfirm by rememberSaveable { mutableStateOf(false) }
    RipDpiButton(
        text = stringResource(R.string.settings_backup_pin_clear),
        onClick = { showClearConfirm = true },
        modifier = Modifier.ripDpiTestTag(RipDpiTestTags.SettingsBackupPinClear),
        variant = RipDpiButtonVariant.Destructive,
    )
    if (showClearConfirm) {
        ClearBackupPinConfirmDialog(
            onDismiss = { showClearConfirm = false },
            onConfirm = {
                showClearConfirm = false
                onClear()
            },
        )
    }
}

@Composable
private fun FullTunnelHelperFooter(
    visible: Boolean,
    @StringRes textRes: Int,
) {
    if (!visible) return
    Text(
        text = stringResource(textRes),
        style = RipDpiThemeTokens.type.caption,
        color = RipDpiThemeTokens.colors.mutedForeground,
        modifier =
            Modifier.padding(
                start = RipDpiThemeTokens.spacing.md,
                end = RipDpiThemeTokens.spacing.md,
                bottom = RipDpiThemeTokens.spacing.sm,
            ),
    )
    HorizontalDivider(color = RipDpiThemeTokens.colors.divider)
}

/** Wallpaper-derived colors exist only on Android 12 (API 31) and later. */
internal fun isDynamicColorSupported(sdkInt: Int = android.os.Build.VERSION.SDK_INT): Boolean =
    sdkInt >= android.os.Build.VERSION_CODES.S
