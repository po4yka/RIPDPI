package com.poyka.ripdpi.ui.screens.settings.advanced.routing

import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import com.poyka.ripdpi.R
import com.poyka.ripdpi.data.warp.WarpAmneziaPresetCustom
import com.poyka.ripdpi.data.warp.WarpAmneziaPresetOff
import com.poyka.ripdpi.ui.components.cards.RipDpiCard
import com.poyka.ripdpi.ui.components.cards.SettingsRow
import com.poyka.ripdpi.ui.components.inputs.RipDpiDropdownOption
import com.poyka.ripdpi.ui.components.inputs.checkIp
import com.poyka.ripdpi.ui.components.inputs.validateIntRange
import com.poyka.ripdpi.ui.components.inputs.validatePort
import com.poyka.ripdpi.ui.feature.settings.SettingsUiState
import com.poyka.ripdpi.ui.screens.settings.advanced.handlers.warpAmneziaInputIsValid
import com.poyka.ripdpi.ui.screens.settings.advanced.sections.AdvancedDropdownSetting
import com.poyka.ripdpi.ui.screens.settings.advanced.sections.AdvancedSettingsSection
import com.poyka.ripdpi.ui.screens.settings.advanced.sections.AdvancedTextSetting
import com.poyka.ripdpi.ui.screens.settings.advanced.sections.parameterHelp
import com.poyka.ripdpi.ui.screens.settings.options.AdvancedOptionSetting
import com.poyka.ripdpi.ui.screens.settings.options.AdvancedTextSetting
import com.poyka.ripdpi.ui.screens.settings.options.AdvancedToggleSetting
import com.poyka.ripdpi.ui.screens.settings.options.advancedToggle
import com.poyka.ripdpi.ui.screens.settings.providers.WarpEnrollmentUiState
import com.poyka.ripdpi.ui.screens.settings.providers.WarpProfileSetupRows
import com.poyka.ripdpi.ui.testing.RipDpiTestTags
import kotlinx.collections.immutable.ImmutableList

private const val warpScannerParallelismMax = 64
private const val warpScannerRttMinMs = 50
private const val warpScannerRttMaxMs = 10_000

internal fun LazyListScope.warpSection(
    uiState: SettingsUiState,
    enrollmentState: WarpEnrollmentUiState,
    onRegisterProfile: () -> Unit,
    onImportProfile: () -> Unit,
    onCancelSetup: () -> Unit,
    visualEditorEnabled: Boolean,
    routeModeOptions: ImmutableList<RipDpiDropdownOption<String>>,
    endpointSelectionOptions: ImmutableList<RipDpiDropdownOption<String>>,
    amneziaPresetOptions: ImmutableList<RipDpiDropdownOption<String>>,
    onToggleChanged: (AdvancedToggleSetting, Boolean) -> Unit,
    onOptionSelected: (AdvancedOptionSetting, String) -> Unit,
    onTextConfirmed: (AdvancedTextSetting, String) -> Unit,
) {
    item(key = "advanced_warp") {
        val sectionEnabled = visualEditorEnabled && uiState.warpUiAvailable
        AdvancedSettingsSection(
            title = stringResource(R.string.warp_section_title),
            testTag = RipDpiTestTags.advancedSection("warp"),
        ) {
            WarpSettingsCard(
                uiState = uiState,
                enrollmentState = enrollmentState,
                onRegisterProfile = onRegisterProfile,
                onImportProfile = onImportProfile,
                onCancelSetup = onCancelSetup,
                sectionEnabled = sectionEnabled,
                routeModeOptions = routeModeOptions,
                endpointSelectionOptions = endpointSelectionOptions,
                amneziaPresetOptions = amneziaPresetOptions,
                onToggleChanged = onToggleChanged,
                onOptionSelected = onOptionSelected,
                onTextConfirmed = onTextConfirmed,
            )
        }
    }
}

