package com.poyka.ripdpi.ui.screens.settings.advanced

import androidx.compose.foundation.lazy.LazyListScope
import com.poyka.ripdpi.ui.feature.settings.SettingsUiState
import com.poyka.ripdpi.ui.screens.settings.advanced.handlers.DesyncSectionActions
import com.poyka.ripdpi.ui.screens.settings.advanced.handlers.DesyncSectionOptions
import com.poyka.ripdpi.ui.screens.settings.advanced.handlers.DesyncSectionVisibility
import com.poyka.ripdpi.ui.screens.settings.advanced.handlers.desyncSection
import com.poyka.ripdpi.ui.screens.settings.advanced.sections.AdvancedSettingsActions
import com.poyka.ripdpi.ui.screens.settings.advanced.sections.activationWindowSection
import com.poyka.ripdpi.ui.screens.settings.advanced.sections.advancedToolsSection
import com.poyka.ripdpi.ui.screens.settings.advanced.sections.commandLineOverridesSection
import com.poyka.ripdpi.ui.screens.settings.advanced.sections.diagnosticsHistorySection
import com.poyka.ripdpi.ui.screens.settings.advanced.sections.pcapCaptureSection
import com.poyka.ripdpi.ui.screens.settings.advanced.sections.protocolsSection
import com.poyka.ripdpi.ui.screens.settings.advanced.sections.proxySection

internal fun LazyListScope.advancedSettingsPrimarySections(
    uiState: SettingsUiState,
    actions: AdvancedSettingsActions,
    contentState: AdvancedSettingsContentState,
) {
    pcapCaptureSection(
        pcapCaptureEnabled = uiState.pcapCaptureEnabled,
        onToggleChanged = actions.onToggleChanged,
    )
    diagnosticsHistorySection(
        uiState = uiState,
        onToggleChanged = actions.onToggleChanged,
        onTextConfirmed = actions.onTextConfirmed,
        onRotateSalt = actions.onRotateSalt,
    )
    advancedToolsSection(
        onOpenStrategyConfig = actions.onOpenStrategyConfig,
        onOpenAssetProvider = actions.onOpenAssetProvider,
        onOpenBlockcheck = actions.onOpenBlockcheck,
    )
    commandLineOverridesSection(
        uiState = uiState,
        onToggleChanged = actions.onToggleChanged,
        onTextConfirmed = actions.onTextConfirmed,
    )
    proxySection(uiState, contentState.visualEditorEnabled, actions.onToggleChanged, actions.onTextConfirmed)
    desyncSection(
        uiState = uiState,
        visualEditorEnabled = contentState.visualEditorEnabled,
        visibility =
            DesyncSectionVisibility(
                showHostFakeSection = contentState.showHostFakeSection,
                showSeqOverlapSection = contentState.showSeqOverlapSection,
                showFakeApproxSection = contentState.showFakeApproxSection,
                showFakeOrderingSection = contentState.showFakeOrderingSection,
                showAdaptiveFakeTtlSection = contentState.showAdaptiveFakeTtlSection,
                showFakePayloadLibrary = contentState.showFakePayloadLibrary,
                showFakeTlsSection = contentState.showFakeTlsSection,
            ),
        options =
            DesyncSectionOptions(
                adaptiveSplitPresetOptions = contentState.adaptiveSplitPresetOptions,
                adaptiveFakeTtlModeOptions = contentState.adaptiveFakeTtlModeOptions,
                httpFakeProfileOptions = contentState.httpFakeProfileOptions,
                fakeTlsBaseOptions = contentState.fakeTlsBaseOptions,
                fakeTlsSniModeOptions = contentState.fakeTlsSniModeOptions,
                tlsFakeProfileOptions = contentState.tlsFakeProfileOptions,
                fakeTlsSecondaryProfileOptions = contentState.fakeTlsSecondaryProfileOptions,
                fakeOrderOptions = contentState.fakeOrderOptions,
                fakeSeqModeOptions = contentState.fakeSeqModeOptions,
                ipIdModeOptions = contentState.ipIdModeOptions,
                udpFakeProfileOptions = contentState.udpFakeProfileOptions,
            ),
        actions =
            DesyncSectionActions(
                onToggleChanged = actions.onToggleChanged,
                onTextConfirmed = actions.onTextConfirmed,
                onOptionSelected = actions.onOptionSelected,
                onResetAdaptiveSplit = actions.onResetAdaptiveSplit,
                onResetAdaptiveFakeTtlProfile = actions.onResetAdaptiveFakeTtlProfile,
                onResetFakePayloadLibrary = actions.onResetFakePayloadLibrary,
                onResetFakeTlsProfile = actions.onResetFakeTlsProfile,
                onOpenStrategyConfig = actions.onOpenStrategyConfig,
            ),
    )
    activationWindowSection(
        uiState = uiState,
        visualEditorEnabled = contentState.visualEditorEnabled,
        onResetActivationWindow = actions.onResetActivationWindow,
        onSaveActivationRange = actions.onSaveActivationRange,
    )
    protocolsSection(
        uiState = uiState,
        visualEditorEnabled = contentState.visualEditorEnabled,
        onToggleChanged = actions.onToggleChanged,
    )
}