@Composable
private fun WarpSettingsCard(
    uiState: SettingsUiState,
    enrollmentState: WarpEnrollmentUiState,
    onRegisterProfile: () -> Unit,
    onImportProfile: () -> Unit,
    onCancelSetup: () -> Unit,
    sectionEnabled: Boolean,
    routeModeOptions: ImmutableList<RipDpiDropdownOption<String>>,
    endpointSelectionOptions: ImmutableList<RipDpiDropdownOption<String>>,
    amneziaPresetOptions: ImmutableList<RipDpiDropdownOption<String>>,
    onToggleChanged: (AdvancedToggleSetting, Boolean) -> Unit,
    onOptionSelected: (AdvancedOptionSetting, String) -> Unit,
    onTextConfirmed: (AdvancedTextSetting, String) -> Unit,
) {
    val disabledMessage = warpDisabledMessage(uiState)
    val numericKeyboardOptions = warpNumericKeyboardOptions()

    RipDpiCard {
        WarpProfileSetupRows(
            state = enrollmentState,
            enabled = sectionEnabled,
            onRegisterProfile = onRegisterProfile,
            onImportProfile = onImportProfile,
            onCancelSetup = onCancelSetup,
        )
        WarpProfileRows(uiState)
        WarpRoutingControls(
            uiState = uiState,
            sectionEnabled = sectionEnabled,
            disabledMessage = disabledMessage,
            routeModeOptions = routeModeOptions,
            onToggleChanged = onToggleChanged,
            onOptionSelected = onOptionSelected,
            onTextConfirmed = onTextConfirmed,
        )
        WarpEndpointControls(
            uiState = uiState,
            sectionEnabled = sectionEnabled,
            disabledMessage = disabledMessage,
            numericKeyboardOptions = numericKeyboardOptions,
            endpointSelectionOptions = endpointSelectionOptions,
            onOptionSelected = onOptionSelected,
            onTextConfirmed = onTextConfirmed,
        )
        WarpScannerControls(
            uiState = uiState,
            sectionEnabled = sectionEnabled,
            disabledMessage = disabledMessage,
            numericKeyboardOptions = numericKeyboardOptions,
            onToggleChanged = onToggleChanged,
            onTextConfirmed = onTextConfirmed,
        )
        WarpAmneziaControls(
            uiState = uiState,
            sectionEnabled = sectionEnabled,
            disabledMessage = disabledMessage,
            numericKeyboardOptions = numericKeyboardOptions,
            amneziaPresetOptions = amneziaPresetOptions,
            onOptionSelected = onOptionSelected,
            onTextConfirmed = onTextConfirmed,
        )
    }
}

@Composable
private fun WarpProfileRows(uiState: SettingsUiState) {
    SettingsRow(
        title = stringResource(R.string.warp_profile_id_title),
        subtitle = stringResource(R.string.warp_profile_id_body),
        value = uiState.warp.profileId,
        showDivider = true,
    )
    SettingsRow(
        title = stringResource(R.string.warp_account_kind_title),
        subtitle = stringResource(R.string.warp_account_kind_body),
        value = uiState.warp.accountKind,
        showDivider = true,
    )
    if (uiState.warp.hasZeroTrustOrganization) {
        SettingsRow(
            title = stringResource(R.string.warp_zero_trust_org_title),
            subtitle = stringResource(R.string.warp_zero_trust_org_body),
            value = uiState.warp.zeroTrustOrg,
            showDivider = true,
        )
    }
    SettingsRow(
        title = stringResource(R.string.warp_setup_state_title),
        subtitle = stringResource(R.string.warp_setup_state_body),
        value = uiState.warp.setupState,
        showDivider = true,
    )
    SettingsRow(
        title = stringResource(R.string.warp_last_scanner_mode_title),
        subtitle = stringResource(R.string.warp_last_scanner_mode_body),
        value = uiState.warp.lastScannerMode,
        showDivider = true,
    )
}

@Composable
private fun WarpRoutingControls(
    uiState: SettingsUiState,
    sectionEnabled: Boolean,
    disabledMessage: String,
    routeModeOptions: ImmutableList<RipDpiDropdownOption<String>>,
    onToggleChanged: (AdvancedToggleSetting, Boolean) -> Unit,
    onOptionSelected: (AdvancedOptionSetting, String) -> Unit,
    onTextConfirmed: (AdvancedTextSetting, String) -> Unit,
) {
    SettingsRow(
        title = stringResource(R.string.warp_enabled_title),
        subtitle = warpEnabledSubtitle(uiState),
        checked = uiState.warp.enabled,
        enabled = sectionEnabled,
        onCheckedChange = { onToggleChanged(AdvancedToggleSetting.WarpEnabled, it) },
        showDivider = true,
        testTag = RipDpiTestTags.advancedToggle(AdvancedToggleSetting.WarpEnabled),
    )
    AdvancedDropdownSetting(
        title = stringResource(R.string.warp_route_mode_title),
        description = stringResource(R.string.warp_route_mode_body),
        value = uiState.warp.routeMode,
        enabled = sectionEnabled,
        options = routeModeOptions,
        setting = AdvancedOptionSetting.WarpRouteMode,
        onSelected = onOptionSelected,
        showDivider = uiState.warp.routeRulesEnabled,
    )
    if (uiState.warp.routeRulesEnabled) {
        AdvancedTextSetting(
            title = stringResource(R.string.warp_route_hosts_title),
            description = stringResource(R.string.warp_route_hosts_body),
            value = uiState.warp.routeHosts,
            enabled = sectionEnabled,
            multiline = true,
            disabledMessage = disabledMessage,
            setting = AdvancedTextSetting.WarpRouteHosts,
            onConfirm = onTextConfirmed,
            showDivider = true,
        )
    }
    SettingsRow(
        title = stringResource(R.string.warp_builtin_rules_title),
        subtitle = stringResource(R.string.warp_builtin_rules_body),
        checked = uiState.warp.builtInRulesEnabled,
        enabled = sectionEnabled && uiState.warp.enabled,
        onCheckedChange = { onToggleChanged(AdvancedToggleSetting.WarpBuiltInRulesEnabled, it) },
        showDivider = true,
        testTag = RipDpiTestTags.advancedToggle(AdvancedToggleSetting.WarpBuiltInRulesEnabled),
    )
}

@Composable
private fun WarpEndpointControls(
    uiState: SettingsUiState,
    sectionEnabled: Boolean,
    disabledMessage: String,
    numericKeyboardOptions: KeyboardOptions,
    endpointSelectionOptions: ImmutableList<RipDpiDropdownOption<String>>,
    onOptionSelected: (AdvancedOptionSetting, String) -> Unit,
    onTextConfirmed: (AdvancedTextSetting, String) -> Unit,
) {
    AdvancedDropdownSetting(
        title = stringResource(R.string.warp_endpoint_mode_title),
        description = stringResource(R.string.warp_endpoint_mode_body),
        value = uiState.warp.endpointSelectionMode,
        enabled = sectionEnabled && uiState.warp.enabled,
        options = endpointSelectionOptions,
        setting = AdvancedOptionSetting.WarpEndpointSelectionMode,
        onSelected = onOptionSelected,
        showDivider = uiState.warp.manualEndpointEnabled,
    )
    if (uiState.warp.manualEndpointEnabled) {
        WarpManualEndpointFields(
            uiState = uiState,
            sectionEnabled = sectionEnabled,
            disabledMessage = disabledMessage,
            numericKeyboardOptions = numericKeyboardOptions,
            onTextConfirmed = onTextConfirmed,
        )
    }
}

@Composable
private fun WarpManualEndpointFields(
    uiState: SettingsUiState,
    sectionEnabled: Boolean,
    disabledMessage: String,
    numericKeyboardOptions: KeyboardOptions,
    onTextConfirmed: (AdvancedTextSetting, String) -> Unit,
) {
    AdvancedTextSetting(
        title = stringResource(R.string.warp_manual_host_title),
        description = stringResource(R.string.warp_manual_host_body),
        value = uiState.warp.manualEndpointHost,
        enabled = sectionEnabled,
        disabledMessage = disabledMessage,
        setting = AdvancedTextSetting.WarpManualEndpointHost,
        onConfirm = onTextConfirmed,
        showDivider = true,
    )
    AdvancedTextSetting(
        title = stringResource(R.string.warp_manual_ipv4_title),
        description = stringResource(R.string.warp_manual_ipv4_body),
        value = uiState.warp.manualEndpointIpv4,
        enabled = sectionEnabled,
        validator = { it.isBlank() || checkIp(it) },
        invalidMessage = stringResource(R.string.config_error_invalid_proxy_ip),
        disabledMessage = disabledMessage,
        setting = AdvancedTextSetting.WarpManualEndpointIpv4,
        onConfirm = onTextConfirmed,
        showDivider = true,
    )
    AdvancedTextSetting(
        title = stringResource(R.string.warp_manual_ipv6_title),
        description = stringResource(R.string.warp_manual_ipv6_body),
        value = uiState.warp.manualEndpointIpv6,
        enabled = sectionEnabled,
        disabledMessage = disabledMessage,
        setting = AdvancedTextSetting.WarpManualEndpointIpv6,
        onConfirm = onTextConfirmed,
        showDivider = true,
    )
    AdvancedTextSetting(
        title = stringResource(R.string.warp_manual_port_title),
        description = stringResource(R.string.warp_manual_port_body),
        value = uiState.warp.manualEndpointPort.toString(),
        enabled = sectionEnabled,
        validator = ::validatePort,
        invalidMessage = stringResource(R.string.config_error_invalid_port),
        disabledMessage = disabledMessage,
        keyboardOptions = numericKeyboardOptions,
        setting = AdvancedTextSetting.WarpManualEndpointPort,
        onConfirm = onTextConfirmed,
        showDivider = true,
    )
}

@Composable
private fun WarpScannerControls(
    uiState: SettingsUiState,
    sectionEnabled: Boolean,
    disabledMessage: String,
    numericKeyboardOptions: KeyboardOptions,
    onToggleChanged: (AdvancedToggleSetting, Boolean) -> Unit,
    onTextConfirmed: (AdvancedTextSetting, String) -> Unit,
) {
    if (uiState.warp.scannerAvailable) {
        SettingsRow(
            title = stringResource(R.string.warp_scanner_enabled_title),
            subtitle = stringResource(R.string.warp_scanner_enabled_body),
            checked = uiState.warp.scannerEnabled,
            enabled = sectionEnabled && uiState.warp.enabled,
            onCheckedChange = { onToggleChanged(AdvancedToggleSetting.WarpScannerEnabled, it) },
            showDivider = uiState.warp.scannerControlsEnabled,
            testTag = RipDpiTestTags.advancedToggle(AdvancedToggleSetting.WarpScannerEnabled),
        )
    }
    if (uiState.warp.scannerControlsEnabled) {
        WarpScannerTextFields(
            uiState = uiState,
            sectionEnabled = sectionEnabled,
            disabledMessage = disabledMessage,
            numericKeyboardOptions = numericKeyboardOptions,
            onTextConfirmed = onTextConfirmed,
        )
    }
}

@Composable
private fun WarpScannerTextFields(
    uiState: SettingsUiState,
    sectionEnabled: Boolean,
    disabledMessage: String,
    numericKeyboardOptions: KeyboardOptions,
    onTextConfirmed: (AdvancedTextSetting, String) -> Unit,
) {
    AdvancedTextSetting(
        title = stringResource(R.string.warp_scanner_parallelism_title),
        description = stringResource(R.string.warp_scanner_parallelism_body),
        value = uiState.warp.scannerParallelism.toString(),
        enabled = sectionEnabled,
        validator = { validateIntRange(it, 1, warpScannerParallelismMax) },
        invalidMessage = stringResource(R.string.config_error_out_of_range),
        disabledMessage = disabledMessage,
        keyboardOptions = numericKeyboardOptions,
        setting = AdvancedTextSetting.WarpScannerParallelism,
        onConfirm = onTextConfirmed,
        showDivider = true,
    )
    AdvancedTextSetting(
        title = stringResource(R.string.warp_scanner_rtt_title),
        description = stringResource(R.string.warp_scanner_rtt_body),
        value = uiState.warp.scannerMaxRttMs.toString(),
        enabled = sectionEnabled,
        validator = { validateIntRange(it, warpScannerRttMinMs, warpScannerRttMaxMs) },
        invalidMessage = stringResource(R.string.config_error_out_of_range),
        disabledMessage = disabledMessage,
        keyboardOptions = numericKeyboardOptions,
        setting = AdvancedTextSetting.WarpScannerMaxRttMs,
        onConfirm = onTextConfirmed,
        showDivider = true,
    )
}

@Composable
private fun WarpAmneziaControls(
    uiState: SettingsUiState,
    sectionEnabled: Boolean,
    disabledMessage: String,
    numericKeyboardOptions: KeyboardOptions,
    amneziaPresetOptions: ImmutableList<RipDpiDropdownOption<String>>,
    onOptionSelected: (AdvancedOptionSetting, String) -> Unit,
    onTextConfirmed: (AdvancedTextSetting, String) -> Unit,
) {
    AdvancedDropdownSetting(
        title = stringResource(R.string.warp_amnezia_preset_title),
        description = stringResource(R.string.warp_amnezia_preset_body),
        value = uiState.warp.amneziaPreset,
        enabled = sectionEnabled && uiState.warp.enabled,
        options = amneziaPresetOptions,
        setting = AdvancedOptionSetting.WarpAmneziaPreset,
        onSelected = onOptionSelected,
        showDivider = uiState.warp.amneziaEnabled,
    )
    WarpAmneziaSuggestionRow(uiState)
    WarpAmneziaProfileRow(uiState, amneziaPresetOptions)
    if (uiState.warp.amneziaControlsEnabled) {
        WarpAmneziaControlFields(
            uiState = uiState,
            numericKeyboardOptions = numericKeyboardOptions,
            disabledMessage = disabledMessage,
            onTextConfirmed = onTextConfirmed,
        )
    }
}

@Composable
private fun WarpAmneziaSuggestionRow(uiState: SettingsUiState) {
    if (
        uiState.warp.enabled &&
        uiState.warp.hasSuggestedAmneziaPreset &&
        uiState.warp.amneziaPreset != uiState.warp.amneziaSuggestedPresetId
    ) {
        SettingsRow(
            title = stringResource(R.string.config_preset_recommended_title),
            subtitle =
                stringResource(
                    R.string.warp_amnezia_suggested_preset,
                    uiState.warp.amneziaSuggestedPresetLabel,
                ),
            value = uiState.warp.amneziaSuggestedPresetLabel,
            showDivider = uiState.warp.amneziaEnabled,
        )
    }
}

@Composable
private fun WarpAmneziaProfileRow(
    uiState: SettingsUiState,
    amneziaPresetOptions: ImmutableList<RipDpiDropdownOption<String>>,
) {
    if (uiState.warp.amneziaEnabled) {
        SettingsRow(
            title = stringResource(R.string.warp_amnezia_profile_title),
            subtitle = warpAmneziaSummary(uiState),
            value =
                amneziaPresetOptions
                    .firstOrNull { it.value == uiState.warp.amneziaPreset }
                    ?.label ?: uiState.warp.amneziaPreset,
            showDivider = uiState.warp.amneziaControlsEnabled,
        )
    }
}

@Composable
private fun WarpAmneziaControlFields(
    uiState: SettingsUiState,
    numericKeyboardOptions: KeyboardOptions,
    disabledMessage: String,
    onTextConfirmed: (AdvancedTextSetting, String) -> Unit,
) {
    WarpAmneziaJitterFields(uiState, numericKeyboardOptions, disabledMessage, onTextConfirmed)
    WarpAmneziaHeaderFields(uiState, numericKeyboardOptions, disabledMessage, onTextConfirmed)
    WarpAmneziaSizeFields(uiState, numericKeyboardOptions, disabledMessage, onTextConfirmed)
}

@Composable
private fun WarpAmneziaJitterFields(
    uiState: SettingsUiState,
    keyboardOptions: KeyboardOptions,
    disabledMessage: String,
    onTextConfirmed: (AdvancedTextSetting, String) -> Unit,
) {
    warpAmneziaTextSetting(
        title = stringResource(R.string.warp_amnezia_jc_title),
        value = uiState.warp.amneziaJc.toString(),
        setting = AdvancedTextSetting.WarpAmneziaJc,
        onTextConfirmed = onTextConfirmed,
        keyboardOptions = keyboardOptions,
        disabledMessage = disabledMessage,
    )
    warpAmneziaTextSetting(
        title = stringResource(R.string.warp_amnezia_jmin_title),
        value = uiState.warp.amneziaJmin.toString(),
        setting = AdvancedTextSetting.WarpAmneziaJmin,
        onTextConfirmed = onTextConfirmed,
        keyboardOptions = keyboardOptions,
        disabledMessage = disabledMessage,
    )
    warpAmneziaTextSetting(
        title = stringResource(R.string.warp_amnezia_jmax_title),
        value = uiState.warp.amneziaJmax.toString(),
        setting = AdvancedTextSetting.WarpAmneziaJmax,
        onTextConfirmed = onTextConfirmed,
        keyboardOptions = keyboardOptions,
        disabledMessage = disabledMessage,
    )
}

@Composable
private fun WarpAmneziaHeaderFields(
    uiState: SettingsUiState,
    keyboardOptions: KeyboardOptions,
    disabledMessage: String,
    onTextConfirmed: (AdvancedTextSetting, String) -> Unit,
) {
    warpAmneziaTextSetting(
        title = stringResource(R.string.warp_amnezia_h1_title),
        value = uiState.warp.amneziaH1,
        setting = AdvancedTextSetting.WarpAmneziaH1,
        onTextConfirmed = onTextConfirmed,
        keyboardOptions = keyboardOptions.copy(keyboardType = KeyboardType.Text),
        disabledMessage = disabledMessage,
    )
    warpAmneziaTextSetting(
        title = stringResource(R.string.warp_amnezia_h2_title),
        value = uiState.warp.amneziaH2,
        setting = AdvancedTextSetting.WarpAmneziaH2,
        onTextConfirmed = onTextConfirmed,
        keyboardOptions = keyboardOptions.copy(keyboardType = KeyboardType.Text),
        disabledMessage = disabledMessage,
    )
    warpAmneziaTextSetting(
        title = stringResource(R.string.warp_amnezia_h3_title),
        value = uiState.warp.amneziaH3,
        setting = AdvancedTextSetting.WarpAmneziaH3,
        onTextConfirmed = onTextConfirmed,
        keyboardOptions = keyboardOptions.copy(keyboardType = KeyboardType.Text),
        disabledMessage = disabledMessage,
    )
    warpAmneziaTextSetting(
        title = stringResource(R.string.warp_amnezia_h4_title),
        value = uiState.warp.amneziaH4,
        setting = AdvancedTextSetting.WarpAmneziaH4,
        onTextConfirmed = onTextConfirmed,
        keyboardOptions = keyboardOptions.copy(keyboardType = KeyboardType.Text),
        disabledMessage = disabledMessage,
    )
}

@Composable
private fun WarpAmneziaSizeFields(
    uiState: SettingsUiState,
    keyboardOptions: KeyboardOptions,
    disabledMessage: String,
    onTextConfirmed: (AdvancedTextSetting, String) -> Unit,
) {
    warpAmneziaTextSetting(
        title = stringResource(R.string.warp_amnezia_s1_title),
        value = uiState.warp.amneziaS1.toString(),
        setting = AdvancedTextSetting.WarpAmneziaS1,
        onTextConfirmed = onTextConfirmed,
        keyboardOptions = keyboardOptions,
        disabledMessage = disabledMessage,
    )
    warpAmneziaTextSetting(
        title = stringResource(R.string.warp_amnezia_s2_title),
        value = uiState.warp.amneziaS2.toString(),
        setting = AdvancedTextSetting.WarpAmneziaS2,
        onTextConfirmed = onTextConfirmed,
        keyboardOptions = keyboardOptions,
        disabledMessage = disabledMessage,
    )
    warpAmneziaTextSetting(
        title = stringResource(R.string.warp_amnezia_s3_title),
        value = uiState.warp.amneziaS3.toString(),
        setting = AdvancedTextSetting.WarpAmneziaS3,
        onTextConfirmed = onTextConfirmed,
        keyboardOptions = keyboardOptions,
        disabledMessage = disabledMessage,
    )
    warpAmneziaTextSetting(
        title = stringResource(R.string.warp_amnezia_s4_title),
        value = uiState.warp.amneziaS4.toString(),
        setting = AdvancedTextSetting.WarpAmneziaS4,
        onTextConfirmed = onTextConfirmed,
        keyboardOptions = keyboardOptions,
        disabledMessage = disabledMessage,
    )
}

@Composable
private fun warpEnabledSubtitle(uiState: SettingsUiState): String =
    if (uiState.warpUiAvailable) {
        stringResource(R.string.warp_enabled_body)
    } else {
        stringResource(R.string.advanced_settings_command_line_disabled)
    }

@Composable
private fun warpDisabledMessage(uiState: SettingsUiState): String =
    if (uiState.warpUiAvailable) {
        stringResource(R.string.advanced_settings_visual_controls_disabled)
    } else {
        stringResource(R.string.advanced_settings_command_line_disabled)
    }

private fun warpNumericKeyboardOptions(): KeyboardOptions =
    KeyboardOptions(
        keyboardType = KeyboardType.Number,
        imeAction = ImeAction.Done,
    )

@Composable
private fun warpAmneziaSummary(uiState: SettingsUiState): String =
    when (uiState.warp.amneziaPreset) {
        WarpAmneziaPresetOff -> {
            stringResource(R.string.warp_amnezia_preset_off_summary)
        }

        WarpAmneziaPresetCustom -> {
            stringResource(
                R.string.warp_amnezia_preset_custom_summary,
                uiState.warp.amneziaJc,
                uiState.warp.amneziaJmin,
                uiState.warp.amneziaJmax,
            )
        }

        else -> {
            stringResource(
                R.string.warp_amnezia_preset_profile_summary,
                uiState.warp.amneziaJc,
                uiState.warp.amneziaJmin,
                uiState.warp.amneziaJmax,
            )
        }
    }

@Composable
private fun warpAmneziaTextSetting(
    title: String,
    value: String,
    setting: AdvancedTextSetting,
    onTextConfirmed: (AdvancedTextSetting, String) -> Unit,
    keyboardOptions: KeyboardOptions,
    disabledMessage: String,
) {
    AdvancedTextSetting(
        title = title,
        value = value,
        validator = { warpAmneziaInputIsValid(setting, it) },
        invalidMessage = stringResource(setting.parameterHelp?.format ?: R.string.config_error_out_of_range),
        disabledMessage = disabledMessage,
        keyboardOptions = keyboardOptions,
        setting = setting,
        onConfirm = onTextConfirmed,
        showDivider = true,
    )
}
